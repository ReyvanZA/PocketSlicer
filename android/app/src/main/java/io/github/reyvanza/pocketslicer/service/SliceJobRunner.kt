package io.github.reyvanza.pocketslicer.service

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.ProfileOutcome
import io.github.reyvanza.pocketslicer.engine.Progress
import io.github.reyvanza.pocketslicer.engine.SettingDef
import io.github.reyvanza.pocketslicer.engine.SlicingEngine
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Runs slice jobs and profile imports on one engine, in the engine process.
 * [run] and [importProfile] are called from a single worker thread; [cancel]
 * from any thread, also before its job's [run] has begun.
 *
 * The engine is created on the first request and kept, and so is the last
 * profile loaded: a job with the same, unchanged profile file starts at once.
 */
class SliceJobRunner(
    private val createEngine: () -> SlicingEngine,
    /** The built-in profile, used by jobs whose profilePath is empty. */
    private val builtInProfilePath: () -> String,
    private val pollIntervalMs: Long = 200,
) : AutoCloseable {

    private var engine: SlicingEngine? = null
    /** The profile the engine holds: path, modification time and size, or null. */
    private var loadedProfile: String? = null
    /** Id of the job to cancel. Ids are unique, so an old request never stops a new job. */
    private val canceledJobId = AtomicLong(NO_JOB)

    @Volatile private var running: SlicingEngine? = null

    fun run(job: SliceJob, onProgress: (Progress) -> Unit): JobResult {
        val cancelRequested = { canceledJobId.get() == job.id }
        fun failed(error: String, notices: List<EngineMessage> = emptyList()) =
            JobResult(job.id, JobResult.Status.FAILED, error, notices)
        fun canceled(notices: List<EngineMessage> = emptyList()) =
            JobResult(job.id, JobResult.Status.CANCELED, "Canceled", notices)

        // No result file from an earlier job may pass for this one's; the engine
        // does not create the folder itself.
        File(job.gcodePath).apply { delete(); parentFile?.mkdirs() }

        val e = try {
            engine()
        } catch (t: Exception) {
            return failed("Could not start the slicing engine: ${t.message}")
        }
        val profile = loadProfile(e, job.profilePath)
        if (profile != null && !profile.ok) {
            return failed("Could not read the profile: ${profile.error.ifEmpty { "unknown error" }}")
        }
        if (cancelRequested()) return canceled()

        val load = e.loadModel(job.modelPath)
        if (!load.ok) return failed(load.error.ifEmpty { "Could not read the model" }, load.notices)
        // Every job states all its changes; the last job's never carry over.
        // Before the model tools: a setting change re-centres an STL on the bed.
        val options = e.setOptions(job.overrides)
        if (!options.ok) {
            return failed("Setting not accepted: ${options.error.ifEmpty { options.optionKey }}", load.notices)
        }
        val place = e.placeModel(job.placement)
        if (!place.ok) return failed(place.error.ifEmpty { "Could not place the model" }, load.notices)

        val problems = e.validate()
        val errors = problems.filter { it.severity == EngineMessage.Severity.ERROR }
        if (errors.isNotEmpty()) return failed(errors.joinToString("\n") { it.text }, load.notices + problems)
        if (cancelRequested()) return canceled(load.notices)

        val poller = ProgressPoller(e, onProgress, cancelRequested)
        running = e
        poller.start()
        val outcome = try {
            e.slice(job.gcodePath)
        } finally {
            running = null
            poller.finish()
        }
        val notices = load.notices + problems
        return when {
            outcome.ok -> JobResult(job.id, JobResult.Status.OK, "", notices, outcome.warnings, outcome.stats)
            outcome.canceled || cancelRequested() -> canceled(notices)
            else -> JobResult(job.id, JobResult.Status.FAILED, outcome.error.ifEmpty { "Slicing failed" }, notices, outcome.warnings)
        }
    }

    /**
     * The profile's own values of [keys], without any job's changes, for the
     * settings screen, from the profile in [profilePath] ("" = built-in).
     * Same thread as [run], never during a job.
     */
    fun profileValues(keys: List<String>, profilePath: String = ""): Map<String, String> {
        val e = engine()
        val loaded = loadProfile(e, profilePath)
        if (loaded != null && !loaded.ok) throw IllegalStateException("Could not read the profile: ${loaded.error}")
        return e.getProfileOptions(keys)
    }

    /**
     * Loads [InspectRequest.modelPath] with its profile and describes it: plates,
     * the chosen plate's objects and their fit, and the load's notices. Same
     * thread as [run], never during a job. Every job loads its model afresh, so
     * this leaves nothing behind that a job could pick up.
     */
    fun inspect(request: InspectRequest): ModelInspection {
        val e = try {
            engine()
        } catch (t: Exception) {
            return ModelInspection(false, "Could not start the slicing engine: ${t.message}")
        }
        val profile = loadProfile(e, request.profilePath)
        if (profile != null && !profile.ok) {
            return ModelInspection(false, "Could not read the profile: ${profile.error.ifEmpty { "unknown error" }}")
        }
        val load = e.loadModel(request.modelPath)
        if (!load.ok) return ModelInspection(false, load.error.ifEmpty { "Could not read the model" }, load.notices)
        // A plate the model does not have (a stale choice) shows the first one.
        val plate = if (request.plateIndex in e.modelInfo().plates.indices) request.plateIndex else 0
        val place = e.placeModel(request.placement.copy(plate = plate))
        if (!place.ok) return ModelInspection(false, place.error.ifEmpty { "Could not place the model" }, load.notices)
        val info = e.modelInfo()
        if (request.previewPath.isEmpty()) return ModelInspection(true, "", load.notices, load.hasEmbeddedProfile, info)
        // The viewer is extra: a preview that cannot be written still leaves the model described.
        val preview = e.writePreview(request.previewPath)
        return ModelInspection(
            true, "", load.notices, load.hasEmbeddedProfile, info,
            previewPath = if (preview.ok) request.previewPath else "",
            previewError = if (preview.ok) "" else preview.error.ifEmpty { "Could not prepare the 3D view" },
        )
    }

    /** The advanced list's settings. Same thread as [run]. */
    fun settingDefs(): List<SettingDef> = engine().settingDefs()

    /** Stops job [jobId] as soon as the engine allows: at once if it is slicing, or before it starts. */
    fun cancel(jobId: Long) {
        canceledJobId.set(jobId)
        running?.cancel()
    }

    /** Frees the engine. Only when no job is running. */
    override fun close() {
        engine?.close()
        engine = null
    }

    private companion object {
        const val NO_JOB = Long.MIN_VALUE
    }

    /**
     * Reads a profile from an OrcaSlicer project 3MF or G-code ([source]; "" for
     * the built-in one) and stores it at [target] as an .ini that jobs can name.
     * Nothing is left at [target] unless the result is ok.
     */
    fun importProfile(source: String, target: String): ProfileOutcome {
        val e = try {
            engine()
        } catch (t: Exception) {
            return ProfileOutcome(false, "Could not start the slicing engine: ${t.message}")
        }
        val outcome = loadProfile(e, source, force = true) ?: error("unreachable: a forced load always reports")
        if (!outcome.ok) return outcome
        File(target).parentFile?.mkdirs()
        val saved = e.saveProfile(target)
        if (!saved.ok) {
            File(target).delete()
            return outcome.copy(ok = false, error = "Could not store the profile: ${saved.error}")
        }
        return outcome
    }

    private fun engine(): SlicingEngine = engine ?: createEngine().also { engine = it }

    /**
     * Loads [path] ("" = built-in) unless the engine already holds that file
     * unchanged. Returns null when nothing had to be loaded.
     */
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

    /**
     * Reads the engine's progress every [pollIntervalMs] and passes on each
     * change. It also repeats a cancel request: one that arrives just before the
     * engine starts slicing would otherwise be lost, as the engine clears its
     * cancel flag when a slice begins.
     */
    private inner class ProgressPoller(
        private val engine: SlicingEngine,
        private val onProgress: (Progress) -> Unit,
        private val cancelRequested: () -> Boolean,
    ) : Thread("slice-progress") {
        @Volatile private var done = false
        private val lock = Object()
        private var last: Progress? = null

        override fun run() {
            while (!done) {
                // An uncaught exception here would end the engine process mid-slice;
                // a missed progress update is harmless.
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
