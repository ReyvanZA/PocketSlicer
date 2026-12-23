package io.github.reyvanza.pocketslicer.service

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.ProfileOutcome
import io.github.reyvanza.pocketslicer.engine.Progress
import io.github.reyvanza.pocketslicer.engine.SettingDef
import io.github.reyvanza.pocketslicer.engine.SlicingEngine
import io.github.reyvanza.pocketslicer.text.Texts
import java.io.File
import java.util.concurrent.atomic.AtomicLong

class SliceJobRunner(
    private val createEngine: () -> SlicingEngine,
    private val builtInProfilePath: () -> String,
    private val pollIntervalMs: Long = 200,
) : AutoCloseable {

    private var engine: SlicingEngine? = null
    private var loadedProfile: String? = null
    private val canceledJobId = AtomicLong(NO_JOB)

    // Inspections that were told to stop: the ones that wait for the engine as well as the one it
    // reads for. Each is known by its ticket, the number the service gave it (see InspectionTickets).
    private val canceledInspections = java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()

    @Volatile private var running: SlicingEngine? = null

    // The inspection whose model the engine is reading now.
    @Volatile private var readingFor: Long? = null

    // The slice job the engine is working for now. An inspection can be at work while a job waits.
    @Volatile private var workingFor: Long? = null

    fun run(job: SliceJob, onProgress: (Progress) -> Unit): JobResult {
        val cancelRequested = { canceledJobId.get() == job.id }
        workingFor = job.id
        try {
            return runNow(job, onProgress, cancelRequested)
        } finally {
            workingFor = null
        }
    }

    private fun runNow(job: SliceJob, onProgress: (Progress) -> Unit, cancelRequested: () -> Boolean): JobResult {
        fun failed(error: String, notices: List<EngineMessage> = emptyList()) =
            JobResult(job.id, JobResult.Status.FAILED, error, notices)
        fun canceled(notices: List<EngineMessage> = emptyList()) =
            JobResult(job.id, JobResult.Status.CANCELED, "Canceled", notices)

        File(job.gcodePath).apply { delete(); parentFile?.mkdirs() }

        val e = try {
            engine()
        } catch (t: Exception) {
            return failed(Texts.of(R.string.engine_not_started, t.message))
        }
        val profile = loadProfile(e, job.profilePath)
        if (profile != null && !profile.ok) {
            return failed(Texts.of(R.string.profile_not_read, profile.error.ifEmpty { Texts.of(R.string.unknown_error) }))
        }
        if (cancelRequested()) return canceled()

        // A STEP file that this engine has not read before is read here, which can take minutes.
        val load = watched(e, onProgress, cancelRequested) { e.loadModel(job.modelPath) }
        if (load.canceled || (!load.ok && cancelRequested())) return canceled()
        if (!load.ok) return failed(load.error.ifEmpty { Texts.of(R.string.model_not_read) }, load.notices)
        val loadNotices = load.notices(job.useObjectSettings)
        val options = e.setOptions(job.overrides)
        if (!options.ok) {
            return failed(Texts.of(R.string.setting_not_accepted, options.error.ifEmpty { options.optionKey }), loadNotices)
        }
        val place = e.placeModel(job.placement)
        if (!place.ok) return failed(place.error.ifEmpty { Texts.of(R.string.model_not_placed) }, loadNotices)

        val problems = e.validate()
        val errors = problems.filter { it.severity == EngineMessage.Severity.ERROR }
        if (errors.isNotEmpty()) return failed(errors.joinToString("\n") { it.text }, loadNotices + problems)
        if (cancelRequested()) return canceled(loadNotices)

        val outcome = watched(e, onProgress, cancelRequested) { e.slice(job.gcodePath) }
        val notices = loadNotices + problems
        return when {
            outcome.ok -> JobResult(job.id, JobResult.Status.OK, "", notices, outcome.warnings, outcome.stats)
            outcome.canceled || cancelRequested() -> canceled(notices)
            else -> JobResult(job.id, JobResult.Status.FAILED, outcome.error.ifEmpty { Texts.of(R.string.slicing_failed) }, notices, outcome.warnings)
        }
    }

    fun profileValues(keys: List<String>, profilePath: String = ""): Map<String, String> {
        val e = engine()
        val loaded = loadProfile(e, profilePath)
        if (loaded != null && !loaded.ok) throw IllegalStateException(Texts.of(R.string.profile_not_read, loaded.error))
        return e.getProfileOptions(keys)
    }

    /**
     * `onReading` reports how far the engine is with a model that takes long to read (a STEP file).
     * cancelInspections() with this inspection's ticket stops that reading; the answer is then CANCELED.
     */
    fun inspect(request: InspectRequest, ticket: Long = request.id, onReading: (Progress) -> Unit = {}): ModelInspection {
        try {
            return inspectNow(request, onReading, ticket)
        } finally {
            canceledInspections.remove(ticket)
        }
    }

    /** Stops the inspections with these tickets, now or when their turn comes. */
    fun cancelInspections(tickets: Collection<Long>) {
        canceledInspections.addAll(tickets)
        if (readingFor in tickets) running?.cancel()
    }

    /** True while the engine still reads a model for one of these inspections, which were told to stop. */
    fun stillReading(tickets: Collection<Long>): Boolean =
        readingFor.let { it != null && it in tickets && it in canceledInspections }

    private fun inspectNow(request: InspectRequest, onReading: (Progress) -> Unit, ticket: Long): ModelInspection {
        val cancelRequested = { ticket in canceledInspections }
        if (cancelRequested()) return ModelInspection(false, CANCELED)
        val e = try {
            engine()
        } catch (t: Exception) {
            return ModelInspection(false, Texts.of(R.string.engine_not_started, t.message))
        }
        val profile = loadProfile(e, request.profilePath)
        if (profile != null && !profile.ok) {
            return ModelInspection(false, Texts.of(R.string.profile_not_read, profile.error.ifEmpty { Texts.of(R.string.unknown_error) }))
        }
        readingFor = ticket
        val load = try {
            watched(e, onReading, cancelRequested) { e.loadModel(request.modelPath) }
        } finally {
            readingFor = null
        }
        // Told to stop: also when the engine read the model to its end all the same.
        if (load.canceled || cancelRequested()) return ModelInspection(false, CANCELED)
        if (!load.ok) return ModelInspection(false, load.error.ifEmpty { Texts.of(R.string.model_not_read) }, load.notices)
        val notices = load.notices(request.useObjectSettings)
        val plate = if (request.plateIndex in e.modelInfo().plates.indices) request.plateIndex else 0
        val place = e.placeModel(request.placement.copy(plate = plate))
        if (!place.ok) return ModelInspection(false, place.error.ifEmpty { Texts.of(R.string.model_not_placed) }, notices)
        val info = e.modelInfo()
        if (request.previewPath.isEmpty()) {
            return ModelInspection(true, "", notices, load.hasEmbeddedProfile, info, objectSettings = load.objectSettings)
        }
        val preview = e.writePreview(request.previewPath)
        return ModelInspection(
            true, "", notices, load.hasEmbeddedProfile, info,
            previewPath = if (preview.ok) request.previewPath else "",
            previewError = if (preview.ok) "" else preview.error.ifEmpty { Texts.of(R.string.preview_not_prepared) },
            objectSettings = load.objectSettings,
        )
    }

    fun settingDefs(): List<SettingDef> = engine().settingDefs()

    fun cancel(jobId: Long) {
        canceledJobId.set(jobId)
        if (workingFor == jobId) running?.cancel()
    }

    override fun close() {
        engine?.close()
        engine = null
    }

    companion object {
        private const val NO_JOB = Long.MIN_VALUE

        /** The error of an inspection that was stopped. */
        const val CANCELED = "Canceled"
    }

    // Runs a long call of the engine while its progress is passed on and a cancel reaches it.
    private fun <T> watched(e: SlicingEngine, onProgress: (Progress) -> Unit, cancelRequested: () -> Boolean, call: () -> T): T {
        // What the engine still shows of its last work is not progress of this call.
        val before = runCatching { e.progress() }.getOrNull()
        val poller = ProgressPoller(e, onProgress, cancelRequested, before)
        running = e
        poller.start()
        try {
            return call()
        } finally {
            running = null
            poller.finish()
        }
    }

    fun importProfile(source: String, target: String): ProfileOutcome {
        val e = try {
            engine()
        } catch (t: Exception) {
            return ProfileOutcome(false, Texts.of(R.string.engine_not_started, t.message))
        }
        val outcome = loadProfile(e, source, force = true) ?: error("unreachable: a forced load always reports")
        if (!outcome.ok) return outcome
        File(target).parentFile?.mkdirs()
        val saved = e.saveProfile(target)
        if (!saved.ok) {
            File(target).delete()
            return outcome.copy(ok = false, error = Texts.of(R.string.profile_not_stored, saved.error))
        }
        return outcome
    }

    private fun engine(): SlicingEngine = engine ?: createEngine().also { engine = it }

    private fun loadProfile(e: SlicingEngine, path: String, force: Boolean = false): ProfileOutcome? {
        val resolved = path.ifEmpty { builtInProfilePath() }
        val f = File(resolved)
        val key = "$resolved|${f.lastModified()}|${f.length()}"
        if (!force && key == loadedProfile) return null
        loadedProfile = null
        val outcome = e.loadProfile(resolved)
        if (outcome.ok) loadedProfile = key
        return outcome
    }

    private inner class ProgressPoller(
        private val engine: SlicingEngine,
        private val onProgress: (Progress) -> Unit,
        private val cancelRequested: () -> Boolean,
        private var last: Progress? = null,
    ) : Thread("slice-progress") {
        @Volatile private var done = false
        private val lock = Object()

        override fun run() {
            while (!done) {
                try {
                    report()
                    if (cancelRequested()) engine.cancel()
                } catch (e: Exception) {
                    System.err.println("slice-progress: ${e.message}")
                }
                synchronized(lock) { if (!done) lock.wait(pollIntervalMs) }
            }
        }

        private fun report() {
            val p = engine.progress()
            if (p.percent >= 0 && p != last) {
                last = p
                onProgress(p)
            }
        }

        fun finish() {
            synchronized(lock) {
                done = true
                lock.notifyAll()
            }
            join()
        }
    }
}
