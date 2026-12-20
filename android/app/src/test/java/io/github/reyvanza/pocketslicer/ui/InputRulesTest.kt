package io.github.reyvanza.pocketslicer.ui

import androidx.compose.ui.text.input.KeyboardType
import io.github.reyvanza.pocketslicer.engine.SettingDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputRulesTest {
    private fun def(type: String, key: String = "k", min: Double? = null) = SettingDef(key, "K", "C", type = type, min = min)

    @Test
    fun wholeNumbersDropEverythingButDigits() {
        assertEquals("205", InputRules.setting(def("int", min = 0.0), "2a0.5"))
        assertEquals("-5", InputRules.setting(def("int"), "-5"))
        assertEquals("5", InputRules.setting(def("int", min = 0.0), "-5"))
        assertEquals("5", InputRules.setting(def("int"), "5-"))
    }

    @Test
    fun decimalsKeepOneSeparator() {
        assertEquals("0.2", InputRules.setting(def("float", min = 0.0), "0.2"))
        assertEquals("0,2", InputRules.setting(def("float", min = 0.0), "0,2"))
        assertEquals("1.25", InputRules.setting(def("float", min = 0.0), "1.2.5"))
        assertEquals("12", InputRules.setting(def("float", min = 0.0), "1e2"))
    }

    @Test
    fun percentSignOnlyAtTheEndOfPercentTypes() {
        assertEquals("15%", InputRules.setting(def("percent", min = 0.0), "15%"))
        assertEquals("15%", InputRules.setting(def("percent", min = 0.0), "15%%7"))
        assertEquals("15", InputRules.setting(def("float", min = 0.0), "15%"))
        assertEquals("", InputRules.setting(def("percent", min = 0.0), "%"))
    }

    @Test
    fun negativeOnlyWhereTheRangeAllowsIt() {
        assertTrue(InputRules.allowsNegative(def("float")))
        assertTrue(InputRules.allowsNegative(def("float", min = -5.0)))
        assertFalse(InputRules.allowsNegative(def("float", min = 0.0)))
        assertFalse(InputRules.allowsNegative(def("float", key = "layer_height")))
        assertEquals("10", InputRules.setting(def("float", key = "nozzle_temperature"), "-10"))
    }

    @Test
    fun numbersAreCappedInLength() {
        assertEquals(InputRules.NUMBER_MAX_CHARS, InputRules.setting(def("int", min = 0.0), "9".repeat(100)).length)
        assertEquals(InputRules.SCALE_MAX_CHARS, InputRules.scale("1".repeat(100)).length)
    }

    @Test
    fun scaleTakesDigitsAndOneSeparator() {
        assertEquals("102.5", InputRules.scale("10x2.5"))
        assertEquals("100", InputRules.scale("-100%"))
    }

    @Test
    fun textSettingsAreOneLine() {
        assertEquals("ab", InputRules.setting(def("string"), "a\nb"))
        assertEquals("a b", InputRules.setting(def("string"), "a b"))
        assertEquals(InputRules.SETTING_TEXT_MAX_CHARS, InputRules.setting(def("string"), "x".repeat(2000)).length)
    }

    @Test
    fun keyboardMatchesTheSettingType() {
        assertEquals(KeyboardType.Number, InputRules.keyboard(def("int")))
        assertEquals(KeyboardType.Decimal, InputRules.keyboard(def("float")))
        assertEquals(KeyboardType.Decimal, InputRules.keyboard(def("percent")))
        assertEquals(KeyboardType.Text, InputRules.keyboard(def("float_or_percent")))
        assertEquals(KeyboardType.Text, InputRules.keyboard(def("string")))
        assertTrue(InputRules.isNumeric(def("int")))
        assertFalse(InputRules.isNumeric(def("string")))
    }

    @Test
    fun addressKeyAndUrlLoseWhitespaceAndLineBreaks() {
        assertEquals("192.168.1.50:7125", InputRules.address(" 192.168.1.50 :7125\n"))
        assertEquals("abc123", InputRules.apiKey("abc 123\r\n"))
        assertEquals("http://a/b", InputRules.url("http://a/ b\t"))
        assertEquals(InputRules.URL_MAX_CHARS, InputRules.url("a".repeat(5000)).length)
        assertEquals(InputRules.ADDRESS_MAX_CHARS, InputRules.address("a".repeat(500)).length)
        assertEquals(InputRules.API_KEY_MAX_CHARS, InputRules.apiKey("k".repeat(500)).length)
    }

    @Test
    fun namesAndSearchKeepSpacesButNotControlCharacters() {
        assertEquals("My profile", InputRules.name("My\n profile"))
        assertEquals(InputRules.NAME_MAX_CHARS, InputRules.name("n".repeat(200)).length)
        assertEquals("layer height", InputRules.search("layer\u0007 height"))
        assertEquals(InputRules.SEARCH_MAX_CHARS, InputRules.search("s".repeat(200)).length)
    }
}
