package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.ModelEdit
import io.github.reyvanza.pocketslicer.engine.ObjectSetting
import io.github.reyvanza.pocketslicer.engine.ObjectSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ObjectEditsTest {
    private val basics = ProfileBasics.from(
        mapOf(
            "layer_height" to "0.2", "min_layer_height" to "0.12", "max_layer_height" to "0.32", "nozzle_diameter" to "0.6",
            "line_width" to "0.65", "wall_loops" to "3", "enable_support" to "0", "support_type" to "normal(auto)",
            "sparse_infill_density" to "20%",
        ),
    )
    private val objects = listOf(ObjectSummary("base", 10.0, 10.0, 10.0, index = 4), ObjectSummary("tower", 10.0, 10.0, 30.0, index = 7))

    @Test
    fun theProfileThenTheProjectThenTheEditsDecideWhatAnObjectStandsAt() {
        val own = listOf(
            ObjectSetting("tower", ObjectSetting.OBJECT, "", "layer_height", "0.12", 7),
            ObjectSetting("tower", ObjectSetting.OBJECT, "", "enable_support", "1", 7),
            ObjectSetting("tower", ObjectSetting.OBJECT, "", "support_type", "tree(auto)", 7),
            ObjectSetting("tower", ObjectSetting.HEIGHT_RANGE, "2 to 6 mm", "layer_height", "0.28", 7),
            ObjectSetting("base", ObjectSetting.OBJECT, "", "sparse_infill_density", "35%", 4),
        )
        val plain = ObjectEdits.current(basics, QuickSettings(), emptyList(), objects, 0, emptyList())
        assertEquals(ObjectEdits.Values(0.2, 3, 20.0, SupportChoice.OFF), plain)
        assertEquals(ObjectEdits.Values(0.2, 3, 35.0, SupportChoice.OFF), ObjectEdits.current(basics, QuickSettings(), own, objects, 0, emptyList()))
        assertEquals(ObjectEdits.Values(0.12, 3, 20.0, SupportChoice.TREE), ObjectEdits.current(basics, QuickSettings(), own, objects, 1, emptyList()))
        val edits = listOf<ModelEdit>(
            ModelEdit.Rotate(1, 0, 15.0),
            ModelEdit.SetObject(1, ModelEdit.Knob.WALLS, 5.0),
            ModelEdit.SetObject(1, ModelEdit.Knob.SUPPORTS, 1.0),
        )
        assertEquals(ObjectEdits.Values(0.12, 5, 20.0, SupportChoice.NORMAL), ObjectEdits.current(basics, QuickSettings(), own, objects, 1, edits))
        assertEquals(plain, ObjectEdits.current(basics, QuickSettings(), emptyList(), objects, 0, edits))
    }

    @Test
    fun theSliceScreensChoicesAreTheStartOfEveryObject() {
        val quick = QuickSettings(layerHeight = 0.28, walls = 2, support = SupportChoice.TREE)
        assertEquals(ObjectEdits.Values(0.28, 2, 20.0, SupportChoice.TREE), ObjectEdits.current(basics, quick, emptyList(), objects, 1, emptyList()))
    }

    @Test
    fun onlyWhatDiffersBecomesAnEdit() {
        val from = ObjectEdits.Values(0.2, 3, 20.0, SupportChoice.OFF)
        assertEquals(emptyList<ModelEdit>(), ObjectEdits.changes(1, from, from))
        val to = from.copy(layerHeight = 0.12, supports = SupportChoice.TREE)
        assertEquals(
            listOf<ModelEdit>(
                ModelEdit.SetObject(1, ModelEdit.Knob.LAYER_HEIGHT, 0.12),
                ModelEdit.SetObject(1, ModelEdit.Knob.SUPPORTS, 2.0),
            ),
            ObjectEdits.changes(1, from, to),
        )
        assertTrue(ObjectEdits.changes(0, from, from.copy(walls = 4, infill = 50.0)).all { ModelEdit.valid(it) })
    }

    @Test
    fun theObjectsEditedHereAreFoundByTheirPlaceOnThePlate() {
        val edits = listOf<ModelEdit>(ModelEdit.SetObject(1, ModelEdit.Knob.WALLS, 4.0), ModelEdit.Move(0, 0, 1.0, 1.0), ModelEdit.SetObject(1, ModelEdit.Knob.INFILL, 5.0))
        assertEquals(setOf(1), ObjectEdits.edited(edits))
    }

    @Test
    fun theProfilesInfillIsReadWithOrWithoutPercentAndKeepsADefault() {
        assertEquals(20.0, basics.infill, 0.0)
        assertEquals(ProfileBasics.DEFAULT_INFILL, ProfileBasics.from(mapOf("layer_height" to "0.2", "min_layer_height" to "0.08", "max_layer_height" to "0.3", "nozzle_diameter" to "0.4", "wall_loops" to "2")).infill, 0.0)
        assertEquals(12.5, ProfileBasics.from(mapOf("layer_height" to "0.2", "min_layer_height" to "0.08", "max_layer_height" to "0.3", "nozzle_diameter" to "0.4", "wall_loops" to "2", "sparse_infill_density" to "12.5")).infill, 0.0)
    }
}
