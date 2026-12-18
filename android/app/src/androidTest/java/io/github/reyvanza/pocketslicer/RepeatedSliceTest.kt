package io.github.reyvanza.pocketslicer

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.reyvanza.pocketslicer.model.ModelImporter
import io.github.reyvanza.pocketslicer.service.EngineClient
import io.github.reyvanza.pocketslicer.service.JobResult
import io.github.reyvanza.pocketslicer.service.SliceJob
import io.github.reyvanza.pocketslicer.ui.SliceController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import leakcanary.DetectLeaksAfterTestSuccess
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The Phase 3 leak gate on the phone (docs/PLAN.md): 20 import, slice and save
 * cycles in a row through the real engine process. Resident memory of the
 * engine process must stay flat after the first few cycles, and LeakCanary
 * must find no retained objects in the app process.
 */
@RunWith(AndroidJUnit4::class)
class RepeatedSliceTest {
    @get:Rule val leaks = DetectLeaksAfterTestSuccess()

    private lateinit var client: EngineClient
    private val context get() = TestModels.target

    @Before fun setUp(): Unit = runBlocking(Dispatchers.Main) { client = EngineClient(context) }

    @After fun tearDown(): Unit = runBlocking(Dispatchers.Main) { client.close() }

    @Test
    // JUnit only runs methods that return void, hence the explicit Unit.
    fun twentyCyclesKeepMemoryFlat(): Unit = runBlocking(Dispatchers.Main) {
        val importer = ModelImporter(context.contentResolver, File(context.cacheDir, "import"))
        val outDir = File(context.cacheDir, "gcode-test").apply { mkdirs() }
        val source = TestModels.contentUri("cube_20mm.stl")
        val rss = mutableListOf<Long>()
        var pid = -1

        for (cycle in 1..CYCLES) {
            val model = withContext(Dispatchers.IO) { importer.import(source) }
            val job = SliceJob(cycle.toLong(), model.file.path, File(context.cacheDir, "gcode-run/cube.gcode").path, model.displayName)
            val result = withTimeout(120_000) { client.slice(job) {} }
            assertEquals("cycle $cycle: ${result.error}", JobResult.Status.OK, result.status)

            // Save as the app does: copy to a destination stream.
            val saved = File(outDir, "cycle$cycle.gcode")
            withContext(Dispatchers.IO) {
                File(job.gcodePath).inputStream().use { input -> saved.outputStream().use { input.copyTo(it) } }
            }
            assertTrue(saved.length() > 1000)

            val now = client.enginePid()
            if (pid != -1) assertEquals("the engine process restarted", pid, now)
            pid = now
            rss += TestModels.residentKib(pid)
            Log.i(TAG, "cycle $cycle: engine pid $pid rss ${rss.last()} KiB")
        }

        val growth = rss.last() - rss[WARMUP - 1]
        Log.i(TAG, "rss after cycle $WARMUP: ${rss[WARMUP - 1]} KiB, after $CYCLES: ${rss.last()} KiB, growth $growth KiB")
        assertTrue("engine memory grew $growth KiB over ${CYCLES - WARMUP} cycles: $rss", growth <= MAX_GROWTH_KIB)
        outDir.deleteRecursively()
    }

    private companion object {
        const val TAG = "RepeatedSliceTest"
        const val CYCLES = 20
        const val WARMUP = 5
        // tools/soak.py allows 8 MiB for the bare engine; the engine process
        // here also has an Android runtime whose heap moves a little.
        const val MAX_GROWTH_KIB = 16L * 1024
    }
}
