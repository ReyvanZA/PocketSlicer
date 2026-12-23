package io.github.reyvanza.pocketslicer.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelEditTest {
    private val lay = ModelEdit.LayOnFace(0, 1, 0.5, -0.25, 0.8)
    private val turn = ModelEdit.Rotate(1, 0, 15.0)
    private val move = ModelEdit.Move(0, 0, 12.5, -3.0)

    @Test
    fun editsRoundTripThroughTheEnginesText() {
        val all = listOf(lay, turn, move)
        val text = ModelEdit.encode(all)
        assertEquals("f,0,1,0.5,-0.25,0.8;r,1,0,15;m,0,0,12.5,-3", text)
        assertEquals(all, ModelEdit.decode(text))
        assertEquals("", ModelEdit.encode(emptyList()))
        assertEquals(emptyList<ModelEdit>(), ModelEdit.decode(""))
    }

    @Test
    fun copyEditsCarryNoNumbersAndRoundTrip() {
        val all = listOf(ModelEdit.Duplicate(1, 0), ModelEdit.Remove(1, 2), ModelEdit.Arrange, move)
        val text = ModelEdit.encode(all)
        assertEquals("d,1,0;x,1,2;a,0,0;m,0,0,12.5,-3", text)
        assertEquals(all, ModelEdit.decode(text))
        for (bad in listOf("d,0,0,1", "x,0,0,5", "a,1,0", "a,0,1", "a,0,0,1", "d,-1,0")) {
            assertEquals(bad, emptyList<ModelEdit>(), ModelEdit.decode(bad))
        }
        assertTrue(ModelEdit.valid(ModelEdit.Arrange))
        assertFalse(ModelEdit.valid(ModelEdit.Duplicate(0, -1)))
        assertTrue(ModelEdit.Duplicate(0, 0).needsRoom)
        assertTrue(ModelEdit.Arrange.needsRoom)
        assertFalse(ModelEdit.Remove(0, 1).needsRoom)
        assertFalse(move.needsRoom)
    }

    @Test
    fun objectSettingsAreEditsWithOneNumberEach() {
        val all = listOf(
            ModelEdit.SetObject(1, ModelEdit.Knob.LAYER_HEIGHT, 0.12), ModelEdit.SetObject(0, ModelEdit.Knob.WALLS, 4.0),
            ModelEdit.SetObject(0, ModelEdit.Knob.INFILL, 7.5), ModelEdit.SetObject(2, ModelEdit.Knob.SUPPORTS, 2.0),
        )
        val text = ModelEdit.encode(all)
        assertEquals("s,1,0,1,0.12;s,0,0,2,4;s,0,0,3,7.5;s,2,0,4,2", text)
        assertEquals(all, ModelEdit.decode(text))
        for (bad in listOf("s,0,0,1", "s,0,1,1,0.1", "s,0,0,9,1", "s,0,0,1,0.1,5", "s,0,0,1.5,1")) {
            assertEquals(bad, emptyList<ModelEdit>(), ModelEdit.decode(bad))
        }
        assertTrue(ModelEdit.valid(all[0]))
        assertFalse(ModelEdit.valid(ModelEdit.SetObject(0, ModelEdit.Knob.LAYER_HEIGHT, 0.0)))
        assertFalse(ModelEdit.valid(ModelEdit.SetObject(0, ModelEdit.Knob.WALLS, 2.5)))
        assertFalse(ModelEdit.valid(ModelEdit.SetObject(0, ModelEdit.Knob.INFILL, 101.0)))
        assertFalse(ModelEdit.valid(ModelEdit.SetObject(0, ModelEdit.Knob.SUPPORTS, 3.0)))
        assertFalse(ModelEdit.valid(ModelEdit.SetObject(0, ModelEdit.Knob.WALLS, Double.NaN)))
        assertFalse(ModelEdit.valid(ModelEdit.SetObject(-1, ModelEdit.Knob.WALLS, 2.0)))
    }

    @Test
    fun theLastValueOfASettingOfAnObjectReplacesTheOneBefore() {
        var edits = emptyList<ModelEdit>()
        edits = edits.withEdit(ModelEdit.SetObject(0, ModelEdit.Knob.WALLS, 3.0)).withEdit(ModelEdit.SetObject(0, ModelEdit.Knob.WALLS, 5.0))
        assertEquals(listOf<ModelEdit>(ModelEdit.SetObject(0, ModelEdit.Knob.WALLS, 5.0)), edits)
        edits = edits.withEdit(ModelEdit.SetObject(0, ModelEdit.Knob.INFILL, 10.0)).withEdit(ModelEdit.SetObject(1, ModelEdit.Knob.INFILL, 10.0))
        assertEquals(3, edits.size)
        // Not next to each other: the old one goes, the same value again changes nothing.
        edits = edits.withEdit(ModelEdit.SetObject(0, ModelEdit.Knob.WALLS, 2.0))
        assertEquals(3, edits.size)
        assertEquals(ModelEdit.SetObject(0, ModelEdit.Knob.WALLS, 2.0), edits.last())
        assertEquals(edits, edits.withEdit(ModelEdit.SetObject(0, ModelEdit.Knob.WALLS, 2.0)))
    }

    @Test
    fun numbersAreNeverWrittenWithAnExponent() {
        val tiny = ModelEdit.Move(0, 0, 1e-7, 12345678.0)
        val text = ModelEdit.encode(listOf(tiny))
        assertFalse(text, text.contains('E') || text.contains('e'))
        val back = ModelEdit.decode(text).single() as ModelEdit.Move
        assertEquals(1e-7, back.dx, 1e-12)
        assertEquals(12345678.0, back.dy, 1.0)
    }

    @Test
    fun damagedTextGivesNoEdits() {
        for (bad in listOf("x,0,0,1", "r,0,0", "r,0,0,abc", "r,-1,0,5", "m,0,0,1", "f,0,0,1,2", "r,0,0,NaN", ";", "r,0,0,5;")) {
            assertEquals(bad, emptyList<ModelEdit>(), ModelEdit.decode(bad))
        }
    }

    @Test
    fun editsNeedFiniteNumbersAndARealCopy() {
        assertTrue(ModelEdit.valid(lay))
        assertFalse(ModelEdit.valid(ModelEdit.LayOnFace(0, 0, 0.0, 0.0, 0.0)))
        assertFalse(ModelEdit.valid(ModelEdit.LayOnFace(0, 0, Double.NaN, 0.0, 1.0)))
        assertFalse(ModelEdit.valid(ModelEdit.Rotate(0, 0, Double.POSITIVE_INFINITY)))
        assertFalse(ModelEdit.valid(ModelEdit.Move(-1, 0, 1.0, 1.0)))
        assertFalse(ModelEdit.valid(ModelEdit.Move(0, -1, 1.0, 1.0)))
        assertEquals(emptyList<ModelEdit>(), emptyList<ModelEdit>().withEdit(ModelEdit.Move(0, 0, Double.NaN, 1.0)))
    }

    @Test
    fun nudgesOfTheSameKindOnTheSameCopyFoldTogether() {
        var edits = emptyList<ModelEdit>()
        edits = edits.withEdit(ModelEdit.Move(0, 0, 5.0, 0.0)).withEdit(ModelEdit.Move(0, 0, 5.0, 2.0))
        assertEquals(listOf<ModelEdit>(ModelEdit.Move(0, 0, 10.0, 2.0)), edits)
        edits = edits.withEdit(ModelEdit.Rotate(0, 0, 15.0)).withEdit(ModelEdit.Rotate(0, 0, 15.0))
        assertEquals(listOf(ModelEdit.Move(0, 0, 10.0, 2.0), ModelEdit.Rotate(0, 0, 30.0)), edits)
        assertEquals(3, edits.withEdit(ModelEdit.Rotate(0, 1, 15.0)).size)
        assertEquals(3, edits.withEdit(lay).size)
    }

    @Test
    fun theListStopsGrowingAtTheLimit() {
        var edits = emptyList<ModelEdit>()
        repeat(ModelEdit.MAX_EDITS + 20) { edits = edits.withEdit(ModelEdit.LayOnFace(0, 0, 0.0, 0.0, 1.0 + it)) }
        assertEquals(ModelEdit.MAX_EDITS, edits.size)
    }

    @Test
    fun placementCarriesTheEditsToTheEngineText() {
        val placement = Placement(edits = listOf(turn, move))
        assertEquals("r,1,0,15;m,0,0,12.5,-3", ModelEdit.encode(placement.edits))
    }
}
