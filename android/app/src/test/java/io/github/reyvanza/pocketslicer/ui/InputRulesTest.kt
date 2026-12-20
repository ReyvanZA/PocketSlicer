package io.github.reyvanza.pocketslicer.ui

import androidx.compose.ui.text.input.KeyboardType
import io.github.reyvanza.pocketslicer.engine.SettingDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputRulesTest {
    private fun def(type: String, key: String = "k", min: Double? = null) = SettingDef(key, "K", "C", type = type, min = min)
    private val nonNegative = 0.0

    @Test
    fun wholeNumbersTakeOnlyDigits() {
        assertEquals("205", InputRules.setting(def("int", min = nonNegative), "205", "20"))
        assertEquals("20", InputRules.setting(def("int", min = nonNegative), "20.5", "20"))
        assertEquals("20", InputRules.setting(def("int", min = nonNegative), "20a", "20"))
        assertEquals("-5", InputRules.setting(def("int"), "-5", ""))
        assertEquals("5", InputRules.setting(def("int", min = nonNegative), "-5", "5"))
        assertEquals("5", InputRules.setting(def("int"), "5-", "5"))
    }

    @Test
    fun aPasteWithForeignCharactersIsRejectedNotRewritten() {
        assertEquals("0.2", InputRules.setting(def("float", min = nonNegative), "1e-5", "0.2"))
        assertEquals("0.2", InputRules.setting(def("float", min = nonNegative), "+5", "0.2"))
        assertEquals("0.2", InputRules.setting(def("float", min = nonNegative), "1 000", "0.2"))
    }

    @Test
    fun decimalsKeepOneSeparator() {
        assertEquals("0.2", InputRules.setting(def("float", min = nonNegative), "0.2", ""))
        assertEquals("0,2", InputRules.setting(def("float", min = nonNegative), "0,2", ""))
        assertEquals("1.2", InputRules.setting(def("float", min = nonNegative), "1.2.", "1.2"))
    }

    @Test
    fun percentSignOnlyAfterADigitAtTheEndOfPercentTypes() {
        assertEquals("15%", InputRules.setting(def("percent", min = nonNegative), "15%", "15"))
        assertEquals("15%", InputRules.setting(def("percent", min = nonNegative), "15%%", "15%"))
        assertEquals("15%", InputRules.setting(def("percent", min = nonNegative), "15%7", "15%"))
        assertEquals("", InputRules.setting(def("percent", min = nonNegative), "%", ""))
        assertEquals("-", InputRules.setting(def("percent"), "-", ""))
        assertEquals("-", InputRules.setting(def("percent"), "-%", "-"))
        assertEquals("15", InputRules.setting(def("float", min = nonNegative), "15%", "15"))
        assertEquals("15%", InputRules.setting(def("float_or_percent", min = nonNegative), "15%", "15"))
    }

    @Test
    fun negativeOnlyWhereTheRangeAllowsIt() {
        assertTrue(InputRules.allowsNegative(def("float")))
        assertTrue(InputRules.allowsNegative(def("float", min = -5.0)))
        assertFalse(InputRules.allowsNegative(def("float", min = nonNegative)))
        assertFalse(InputRules.allowsNegative(def("float", key = "layer_height")))
        assertEquals("1", InputRules.setting(def("float", key = "nozzle_temperature"), "-10", "1"))
    }

    @Test
    fun overLongInputKeepsThePreviousText() {
        val full = "9".repeat(InputRules.NUMBER_MAX_CHARS)
        assertEquals(full, InputRules.setting(def("int", min = nonNegative), full, ""))
        assertEquals(full, InputRules.setting(def("int", min = nonNegative), full + "9", full))
        assertEquals("100", InputRules.scale("1".repeat(50), "100"))
        assertEquals("100", InputRules.address("a".repeat(InputRules.ADDRESS_MAX_CHARS + 1), "100"))
        assertEquals("k", InputRules.apiKey("k".repeat(InputRules.API_KEY_MAX_CHARS + 1), "k"))
        assertEquals("u", InputRules.url("a".repeat(InputRules.URL_MAX_CHARS + 1), "u"))
        assertEquals("n", InputRules.name("n".repeat(InputRules.NAME_MAX_CHARS + 1), "n"))
        assertEquals("s", InputRules.search("s".repeat(InputRules.SEARCH_MAX_CHARS + 1), "s"))
        assertEquals("t", InputRules.setting(def("string"), "x".repeat(InputRules.SETTING_TEXT_MAX_CHARS + 1), "t"))
    }

    @Test
    fun scaleTakesDigitsAndOneSeparator() {
        assertEquals("102.5", InputRules.scale("102.5", "102."))
        assertEquals("100", InputRules.scale("-100", "100"))
        assertEquals("100", InputRules.scale("100%", "100"))
    }

    @Test
    fun textSettingsAreOneLine() {
        assertEquals("ab", InputRules.setting(def("string"), "a\nb", ""))
        assertEquals("a b", InputRules.setting(def("string"), "a b", ""))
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
        assertEquals("192.168.1.50:7125", InputRules.address(" 192.168.1.50 :7125\n", ""))
        assertEquals("abc123", InputRules.apiKey("abc 123\r\n", ""))
        assertEquals("http://a/b", InputRules.url("http://a/ b\t", ""))
    }

    @Test
    fun namesAndSearchKeepSpacesButNotControlCharacters() {
        assertEquals("My profile", InputRules.name("My\n profile", ""))
        assertEquals("layer height", InputRules.search("layer\u0007 height", ""))
    }
}
