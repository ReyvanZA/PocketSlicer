package io.github.reyvanza.pocketslicer.service

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.ProfileOutcome
import io.github.reyvanza.pocketslicer.engine.Progress
import io.github.reyvanza.pocketslicer.engine.SettingDef
import io.github.reyvanza.pocketslicer.engine.SlicingEngine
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

    @Volatile private var running: SlicingEngine? = null

    fun run(job: SliceJob, onProgress: (Progress) -> Unit): JobResult {
        val cancelRequested = { canceledJobId.get() == job.id }
        fun failed(error: String, notices: List<EngineMessage> = emptyList()) =
            JobResult(job.id, JobResult.Status.FAILED, error, notices)
        fun canceled(notices: List<EngineMessage> = emptyList()) =
            JobResult(job.id, JobResult.Status.CANCELED, "Canceled", notices)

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
        val loadNotices = load.notices(job.useObjectSettings)
        val options = e.setOptions(job.overrides)
        if (!options.ok) {
            return failed("Setting not accepted: ${options.error.ifEmpty { options.optionKey }}", loadNotices)
        }
        val place = e.placeModel(job.placement)
        if (!place.ok) return failed(place.error.ifEmpty { "Could not place the model" }, loadNotices)

        val problems = e.validate()
        val errors = problems.filter { it.severity == EngineMessage.Severity.ERROR }
        if (errors.isNotEmpty()) return failed(errors.joinToString("\n") { it.text }, loadNotices + problems)
        if (cancelRequested()) return canceled(loadNotices)

        val poller = ProgressPoller(e, onProgress, cancelRequested)
        running = e
        poller.start()
        val outcome = try {
            e.slice(job.gcodePath)
        } finally {
            running = null
            poller.finish()
        }
        val notices = loadNotices + problems
        return when {
            outcome.ok -> JobResult(job.id, JobResult.Status.OK, "", notices, outcome.warnings, outcome.stats)
            outcome.canceled || cancelRequested() -> canceled(notices)
            else -> JobResult(job.id, JobResult.Status.FAILED, outcome.error.ifEmpty { "Slicing failed" }, notices, outcome.warnings)
        }
    }

    fun profileValues(keys: List<String>, profilePath: String = ""): Map<String, String> {
        val e = engine()
        val loaded = loadProfile(e, profilePath)
        if (loaded != null && !loaded.ok) throw IllegalStateException("Could not read the profile: ${loaded.error}")
        return e.getProfileOptions(keys)
    }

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
        val notices = load.notices(request.useObjectSettings)
        val plate = if (request.plateIndex in e.modelInfo().plates.indices) request.plateIndex else 0
        val place = e.placeModel(request.placement.copy(plate = plate))
        if (!place.ok) return ModelInspection(false, place.error.ifEmpty { "Could not place the model" }, notices)
        val info = e.modelInfo()
        if (request.previewPath.isEmpty()) {
            return ModelInspection(true, "", notices, load.hasEmbeddedProfile, info, objectSettings = load.objectSettings)
        }
        val preview = e.writePreview(request.previewPath)
        return ModelInspection(
            true, "", notices, load.hasEmbeddedProfile, info,
            previewPath = if (preview.ok) request.previewPath else "",
            previewError = if (preview.ok) "" else preview.error.ifEmpty { "Could not prepare the 3D view" },
            objectSettings = load.objectSettings,
        )
    }

    fun settingDefs(): List<SettingDef> = engine().settingDefs()

    fun cancel(jobId: Long) {
        canceledJobId.set(jobId)
        running?.cancel()
    }

    override fun close() {
        engine?.close()
        engine = null
    }

    private companion object {
        const val NO_JOB = Long.MIN_VALUE
    }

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
    ) : Thread("slice-progress") {
        @Volatile private var done = false
        private val lock = Object()
        private var last: Progress? = null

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
