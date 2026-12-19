package io.github.reyvanza.pocketslicer.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.system.Os
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.pm.PackageInfoCompat
import io.github.reyvanza.pocketslicer.BuildConfig
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.engine.NativeEngine
import io.github.reyvanza.pocketslicer.engine.ProfileOutcome
import io.github.reyvanza.pocketslicer.engine.Progress
import io.github.reyvanza.pocketslicer.ui.MainActivity
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Runs the engine in its own process (":engine" in the manifest), as a
 * foreground service while a slice runs so Android does not stop it in the
 * background. One job at a time.
 */
class SliceService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private val clients = mutableListOf<Messenger>()
    private lateinit var worker: ExecutorService
    private lateinit var runner: SliceJobRunner
    private lateinit var notifications: NotificationManager

    // Main thread only.
    private var currentJob: SliceJob? = null
    private var lastPercent = -1

    private val messenger = Messenger(Handler(Looper.getMainLooper()) { msg -> handle(msg); true })

    override fun onCreate() {
        super.onCreate()
        notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val assets = EngineAssets(
            baseDir = filesDir,
            stamp = buildStamp(),
            list = { assets.list(it) },
            open = { assets.open(it) },
        )
        worker = Executors.newSingleThreadExecutor { r -> Thread(r, "slice-worker") }
        runner = SliceJobRunner(
            createEngine = {
                assets.ensure()
                val scratch = File(cacheDir, "engine-tmp").apply { mkdirs() }
                // Boost's temp folder on Android is /data/local/tmp, which apps cannot
                // write; anything in the engine that asks for one gets this instead.
                Os.setenv("TMPDIR", scratch.path, true)
                NativeEngine.setDirectories(assets.resourcesDir.path, scratch.path)
                NativeEngine.create()
            },
            builtInProfilePath = { assets.profile.path },
        )
    }

    override fun onBind(intent: Intent): IBinder = messenger.binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            SliceProtocol.ACTION_SLICE -> {
                val job = intent.getStringExtra(SliceProtocol.EXTRA_JOB)?.let { runCatching { JobJson.decodeJob(it) }.getOrNull() }
                // startForegroundService() requires startForeground() even for a job we turn down.
                val foreground = goForeground(job?.displayName ?: "")
                when {
                    job == null -> finishForeground()
                    foreground != null -> {
                        // Android refused the foreground service: report it instead of crashing.
                        send(result(JobResult(job.id, JobResult.Status.FAILED, getString(R.string.error_foreground_refused))))
                        stopSelf()
                    }
                    else -> start(job)
                }
            }
            SliceProtocol.ACTION_CANCEL -> currentJob?.let { runner.cancel(it.id) }
        }
        return START_NOT_STICKY
    }

    private fun start(job: SliceJob) {
        if (currentJob != null) {
            send(result(JobResult(job.id, JobResult.Status.FAILED, "Another slice is still running")))
            return
        }
        currentJob = job
        lastPercent = -1
        Log.i(TAG, "Slice job ${job.id} started")
        worker.execute {
            val result = try {
                runner.run(job) { p -> main.post { onProgress(job, p) } }
            } catch (t: Throwable) {
                Log.e(TAG, "Slice failed", t)
                JobResult(job.id, JobResult.Status.FAILED, t.message ?: t.javaClass.simpleName)
            }
            main.post {
                currentJob = null
                Log.i(TAG, "Slice job ${job.id} ${result.status}" + if (result.error.isNotEmpty()) ": ${result.error}" else "")
                send(result(result))
                finishForeground()
            }
        }
    }

    private fun onProgress(job: SliceJob, p: Progress) {
        if (currentJob?.id != job.id) return
        send(
            Message.obtain(null, SliceProtocol.MSG_PROGRESS).apply {
                data = Bundle().apply {
                    putLong(SliceProtocol.KEY_JOB_ID, job.id)
                    putInt(SliceProtocol.KEY_PERCENT, p.percent)
                    putString(SliceProtocol.KEY_STAGE, p.stage)
                }
            },
        )
        if (p.percent != lastPercent) {
            lastPercent = p.percent
            notifications.notify(NOTIFICATION_ID, notification(job.displayName, p))
        }
    }

    private fun handle(msg: Message) {
        when (msg.what) {
            SliceProtocol.MSG_REGISTER -> msg.replyTo?.let { if (it !in clients) clients += it }
            SliceProtocol.MSG_UNREGISTER -> clients.remove(msg.replyTo)
            // The cancel can overtake its job's start intent; the runner keeps it
            // for that job, so it is passed on even before the job is current.
            SliceProtocol.MSG_CANCEL -> runner.cancel(msg.data.getLong(SliceProtocol.KEY_JOB_ID, -1))
            SliceProtocol.MSG_IMPORT_PROFILE -> msg.replyTo?.let { reply ->
                val json = msg.data.getString(SliceProtocol.KEY_REQUEST) ?: return@let
                val request = runCatching { JobJson.decodeProfileRequest(json) }.getOrNull() ?: return@let
                if (worker.isShutdown) return@let
                worker.execute {
                    val outcome = try {
                        runner.importProfile(request.sourcePath, request.targetPath)
                    } catch (t: Throwable) {
                        Log.e(TAG, "Profile import failed", t)
                        ProfileOutcome(false, t.message ?: t.javaClass.simpleName)
                    }
                    val result = Message.obtain(null, SliceProtocol.MSG_PROFILE_RESULT).apply {
                        data = Bundle().apply { putString(SliceProtocol.KEY_RESULT, JobJson.encodeProfileResult(request.id, outcome)) }
                    }
                    main.post { trySend(reply, result) }
                }
            }
            SliceProtocol.MSG_GET_PID -> msg.replyTo?.let { reply ->
                trySend(reply, Message.obtain(null, SliceProtocol.MSG_PID, Process.myPid(), 0))
            }
            SliceProtocol.MSG_GET_PROFILE_VALUES -> msg.replyTo?.let { reply ->
                val requestId = msg.data.getLong(SliceProtocol.KEY_REQUEST_ID)
                val keys = msg.data.getStringArrayList(SliceProtocol.KEY_KEYS).orEmpty()
                val profilePath = msg.data.getString(SliceProtocol.KEY_PROFILE_PATH).orEmpty()
                // On the worker: the engine is single-threaded, so this waits for a running job.
                worker.execute {
                    val data = Bundle().apply { putLong(SliceProtocol.KEY_REQUEST_ID, requestId) }
                    try {
                        data.putString(SliceProtocol.KEY_VALUES, JobJson.encodeValues(runner.profileValues(keys, profilePath)))
                    } catch (t: Exception) {
                        Log.e(TAG, "Could not read the profile", t)
                        data.putString(SliceProtocol.KEY_ERROR, t.message ?: t.javaClass.simpleName)
                    }
                    main.post { sendReply(reply, SliceProtocol.MSG_PROFILE_VALUES, data) }
                }
            }
            SliceProtocol.MSG_INSPECT_MODEL -> msg.replyTo?.let { reply ->
                val json = msg.data.getString(SliceProtocol.KEY_REQUEST) ?: return@let
                val request = runCatching { JobJson.decodeInspectRequest(json) }.getOrNull() ?: return@let
                if (worker.isShutdown) return@let
                worker.execute {
                    val inspection = try {
                        runner.inspect(request)
                    } catch (t: Throwable) {
                        Log.e(TAG, "Model inspection failed", t)
                        ModelInspection(false, t.message ?: t.javaClass.simpleName)
                    }
                    val result = Message.obtain(null, SliceProtocol.MSG_MODEL_INFO).apply {
                        data = Bundle().apply { putString(SliceProtocol.KEY_RESULT, JobJson.encodeInspection(request.id, inspection)) }
                    }
                    main.post { trySend(reply, result) }
                }
            }
            SliceProtocol.MSG_GET_SETTING_DEFS -> msg.replyTo?.let { reply ->
                val requestId = msg.data.getLong(SliceProtocol.KEY_REQUEST_ID)
                if (worker.isShutdown) return@let
                worker.execute {
                    val data = Bundle().apply { putLong(SliceProtocol.KEY_REQUEST_ID, requestId) }
                    try {
                        data.putString(SliceProtocol.KEY_RESULT, JobJson.encodeSettingDefs(runner.settingDefs()))
                    } catch (t: Exception) {
                        Log.e(TAG, "Could not list the settings", t)
                        data.putString(SliceProtocol.KEY_ERROR, t.message ?: t.javaClass.simpleName)
                    }
                    main.post { sendReply(reply, SliceProtocol.MSG_SETTING_DEFS, data) }
                }
            }
            SliceProtocol.MSG_DEBUG_CRASH -> if (BuildConfig.DEBUG) Process.killProcess(Process.myPid())
        }
    }

    private fun result(r: JobResult) = Message.obtain(null, SliceProtocol.MSG_RESULT).apply {
        data = Bundle().apply { putString(SliceProtocol.KEY_RESULT, JobJson.encode(r)) }
    }

    private fun send(msg: Message) {
        for (client in clients.toList()) {
            if (!trySend(client, Message.obtain(msg))) clients.remove(client)
        }
        msg.recycle()
    }

    /**
     * Sends a reply carrying KEY_REQUEST_ID. A reply too large for Binder fails
     * like a dead client; when the client is still there it gets an error instead,
     * so its request does not wait forever.
     */
    private fun sendReply(reply: Messenger, what: Int, data: Bundle) {
        if (trySend(reply, Message.obtain(null, what).apply { this.data = data })) return
        if (!reply.binder.isBinderAlive) return
        Log.e(TAG, "Reply $what could not be sent")
        val error = Bundle().apply {
            putLong(SliceProtocol.KEY_REQUEST_ID, data.getLong(SliceProtocol.KEY_REQUEST_ID))
            putString(SliceProtocol.KEY_ERROR, "The engine's reply was too large to send")
        }
        trySend(reply, Message.obtain(null, what).apply { this.data = error })
    }

    private fun trySend(client: Messenger, msg: Message): Boolean = try {
        client.send(msg)
        true
    } catch (e: RemoteException) {
        false // the app process is gone
    }

    /** Returns null once the service is in the foreground, or what Android refused it with. */
    private fun goForeground(name: String): Exception? = try {
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(name, null), foregroundType(Build.VERSION.SDK_INT))
        null
    } catch (e: IllegalStateException) {
        // ForegroundServiceStartNotAllowedException (Android 12+) is an IllegalStateException.
        Log.e(TAG, "Foreground service refused", e)
        e
    } catch (e: SecurityException) {
        Log.e(TAG, "Foreground service refused", e)
        e
    }

    private fun finishForeground() {
        if (currentJob != null) return
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        // Stops only the started state: the service stays while the app is bound.
        stopSelf()
    }

    private fun notification(name: String, p: Progress?): Notification {
        val cancel = PendingIntent.getService(
            this,
            0,
            Intent(this, SliceService::class.java).setAction(SliceProtocol.ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_title, name))
            .setContentText(p?.stage?.ifEmpty { null } ?: getString(R.string.notification_preparing))
            .setProgress(100, p?.percent?.coerceIn(0, 100) ?: 0, p == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.cancel), cancel)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    /** Only time-limited service types get this (not specialUse); stop cleanly if it comes. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        currentJob?.let { runner.cancel(it.id) }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        currentJob?.let { runner.cancel(it.id) }
        // The engine is freed on its own thread, after any job still running.
        worker.execute { runner.close() }
        worker.shutdown()
        super.onDestroy()
    }

    private fun buildStamp(): String {
        val info = packageManager.getPackageInfo(packageName, 0)
        return "${PackageInfoCompat.getLongVersionCode(info)}-${info.lastUpdateTime}"
    }

    companion object {
        /**
         * Slicing is not a data transfer, and Android 15 limits dataSync services to
         * six hours a day, after which every slice was refused. Android 14+ gets
         * specialUse, which has no daily limit; older versions have no limit on dataSync.
         */
        @SuppressLint("InlinedApi") // SPECIAL_USE is only returned for sdk >= 34
        fun foregroundType(sdk: Int): Int =
            if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }

        private const val TAG = "SliceService"
        private const val CHANNEL = "slicing"
        private const val NOTIFICATION_ID = 1
    }
}
