package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.engine.SettingDef
import io.github.reyvanza.pocketslicer.text.Texts

object SettingValues {
    fun first(def: SettingDef, value: String): String =
        if (def.type == "string" || def.type == "enum") value else value.substringBefore(',').trim()

    fun check(def: SettingDef, text: String): String? {
        val t = text.trim().replace(',', '.')
        val number: Double = when (def.type) {
            "int" -> t.toLongOrNull()?.toDouble() ?: return Texts.of(R.string.value_whole_number)
            "float" -> t.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return Texts.of(R.string.value_number)
            "percent" -> t.removeSuffix("%").toDoubleOrNull()?.takeIf { it.isFinite() } ?: return Texts.of(R.string.value_percentage)
            "float_or_percent" -> t.removeSuffix("%").toDoubleOrNull()?.takeIf { it.isFinite() } ?: return Texts.of(R.string.value_number_or_percentage)
            else -> return if ('\n' in text || '\r' in text) Texts.of(R.string.value_one_line) else null
        }
        def.min?.let { if (number < it) return Texts.of(R.string.value_at_least, Format.number(it)) }
        def.max?.let { if (number > it) return Texts.of(R.string.value_at_most, Format.number(it)) }
        SettingChecks.range(def.key)?.let { r ->
            if (number < r.min) return Texts.of(R.string.value_at_least, Format.number(r.min))
            if (number > r.max) return Texts.of(R.string.value_at_most, Format.number(r.max))
        }
        if (kotlin.math.abs(number) > SettingChecks.ABSURD) return Texts.of(R.string.value_too_large)
        return null
    }

    fun normalized(def: SettingDef, text: String): String {
        val t = text.trim()
        return when (def.type) {
            "int", "float" -> t.replace(',', '.')
            "percent" -> t.replace(',', '.').removeSuffix("%") + "%"
            "float_or_percent" -> t.replace(',', '.')
            else -> t
        }
    }
}
