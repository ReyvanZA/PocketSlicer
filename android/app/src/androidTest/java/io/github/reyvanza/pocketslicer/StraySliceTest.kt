package io.github.reyvanza.pocketslicer

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.reyvanza.pocketslicer.model.ModelImporter
import io.github.reyvanza.pocketslicer.service.EngineClient
import io.github.reyvanza.pocketslicer.service.JobResult
import io.github.reyvanza.pocketslicer.service.SliceJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class StraySliceTest {
    private val context get() = TestModels.target
    private val slow = mapOf("layer_height" to "0.12", "sparse_infill_density" to "60%", "wall_loops" to "6")

    private suspend fun job(id: Long, overrides: Map<String, String> = emptyMap()): SliceJob {
        val importer = ModelImporter(context.contentResolver, File(context.cacheDir, "import"))
        val model = withContext(Dispatchers.IO) { importer.import(TestModels.contentUri("tilted_cylinder.stl")) }
        return SliceJob(id, model.file.path, File(context.cacheDir, "gcode-run/stray-$id.gcode").path, model.displayName, overrides)
    }

    private suspend fun CoroutineScope.startedBy(first: EngineClient, job: SliceJob): Deferred<JobResult> {
        val running = async { first.slice(job) {} }
        delay(START_DELAY_MS)
        return running
    }

    @Test
    fun aNewScreenFollowsASliceThatIsStillRunning(): Unit = runBlocking(Dispatchers.Main) {
        val first = EngineClient(context)
        val second = EngineClient(context)
        try {
            val job = job(101, slow)
            val running = startedBy(first, job)
            var offered: SliceJob? = null
            val followed = withTimeout(TIMEOUT_MS) { second.resumeRunning({ offered = it; true }) {} }
            val original = withTimeout(TIMEOUT_MS) { running.await() }
            assertEquals(original.error, JobResult.Status.OK, original.status)
            if (followed != null) {
                assertEquals(job, offered)
                assertEquals(job.id, followed.jobId)
                assertEquals(JobResult.Status.OK, followed.status)
            } else {
                assertNull("no slice was offered, so the first one had already ended", offered)
            }
            val next = withTimeout(TIMEOUT_MS) { second.slice(job(102)) {} }
            assertEquals(next.error, JobResult.Status.OK, next.status)
        } finally {
            first.close()
            second.close()
        }
    }

    @Test
    fun aSliceNoScreenWaitsForIsStoppedByTheNextSlice(): Unit = runBlocking(Dispatchers.Main) {
        val first = EngineClient(context)
        val second = EngineClient(context)
        try {
            val running = startedBy(first, job(201, slow))
            val next = withTimeout(TIMEOUT_MS) { second.slice(job(202)) {} }
            assertEquals(next.error, JobResult.Status.OK, next.status)
            val original = withTimeout(TIMEOUT_MS) { running.await() }
            assertTrue(original.error, original.status == JobResult.Status.CANCELED || original.status == JobResult.Status.OK)
        } finally {
            first.close()
            second.close()
        }
    }

    @Test
    fun aRunningSliceThatIsNotWantedIsStopped(): Unit = runBlocking(Dispatchers.Main) {
        val first = EngineClient(context)
        val second = EngineClient(context)
        try {
            val running = startedBy(first, job(301, slow))
            assertNull(withTimeout(TIMEOUT_MS) { second.resumeRunning({ false }) {} })
            val original = withTimeout(TIMEOUT_MS) { running.await() }
            assertTrue(original.error, original.status == JobResult.Status.CANCELED || original.status == JobResult.Status.OK)
            assertNull(withTimeout(TIMEOUT_MS) { second.resumeRunning({ true }) {} })
            val next = withTimeout(TIMEOUT_MS) { second.slice(job(302)) {} }
            assertEquals(next.error, JobResult.Status.OK, next.status)
        } finally {
            first.close()
            second.close()
        }
    }

    private companion object {
        const val START_DELAY_MS = 300L
        const val TIMEOUT_MS = 120_000L
    }
}
