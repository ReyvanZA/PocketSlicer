package io.github.reyvanza.pocketslicer.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.reyvanza.pocketslicer.engine.Placement
import io.github.reyvanza.pocketslicer.engine.EngineJson
import io.github.reyvanza.pocketslicer.engine.ProfileOutcome
import io.github.reyvanza.pocketslicer.engine.SettingDef
import io.github.reyvanza.pocketslicer.engine.Progress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** What the screen needs to slice; the real one talks to SliceService. */
interface SliceClient {
    /** Runs [job] and returns its result. Cancelling the coroutine cancels the slice. */
    suspend fun slice(job: SliceJob, onProgress: (Progress) -> Unit): JobResult

    /** Asks the engine to stop [jobId]; [slice] then returns a CANCELED result. */
    fun cancel(jobId: Long)

    /** The profile's own values of [keys] (OrcaSlicer text format). Throws when the engine cannot tell. */
    suspend fun profileValues(keys: List<String>, profilePath: String = ""): Map<String, String>

    /** The settings the advanced list offers. Throws when the engine cannot tell. */
    suspend fun settingDefs(): List<SettingDef> = throw UnsupportedOperationException("No settings list")

    /** Plates, objects and load notices of a model; a failure comes back as ok = false. */
    suspend fun inspect(modelPath: String, profilePath: String, placement: Placement, previewPath: String = ""): ModelInspection =
        ModelInspection(false, "Not supported")
}

/** Profile imports, which need the engine to read OrcaSlicer's files. */
interface ProfileImporter {
    /**
     * Reads the OrcaSlicer project 3MF or G-code at [sourcePath] ("" = the
     * built-in profile) and stores its settings at [targetPath].
     */
    suspend fun importProfile(sourcePath: String, targetPath: String): ProfileOutcome
}

/**
 * The app-process side of SliceService. Binds to the service, starts jobs and
 * turns the engine process dying into an [JobResult.Status.ENGINE_CRASHED]
 * result, so a native crash shows as an error instead of closing the app.
 * Main thread only.
 */
class EngineClient(context: Context) : SliceClient, ProfileImporter {

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val incoming = Messenger(Handler(Looper.getMainLooper()) { msg -> receive(msg); true })

    private var service: Messenger? = null
    private var binder: IBinder? = null
    private var bound = false
    private var connected: CompletableDeferred<Messenger>? = null

    private class Pending(val job: SliceJob, val onProgress: (Progress) -> Unit) {
        val result = CompletableDeferred<JobResult>()
        val startedAt = System.currentTimeMillis()
        /** The job was handed to the service; an engine death now fails it. */
        var started = false
        /** onEngineDied() will fill in the result (a moment later, see there). */
        var engineDied = false
    }
    private var pending: Pending? = null
    private var pidRequest: CompletableDeferred<Int>? = null
    /** When each waiting profile import or model inspection was sent: the exit reason of a death is looked up from the oldest. */
    private val sentAt = mutableMapOf<Long, Long>()
    private val profileRequests = mutableMapOf<Long, CompletableDeferred<ProfileOutcome>>()
    private val valueRequests = mutableMapOf<Long, CompletableDeferred<Map<String, String>>>()
    private val inspectRequests = mutableMapOf<Long, CompletableDeferred<ModelInspection>>()
    private val defsRequests = mutableMapOf<Long, CompletableDeferred<List<SettingDef>>>()
    /** The list is the same for every engine of this app version: asked once. */
    private var defsCache: List<SettingDef>? = null
    private var nextRequestId = 1L
    /** A cancel asked for before the service was connected; sent once it is. */
    private var cancelOnConnect: Long? = null

