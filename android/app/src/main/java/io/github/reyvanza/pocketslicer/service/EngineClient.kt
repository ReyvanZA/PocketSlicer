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
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.engine.Placement
import io.github.reyvanza.pocketslicer.engine.EngineJson
import io.github.reyvanza.pocketslicer.engine.ProfileOutcome
import io.github.reyvanza.pocketslicer.engine.SettingDef
import io.github.reyvanza.pocketslicer.engine.Progress
import io.github.reyvanza.pocketslicer.model.ModelType
import io.github.reyvanza.pocketslicer.text.Texts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

interface SliceClient {
    suspend fun slice(job: SliceJob, onProgress: (Progress) -> Unit): JobResult

    fun cancel(jobId: Long)

    suspend fun profileValues(keys: List<String>, profilePath: String = ""): Map<String, String>

    suspend fun settingDefs(): List<SettingDef> = throw UnsupportedOperationException("No settings list")

    suspend fun inspect(modelPath: String, profilePath: String, placement: Placement, previewPath: String = ""): ModelInspection =
        ModelInspection(false, "Not supported")

    /** The same, and `onReading` hears how far the engine is with a model that takes long to read (a STEP file). */
    suspend fun inspect(
        modelPath: String,
        profilePath: String,
        placement: Placement,
        previewPath: String,
        onReading: (Progress) -> Unit,
    ): ModelInspection = inspect(modelPath, profilePath, placement, previewPath)

    /** Stops the reading of the models that inspect() waits for. Those calls then answer that they were stopped. */
    fun cancelReading() {}

    suspend fun resumeRunning(accept: (SliceJob) -> Boolean, onProgress: (Progress) -> Unit): JobResult? = null
}

interface ProfileImporter {
    suspend fun importProfile(sourcePath: String, targetPath: String): ProfileOutcome
}

class EngineClient(context: Context) : SliceClient, ProfileImporter {

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val incoming = Messenger(Handler(Looper.getMainLooper()) { msg -> receive(msg); true })

    private var service: Messenger? = null
    private var binder: IBinder? = null
    private var bound = false
    private var connected: CompletableDeferred<Messenger>? = null

    private class Pending(val job: SliceJob, var onProgress: (Progress) -> Unit) {
        val result = CompletableDeferred<JobResult>()
        val startedAt = System.currentTimeMillis()
        var started = false
        var engineDied = false
        var adopted = false
    }
    private var pending: Pending? = null

    private class RunningRequest(val adopt: Boolean) {
        val answer = CompletableDeferred<SliceJob?>()
    }
    private class StrayJob(val jobId: Long) {
        val ended = CompletableDeferred<Unit>()
    }
    private val runningRequests = mutableMapOf<Long, RunningRequest>()
    private var stray: StrayJob? = null
    private var resuming = false
    private var pidRequest: CompletableDeferred<Int>? = null
    private val sentAt = mutableMapOf<Long, Long>()
    private val profileRequests = mutableMapOf<Long, CompletableDeferred<ProfileOutcome>>()
    private val valueRequests = mutableMapOf<Long, CompletableDeferred<Map<String, String>>>()
    private val inspectRequests = mutableMapOf<Long, CompletableDeferred<ModelInspection>>()
    private val inspectReading = mutableMapOf<Long, (Progress) -> Unit>()
    private val readings = Readings()
    private val defsRequests = mutableMapOf<Long, CompletableDeferred<List<SettingDef>>>()
    private var defsCache: List<SettingDef>? = null
    private var nextRequestId = 1L
    private var cancelOnConnect: Long? = null

