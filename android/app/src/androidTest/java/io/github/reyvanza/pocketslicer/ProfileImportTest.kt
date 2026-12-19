package io.github.reyvanza.pocketslicer

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.reyvanza.pocketslicer.model.ModelImporter
import io.github.reyvanza.pocketslicer.service.EngineClient
import io.github.reyvanza.pocketslicer.service.JobResult
import io.github.reyvanza.pocketslicer.service.SliceJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Phase 4 on the phone: profiles imported from Rey's desktop files through the
 * real engine process, then used for a slice. The G-code must carry the
 * imported settings, and a slice with the stored .ini must equal one with the
 * source file (checked on Linux in engine_tests; here: same settings block).
 */
@RunWith(AndroidJUnit4::class)
class ProfileImportTest {
    private lateinit var client: EngineClient
    private val context get() = TestModels.target
    private val dir get() = File(context.cacheDir, "profile-test")

    @Before fun setUp(): Unit = runBlocking(Dispatchers.Main) {
        client = EngineClient(context)
        dir.deleteRecursively()
        dir.mkdirs()
    }

    @After fun tearDown(): Unit = runBlocking(Dispatchers.Main) {
        client.close()
        dir.deleteRecursively()
    }

    private suspend fun copyAsset(name: String, target: File): File = withContext(Dispatchers.IO) {
        TestModels.copyAsset(name, target)
    }

    @Test
    fun gcodeAndProjectProfilesImportAndSlice(): Unit = runBlocking(Dispatchers.Main) {
        for ((asset, ext) in listOf("orca_sliced.gcode" to "gcode", "ender3pro_profile.3mf" to "3mf")) {
            val source = copyAsset(asset, File(dir, "source.$ext"))
            val ini = File(dir, "$ext.ini")
            val outcome = withTimeout(60_000) { client.importProfile(source.path, ini.path) }
            assertTrue("$asset: ${outcome.error}", outcome.ok)
            assertEquals("Ender-3 Pro 0.6 nozzle", outcome.info.printerName)
            assertEquals("PLA 0.20mm 0.6", outcome.info.processName)
            assertEquals("OrcaSlicer 2.5.3", outcome.info.source)
            assertTrue(outcome.unknownKeys.isEmpty())
            assertTrue(outcome.problems.isEmpty())
            assertTrue(ini.length() > 1000)

            val importer = ModelImporter(context.contentResolver, File(context.cacheDir, "import"))
            val model = withContext(Dispatchers.IO) { importer.import(TestModels.contentUri("cube_20mm.stl")) }
            val gcode = File(dir, "cube_$ext.gcode")
            val job = SliceJob(System.nanoTime(), model.file.path, gcode.path, model.displayName, profilePath = ini.path)
            val result = withTimeout(120_000) { client.slice(job) {} }
            assertEquals("$asset: ${result.error}", JobResult.Status.OK, result.status)
            assertTrue(gcode.readText().contains("; print_settings_id = PLA 0.20mm 0.6"))
        }
    }

    @Test
    fun aFileWithoutSettingsIsRefused(): Unit = runBlocking(Dispatchers.Main) {
        // A PrusaSlicer 3MF carries no OrcaSlicer project settings.
        val source = copyAsset("printables_or_prusa.3mf", File(dir, "source.3mf"))
        val ini = File(dir, "prusa.ini")
        val outcome = withTimeout(60_000) { client.importProfile(source.path, ini.path) }
        assertFalse(outcome.ok)
        assertTrue(outcome.error, outcome.error.isNotBlank())
        assertFalse(ini.exists())
    }
}
