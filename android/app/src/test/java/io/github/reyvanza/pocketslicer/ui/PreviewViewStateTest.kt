package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.model.ImportedModel
import io.github.reyvanza.pocketslicer.model.ModelType
import io.github.reyvanza.pocketslicer.preview.OrbitCamera
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PreviewViewStateTest {
    private val cube = PreviewViewState.modelKey(ImportedModel("cube.stl", ModelType.STL, File("/c/import/model.stl"), 684))
    private val vise = PreviewViewState.modelKey(ImportedModel("vise.3mf", ModelType.THREE_MF, File("/c/import/model.3mf"), 90_000))
    private val first = PreviewViewState.sliceKey(SlicedGcode(File("/c/gcode/out.gcode"), 1))
    private val second = PreviewViewState.sliceKey(SlicedGcode(File("/c/gcode/out.gcode"), 2))
    private val turned = OrbitCamera(1f, 2f, 3f, 0.5f, 0.25f, 120f)

    private fun rotated(state: PreviewViewState) = PreviewViewState(ArrayList(state.save()))

    @Test fun aNewViewShowsTheModelThenTheGcodeOfASlice() {
        val v = PreviewViewState()
        assertEquals(PreviewMode.MODEL, v.mode(null))
        assertEquals(PreviewMode.GCODE, v.mode(first))
        assertNull(v.layer(first))
        assertFalse(v.onlyThisLayer(first))
        assertFalse(v.showTravel(first))
        assertEquals(ViewTool.DEFAULT, v.tool(cube))
        assertNull(v.camera(cube, PreviewMode.MODEL))
        assertNull(v.camera(cube, PreviewMode.GCODE))
    }

    @Test fun choicesForASliceAreForgottenForTheNextSlice() {
        val v = PreviewViewState()
        v.setMode(first, PreviewMode.MODEL)
        v.setLayer(first, 12.5f)
        v.setOnlyThisLayer(first, true)
        v.setShowTravel(first, true)
        assertEquals(PreviewMode.MODEL, v.mode(first))
        assertTrue(v.showTravel(first))
        assertFalse(v.showTravel(second))
        assertFalse(v.showTravel(null))
        assertEquals(12.5f, v.layer(first))
        assertTrue(v.onlyThisLayer(first))

        assertEquals(PreviewMode.GCODE, v.mode(second))
        assertNull(v.layer(second))
        assertFalse(v.onlyThisLayer(second))
        // Without a slice there is only the model to show, whatever was chosen before.
        v.setMode(first, PreviewMode.GCODE)
        assertEquals(PreviewMode.MODEL, v.mode(null))
        assertNull(v.layer(null))
        assertFalse(v.onlyThisLayer(null))
    }

    @Test fun toolAndCameraBelongToTheModel() {
        val v = PreviewViewState()
        v.setTool(cube, ViewTool.MOVE)
        v.setCamera(cube, PreviewMode.MODEL, turned)
        assertEquals(ViewTool.MOVE, v.tool(cube))
        assertEquals(turned, v.camera(cube, PreviewMode.MODEL))
        assertNull("the G-code scene has its own camera", v.camera(cube, PreviewMode.GCODE))
        assertEquals(ViewTool.DEFAULT, v.tool(vise))
        assertNull(v.camera(vise, PreviewMode.MODEL))

        v.setCamera(cube, PreviewMode.GCODE, turned.copy(distance = 50f))
        assertEquals(50f, v.camera(cube, PreviewMode.GCODE)!!.distance)
        assertEquals(120f, v.camera(cube, PreviewMode.MODEL)!!.distance)
        v.setCamera(cube, PreviewMode.MODEL, null)
        assertNull(v.camera(cube, PreviewMode.MODEL))
        assertEquals(50f, v.camera(cube, PreviewMode.GCODE)!!.distance)
    }

    @Test fun everyChoiceSurvivesARotation() {
        val v = PreviewViewState()
        v.setMode(first, PreviewMode.MODEL)
        v.setLayer(first, 41f)
        v.setOnlyThisLayer(first, true)
        v.setShowTravel(first, true)
        v.setTool(cube, ViewTool.LAY_FACE)
        v.setCamera(cube, PreviewMode.MODEL, turned)
        v.setCamera(cube, PreviewMode.GCODE, turned.copy(yaw = -1f))

        val back = rotated(v)
        assertEquals(PreviewMode.MODEL, back.mode(first))
        assertEquals(41f, back.layer(first))
        assertTrue(back.onlyThisLayer(first))
        assertTrue(back.showTravel(first))
        assertEquals(ViewTool.LAY_FACE, back.tool(cube))
        assertEquals(turned, back.camera(cube, PreviewMode.MODEL))
        assertEquals(-1f, back.camera(cube, PreviewMode.GCODE)!!.yaw)
        // And they still belong to their model and slice afterwards.
        assertEquals(PreviewMode.GCODE, back.mode(second))
        assertNull(back.camera(vise, PreviewMode.MODEL))
        assertEquals(v.save(), back.save())
    }

    @Test fun anEmptyViewSurvivesARotationToo() {
        val back = rotated(PreviewViewState())
        assertEquals(PreviewMode.GCODE, back.mode(first))
        assertNull(back.camera(cube, PreviewMode.MODEL))
        assertEquals(List<Any?>(14) { null }, back.save())
    }

    @Test fun savedValuesHoldOnlyWhatABundleCanHold() {
        val v = PreviewViewState()
        v.setMode(first, PreviewMode.MODEL)
        v.setLayer(first, 3f)
        v.setOnlyThisLayer(first, true)
        v.setTool(cube, ViewTool.MOVE)
        v.setCamera(cube, PreviewMode.MODEL, turned)
        for (item in v.save()) {
            assertTrue("$item", item == null || item is String || item is Float || item is Boolean || (item is ArrayList<*> && item.all { it is Float }))
        }
    }

    @Test fun damagedSavedStateGivesAFreshView() {
        val good = PreviewViewState().apply {
            setMode(first, PreviewMode.MODEL)
            setCamera(cube, PreviewMode.MODEL, turned)
            setLayer(first, 5f)
        }.save()
        val damaged = listOf(
            emptyList(),
            good.dropLast(1),
            good + "extra",
            good.toMutableList().also { it[1] = "SIDEWAYS" },
            good.toMutableList().also { it[0] = 7 },
            good.toMutableList().also { it[3] = Float.NaN },
            good.toMutableList().also { it[3] = -4f },
            good.toMutableList().also { it[3] = "5" },
            good.toMutableList().also { it[9] = arrayListOf(1f, 2f, 3f) },
            good.toMutableList().also { it[9] = arrayListOf(1f, 2f, 3f, 0f, 0f, Float.POSITIVE_INFINITY) },
            good.toMutableList().also { it[9] = arrayListOf(1f, 2f, 3f, 0f, 0f, 0f) },
            good.toMutableList().also { it[9] = arrayListOf<Any?>(1f, 2f, 3f, "x", 0f, 9f) },
            good.toMutableList().also { it[9] = "camera" },
            List<Any?>(14) { Any() },
        )
        for (saved in damaged) {
            val v = PreviewViewState(saved)
            v.mode(first)
            val camera = v.camera(cube, PreviewMode.MODEL)
            assertTrue("$saved", camera == null || (camera == turned))
            val layer = v.layer(first)
            assertTrue("$saved", layer == null || (layer.isFinite() && layer >= 0f))
        }
        assertEquals(PreviewMode.GCODE, PreviewViewState(good.toMutableList().also { it[1] = "SIDEWAYS" }).mode(first))
        assertNull(PreviewViewState(good.toMutableList().also { it[9] = arrayListOf(1f, 2f, 3f) }).camera(cube, PreviewMode.MODEL))
        assertNull(PreviewViewState(good.toMutableList().also { it[3] = Float.NaN }).layer(first))
    }

    @Test fun keysTellModelsAndSlicesApart() {
        assertNotEquals(cube, vise)
        assertNotEquals(first, second)
        assertNull(PreviewViewState.modelKey(null))
        assertNull(PreviewViewState.sliceKey(null))
        assertEquals(cube, PreviewViewState.modelKey(ImportedModel("cube.stl", ModelType.STL, File("/c/import/model.stl"), 684)))
        assertNotEquals(cube, PreviewViewState.modelKey(ImportedModel("cube.stl", ModelType.STL, File("/c/import/model.stl"), 685)))
    }
}
