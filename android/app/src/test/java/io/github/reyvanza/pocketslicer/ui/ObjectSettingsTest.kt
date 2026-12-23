package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.ObjectSetting
import io.github.reyvanza.pocketslicer.engine.ObjectSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ObjectSettingsTest {
    private val settings = listOf(
        ObjectSetting("wide walls", ObjectSetting.OBJECT, "", "outer_wall_line_width", "0.8", 0),
        ObjectSetting("tower", ObjectSetting.PART, "tower", "inner_wall_line_width", "0.7", 1),
        ObjectSetting("tower", ObjectSetting.MODIFIER, "wide infill", "sparse_infill_line_width", "0.9", 1),
        ObjectSetting("tower", ObjectSetting.HEIGHT_RANGE, "20 to 30 mm", "layer_height", "0.16", 1),
    )

    private fun obj(name: String, index: Int) = ObjectSummary(name, 20.0, 20.0, 20.0, index = index)

    @Test
    fun settingsAreGroupedByObjectInTheOrderOfTheFile() {
        val groups = ObjectSettings.groups(settings)
        assertEquals(listOf("wide walls", "tower"), groups.map { it.objectName })
        assertEquals(listOf(0, 1), groups.map { it.objectIndex })
        assertEquals(listOf(ObjectSettings.Line(ObjectSetting.OBJECT, "", "outer_wall_line_width", "0.8")), groups[0].lines)
        assertEquals(listOf("inner_wall_line_width", "sparse_infill_line_width", "layer_height"), groups[1].lines.map { it.key })
        assertEquals(listOf("tower", "wide infill", "20 to 30 mm"), groups[1].lines.map { it.name })
        assertEquals(emptyList<ObjectSettings.Group>(), ObjectSettings.groups(emptyList()))
    }

    @Test
    fun onlyTheSettingsOfTheObjectsOnTheChosenPlateAreShown() {
        assertEquals(settings, ObjectSettings.onPlate(settings, listOf(obj("wide walls", 0), obj("tower", 1))))
        assertEquals(settings.drop(1), ObjectSettings.onPlate(settings, listOf(obj("tower", 1), obj("other", 2))))
        assertEquals(settings.take(1), ObjectSettings.onPlate(settings, listOf(obj("wide walls", 0))))
        assertEquals(emptyList<ObjectSetting>(), ObjectSettings.onPlate(settings, listOf(obj("cube", 5))))
        assertEquals(emptyList<ObjectSetting>(), ObjectSettings.onPlate(settings, emptyList()))
    }

    @Test
    fun twoObjectsOfOneNameAreToldApartByTheirPlaceInTheModel() {
        // A copy made on the desktop is an object of its own with the same name.
        val twins = listOf(
            ObjectSetting("twin", ObjectSetting.OBJECT, "", "layer_height", "0.12", 2),
            ObjectSetting("twin", ObjectSetting.OBJECT, "", "wall_loops", "5", 4),
        )
        // The plate with the twin that has no settings, and with only one of the two that have some.
        assertEquals(emptyList<ObjectSetting>(), ObjectSettings.onPlate(twins, listOf(obj("twin", 1))))
        assertEquals(twins.take(1), ObjectSettings.onPlate(twins, listOf(obj("twin", 1), obj("twin", 2))))
        val groups = ObjectSettings.groups(twins)
        assertEquals(listOf(2, 4), groups.map { it.objectIndex })
        assertEquals(listOf(listOf("layer_height"), listOf("wall_loops")), groups.map { g -> g.lines.map { it.key } })
        assertEquals(
            listOf("twin" to listOf(ObjectSettings.Quick.LAYER_HEIGHT), "twin" to listOf(ObjectSettings.Quick.WALLS)),
            ObjectSettings.keptQuick(twins),
        )
        assertEquals(emptyList<Pair<String, List<ObjectSettings.Quick>>>(), ObjectSettings.keptQuick(ObjectSettings.onPlate(twins, listOf(obj("twin", 1)))))
    }

    @Test
    fun anObjectThatKeepsAQuickSettingIsNamedOnceWithEachOfThem() {
        assertEquals(listOf("tower" to listOf(ObjectSettings.Quick.LAYER_HEIGHT)), ObjectSettings.keptQuick(settings))
        val more = settings + listOf(
            ObjectSetting("wide walls", ObjectSetting.OBJECT, "", "wall_loops", "5", 0),
            ObjectSetting("wide walls", ObjectSetting.OBJECT, "", "enable_support", "1", 0),
            ObjectSetting("wide walls", ObjectSetting.OBJECT, "", "support_type", "tree(auto)", 0),
            ObjectSetting("tower", ObjectSetting.OBJECT, "", "layer_height", "0.12", 1),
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
        val ownedByTheProject = setOf("print_sequence")
        assertEquals(ProfileBasics.OWNED_KEYS - ownedByTheProject, ObjectSettings.Quick.entries.flatMap { it.keys }.toSet())
        assertTrue(ownedByTheProject.all { it in ProfileBasics.OWNED_KEYS })
    }

    @Test
    fun theModelCardIsMarkedForWhatWasLeftOutNotForWhatIsUsed() {
        val used = EngineMessage(EngineMessage.Severity.INFO, "Own settings of \"tower\" are used: 4 settings")
        assertEquals(false, ModelNotices.needAttention(emptyList()))
        assertEquals(false, ModelNotices.needAttention(listOf(used)))
        assertEquals(true, ModelNotices.needAttention(listOf(used, EngineMessage(EngineMessage.Severity.WARNING, "Plate settings ignored"))))
        // The card opens by itself only for a model that could not be read, not when its slice is refused.
        val error = EngineMessage(EngineMessage.Severity.ERROR, "The STEP file could not be read")
        assertEquals(true, ModelNotices.unreadable(wasRead = false, listOf(used, error)))
        assertEquals(false, ModelNotices.unreadable(wasRead = true, listOf(used, error)))
        assertEquals(false, ModelNotices.unreadable(wasRead = false, listOf(used)))
        assertEquals(false, ModelNotices.unreadable(wasRead = false, emptyList()))
    }

    @Test
    fun aKeyIsShownInWords() {
        assertEquals("outer wall line width", ObjectSettings.words("outer_wall_line_width"))
        assertEquals("layer height", ObjectSettings.words("layer_height"))
        assertEquals("", ObjectSettings.words(""))
    }

    @Test
    fun aHeightRangeIsSplitIntoItsEndsSoThatTheWordsBetweenThemCanBeTranslated() {
        assertEquals("20" to "30 mm", ObjectSettings.rangeEnds("20 to 30 mm"))
        assertEquals("0.2" to "1.4 mm", ObjectSettings.rangeEnds("0.2 to 1.4 mm"))
        assertEquals(null, ObjectSettings.rangeEnds("a part"))
    }
}
