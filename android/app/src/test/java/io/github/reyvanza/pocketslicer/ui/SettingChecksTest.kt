package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.SettingDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingChecksTest {
    @Test
    fun goodValuesRaiseNothing() {
        val ok = mapOf(
            "layer_height" to "0.2", "initial_layer_print_height" to "0.3", "brim_width" to "5",
            "brim_type" to "outer_only", "nozzle_temperature" to "210,210", "sparse_infill_anchor" to "400%",
        )
        assertEquals(emptyList<SettingChecks.Issue>(), SettingChecks.check(ok))
    }

    @Test
    fun badNumbersAreErrorsThatNameTheSetting() {
        val issues = SettingChecks.check(mapOf("layer_height" to "-5", "brim_width" to "1e308", "initial_layer_print_height" to "abc"))
        assertEquals(3, issues.size)
        assertTrue(issues.all { it.error })
        val byKey = issues.associateBy { it.key }
        assertTrue(byKey.getValue("layer_height").text.startsWith("Layer height is -5. It must be 0.01 to 10 mm"))
        assertTrue(byKey.getValue("brim_width").text.startsWith("Brim width is 1e308. It is not a usable number"))
        assertTrue(byKey.getValue("initial_layer_print_height").text.startsWith("First layer height is abc"))
    }

    @Test
    fun nonsenseThatSlicesIsAWarning() {
        val issues = SettingChecks.check(
            mapOf("nozzle_temperature" to "0", "brim_type" to "outer_only", "brim_width" to "0", "sparse_infill_anchor" to "-1"),
        )
        assertEquals(setOf("nozzle_temperature", "brim_width", "sparse_infill_anchor"), issues.map { it.key }.toSet())
        assertTrue(issues.none { it.error })
    }

    @Test
    fun brimWidthZeroIsFineWithoutABrim() {
        assertEquals(emptyList<SettingChecks.Issue>(), SettingChecks.check(mapOf("brim_type" to "no_brim", "brim_width" to "0")))
        assertEquals(emptyList<SettingChecks.Issue>(), SettingChecks.check(mapOf("brim_width" to "0")))
    }

    @Test
    fun theAdvancedFieldRejectsTheSameValues() {
        val first = SettingDef("initial_layer_print_height", "First layer height", "Quality", type = "float")
        assertEquals("At most 10", SettingValues.check(first, "1e308"))
        assertEquals("At least 0.01", SettingValues.check(first, "0"))
        assertNull(SettingValues.check(first, "0.3"))
        val other = SettingDef("whatever", "W", "C", type = "float")
        assertEquals("Too large", SettingValues.check(other, "1e308"))
        assertNull(SettingValues.check(other, "5000"))
        assertFalse(SettingChecks.KEYS.isEmpty())
    }
}