    private var death: IBinder.DeathRecipient? = null
    private var closed = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, b: IBinder) {
            val m = Messenger(b)
            try {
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

        override fun onServiceDisconnected(name: ComponentName) = onEngineDied()

        override fun onBindingDied(name: ComponentName) {
            onEngineDied()
            unbind()
        }
    }

    override suspend fun slice(job: SliceJob, onProgress: (Progress) -> Unit): JobResult {
        check(pending == null) { Texts.of(R.string.slice_already_running) }
        val p = Pending(job, onProgress)
        pending = p
        try {
            try {
                val m = connectForSlice()
                runningJob(m, adopt = false)?.takeIf { it.id != job.id }?.let { stopStray(it.id) }
                ContextCompat.startForegroundService(
                    app,
                    Intent(app, SliceService::class.java)
                        .setAction(SliceProtocol.ACTION_SLICE)
                        .putExtra(SliceProtocol.EXTRA_JOB, JobJson.encode(job))
                        .putExtra(SliceProtocol.EXTRA_CLIENT, incoming),
                )
                p.started = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: EngineDiedException) {
                if (!p.result.isCompleted && !p.engineDied) {
                    val reason = EngineExit.lastReason(app, p.startedAt)
                    p.result.complete(JobResult(job.id, JobResult.Status.ENGINE_CRASHED, EngineExit.message(reason)))
                }
            } catch (e: Exception) {
                if (!p.result.isCompleted && !p.engineDied) {
                    p.result.complete(JobResult(job.id, JobResult.Status.FAILED, Texts.of(R.string.engine_not_started, e.message)))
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

    override suspend fun resumeRunning(accept: (SliceJob) -> Boolean, onProgress: (Progress) -> Unit): JobResult? {
        if (pending != null || resuming) return null
        resuming = true
        var p: Pending? = null
        try {
            val job = runningJob(ensureConnected(), adopt = true) ?: return null
            p = pending?.takeIf { it.adopted && it.job.id == job.id } ?: return null
            if (!accept(job)) {
                pending = null
                stopStray(job.id)
                return null
            }
            p.onProgress = onProgress
            return p.result.await()
        } catch (e: CancellationException) {
            p?.let { withContext(NonCancellable) { sendCancel(it.job.id) } }
            throw e
        } finally {
            resuming = false
            pending?.takeIf { it.adopted }?.let { pending = null }
        }
    }

    private suspend fun runningJob(m: Messenger, adopt: Boolean): SliceJob? {
        val id = nextRequestId++
        val request = RunningRequest(adopt)
        runningRequests[id] = request
        try {
            m.send(
                Message.obtain(null, SliceProtocol.MSG_GET_RUNNING_JOB).apply {
                    replyTo = incoming
                    data = Bundle().apply { putLong(SliceProtocol.KEY_REQUEST_ID, id) }
                },
            )
            return reply(request.answer, RUNNING_TIMEOUT_MS)
        } catch (e: RemoteException) {
            throw IllegalStateException(Texts.of(R.string.engine_stopped), e)
        } finally {
            runningRequests.remove(id)
        }
    }

    private suspend fun stopStray(jobId: Long) {
        val waiting = stray?.takeIf { it.jobId == jobId } ?: StrayJob(jobId).also { stray = it }
        Log.w(TAG, "Stopping slice job $jobId, which no screen is waiting for")
        sendCancel(jobId)
        withTimeoutOrNull(STRAY_TIMEOUT_MS) { waiting.ended.await() }
        if (stray === waiting) stray = null
    }

    override suspend fun importProfile(sourcePath: String, targetPath: String): ProfileOutcome {
        readings.awaitStopped(STOP_WAIT_MS)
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
                return ProfileOutcome(false, Texts.of(R.string.engine_not_started, e.message))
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
            return try {
                reply(answer, IMPORT_TIMEOUT_MS)
            } catch (e: EngineTimeoutException) {
                ProfileOutcome(false, e.message ?: Texts.of(R.string.engine_no_answer))
            }
        } finally {
            profileRequests.remove(request.id)
            sentAt.remove(request.id)
        }
    }

    override suspend fun inspect(modelPath: String, profilePath: String, placement: Placement, previewPath: String): ModelInspection =
        inspect(modelPath, profilePath, placement, previewPath) {}

    override suspend fun inspect(
        modelPath: String,
        profilePath: String,
        placement: Placement,
        previewPath: String,
        onReading: (Progress) -> Unit,
    ): ModelInspection {
        // A reading that was told to stop can end with the engine's process: this model is asked for
        // after it, unless another model has taken its place by then.
        val id = nextRequestId++
        if (!readings.awaitTurn(id, STOP_WAIT_MS)) return ModelInspection(false, SliceJobRunner.CANCELED)
        val request = InspectRequest(
            id, modelPath, profilePath, placement.plate, placement.centerOnBed, placement.layFlat, placement.scale,
            previewPath, placement.edits, placement.useObjectSettings,
        )
        val answer = CompletableDeferred<ModelInspection>()
        inspectRequests[request.id] = answer
        inspectReading[request.id] = onReading
        readings.asked(request.id)
        sentAt[request.id] = System.currentTimeMillis()
        try {
            val m = try {
                ensureConnected()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return ModelInspection(false, Texts.of(R.string.engine_not_started, e.message))
            }
            // Stopped while the engine was still starting: it is not asked at all.
            if (readings.isStopped(request.id)) return ModelInspection(false, SliceJobRunner.CANCELED)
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
            return try {
                reply(answer, InspectTimeout.forModel(modelPath), own = request.id)
            } catch (e: EngineTimeoutException) {
                ModelInspection(false, e.message ?: Texts.of(R.string.engine_no_answer))
            }
        } finally {
            inspectRequests.remove(request.id)
            inspectReading.remove(request.id)
            readings.ended(request.id)
            sentAt.remove(request.id)
        }
    }

    override suspend fun settingDefs(): List<SettingDef> {
        defsCache?.let { return it }
        readings.awaitStopped(STOP_WAIT_MS)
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
            return reply(request, QUERY_TIMEOUT_MS).also { defsCache = it }
        } catch (e: RemoteException) {
            throw IllegalStateException(Texts.of(R.string.engine_stopped), e)
        } finally {
            defsRequests.remove(id)
        }
    }

    suspend fun enginePid(): Int {
        val m = ensureConnected()
        val request = CompletableDeferred<Int>().also { pidRequest = it }
        m.send(Message.obtain(null, SliceProtocol.MSG_GET_PID).apply { replyTo = incoming })
        return reply(request, QUERY_TIMEOUT_MS)
    }

    override suspend fun profileValues(keys: List<String>, profilePath: String): Map<String, String> {
        readings.awaitStopped(STOP_WAIT_MS)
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
            return reply(request, QUERY_TIMEOUT_MS)
        } catch (e: RemoteException) {
            throw IllegalStateException(Texts.of(R.string.engine_stopped), e)
        } finally {
            valueRequests.remove(id)
        }
    }

    fun crashEngineForTest() {
        service?.send(Message.obtain(null, SliceProtocol.MSG_DEBUG_CRASH))
    }

    fun close() {
        closed = true
        // Nobody waits for a model that the engine still reads.
        cancelReading()
        try {
            service?.send(Message.obtain(null, SliceProtocol.MSG_UNREGISTER).apply { replyTo = incoming })
        } catch (_: RemoteException) {
        }
        unbind()
        onEngineDied()
    }

    private suspend fun connectForSlice(): Messenger = try {
        readings.awaitStopped(STOP_WAIT_MS)
        ensureConnected()
    } catch (e: EngineDiedException) {
        if (closed) throw e
        Log.w(TAG, "Engine ended while connecting; connecting again", e)
        ensureConnected()
    }

    // The engine does one thing at a time: while it slices or reads a model, a late answer to
    // anything else (`own` is the reading that waits itself) is no sign that it is lost.
    private suspend fun <T> reply(answer: CompletableDeferred<T>, timeoutMs: Long, own: Long? = null): T =
        awaitReply(answer, timeoutMs) { if (pending == null && !readings.atWork(besides = own)) onEngineDied() }

    private suspend fun ensureConnected(): Messenger {
        check(!closed) { "The engine client is closed" }
        service?.let { return it }
        val waiting = connected ?: CompletableDeferred<Messenger>().also { connected = it }
        if (!bound) {
            bound = app.bindService(Intent(app, SliceService::class.java), connection, Context.BIND_AUTO_CREATE)
            if (!bound) {
                app.unbindService(connection)
                connected = null
                throw IllegalStateException(Texts.of(R.string.engine_not_started_short))
            }
        }
        return try {
            reply(waiting, CONNECT_TIMEOUT_MS)
        } catch (e: EngineTimeoutException) {
            if (connected === waiting) connected = null
            throw e
        }
    }

    private fun unbind() {
        if (bound) {
            bound = false
            app.unbindService(connection)
        }
    }

    override fun cancel(jobId: Long) = sendCancel(jobId)

    override fun cancelReading() {
        val ids = readings.stopAll().toLongArray()
        if (ids.isEmpty()) return
        try {
            service?.send(
                Message.obtain(null, SliceProtocol.MSG_CANCEL_INSPECT).apply {
                    replyTo = incoming
                    data = Bundle().apply { putLongArray(SliceProtocol.KEY_REQUEST_IDS, ids) }
                },
            )
        } catch (_: RemoteException) {
        }
    }

    private fun sendCancel(jobId: Long) {
        if (service == null) {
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
                stray?.takeIf { it.jobId == result.jobId }?.ended?.complete(Unit)
                val p = pending ?: return
                if (result.jobId == p.job.id) p.result.complete(result)
            }
            SliceProtocol.MSG_RUNNING_JOB -> {
                val request = runningRequests[msg.data.getLong(SliceProtocol.KEY_REQUEST_ID)] ?: return
                val job = msg.data.getString(SliceProtocol.KEY_RESULT)?.let { runCatching { JobJson.decodeJob(it) }.getOrNull() }
                if (job != null && request.adopt && pending == null) {
                    pending = Pending(job, {}).also {
                        it.started = true
                        it.adopted = true
                    }
                }
                request.answer.complete(job)
            }
            SliceProtocol.MSG_PROFILE_RESULT -> {
                val json = msg.data.getString(SliceProtocol.KEY_RESULT) ?: return
                val (id, outcome) = runCatching { JobJson.decodeProfileResult(json) }.getOrNull() ?: return
                profileRequests[id]?.complete(outcome)
            }
            SliceProtocol.MSG_INSPECT_PROGRESS -> {
                val id = msg.data.getLong(SliceProtocol.KEY_REQUEST_ID)
                if (!readings.progress(id)) return
                inspectReading[id]?.invoke(
                    Progress(msg.data.getInt(SliceProtocol.KEY_PERCENT), msg.data.getString(SliceProtocol.KEY_STAGE).orEmpty()),
                )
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
                    request.completeExceptionally(IllegalStateException(msg.data.getString(SliceProtocol.KEY_ERROR) ?: Texts.of(R.string.engine_no_settings_list)))
                }
            }
            SliceProtocol.MSG_PROFILE_VALUES -> {
                val request = valueRequests[msg.data.getLong(SliceProtocol.KEY_REQUEST_ID)] ?: return
                val error = msg.data.getString(SliceProtocol.KEY_ERROR)
                val values = msg.data.getString(SliceProtocol.KEY_VALUES)?.let { runCatching { JobJson.decodeValues(it) }.getOrNull() }
                if (values != null) {
                    request.complete(values)
                } else {
                    request.completeExceptionally(IllegalStateException(error ?: Texts.of(R.string.engine_no_settings)))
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
        unbind()
        pending?.takeIf { it.started }?.let { p ->
            p.engineDied = true
            main.postDelayed({
                val reason = EngineExit.lastReason(app, p.startedAt)
                p.result.complete(JobResult(p.job.id, JobResult.Status.ENGINE_CRASHED, EngineExit.message(reason)))
            }, EXIT_REASON_DELAY_MS)
        }
        // An engine that did not stop reading a model in time ends its process: that is the stop that was asked for.
        inspectRequests.filterKeys { readings.isStopped(it) }.values.forEach { it.complete(ModelInspection(false, SliceJobRunner.CANCELED)) }
        val importing = profileRequests.values.toList()
        val inspecting = inspectRequests.filterKeys { !readings.isStopped(it) }.values.toList()
        if (importing.isNotEmpty() || inspecting.isNotEmpty()) {
            val since = sentAt.values.minOrNull() ?: System.currentTimeMillis()
            main.postDelayed({
                val message = EngineExit.loadMessage(EngineExit.lastReason(app, since))
                importing.forEach { it.complete(ProfileOutcome(false, message)) }
                inspecting.forEach { it.complete(ModelInspection(false, message)) }
            }, EXIT_REASON_DELAY_MS)
        }
        val waiting = valueRequests.values.toList()
        valueRequests.clear()
        waiting.forEach { it.completeExceptionally(IllegalStateException(Texts.of(R.string.engine_stopped))) }
        val waitingDefs = defsRequests.values.toList()
        defsRequests.clear()
        waitingDefs.forEach { it.completeExceptionally(IllegalStateException(Texts.of(R.string.engine_stopped))) }
        pidRequest?.completeExceptionally(IllegalStateException(Texts.of(R.string.engine_stopped)))
        pidRequest = null
        val asking = runningRequests.values.toList()
        runningRequests.clear()
        asking.forEach { it.answer.completeExceptionally(IllegalStateException(Texts.of(R.string.engine_stopped))) }
        stray?.ended?.complete(Unit)
        stray = null
        connected?.completeExceptionally(EngineDiedException())
        connected = null
    }

    private companion object {
        const val TAG = "EngineClient"
        const val EXIT_REASON_DELAY_MS = 300L
        const val CONNECT_TIMEOUT_MS = 30_000L
        const val QUERY_TIMEOUT_MS = 60_000L
        const val IMPORT_TIMEOUT_MS = 120_000L
        const val RUNNING_TIMEOUT_MS = 10_000L
        const val STRAY_TIMEOUT_MS = 30_000L

        // A reading that does not stop ends with its process after SliceService.CANCEL_GRACE_MS.
        const val STOP_WAIT_MS = SliceService.CANCEL_GRACE_MS + 7_000L
    }
}

/** How long the app waits for the engine to describe a model. */
internal object InspectTimeout {
    const val USUAL_MS = 300_000L

    // The CAD kernel can need many minutes for a large STEP file on a phone. The reading shows
    // its progress and can be stopped, so the wait for it ends only after an hour.
    const val STEP_MS = 3_600_000L

    fun forModel(modelPath: String): Long {
        val ending = modelPath.substringAfterLast('.', "").lowercase()
        return if (ending in ModelType.STEP.extensions) STEP_MS else USUAL_MS
    }
}

class EngineDiedException : IllegalStateException(Texts.of(R.string.engine_stopped))

class EngineTimeoutException : IllegalStateException(Texts.of(R.string.engine_too_slow))

internal suspend fun <T> awaitReply(answer: CompletableDeferred<T>, timeoutMs: Long, onTimeout: () -> Unit): T {
    val value = withTimeoutOrNull(timeoutMs) { answer.await() }
    if (value != null) return value
    if (answer.isCompleted) return answer.await()
    onTimeout()
    throw EngineTimeoutException()
}
