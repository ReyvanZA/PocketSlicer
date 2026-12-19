package io.github.reyvanza.pocketslicer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickSettingsTest {
    /** The built-in profile's values (Rey's Ender 3 Pro project, test-corpus/orca/ender3pro_profile.3mf). */
    private val ender = mapOf(
        "layer_height" to "0.2",
        "min_layer_height" to "0.12",
        "max_layer_height" to "0.32",
        "nozzle_diameter" to "0.6",
        "line_width" to "0.65",
        "outer_wall_line_width" to "0.65",
        "inner_wall_line_width" to "0.65",
        "wall_loops" to "3",
        "enable_support" to "1",
        "support_type" to "normal(auto)",
        "support_style" to "default",
        "support_on_build_plate_only" to "0",
    )
    private val p = ProfileBasics.from(ender)

    @Test
    fun readsTheBuiltInProfile() {
        assertEquals(
            ProfileBasics(0.2, 0.12, 0.32, 3, 0.65, 0.65, SupportChoice.NORMAL, false, checked = mapOf("layer_height" to "0.2")),
            p,
        )
    }

    @Test
    fun readsListsPercentagesAndAutomaticWidths() {
        val b = ProfileBasics.from(
            ender + mapOf(
                "nozzle_diameter" to "0.4,0.4",
                "min_layer_height" to "0",
                "max_layer_height" to "0",
                "line_width" to "0",
                "outer_wall_line_width" to "105%",
                "inner_wall_line_width" to "0",
                "enable_support" to "0",
                "support_type" to "tree(auto)",
            ),
        )
        assertEquals(0.07, b.minLayerHeight, 1e-9)
        assertEquals(0.3, b.maxLayerHeight, 1e-9) // 75% of the nozzle
        assertEquals(0.42, b.outerWallWidth, 1e-9)
        assertEquals(0.42, b.innerWallWidth, 1e-9) // automatic: about the nozzle
        assertEquals(SupportChoice.OFF, b.support)
        assertEquals(SupportChoice.TREE, ProfileBasics.from(ender + ("support_type" to "tree(manual)")).support)
        // The profile's own height is always in range, even outside the printer's limits.
        assertEquals(0.4, ProfileBasics.from(ender + ("layer_height" to "0.4")).maxLayerHeight, 1e-9)
    }

    @Test
    fun missingValuesAreAnError() {
        assertThrows(IllegalArgumentException::class.java) { ProfileBasics.from(ender - "wall_loops") }
        assertThrows(IllegalArgumentException::class.java) { ProfileBasics.from(ender + ("layer_height" to "")) }
        assertThrows(IllegalArgumentException::class.java) { ProfileBasics.from(ender + ("nozzle_diameter" to "0")) }
    }

    @Test
    fun untouchedSettingsSendNothing() {
        val q = QuickSettings()
        assertEquals(emptyMap<String, String>(), q.overrides(p))
        assertFalse(q.isChanged(p))
        // Choosing the profile's own values is no change either.
        assertEquals(emptyMap<String, String>(), QuickSettings(0.2, 3, SupportChoice.NORMAL, false).overrides(p))
    }

    @Test
    fun changesBecomeOrcaOverrides() {
        assertEquals(
            mapOf("layer_height" to "0.28", "wall_loops" to "2", "enable_support" to "1", "support_type" to "tree(auto)"),
            QuickSettings(layerHeight = 0.28, walls = 2, support = SupportChoice.TREE).overrides(p),
        )
        assertEquals(mapOf("enable_support" to "0"), QuickSettings(support = SupportChoice.OFF).overrides(p))
        assertEquals(mapOf("support_on_build_plate_only" to "1"), QuickSettings(buildPlateOnly = true).overrides(p))
        // With supports off, "build plate only" means nothing and is not sent.
        assertEquals(
            mapOf("enable_support" to "0"),
            QuickSettings(support = SupportChoice.OFF, buildPlateOnly = true).overrides(p),
        )
        // Turning supports on from a profile without them.
        val off = p.copy(support = SupportChoice.OFF)
        assertEquals(
            mapOf("enable_support" to "1", "support_type" to "normal(auto)"),
            QuickSettings(support = SupportChoice.NORMAL).overrides(off),
        )
    }

    @Test
    fun aSupportStyleOfTheOtherFamilyIsReset() {
        val snug = ProfileBasics.from(ender + ("support_style" to "snug"))
        assertEquals("snug", snug.supportStyle)
        assertEquals(
            mapOf("enable_support" to "1", "support_type" to "tree(auto)", "support_style" to "default"),
            QuickSettings(support = SupportChoice.TREE).overrides(snug),
        )
        // Off keeps the style; Normal is the profile's own choice, so nothing is sent.
        assertEquals(mapOf("enable_support" to "0"), QuickSettings(support = SupportChoice.OFF).overrides(snug))
        val hybrid = ProfileBasics.from(ender + mapOf("support_type" to "tree(auto)", "support_style" to "tree_hybrid"))
        assertEquals(
            mapOf("enable_support" to "1", "support_type" to "normal(auto)", "support_style" to "default"),
            QuickSettings(support = SupportChoice.NORMAL).overrides(hybrid),
        )
        // A style that fits both, or the new family, stays.
        assertEquals(
            mapOf("enable_support" to "1", "support_type" to "tree(auto)"),
            QuickSettings(support = SupportChoice.TREE).overrides(p),
        )
        val offWithOrganic = ProfileBasics.from(
            ender + mapOf("enable_support" to "0", "support_type" to "normal(auto)", "support_style" to "organic"),
        )
        assertEquals(
            mapOf("enable_support" to "1", "support_type" to "tree(auto)"),
            QuickSettings(support = SupportChoice.TREE).overrides(offWithOrganic),
        )
    }

    @Test
    fun layerChoicesStayWithinThePrintersLimits() {
        assertEquals(listOf(0.12, 0.16, 0.2, 0.24, 0.28, 0.32), QuickSettings.layerChoices(p))
        // The profile's own odd value is offered too, once.
        assertEquals(
            listOf(0.12, 0.15, 0.16, 0.2, 0.24, 0.28, 0.32),
            QuickSettings.layerChoices(p.copy(layerHeight = 0.15)),
        )
        // A value a rounding error away from a standard step is not listed twice.
        assertEquals(6, QuickSettings.layerChoices(p.copy(layerHeight = 0.2000000001)).size)
    }

    @Test
    fun wallThicknessAndSummary() {
        assertEquals(1.95, QuickSettings().wallThickness(p), 1e-9)
        assertEquals(0.65, QuickSettings(walls = 1).wallThickness(p), 1e-9)
        assertEquals(1.25, QuickSettings(walls = 2).wallThickness(p.copy(outerWallWidth = 0.6)), 1e-9)
        assertEquals("0.2 mm layers, 3 walls, normal supports", QuickSettings().summary(p))
        assertEquals(
            "0.28 mm layers, 1 wall, tree supports from the build plate",
            QuickSettings(0.28, 1, SupportChoice.TREE, true).summary(p),
        )
        assertEquals("0.2 mm layers, 3 walls, no supports", QuickSettings(support = SupportChoice.OFF, buildPlateOnly = true).summary(p))
    }

    @Test
    fun heightsPrintShort() {
        assertEquals("0.2", QuickSettings.mm(0.2))
        assertEquals("0.28", QuickSettings.mm(0.28))
        assertEquals("0.125", QuickSettings.mm(0.125))
        assertEquals("0.3", QuickSettings.mm(0.30000000000000004))
        assertEquals("1", QuickSettings.mm(1.0))
        assertTrue(QuickSettings.same(0.1 + 0.2, 0.3))
    }

    @Test
    fun denseSupportSpacingIsOpenedUpSoTreesAreNotSolid() {
        val dense = ProfileBasics.from(ender + ("support_base_pattern_spacing" to "0.2"))
        assertEquals(0.2, dense.supportSpacing!!, 1e-9)
        val tree = QuickSettings(support = SupportChoice.TREE).overrides(dense)
        assertEquals("2.5", tree["support_base_pattern_spacing"])
        // The profile's supports are solid as well, so a profile with supports on is fixed too.
        val on = ProfileBasics.from(ender + ("support_base_pattern_spacing" to "0.2"))
        assertEquals("2.5", QuickSettings().overrides(on)["support_base_pattern_spacing"])
    }

    @Test
    fun spacingEdgeCases() {
        for (v in listOf("0", "0.65", "0.2,0.2")) {
            val b = ProfileBasics.from(ender + ("support_base_pattern_spacing" to v))
            assertEquals(v, "2.5", QuickSettings(support = SupportChoice.TREE).overrides(b)["support_base_pattern_spacing"])
        }
        assertEquals(null, ProfileBasics.from(ender + ("support_base_pattern_spacing" to "abc")).supportSpacing)
        val one = ProfileBasics.from(ender + ("support_base_pattern_spacing" to "1"))
        assertFalse("support_base_pattern_spacing" in QuickSettings(support = SupportChoice.TREE).overrides(one))
    }

    @Test
    fun sparseOrMissingSupportSpacingIsLeftAlone() {
        val sparse = ProfileBasics.from(ender + ("support_base_pattern_spacing" to "2.5"))
        assertFalse("support_base_pattern_spacing" in QuickSettings(support = SupportChoice.TREE).overrides(sparse))
        assertFalse("support_base_pattern_spacing" in QuickSettings(support = SupportChoice.TREE).overrides(p))
        val dense = ProfileBasics.from(ender + ("support_base_pattern_spacing" to "0.2"))
        assertFalse("support_base_pattern_spacing" in QuickSettings(support = SupportChoice.OFF).overrides(dense))
    }
}
