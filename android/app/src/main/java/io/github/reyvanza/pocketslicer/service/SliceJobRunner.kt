package io.github.reyvanza.pocketslicer.service

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.Progress
import io.github.reyvanza.pocketslicer.engine.SlicingEngine
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Runs slice jobs on one engine, in the engine process. [run] is called from a
 * single worker thread; [cancel] from any thread, also before its job's [run]
 * has begun.
 *
 * The engine is created and the built-in profile loaded on the first job, then
 * kept for later jobs, so a slice after the first one starts at once.
 */
class SliceJobRunner(
    private val createEngine: () -> SlicingEngine,
    private val profilePath: () -> String,
    private val pollIntervalMs: Long = 200,
) : AutoCloseable {

    private var engine: SlicingEngine? = null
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
            engine ?: createWithProfile().also { engine = it }
        } catch (t: Exception) {
            return failed("Could not start the slicing engine: ${t.message}")
        }
        if (cancelRequested()) return canceled()

        val load = e.loadModel(job.modelPath)
        if (!load.ok) return failed(load.error.ifEmpty { "Could not read the model" }, load.notices)

        // Every job states all its changes; the last job's never carry over.
        val options = e.setOptions(job.overrides)
        if (!options.ok) {
            return failed("Setting not accepted: ${options.error.ifEmpty { options.optionKey }}", load.notices)
        }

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
     * settings screen. Same thread as [run], never during a job.
     */
    fun profileValues(keys: List<String>): Map<String, String> {
        val e = engine ?: createWithProfile().also { engine = it }
        val cleared = e.setOptions(emptyMap())
        check(cleared.ok) { cleared.error }
        return e.getOptions(keys)
    }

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

    private fun createWithProfile(): SlicingEngine {
        val e = createEngine()
        val profile = try {
            e.loadProfile(profilePath())
        } catch (t: Exception) {
            e.close()
            throw t
        }
        if (!profile.ok) {
            e.close()
            throw IllegalStateException("the built-in profile did not load: ${profile.error}")
        }
        return e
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
