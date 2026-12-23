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
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import io.github.reyvanza.pocketslicer.BuildConfig
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.engine.NativeEngine
import io.github.reyvanza.pocketslicer.engine.ProfileOutcome
import io.github.reyvanza.pocketslicer.engine.Progress
import io.github.reyvanza.pocketslicer.text.EngineTexts
import io.github.reyvanza.pocketslicer.text.Texts
import io.github.reyvanza.pocketslicer.ui.MainActivity
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class SliceService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private val clients = mutableListOf<Messenger>()
    private lateinit var worker: ExecutorService
    private lateinit var runner: SliceJobRunner
    private lateinit var notifications: NotificationManager

    private var currentJob: SliceJob? = null
    private val tickets = InspectionTickets()
    private val owner = JobOwner<Messenger> { it.binder.pingBinder() }
    private var lastPercent = -1

    private val messenger = Messenger(Handler(Looper.getMainLooper()) { msg -> handle(msg); true })

    override fun onCreate() {
        super.onCreate()
        alive.incrementAndGet()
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
                val scratch = assets.freshScratch(File(cacheDir, "engine-tmp"))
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
                val foreground = goForeground(job?.displayName ?: "")
                when {
                    job == null -> finishForeground()
                    foreground != null -> {
                        send(result(JobResult(job.id, JobResult.Status.FAILED, getString(R.string.error_foreground_refused))))
                        stopSelf()
                    }
                    else -> start(job, IntentCompat.getParcelableExtra(intent, SliceProtocol.EXTRA_CLIENT, Messenger::class.java))
                }
            }
            SliceProtocol.ACTION_CANCEL -> currentJob?.let { runner.cancel(it.id) }
        }
        return START_NOT_STICKY
    }

    private fun start(job: SliceJob, client: Messenger?) {
        if (currentJob != null) {
            send(result(JobResult(job.id, JobResult.Status.FAILED, Texts.of(R.string.slice_other_running))))
            return
        }
        currentJob = job
        owner.started(client)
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
                owner.ended()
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
            SliceProtocol.MSG_UNREGISTER -> msg.replyTo?.let {
                clients.remove(it)
                owner.left(it)
            }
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
            SliceProtocol.MSG_GET_RUNNING_JOB -> msg.replyTo?.let { reply ->
                val data = Bundle().apply {
                    putLong(SliceProtocol.KEY_REQUEST_ID, msg.data.getLong(SliceProtocol.KEY_REQUEST_ID))
                    currentJob?.takeIf { owner.claim(reply) }?.let { putString(SliceProtocol.KEY_RESULT, JobJson.encode(it)) }
                }
                trySend(reply, Message.obtain(null, SliceProtocol.MSG_RUNNING_JOB).apply { this.data = data })
            }
            SliceProtocol.MSG_GET_PROFILE_VALUES -> msg.replyTo?.let { reply ->
                val requestId = msg.data.getLong(SliceProtocol.KEY_REQUEST_ID)
                val keys = msg.data.getStringArrayList(SliceProtocol.KEY_KEYS).orEmpty()
                val profilePath = msg.data.getString(SliceProtocol.KEY_PROFILE_PATH).orEmpty()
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
                val ticket = tickets.take(reply.binder, request.id)
                worker.execute {
                    val inspection = try {
                        runner.inspect(request, ticket) { p -> main.post { trySend(reply, inspectProgress(request.id, p)) } }
                    } catch (t: Throwable) {
                        Log.e(TAG, "Model inspection failed", t)
                        ModelInspection(false, t.message ?: t.javaClass.simpleName)
                    }
                    val result = Message.obtain(null, SliceProtocol.MSG_MODEL_INFO).apply {
                        data = Bundle().apply { putString(SliceProtocol.KEY_RESULT, JobJson.encodeInspection(request.id, inspection)) }
                    }
                    main.post {
                        tickets.answered(ticket)
                        trySend(reply, result)
                    }
                }
            }
            SliceProtocol.MSG_CANCEL_INSPECT -> {
                val ids = msg.data.getLongArray(SliceProtocol.KEY_REQUEST_IDS)?.toList().orEmpty()
                // Only what this client asked for and still waits for: see InspectionTickets.
                val stopped = tickets.of(msg.replyTo?.binder, ids)
                runner.cancelInspections(stopped)
                // The CAD kernel looks for a cancel only between its stages, and one large solid is
                // one stage of minutes. The engine process is made to be lost: it ends here, and
                // the next request starts a new one. The client asks nothing new until then.
                if (stopped.isNotEmpty()) {
                    main.postDelayed({
                        if (currentJob == null && runner.stillReading(stopped)) {
                            Log.i(TAG, "The reading of a model did not stop when asked. Ending the engine process.")
                            Process.killProcess(Process.myPid())
                        }
                    }, CANCEL_GRACE_MS)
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

    private fun inspectProgress(requestId: Long, p: Progress) = Message.obtain(null, SliceProtocol.MSG_INSPECT_PROGRESS).apply {
        data = Bundle().apply {
            putLong(SliceProtocol.KEY_REQUEST_ID, requestId)
            putInt(SliceProtocol.KEY_PERCENT, p.percent)
            putString(SliceProtocol.KEY_STAGE, p.stage)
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

    private fun sendReply(reply: Messenger, what: Int, data: Bundle) {
        if (trySend(reply, Message.obtain(null, what).apply { this.data = data })) return
        if (!reply.binder.isBinderAlive) return
        Log.e(TAG, "Reply $what could not be sent")
        val error = Bundle().apply {
            putLong(SliceProtocol.KEY_REQUEST_ID, data.getLong(SliceProtocol.KEY_REQUEST_ID))
            putString(SliceProtocol.KEY_ERROR, Texts.of(R.string.engine_reply_too_large))
        }
        trySend(reply, Message.obtain(null, what).apply { this.data = error })
    }

    private fun trySend(client: Messenger, msg: Message): Boolean = try {
        client.send(msg)
        true
    } catch (e: RemoteException) {
        false
    }

    private fun goForeground(name: String): Exception? = try {
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(name, null), foregroundType(Build.VERSION.SDK_INT))
        null
    } catch (e: IllegalStateException) {
        Log.e(TAG, "Foreground service refused", e)
        e
    } catch (e: SecurityException) {
        Log.e(TAG, "Foreground service refused", e)
        e
    }

    private fun finishForeground() {
        if (currentJob != null) return
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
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
            .setContentText(p?.stage?.ifEmpty { null }?.let(EngineTexts::of) ?: getString(R.string.notification_preparing))
            .setProgress(100, p?.percent?.coerceIn(0, 100) ?: 0, p == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.cancel), cancel)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        currentJob?.let { runner.cancel(it.id) }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        currentJob?.let { runner.cancel(it.id) }
        // Nobody is left to wait for a model that is still being read. A reading that does not
        // stop would go on for minutes in a process nobody uses: that process is ended, unless a
        // new service has started in it meanwhile, which must not be taken down with it.
        val reading = tickets.all()
        runner.cancelInspections(reading)
        val others = alive.decrementAndGet()
        if (reading.isNotEmpty()) {
            val stuck = runner
            main.postDelayed({
                if (alive.get() == 0 && others == 0 && stuck.stillReading(reading)) {
                    Log.i(TAG, "A model was still being read after the service ended. Ending the engine process.")
                    Process.killProcess(Process.myPid())
                }
            }, CANCEL_GRACE_MS)
        }
        worker.execute { runner.close() }
        worker.shutdown()
        super.onDestroy()
    }

    private fun buildStamp(): String {
        val info = packageManager.getPackageInfo(packageName, 0)
        return "${PackageInfoCompat.getLongVersionCode(info)}-${info.lastUpdateTime}"
    }

    companion object {
        @SuppressLint("InlinedApi")
        fun foregroundType(sdk: Int): Int =
            if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }

        // The services alive in this process: usually one, none once the app has let go of the engine.
        private val alive = java.util.concurrent.atomic.AtomicInteger(0)

        private const val TAG = "SliceService"
        private const val CHANNEL = "slicing"
        private const val NOTIFICATION_ID = 1

        /** How long the reading of a model may go on after it was told to stop. */
        const val CANCEL_GRACE_MS = 3_000L
    }
}
