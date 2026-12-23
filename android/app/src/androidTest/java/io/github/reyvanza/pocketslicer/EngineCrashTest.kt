package io.github.reyvanza.pocketslicer

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.reyvanza.pocketslicer.model.ModelImporter
import io.github.reyvanza.pocketslicer.service.EngineClient
import io.github.reyvanza.pocketslicer.service.JobResult
import io.github.reyvanza.pocketslicer.service.SliceJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class EngineCrashTest {
    @get:Rule val onScreen = OnScreen()

    private val context get() = TestModels.target

    @Test
    fun crashDuringSliceIsReportedAndTheEngineComesBack(): Unit = runBlocking(Dispatchers.Main) {
        val client = EngineClient(context)
        try {
            val importer = ModelImporter(context.contentResolver, File(context.cacheDir, "import"))
            val model = withContext(Dispatchers.IO) { importer.import(TestModels.contentUri("tilted_cylinder.stl")) }
            val out = File(context.cacheDir, "gcode-run/crash.gcode").path
            val firstPid = client.enginePid()

            val running = async { client.slice(SliceJob(1, model.file.path, out, model.displayName)) {} }
            delay(300)
            client.crashEngineForTest()
            val crashed = withTimeout(30_000) { running.await() }
            if (crashed.status != JobResult.Status.OK) {
                assertEquals(JobResult.Status.ENGINE_CRASHED, crashed.status)
            }

            val again = withTimeout(120_000) { client.slice(SliceJob(2, model.file.path, out, model.displayName)) {} }
            assertEquals(again.error, JobResult.Status.OK, again.status)
            assertNotEquals("a new engine process", firstPid, client.enginePid())

            var pid = client.enginePid()
            for (round in 1..3) {
                client.crashEngineForTest()
                delay(1_000)
                val next = withTimeout(30_000) {
                    client.slice(SliceJob(10L + round, model.file.path, out, model.displayName)) {}
                }
                assertEquals("round $round: ${next.error}", JobResult.Status.OK, next.status)
                val newPid = client.enginePid()
                assertNotEquals("round $round: a new engine process", pid, newPid)
                pid = newPid
            }
        } finally {
            client.close()
        }
    }
}
