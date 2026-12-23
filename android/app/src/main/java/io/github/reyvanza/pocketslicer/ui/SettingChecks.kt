package io.github.reyvanza.pocketslicer.ui

import androidx.annotation.StringRes
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.text.Texts

object SettingChecks {
    class Range(@StringRes private val title: Int, val unit: String, val min: Double, val max: Double) {
        val label: String get() = Texts.of(title)
    }

    data class Issue(val key: String, val text: String, val error: Boolean) {
        fun toMessage() = EngineMessage(if (error) EngineMessage.Severity.ERROR else EngineMessage.Severity.WARNING, text)
    }

    private val RANGES: Map<String, Range> = mapOf(
        "layer_height" to Range(R.string.setting_layer_height, "mm", 0.01, 10.0),
        "initial_layer_print_height" to Range(R.string.setting_first_layer_height, "mm", 0.01, 10.0),
        "brim_width" to Range(R.string.setting_brim_width, "mm", 0.0, 100.0),
        "nozzle_temperature" to Range(R.string.setting_nozzle_temperature, "°C", 0.0, 500.0),
        "nozzle_temperature_initial_layer" to Range(R.string.setting_first_layer_nozzle_temperature, "°C", 0.0, 500.0),
        "outer_wall_speed" to Range(R.string.setting_outer_wall_speed, "mm/s", 0.0, 10000.0),
        "inner_wall_speed" to Range(R.string.setting_inner_wall_speed, "mm/s", 0.0, 10000.0),
        "sparse_infill_speed" to Range(R.string.setting_sparse_infill_speed, "mm/s", 0.0, 10000.0),
        "initial_layer_speed" to Range(R.string.setting_first_layer_speed, "mm/s", 0.0, 10000.0),
        "travel_speed" to Range(R.string.setting_travel_speed, "mm/s", 0.0, 10000.0),
    )

    const val ABSURD = 1e9

    val KEYS: List<String> = RANGES.keys.toList() + listOf("sparse_infill_anchor", "sparse_infill_anchor_max", "brim_type")

    fun range(key: String): Range? = RANGES[key]

    /** What is wrong with a value, to show as [shown], or null. */
    private fun rangeError(key: String, value: Double, shown: String): String? {
        val r = RANGES.getValue(key)
        return if (!value.isFinite() || kotlin.math.abs(value) > ABSURD) {
            Texts.of(R.string.setting_no_number, r.label, shown)
        } else if (value < r.min || value > r.max) {
            Texts.of(R.string.setting_out_of_range, r.label, shown, Format.number(r.min), "${Format.number(r.max)} ${r.unit}")
        } else {
            null
        }
    }

    fun check(values: Map<String, String>): List<Issue> {
        val issues = mutableListOf<Issue>()
        fun number(key: String): Double? {
            val t = values[key]?.substringBefore(',')?.trim()?.removeSuffix("%")?.trim() ?: return null
            if (t.isEmpty()) return null
            return t.toDoubleOrNull() ?: Double.NaN
        }
        for (key in RANGES.keys) {
            val v = number(key) ?: continue
            val problem = rangeError(key, v, values.getValue(key).substringBefore(',').trim())
            if (problem != null) {
                val fix = Texts.of(if (key in ProfileBasics.OWNED_KEYS) R.string.setting_fix_quick else R.string.setting_fix_profile)
                issues += Issue(key, "$problem $fix", error = true)
            }
        }
        if (issues.none { it.key == "nozzle_temperature" }) {
            val t = number("nozzle_temperature")
            if (t != null && t < MIN_PRINT_TEMP) {
                issues += Issue(
                    "nozzle_temperature",
                    Texts.of(R.string.setting_too_cold, Format.number(t)),
                    error = false,
                )
            }
        }
        val brim = number("brim_width")
        if (brim == 0.0 && values["brim_type"]?.trim() in SIZED_BRIMS) {
            issues += Issue("brim_width", Texts.of(R.string.setting_no_brim, values["brim_type"]!!.trim()), error = false)
        }
        for (key in listOf("sparse_infill_anchor", "sparse_infill_anchor_max")) {
            val a = number(key)
            if (a != null && a.isFinite() && a < 0) {
                issues += Issue(key, Texts.of(if (key.endsWith("max")) R.string.setting_anchor_max_negative else R.string.setting_anchor_negative, Format.number(a)), error = false)
            }
        }
        return issues
    }

    private const val MIN_PRINT_TEMP = 150.0
    private val SIZED_BRIMS = setOf("outer_only", "inner_only", "outer_and_inner")
}
