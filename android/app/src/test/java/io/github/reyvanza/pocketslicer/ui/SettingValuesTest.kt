package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.SettingDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingValuesTest {
    private fun def(type: String, min: Double? = null, max: Double? = null) = SettingDef("k", "K", "C", type = type, min = min, max = max)

    @Test
    fun checksNumbersAndLimits() {
        assertNull(SettingValues.check(def("int", 0.0), "3"))
        assertEquals("Whole number", SettingValues.check(def("int"), "3.5"))
        assertEquals("At least 0", SettingValues.check(def("int", 0.0), "-1"))
        assertNull(SettingValues.check(def("float", max = 1.0), "0,5"))
        assertEquals("At most 1", SettingValues.check(def("float", max = 1.0), "2"))
        assertEquals("Number", SettingValues.check(def("float"), "NaN"))
        assertNull(SettingValues.check(def("percent"), "15%"))
        assertNull(SettingValues.check(def("float_or_percent"), "0.4"))
        assertEquals("One line", SettingValues.check(def("string"), "a\nb"))
        assertNull(SettingValues.check(def("string"), "anything"))
    }

    @Test
    fun normalisesForOrcaSlicer() {
        assertEquals("0.5", SettingValues.normalized(def("float"), " 0,5 "))
        assertEquals("15%", SettingValues.normalized(def("percent"), "15"))
        assertEquals("15%", SettingValues.normalized(def("percent"), "15%"))
        assertEquals("50%", SettingValues.normalized(def("float_or_percent"), "50%"))
    }

    @Test
    fun showsTheFirstFilamentsValue() {
        assertEquals("220", SettingValues.first(def("int"), "220,230"))
        assertEquals("a,b", SettingValues.first(def("string"), "a,b"))
    }
}
