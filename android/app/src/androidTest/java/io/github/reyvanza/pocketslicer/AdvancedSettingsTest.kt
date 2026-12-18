package io.github.reyvanza.pocketslicer

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.reyvanza.pocketslicer.model.ModelFiles
import io.github.reyvanza.pocketslicer.model.ModelImporter
import io.github.reyvanza.pocketslicer.service.EngineClient
import io.github.reyvanza.pocketslicer.service.JobResult
import io.github.reyvanza.pocketslicer.service.SliceJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The All settings screen's data through the real engine process: the whole
 * list and every profile value cross Binder, and a changed setting reaches the
 * G-code. Also the result's cost and file name.
 */
@RunWith(AndroidJUnit4::class)
class AdvancedSettingsTest {
    private val context get() = TestModels.target

    @Test
    fun theWholeListAndItsValuesArriveAndAChangeIsSliced(): Unit = runBlocking(Dispatchers.Main) {
        val client = EngineClient(context)
        try {
            val defs = withTimeout(60_000) { client.settingDefs() }
            assertTrue("${defs.size} settings", defs.size > 200)
            val temp = defs.firstOrNull { it.key == "nozzle_temperature" }
            assertNotNull(temp)
            assertEquals("filament", temp!!.part)
            assertFalse(defs.any { it.key == "machine_start_gcode" })

            // Every value at once, as the screen loads them.
            val values = withTimeout(60_000) { client.profileValues(defs.map { it.key }) }
            assertTrue("${values.size} values", values.size > 200)
            assertEquals("0.2", values["layer_height"])

            val importer = ModelImporter(context.contentResolver, File(context.cacheDir, "import"))
            val model = withContext(Dispatchers.IO) { importer.import(TestModels.contentUri("cube_20mm.stl")) }
            val out = File(context.cacheDir, "gcode-run/advanced.gcode")
            val result = withTimeout(120_000) {
                client.slice(
                    SliceJob(1, model.file.path, out.path, model.displayName, mapOf("nozzle_temperature" to "207", "filament_cost" to "20")),
                ) {}
            }
            assertEquals(result.error, JobResult.Status.OK, result.status)
            val gcode = withContext(Dispatchers.IO) { out.readText() }
            assertTrue(gcode.contains("M104 S207"))
            val stats = result.stats!!
            assertEquals(stats.filamentG * 20 / 1000, stats.cost, 1e-6)
            assertEquals("PLA", stats.filamentType)
            assertEquals(0.2, stats.layerHeight, 1e-9)
            val name = ModelFiles.resultName(model.displayName, stats.filamentType, stats.layerHeight, stats.printTimeS)
            val stem = ModelFiles.gcodeName(model.displayName).removeSuffix(".gcode")
            assertTrue(name, name.startsWith("${stem}_PLA_0.2mm_") && name.endsWith("m.gcode"))
        } finally {
            client.close()
        }
    }
}
