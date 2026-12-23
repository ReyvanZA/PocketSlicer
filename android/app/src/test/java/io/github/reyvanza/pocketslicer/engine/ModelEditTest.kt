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
