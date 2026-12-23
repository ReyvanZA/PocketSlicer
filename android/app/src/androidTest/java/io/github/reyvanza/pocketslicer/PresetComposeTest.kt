package io.github.reyvanza.pocketslicer

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.reyvanza.pocketslicer.model.ModelImporter
import io.github.reyvanza.pocketslicer.profile.PresetEdits
import io.github.reyvanza.pocketslicer.profile.PresetIni
import io.github.reyvanza.pocketslicer.profile.PresetKind
import io.github.reyvanza.pocketslicer.service.EngineClient
import io.github.reyvanza.pocketslicer.service.JobResult
import io.github.reyvanza.pocketslicer.service.SliceJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PresetComposeTest {
    @get:Rule val onScreen = OnScreen()

    private lateinit var client: EngineClient
    private val context get() = TestModels.target
    private val dir get() = File(context.cacheDir, "preset-test")

    @Before fun setUp(): Unit = runBlocking(Dispatchers.Main) {
        client = EngineClient(context)
        dir.deleteRecursively()
        dir.mkdirs()
    }

    @After fun tearDown(): Unit = runBlocking(Dispatchers.Main) {
        client.close()
        dir.deleteRecursively()
    }

    @Test
    fun theBuiltInSplitsAndComposesBackToTheSameSettings(): Unit = runBlocking(Dispatchers.Main) {
        val builtIn = File(dir, "builtin.ini")
        assertTrue(withTimeout(60_000) { client.importProfile("", builtIn.path) }.ok)
        val text = withContext(Dispatchers.IO) { builtIn.readText() }
        val parts = PresetIni.split(text)
        assertTrue(PresetIni.entries(parts.getValue(PresetKind.MATERIAL)).containsKey("nozzle_temperature"))
        assertTrue(PresetIni.entries(parts.getValue(PresetKind.PROCESS)).containsKey("layer_height"))
        assertTrue(PresetIni.entries(parts.getValue(PresetKind.PRINTER)).containsKey("machine_start_gcode"))
        val composed = File(dir, "composed.ini")
        withContext(Dispatchers.IO) { composed.writeText(PresetIni.compose(parts)) }
        val again = File(dir, "again.ini")
        val outcome = withTimeout(60_000) { client.importProfile(composed.path, again.path) }
        assertTrue(outcome.error, outcome.ok)
        assertTrue(outcome.problems.isEmpty())
        assertEquals(PresetIni.entries(text), PresetIni.entries(withContext(Dispatchers.IO) { again.readText() }))
    }

    @Test
    fun anEditedMaterialAndPrinterSliceWithTheirOwnValues(): Unit = runBlocking(Dispatchers.Main) {
        val builtIn = File(dir, "builtin.ini")
        assertTrue(withTimeout(60_000) { client.importProfile("", builtIn.path) }.ok)
        val parts = PresetIni.split(withContext(Dispatchers.IO) { builtIn.readText() }).toMutableMap()
        val defs = withTimeout(60_000) { client.settingDefs() }.associate { it.key to it.type }
        parts[PresetKind.MATERIAL] = PresetEdits.apply(
            PresetKind.MATERIAL, PresetIni.withName(PresetKind.MATERIAL, parts.getValue(PresetKind.MATERIAL), "Hot PLA"),
            mapOf("nozzle_temperature" to "209", "nozzle_temperature_initial_layer" to "209"), defs,
        )
        parts[PresetKind.PRINTER] = PresetEdits.apply(
            PresetKind.PRINTER, parts.getValue(PresetKind.PRINTER),
            mapOf(PresetEdits.BED_WIDTH to "250", "machine_start_gcode" to "G28\nM117 PocketSlicer test"),
            PresetEdits.printerFields.associate { it.key to it.type },
        )
        val composed = File(dir, "composed.ini")
        withContext(Dispatchers.IO) { composed.writeText(PresetIni.compose(parts)) }

        val importer = ModelImporter(context.contentResolver, File(context.cacheDir, "import"))
        val model = withContext(Dispatchers.IO) { importer.import(TestModels.contentUri("cube_20mm.stl")) }
        val gcode = File(dir, "cube.gcode")
        val job = SliceJob(System.nanoTime(), model.file.path, gcode.path, model.displayName, profilePath = composed.path)
        val result = withTimeout(120_000) { client.slice(job) {} }
        assertEquals(result.error, JobResult.Status.OK, result.status)
        val out = withContext(Dispatchers.IO) { gcode.readText() }
        assertTrue(out.contains("; nozzle_temperature = 209"))
        assertTrue(out.contains("M117 PocketSlicer test"))
        assertTrue(out.contains("; filament_settings_id = \"Hot PLA\""))
        assertTrue(out.contains("; printable_area = " + PresetIni.entries(parts.getValue(PresetKind.PRINTER)).getValue("printable_area")))
        assertTrue(PresetIni.entries(parts.getValue(PresetKind.PRINTER)).getValue("printable_area").contains("250x"))
    }
}
