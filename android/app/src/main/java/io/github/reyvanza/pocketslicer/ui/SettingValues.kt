package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.SettingDef

object SettingValues {
    fun first(def: SettingDef, value: String): String =
        if (def.type == "string" || def.type == "enum") value else value.substringBefore(',').trim()

    fun check(def: SettingDef, text: String): String? {
        val t = text.trim().replace(',', '.')
        val number: Double = when (def.type) {
            "int" -> t.toLongOrNull()?.toDouble() ?: return "Whole number"
            "float" -> t.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return "Number"
            "percent" -> t.removeSuffix("%").toDoubleOrNull()?.takeIf { it.isFinite() } ?: return "Percentage"
            "float_or_percent" -> t.removeSuffix("%").toDoubleOrNull()?.takeIf { it.isFinite() } ?: return "Number or percentage"
            else -> return if ('\n' in text || '\r' in text) "One line" else null
        }
        def.min?.let { if (number < it) return "At least ${Format.number(it)}" }
        def.max?.let { if (number > it) return "At most ${Format.number(it)}" }
        SettingChecks.range(def.key)?.let { r ->
            if (number < r.min) return "At least ${Format.number(r.min)}"
            if (number > r.max) return "At most ${Format.number(r.max)}"
        }
        if (kotlin.math.abs(number) > SettingChecks.ABSURD) return "Too large"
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
