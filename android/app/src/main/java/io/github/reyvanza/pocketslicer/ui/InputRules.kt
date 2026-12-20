package io.github.reyvanza.pocketslicer.ui

import androidx.compose.ui.text.input.KeyboardType
import io.github.reyvanza.pocketslicer.engine.SettingDef

object InputRules {

    const val NUMBER_MAX_CHARS = 16
    const val SCALE_MAX_CHARS = 9
    const val ADDRESS_MAX_CHARS = 2048
    const val API_KEY_MAX_CHARS = 256
    const val URL_MAX_CHARS = 2048
    const val NAME_MAX_CHARS = 64
    const val SEARCH_MAX_CHARS = 64
    const val SETTING_TEXT_MAX_CHARS = 512

    private fun number(text: String, previous: String, decimal: Boolean, negative: Boolean, percent: Boolean, maxChars: Int): String {
        if (text.length > maxChars) return previous
        var separator = false
        for ((i, c) in text.withIndex()) {
            val ok = when {
                c in '0'..'9' -> true
                (c == '.' || c == ',') && decimal && !separator -> {
                    separator = true
                    true
                }
                c == '-' -> negative && i == 0
                c == '%' -> percent && i == text.lastIndex && i > 0 && text[i - 1] in '0'..'9'
                else -> false
            }
            if (!ok) return previous
        }
        return text
    }

    private fun singleLine(text: String, previous: String, maxChars: Int, allowSpaces: Boolean): String {
        val clean = text.filter { !it.isISOControl() && (allowSpaces || !it.isWhitespace()) }
        return if (clean.length > maxChars) previous else clean
    }

    fun scale(text: String, previous: String): String = number(text, previous, decimal = true, negative = false, percent = false, maxChars = SCALE_MAX_CHARS)

    fun address(text: String, previous: String): String = singleLine(text, previous, ADDRESS_MAX_CHARS, allowSpaces = false)

    fun apiKey(text: String, previous: String): String = singleLine(text, previous, API_KEY_MAX_CHARS, allowSpaces = false)

    fun url(text: String, previous: String): String = singleLine(text, previous, URL_MAX_CHARS, allowSpaces = false)

    fun name(text: String, previous: String): String = singleLine(text, previous, NAME_MAX_CHARS, allowSpaces = true)

    fun search(text: String, previous: String): String = singleLine(text, previous, SEARCH_MAX_CHARS, allowSpaces = true)

    fun isNumeric(def: SettingDef): Boolean = def.type in NUMERIC_TYPES

    fun allowsNegative(def: SettingDef): Boolean {
        val min = def.min ?: SettingChecks.range(def.key)?.min
        return min == null || min < 0
    }

    fun setting(def: SettingDef, text: String, previous: String): String = when (def.type) {
        "int" -> number(text, previous, decimal = false, negative = allowsNegative(def), percent = false, maxChars = NUMBER_MAX_CHARS)
        "float" -> number(text, previous, decimal = true, negative = allowsNegative(def), percent = false, maxChars = NUMBER_MAX_CHARS)
        "percent", "float_or_percent" -> number(text, previous, decimal = true, negative = allowsNegative(def), percent = true, maxChars = NUMBER_MAX_CHARS)
        else -> singleLine(text, previous, SETTING_TEXT_MAX_CHARS, allowSpaces = true)
    }

    fun keyboard(def: SettingDef): KeyboardType = when (def.type) {
        "int" -> KeyboardType.Number
        "float", "percent" -> KeyboardType.Decimal
        "float_or_percent" -> KeyboardType.Text
        else -> KeyboardType.Text
    }

    private val NUMERIC_TYPES = setOf("int", "float", "percent", "float_or_percent")
}
