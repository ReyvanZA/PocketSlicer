package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.ObjectSetting
import org.junit.Assert.assertEquals
import org.junit.Test

class ObjectSettingsTest {
    private val settings = listOf(
        ObjectSetting("wide walls", ObjectSetting.OBJECT, "", "outer_wall_line_width", "0.8"),
        ObjectSetting("tower", ObjectSetting.PART, "tower", "inner_wall_line_width", "0.7"),
        ObjectSetting("tower", ObjectSetting.MODIFIER, "wide infill", "sparse_infill_line_width", "0.9"),
        ObjectSetting("tower", ObjectSetting.HEIGHT_RANGE, "20 to 30 mm", "layer_height", "0.16"),
    )

    @Test
    fun settingsAreGroupedByObjectInTheOrderOfTheFile() {
        val groups = ObjectSettings.groups(settings)
        assertEquals(listOf("wide walls", "tower"), groups.map { it.objectName })
        assertEquals(listOf(ObjectSettings.Line(ObjectSetting.OBJECT, "", "outer_wall_line_width", "0.8")), groups[0].lines)
        assertEquals(listOf("inner_wall_line_width", "sparse_infill_line_width", "layer_height"), groups[1].lines.map { it.key })
        assertEquals(listOf("tower", "wide infill", "20 to 30 mm"), groups[1].lines.map { it.name })
        assertEquals(emptyList<ObjectSettings.Group>(), ObjectSettings.groups(emptyList()))
    }

    @Test
    fun aProjectWithSeveralPlatesShowsOnlyTheSettingsOfTheChosenPlate() {
        assertEquals(settings, ObjectSettings.onPlate(settings, listOf("tower"), 1))
        assertEquals(settings, ObjectSettings.onPlate(settings, emptyList(), 0))
        assertEquals(settings.drop(1), ObjectSettings.onPlate(settings, listOf("tower", "other"), 2))
        assertEquals(settings.take(1), ObjectSettings.onPlate(settings, listOf("wide walls"), 2))
        assertEquals(emptyList<ObjectSetting>(), ObjectSettings.onPlate(settings, listOf("cube"), 2))
    }

    @Test
    fun anObjectThatKeepsAQuickSettingIsNamedOnceWithEachOfThem() {
        assertEquals(listOf("tower" to listOf(ObjectSettings.Quick.LAYER_HEIGHT)), ObjectSettings.keptQuick(settings))
        val more = settings + listOf(
            ObjectSetting("wide walls", ObjectSetting.OBJECT, "", "wall_loops", "5"),
            ObjectSetting("wide walls", ObjectSetting.OBJECT, "", "enable_support", "1"),
            ObjectSetting("wide walls", ObjectSetting.PART, "wide walls", "support_type", "tree(auto)"),
            ObjectSetting("tower", ObjectSetting.OBJECT, "", "layer_height", "0.12"),
        )
        assertEquals(
            listOf(
                "wide walls" to listOf(ObjectSettings.Quick.WALLS, ObjectSettings.Quick.SUPPORTS),
                "tower" to listOf(ObjectSettings.Quick.LAYER_HEIGHT),
            ),
            ObjectSettings.keptQuick(more),
        )
        assertEquals(emptyList<Pair<String, List<ObjectSettings.Quick>>>(), ObjectSettings.keptQuick(settings.take(3)))
    }

    @Test
    fun theQuickSettingsCoverTheKeysTheSliceScreenOwns() {
        assertEquals(ProfileBasics.OWNED_KEYS, ObjectSettings.Quick.entries.flatMap { it.keys }.toSet())
    }

    @Test
    fun theModelCardIsMarkedForWhatWasLeftOutNotForWhatIsUsed() {
        val used = EngineMessage(EngineMessage.Severity.INFO, "Own settings of \"tower\" are used: 4 settings")
        assertEquals(false, ModelNotices.needAttention(emptyList()))
        assertEquals(false, ModelNotices.needAttention(listOf(used)))
        assertEquals(true, ModelNotices.needAttention(listOf(used, EngineMessage(EngineMessage.Severity.WARNING, "Plate settings ignored"))))
        assertEquals(true, ModelNotices.needAttention(listOf(EngineMessage(EngineMessage.Severity.ERROR, "Does not fit"))))
    }

    @Test
    fun aKeyIsShownInWords() {
        assertEquals("outer wall line width", ObjectSettings.words("outer_wall_line_width"))
        assertEquals("layer height", ObjectSettings.words("layer_height"))
        assertEquals("", ObjectSettings.words(""))
    }
}
