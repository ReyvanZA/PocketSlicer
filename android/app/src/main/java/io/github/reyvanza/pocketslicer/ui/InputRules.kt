package io.github.reyvanza.pocketslicer.ui

import androidx.compose.ui.text.input.KeyboardType
import io.github.reyvanza.pocketslicer.engine.SettingDef

object InputRules {

    const val NUMBER_MAX_CHARS = 16
    const val SCALE_MAX_CHARS = 9
    const val ADDRESS_MAX_CHARS = 253
    const val API_KEY_MAX_CHARS = 256
    const val URL_MAX_CHARS = 2048
    const val NAME_MAX_CHARS = 64
    const val SEARCH_MAX_CHARS = 64
    const val SETTING_TEXT_MAX_CHARS = 512

    fun number(text: String, decimal: Boolean, negative: Boolean, percent: Boolean, maxChars: Int = NUMBER_MAX_CHARS): String {
        val out = StringBuilder()
        var separator = false
        for (c in text) {
            if (out.length >= maxChars) break
            when {
                c in '0'..'9' -> if (!out.endsWith('%')) out.append(c)
                (c == '.' || c == ',') && decimal && !separator && !out.endsWith('%') -> {
                    separator = true
                    out.append(c)
                }
                c == '-' && negative && out.isEmpty() -> out.append(c)
                c == '%' && percent && out.isNotEmpty() && !out.endsWith('%') -> out.append(c)
            }
        }
        return out.toString()
    }

    fun singleLine(text: String, maxChars: Int, allowSpaces: Boolean = true): String {
        val out = StringBuilder()
        for (c in text) {
            if (out.length >= maxChars) break
            if (c.isISOControl()) continue
            if (!allowSpaces && c.isWhitespace()) continue
            out.append(c)
        }
        return out.toString()
    }

    fun scale(text: String): String = number(text, decimal = true, negative = false, percent = false, maxChars = SCALE_MAX_CHARS)

    fun address(text: String): String = singleLine(text, ADDRESS_MAX_CHARS, allowSpaces = false)

    fun apiKey(text: String): String = singleLine(text, API_KEY_MAX_CHARS, allowSpaces = false)

    fun url(text: String): String = singleLine(text, URL_MAX_CHARS, allowSpaces = false)

    fun name(text: String): String = singleLine(text, NAME_MAX_CHARS)

    fun search(text: String): String = singleLine(text, SEARCH_MAX_CHARS)

    fun isNumeric(def: SettingDef): Boolean = def.type in NUMERIC_TYPES

    fun allowsNegative(def: SettingDef): Boolean {
        val min = def.min ?: SettingChecks.range(def.key)?.min
        return min == null || min < 0
    }

    fun setting(def: SettingDef, text: String): String = when (def.type) {
        "int" -> number(text, decimal = false, negative = allowsNegative(def), percent = false)
        "float" -> number(text, decimal = true, negative = allowsNegative(def), percent = false)
        "percent" -> number(text, decimal = true, negative = allowsNegative(def), percent = true)
        "float_or_percent" -> number(text, decimal = true, negative = allowsNegative(def), percent = true)
        else -> singleLine(text, SETTING_TEXT_MAX_CHARS)
    }

    fun keyboard(def: SettingDef): KeyboardType = when (def.type) {
        "int" -> KeyboardType.Number
        "float", "percent" -> KeyboardType.Decimal
        "float_or_percent" -> KeyboardType.Text
        else -> KeyboardType.Text
    }

    private val NUMERIC_TYPES = setOf("int", "float", "percent", "float_or_percent")
}
