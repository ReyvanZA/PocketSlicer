package io.github.reyvanza.pocketslicer

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.reyvanza.pocketslicer.engine.ModelEdit
import io.github.reyvanza.pocketslicer.engine.Placement
import io.github.reyvanza.pocketslicer.preview.FacePicker
import io.github.reyvanza.pocketslicer.preview.OrbitCamera
import io.github.reyvanza.pocketslicer.preview.ViewEdits
import io.github.reyvanza.pocketslicer.model.ModelImporter
import io.github.reyvanza.pocketslicer.preview.PlatePreview
import io.github.reyvanza.pocketslicer.service.EngineClient
import io.github.reyvanza.pocketslicer.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The 3D view: the engine process writes the plate as it will be sliced, and the tab draws it. */
@RunWith(AndroidJUnit4::class)
class PreviewTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val context get() = TestModels.target

    @Test
    fun aTappedFaceIsLaidOnTheBedAndAMoveShiftsTheModel(): Unit = runBlocking(Dispatchers.Main) {
        val client = EngineClient(context)
        try {
            val importer = ModelImporter(context.contentResolver, File(context.cacheDir, "import"))
            val cube = withContext(Dispatchers.IO) { importer.import(TestModels.contentUri("cube_20mm.stl")) }
            val dir = File(context.cacheDir, "face-test").apply { deleteRecursively(); mkdirs() }

            suspend fun view(name: String, edits: List<ModelEdit>): PlatePreview {
                val target = File(dir, "$name.preview")
                val r = withTimeout(60_000) { client.inspect(cube.file.path, "", Placement(edits = edits), target.path) }
                assertTrue(r.error, r.ok)
                assertEquals(r.previewError, target.path, r.previewPath)
                return withContext(Dispatchers.IO) { PlatePreview.read(target) }
            }

            // Turned a quarter turn about the vertical, then a vertical side face is picked from the default camera.
            val turned = view("turned", listOf(ModelEdit.Rotate(0, 0, 45.0), ModelEdit.Rotate(0, 0, 45.0), ModelEdit.Rotate(0, 0, 45.0)))
            val camera = OrbitCamera.framing(turned.frameBox, 1f)
            val hit = FacePicker.pick(turned, camera.ray(500f, 500f, 1000f, 1000f))
            assertTrue("a face under the middle of the view", hit != null)
            assertEquals(0, hit!!.mesh.objectIndex)
            assertEquals(0, hit.mesh.copy)

            // Lay that face on the bed: the cube stands on it, still 20 mm high, in the same place.
            val laid = view("laid", listOf(ModelEdit.Rotate(0, 0, 135.0), ViewEdits.layOnFace(hit)))
            val b = laid.bounds
            assertEquals(0f, b[2], 0.01f)
            val down = FacePicker.pick(laid, floatArrayOf((b[0] + b[3]) / 2, (b[1] + b[4]) / 2, 100f, 0f, 0f, -1f))
            assertTrue(down != null)
            assertEquals(1f, down!!.normal[2], 0.02f) // a flat top: the face now rests on the bed
            assertTrue(laid.meshes.single().fits)

            // Moved 15 mm along X and -10 mm along Y.
            val before = view("before", emptyList()).bounds
            val moved = view("moved", listOf(ModelEdit.Move(0, 0, 15.0, -10.0))).bounds
            assertEquals(before[0] + 15f, moved[0], 0.01f)
            assertEquals(before[1] - 10f, moved[1], 0.01f)
            assertEquals(before[2], moved[2], 0.01f)

            // A copy that does not exist fails the view cleanly.
            val bad = withTimeout(60_000) { client.inspect(cube.file.path, "", Placement(edits = listOf(ModelEdit.Move(3, 0, 1.0, 1.0)))) }
            assertEquals(false, bad.ok)
        } finally {
            client.close()
        }
    }

    @Test
    fun theEngineWritesThePlateAsItWillBeSliced(): Unit = runBlocking(Dispatchers.Main) {
        val client = EngineClient(context)
        try {
            val importer = ModelImporter(context.contentResolver, File(context.cacheDir, "import"))
            val cube = withContext(Dispatchers.IO) { importer.import(TestModels.contentUri("cube_20mm.stl")) }
            val dir = File(context.cacheDir, "preview-test").apply { deleteRecursively(); mkdirs() }
            val target = File(dir, "cube.preview")

            val r = withTimeout(60_000) { client.inspect(cube.file.path, "", Placement(scale = 2.0), target.path) }
            assertTrue(r.error, r.ok)
            assertEquals(r.previewError, target.path, r.previewPath)
            val plate = withContext(Dispatchers.IO) { PlatePreview.read(target) }
            // The built-in Ender 3 Pro profile: a 220 mm bed, 250 mm high.
            assertEquals(8, plate.bed.size)
            assertEquals(250f, plate.height, 0.01f)
            assertEquals(1, plate.meshes.size)
            assertEquals(12, plate.triangleCount)
            assertTrue(plate.meshes.single().fits)
            // Centred on the bed and twice the size: 40 mm from 90 to 130.
            val b = plate.bounds
            assertEquals(90f, b[0], 0.01f)
            assertEquals(130f, b[3], 0.01f)
            assertEquals(0f, b[2], 0.01f)
            assertEquals(40f, b[5], 0.01f)
        } finally {
            client.close()
        }
    }

    @Test
    fun theTabDrawsTheModelOnTheBed() {
        val uri = TestModels.contentUri("cube_20mm.stl")
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "model/stl")
            .setClass(context, MainActivity::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("modelName")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("modelName").performClick()
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("object")).fetchSemanticsNodes().isNotEmpty() }
            compose.waitUntil(30_000) {
                compose.onAllNodes(hasTestTag("previewView")).fetchSemanticsNodes().isNotEmpty() ||
                    compose.onAllNodes(hasTestTag("previewMessage")).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("previewView").assertExists()
            // The blue model shows on the light background: some pixels are clearly blue.
            compose.waitUntil(10_000) { bluePixels(compose.onNodeWithTag("previewView").captureToImage().asAndroidBitmap()) > 100 }
            compose.onNodeWithTag("previewReset").performClick()
            // The model card sits under the 3D view and opens to the plate, scale and fit options.
            compose.onNodeWithTag("object").assertExists()
            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithTag("slice").assertExists()
        }
    }

    @Test
    fun afterASliceTheTabShowsTheGcodeLayerByLayer() {
        val uri = TestModels.contentUri("cube_20mm.stl")
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "model/stl")
            .setClass(context, MainActivity::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("modelName")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("modelName").performClick()
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("object")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithTag("slice").performClick()
            compose.waitUntil(120_000) { compose.onAllNodes(hasTestTag("previewGcode")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("previewGcode").performScrollTo().performClick()

            // The built-in profile slices the 20 mm cube in 100 layers of 0.2 mm; the top one shows first.
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("layerLabel")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("layerLabel").assertTextContains("Layer 100 of 100", substring = true)
            compose.onNodeWithTag("layerLabel").assertTextContains("Z 20.00 mm", substring = true)
            compose.onNodeWithTag("toolpathLegend").assertExists()
            // The orange outer wall shows on the light background.
            compose.waitUntil(10_000) { orangePixels(compose.onNodeWithTag("previewView").captureToImage().asAndroidBitmap()) > 100 }

            // Down to the first layer, then that layer alone.
            compose.onNodeWithTag("layerSlider").performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
            compose.waitUntil(5_000) {
                runCatching { compose.onNodeWithTag("layerLabel").assertTextContains("Layer 1 of 100", substring = true) }.isSuccess
            }
            compose.onNodeWithTag("onlyThisLayer").performClick()
            compose.waitUntil(10_000) { orangePixels(compose.onNodeWithTag("previewView").captureToImage().asAndroidBitmap()) > 20 }

            // Back to the model: blue again.
            compose.onNodeWithTag("previewModeModel").performClick()
            compose.waitUntil(10_000) { bluePixels(compose.onNodeWithTag("previewView").captureToImage().asAndroidBitmap()) > 100 }
            compose.onNodeWithTag("previewModeGcode").performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("layerSlider")).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    private fun orangePixels(bitmap: Bitmap): Int {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.copy(Bitmap.Config.ARGB_8888, false).getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels.count { p ->
            val r = (p shr 16) and 0xff
            val g = (p shr 8) and 0xff
            val bl = p and 0xff
            r > 150 && r > g + 40 && g > bl + 20
        }
    }

    private fun bluePixels(bitmap: Bitmap): Int {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.copy(Bitmap.Config.ARGB_8888, false).getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels.count { p ->
            val r = (p shr 16) and 0xff
            val g = (p shr 8) and 0xff
            val bl = p and 0xff
            bl > 100 && bl > r + 40 && bl > g
        }
    }
}
