package io.github.reyvanza.pocketslicer

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.Placement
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
 * Phases 5 and 6 on the phone: model tools (lay flat, scale, scale to fit), and projects with several plates, with parts and
 * modifiers, and with an object at the bed's edge, through the real engine
 * process (tools/make_corpus.py writes the projects).
 */
@RunWith(AndroidJUnit4::class)
class PlatesTest {
    private lateinit var client: EngineClient
    private val context get() = TestModels.target
    private val dir get() = File(context.cacheDir, "plates-test")

    @Before fun setUp(): Unit = runBlocking(Dispatchers.Main) {
        client = EngineClient(context)
        dir.deleteRecursively()
        dir.mkdirs()
    }

    @After fun tearDown(): Unit = runBlocking(Dispatchers.Main) {
        client.close()
        dir.deleteRecursively()
    }

    private suspend fun asset(name: String): File = withContext(Dispatchers.IO) { TestModels.copyAsset(name, File(dir, name)) }

    @Test
    fun eachPlateIsDescribedAndSlicedOnItsOwn(): Unit = runBlocking(Dispatchers.Main) {
        val project = asset("project_two_plates.3mf")
        val first = withTimeout(60_000) { client.inspect(project.path, "", Placement(0)) }
        assertTrue(first.error, first.ok)
        assertEquals(listOf("Cubes", "Cylinder"), first.info.plates.map { it.name })
        assertEquals(listOf("cube A", "cube B"), first.info.objects.map { it.name })
        assertTrue(first.hasEmbeddedProfile)

        val second = withTimeout(60_000) { client.inspect(project.path, "", Placement(1)) }
        assertEquals(1, second.info.selected)
        assertEquals(listOf("cylinder"), second.info.objects.map { it.name })
        assertTrue(second.info.objects.single().fits)

        val gcode = File(dir, "plate2.gcode")
        val job = SliceJob(System.nanoTime(), project.path, gcode.path, project.name, plateIndex = 1)
        val result = withTimeout(120_000) { client.slice(job) {} }
        assertEquals(result.error, JobResult.Status.OK, result.status)
        assertTrue(gcode.length() > 0)
    }

    @Test
    fun outOfScopeFeaturesAreDroppedWithNotices(): Unit = runBlocking(Dispatchers.Main) {
        val project = asset("project_parts_and_modifiers.3mf")
        val inspection = withTimeout(60_000) { client.inspect(project.path, "", Placement(0)) }
        assertTrue(inspection.error, inspection.ok)
        val texts = inspection.notices.map { it.text }
        assertTrue(texts.toString(), texts.any { it.startsWith("1 modifier ignored") })
        assertTrue(texts.toString(), texts.any { "multi-colour" in it })
        assertTrue(inspection.notices.none { it.severity == EngineMessage.Severity.ERROR })
        val block = inspection.info.objects.single()
        assertEquals(2, block.parts)
        assertEquals(1, block.negativeVolumes)
    }

    @Test
    fun aSkirtOffTheBedFailsUntilCentred(): Unit = runBlocking(Dispatchers.Main) {
        val project = asset("project_at_bed_edge.3mf")
        val gcode = File(dir, "edge.gcode")
        val failed = withTimeout(120_000) { client.slice(SliceJob(System.nanoTime(), project.path, gcode.path, project.name)) {} }
        assertEquals(JobResult.Status.FAILED, failed.status)
        assertTrue(failed.error, "outside the printable area" in failed.error)
        assertFalse(gcode.exists())

        val centred = SliceJob(System.nanoTime(), project.path, gcode.path, project.name, centerOnBed = true)
        val ok = withTimeout(120_000) { client.slice(centred) {} }
        assertEquals(ok.error, JobResult.Status.OK, ok.status)
    }

    @Test
    fun theModelToolsFixUnitsTiltAndSize(): Unit = runBlocking(Dispatchers.Main) {
        // An inch-drawn cube is 20 mm after one ×25.4.
        val inches = asset("cube_20mm_in_inches.stl")
        val fixed = withTimeout(60_000) { client.inspect(inches.path, "", Placement(scale = 25.4)) }
        assertTrue(fixed.error, fixed.ok)
        assertEquals(20.0, fixed.info.objects.single().sizeX, 0.01)

        // A tilted cylinder lies on its round face: 30 × 30 × 40.
        val tilted = asset("tilted_cylinder.stl")
        val flat = withTimeout(60_000) { client.inspect(tilted.path, "", Placement(layFlat = true)) }
        assertEquals(40.0, flat.info.objects.single().sizeZ, 0.01)

        // The 300 mm model does not fit; scaled to fit and centred, it slices.
        val big = asset("oversized_300mm.stl")
        val before = withTimeout(60_000) { client.inspect(big.path, "", Placement()) }
        assertFalse(before.info.objects.single().fits)
        val scale = before.info.fitScale
        assertTrue("fit scale $scale", scale > 0.5 && scale < 0.75)
        val gcode = File(dir, "fit.gcode")
        val job = SliceJob(System.nanoTime(), big.path, gcode.path, big.name, scale = scale, centerOnBed = true)
        val result = withTimeout(180_000) { client.slice(job) {} }
        assertEquals(result.error, JobResult.Status.OK, result.status)
    }
}