    private var death: IBinder.DeathRecipient? = null
    /** close() was called: nothing binds the engine again. */
    private var closed = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, b: IBinder) {
            val m = Messenger(b)
            try {
                // Only this connection's death counts: the report is posted, and by
                // the time it runs a new engine may already be connected.
                val recipient = IBinder.DeathRecipient { main.post { if (binder === b) onEngineDied() } }
                b.linkToDeath(recipient, 0)
                death = recipient
                binder = b
                m.send(Message.obtain(null, SliceProtocol.MSG_REGISTER).apply { replyTo = incoming })
            } catch (e: RemoteException) {
                onEngineDied()
                return
            }
            service = m
            cancelOnConnect?.let { id ->
                cancelOnConnect = null
                if (pending?.job?.id == id) sendCancel(id)
            }
            connected?.complete(m)
            connected = null
        }

        // Called after the process died; binderDied() has usually reported it already.
        override fun onServiceDisconnected(name: ComponentName) = onEngineDied()

        override fun onBindingDied(name: ComponentName) {
            onEngineDied()
            unbind()
        }
    }

    override suspend fun slice(job: SliceJob, onProgress: (Progress) -> Unit): JobResult {
        check(pending == null) { "A slice is already running" }
        val p = Pending(job, onProgress)
        pending = p
        try {
            try {
                connectForSlice()
                ContextCompat.startForegroundService(
                    app,
                    Intent(app, SliceService::class.java)
                        .setAction(SliceProtocol.ACTION_SLICE)
                        .putExtra(SliceProtocol.EXTRA_JOB, JobJson.encode(job)),
                )
                p.started = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: EngineDiedException) {
                // Ended again on the second try: a real crash or out of memory, said as such.
                if (!p.result.isCompleted && !p.engineDied) {
                    val reason = EngineExit.lastReason(app, p.startedAt)
                    p.result.complete(JobResult(job.id, JobResult.Status.ENGINE_CRASHED, EngineExit.message(reason)))
                }
            } catch (e: Exception) {
                // The engine could not be reached, or Android refused to start the service.
                if (!p.result.isCompleted && !p.engineDied) {
                    p.result.complete(JobResult(job.id, JobResult.Status.FAILED, "Could not start the slicing engine: ${e.message}"))
                }
            }
            return p.result.await()
        } catch (e: CancellationException) {
            withContext(NonCancellable) { sendCancel(job.id) }
            throw e
        } finally {
            if (pending === p) pending = null
        }
    }

    override suspend fun importProfile(sourcePath: String, targetPath: String): ProfileOutcome {
        val request = ProfileRequest(nextRequestId++, sourcePath, targetPath)
        val answer = CompletableDeferred<ProfileOutcome>()
        profileRequests[request.id] = answer
        sentAt[request.id] = System.currentTimeMillis()
        try {
            val m = try {
                ensureConnected()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return ProfileOutcome(false, "Could not start the slicing engine: ${e.message}")
            }
            try {
                m.send(
                    Message.obtain(null, SliceProtocol.MSG_IMPORT_PROFILE).apply {
                        replyTo = incoming
                        data = Bundle().apply { putString(SliceProtocol.KEY_REQUEST, JobJson.encode(request)) }
                    },
                )
            } catch (e: RemoteException) {
                onEngineDied()
            }
            return answer.await()
        } finally {
            profileRequests.remove(request.id)
            sentAt.remove(request.id)
        }
    }

    override suspend fun inspect(modelPath: String, profilePath: String, placement: Placement, previewPath: String): ModelInspection {
        val request = InspectRequest(
            nextRequestId++, modelPath, profilePath, placement.plate, placement.centerOnBed, placement.layFlat, placement.scale,
            previewPath, placement.edits,
        )
        val answer = CompletableDeferred<ModelInspection>()
        inspectRequests[request.id] = answer
        sentAt[request.id] = System.currentTimeMillis()
        try {
            val m = try {
                ensureConnected()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return ModelInspection(false, "Could not start the slicing engine: ${e.message}")
            }
            try {
                m.send(
                    Message.obtain(null, SliceProtocol.MSG_INSPECT_MODEL).apply {
                        replyTo = incoming
                        data = Bundle().apply { putString(SliceProtocol.KEY_REQUEST, JobJson.encode(request)) }
                    },
                )
            } catch (e: RemoteException) {
                onEngineDied()
            }
            return answer.await()
        } finally {
            inspectRequests.remove(request.id)
            sentAt.remove(request.id)
        }
    }

    override suspend fun settingDefs(): List<SettingDef> {
        defsCache?.let { return it }
        val m = ensureConnected()
        val id = nextRequestId++
        val request = CompletableDeferred<List<SettingDef>>()
        defsRequests[id] = request
        try {
            m.send(
                Message.obtain(null, SliceProtocol.MSG_GET_SETTING_DEFS).apply {
                    replyTo = incoming
                    data = Bundle().apply { putLong(SliceProtocol.KEY_REQUEST_ID, id) }
                },
            )
            return request.await().also { defsCache = it }
        } catch (e: RemoteException) {
            throw IllegalStateException("The engine process stopped", e)
        } finally {
            defsRequests.remove(id)
        }
    }

    /** The engine process id, for the on-phone memory test. */
    suspend fun enginePid(): Int {
        val m = ensureConnected()
        val request = CompletableDeferred<Int>().also { pidRequest = it }
        m.send(Message.obtain(null, SliceProtocol.MSG_GET_PID).apply { replyTo = incoming })
        return request.await()
    }

    override suspend fun profileValues(keys: List<String>, profilePath: String): Map<String, String> {
        val m = ensureConnected()
        val id = nextRequestId++
        val request = CompletableDeferred<Map<String, String>>()
        valueRequests[id] = request
        try {
            m.send(
                Message.obtain(null, SliceProtocol.MSG_GET_PROFILE_VALUES).apply {
                    replyTo = incoming
                    data = Bundle().apply {
                        putLong(SliceProtocol.KEY_REQUEST_ID, id)
                        putStringArrayList(SliceProtocol.KEY_KEYS, ArrayList(keys))
                        putString(SliceProtocol.KEY_PROFILE_PATH, profilePath)
                    }
                },
            )
            return request.await()
        } catch (e: RemoteException) {
            throw IllegalStateException("The engine process stopped", e)
        } finally {
            valueRequests.remove(id)
        }
    }

    /** Debug builds: ends the engine process as a crash would (on-phone tests). */
    fun crashEngineForTest() {
        service?.send(Message.obtain(null, SliceProtocol.MSG_DEBUG_CRASH))
    }

    /** Unbinds; the engine process then exits when Android reclaims it. */
    fun close() {
        closed = true
        try {
            service?.send(Message.obtain(null, SliceProtocol.MSG_UNREGISTER).apply { replyTo = incoming })
        } catch (_: RemoteException) {
        }
        unbind()
        onEngineDied()
    }

    /**
     * Connects for a slice, once more if the engine ends while connecting: that
     * is usually the engine of a screen just closed shutting down (Android can
     * hand its dying binder to the new connection), not a fault of this job.
     */
    private suspend fun connectForSlice(): Messenger = try {
        ensureConnected()
    } catch (e: EngineDiedException) {
        if (closed) throw e
        Log.w(TAG, "Engine ended while connecting; connecting again", e)
        ensureConnected()
    }

    private suspend fun ensureConnected(): Messenger {
        check(!closed) { "The engine client is closed" }
        service?.let { return it }
        val waiting = connected ?: CompletableDeferred<Messenger>().also { connected = it }
        if (!bound) {
            bound = app.bindService(Intent(app, SliceService::class.java), connection, Context.BIND_AUTO_CREATE)
            if (!bound) {
                app.unbindService(connection)
                connected = null
                throw IllegalStateException("Could not start the slicing engine")
            }
        }
        return waiting.await()
    }

    private fun unbind() {
        if (bound) {
            bound = false
            app.unbindService(connection)
        }
    }

    override fun cancel(jobId: Long) = sendCancel(jobId)

    private fun sendCancel(jobId: Long) {
        if (service == null) {
            // Still connecting: the service keeps a cancel that comes before its
            // job, so sending it on connect is enough.
            cancelOnConnect = jobId
            return
        }
        try {
            service?.send(
                Message.obtain(null, SliceProtocol.MSG_CANCEL).apply {
                    data = Bundle().apply { putLong(SliceProtocol.KEY_JOB_ID, jobId) }
                },
            )
        } catch (_: RemoteException) {
        }
    }

    private fun receive(msg: Message) {
        when (msg.what) {
            SliceProtocol.MSG_PROGRESS -> {
                val p = pending ?: return
                if (msg.data.getLong(SliceProtocol.KEY_JOB_ID) != p.job.id) return
                p.onProgress(
                    Progress(msg.data.getInt(SliceProtocol.KEY_PERCENT), msg.data.getString(SliceProtocol.KEY_STAGE).orEmpty()),
                )
            }
            SliceProtocol.MSG_RESULT -> {
                val json = msg.data.getString(SliceProtocol.KEY_RESULT) ?: return
                val result = runCatching { JobJson.decodeResult(json) }.getOrNull() ?: return
                val p = pending ?: return
                if (result.jobId == p.job.id) p.result.complete(result)
            }
            SliceProtocol.MSG_PROFILE_RESULT -> {
                val json = msg.data.getString(SliceProtocol.KEY_RESULT) ?: return
                val (id, outcome) = runCatching { JobJson.decodeProfileResult(json) }.getOrNull() ?: return
                profileRequests[id]?.complete(outcome)
            }
            SliceProtocol.MSG_MODEL_INFO -> {
                val json = msg.data.getString(SliceProtocol.KEY_RESULT) ?: return
                val (id, inspection) = runCatching { JobJson.decodeInspection(json) }.getOrNull() ?: return
                inspectRequests[id]?.complete(inspection)
            }
            SliceProtocol.MSG_SETTING_DEFS -> {
                val request = defsRequests[msg.data.getLong(SliceProtocol.KEY_REQUEST_ID)] ?: return
                val defs = msg.data.getString(SliceProtocol.KEY_RESULT)?.let { runCatching { EngineJson.settingDefs(it) }.getOrNull() }
                if (defs != null) {
                    request.complete(defs)
                } else {
                    request.completeExceptionally(IllegalStateException(msg.data.getString(SliceProtocol.KEY_ERROR) ?: "The engine sent no settings list"))
                }
            }
            SliceProtocol.MSG_PROFILE_VALUES -> {
                val request = valueRequests[msg.data.getLong(SliceProtocol.KEY_REQUEST_ID)] ?: return
                val error = msg.data.getString(SliceProtocol.KEY_ERROR)
                val values = msg.data.getString(SliceProtocol.KEY_VALUES)?.let { runCatching { JobJson.decodeValues(it) }.getOrNull() }
                if (values != null) {
                    request.complete(values)
                } else {
                    request.completeExceptionally(IllegalStateException(error ?: "The engine sent no settings"))
                }
            }
            SliceProtocol.MSG_PID -> {
                pidRequest?.complete(msg.arg1)
                pidRequest = null
            }
        }
    }

    private fun onEngineDied() {
        val b = binder
        val d = death
        if (b != null && d != null) runCatching { b.unlinkToDeath(d, 0) }
        death = null
        binder = null
        service = null
        // Unbind, so the next slice binds afresh. Left bound, the app waits for
        // Android to restart the crashed service by itself, with a back-off that
        // grows with each crash (minutes on the S24); a new bindService() call
        // cancels that wait and starts the engine at once.
        unbind()
        // A job not yet handed over is not lost: connectForSlice() tries again.
        pending?.takeIf { it.started }?.let { p ->
            p.engineDied = true
            // Android records why the process ended just after it has gone: ask a moment later.
            main.postDelayed({
                val reason = EngineExit.lastReason(app, p.startedAt)
                p.result.complete(JobResult(p.job.id, JobResult.Status.ENGINE_CRASHED, EngineExit.message(reason)))
            }, EXIT_REASON_DELAY_MS)
        }
        // Loading a model or profile can run out of memory too: say so, as for a slice.
        val importing = profileRequests.values.toList()
        val inspecting = inspectRequests.values.toList()
        if (importing.isNotEmpty() || inspecting.isNotEmpty()) {
            val since = sentAt.values.minOrNull() ?: System.currentTimeMillis()
            main.postDelayed({
                val message = EngineExit.loadMessage(EngineExit.lastReason(app, since))
                importing.forEach { it.complete(ProfileOutcome(false, message)) }
                inspecting.forEach { it.complete(ModelInspection(false, message)) }
            }, EXIT_REASON_DELAY_MS)
        }
        // Copied first: a waiter resumed at once removes its own entry.
        val waiting = valueRequests.values.toList()
        valueRequests.clear()
        waiting.forEach { it.completeExceptionally(IllegalStateException("The engine process stopped")) }
        val waitingDefs = defsRequests.values.toList()
        defsRequests.clear()
        waitingDefs.forEach { it.completeExceptionally(IllegalStateException("The engine process stopped")) }
        pidRequest?.completeExceptionally(IllegalStateException("The engine process stopped"))
        pidRequest = null
        connected?.completeExceptionally(EngineDiedException())
        connected = null
    }

    private companion object {
        const val TAG = "EngineClient"
        const val EXIT_REASON_DELAY_MS = 300L
    }
}

/** The engine process ended while a request waited for it. */
class EngineDiedException : IllegalStateException("The engine process stopped")
