package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.ModelEdit
import io.github.reyvanza.pocketslicer.model.ModelType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedSessionTest {
    private val full = SavedSession(
        "bracket.3mf", ModelType.THREE_MF, "/cache/import/model.3mf", 1234, plate = 2, centerOnBed = true, layFlat = true, scale = 2.54,
        settings = QuickSettings(layerHeight = 0.28, walls = 4, support = SupportChoice.TREE, buildPlateOnly = true),
        advanced = mapOf("sparse_infill_density" to "25%", "brim_width" to "5"),
    )

    @Test
    fun roundTrips() {
        assertEquals(full, SavedSession.fromJson(full.toJson()))
        val edited = full.copy(edits = listOf(ModelEdit.LayOnFace(0, 0, 0.0, 1.0, 0.0), ModelEdit.Move(0, 0, -2.5, 8.0)))
        assertEquals(edited, SavedSession.fromJson(edited.toJson()))
        assertEquals(emptyList<ModelEdit>(), SavedSession.fromJson("""{"name":"a","type":"stl","path":"/x","size":1}""")!!.edits)
        val off = full.copy(thumbnail = false)
        assertEquals(off, SavedSession.fromJson(off.toJson()))
        assertTrue(SavedSession.fromJson("""{"name":"a","type":"stl","path":"/x","size":1}""")!!.thumbnail)
        val ownOff = full.copy(useObjectSettings = false)
        assertEquals(ownOff, SavedSession.fromJson(ownOff.toJson()))
        assertTrue(SavedSession.fromJson("""{"name":"a","type":"3mf","path":"/x","size":1}""")!!.useObjectSettings)
        val plain = SavedSession("a.stl", ModelType.STL, "/c/model.stl", 10)
        assertEquals(plain, SavedSession.fromJson(plain.toJson()))
        val obj = SavedSession("a.obj", ModelType.OBJ, "/c/model.obj", 10, layFlat = true)
        assertEquals(obj, SavedSession.fromJson(obj.toJson()))
        assertEquals(ModelType.OBJ, SavedSession.fromJson("""{"name":"a","type":"obj","path":"/x","size":1}""")!!.modelType)
    }

    @Test
    fun damagedOrOddInputGivesNullOrSafeValues() {
        assertNull(SavedSession.fromJson(null))
        assertNull(SavedSession.fromJson("not json"))
        assertNull(SavedSession.fromJson("""{"name":"a","type":"step","path":"/x","size":1}"""))
        val odd = SavedSession.fromJson("""{"name":"a","type":"stl","path":"/x","size":1,"scale":1e308,"plate":-3,"walls":99,"layerHeight":-1,"support":"BOGUS"}""")!!
        assertEquals(1.0, odd.scale, 0.0)
        assertEquals(0, odd.plate)
        assertEquals(QuickSettings(walls = QuickSettings.MAX_WALLS), odd.settings)
    }

    @Test
    fun layerChoiceKeepsThePlaceOrShowsTheTop() {
        assertEquals(9, LayerChoice.shown(null, 10))
        assertEquals(9f, LayerChoice.position(null, 10), 0f)
        assertEquals(3, LayerChoice.shown(3.4f, 10))
        assertEquals(9, LayerChoice.shown(50f, 10))
        assertEquals(0, LayerChoice.shown(null, 0))
        assertEquals(0, LayerChoice.shown(3f, 1))
        assertEquals(0f, LayerChoice.position(80f, 1), 0f)
        assertEquals(9f, LayerChoice.position(80f, 10), 0f)
    }
}
