package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.EngineMessage

/**
 * Sanity checks on the values a slice would use, so a nonsense value is named
 * before the engine runs (it would refuse with a message that does not say
 * which setting) or called out afterwards when it slices anyway. No Android
 * types: unit-tested on the JVM.
 */
object SettingChecks {
    /** A setting with a plausible range; [min] and [max] are inclusive. */
    class Range(val label: String, val unit: String, val min: Double, val max: Double)

    /** An error stops the slice; a warning is shown with the result. */
    data class Issue(val key: String, val text: String, val error: Boolean) {
        fun toMessage() = EngineMessage(if (error) EngineMessage.Severity.ERROR else EngineMessage.Severity.WARNING, text)
    }

    private val RANGES: Map<String, Range> = mapOf(
        "layer_height" to Range("Layer height", "mm", 0.01, 10.0),
        "initial_layer_print_height" to Range("First layer height", "mm", 0.01, 10.0),
        "brim_width" to Range("Brim width", "mm", 0.0, 100.0),
        "nozzle_temperature" to Range("Nozzle temperature", "°C", 0.0, 500.0),
        "nozzle_temperature_initial_layer" to Range("First layer nozzle temperature", "°C", 0.0, 500.0),
        "outer_wall_speed" to Range("Outer wall speed", "mm/s", 0.0, 10000.0),
        "inner_wall_speed" to Range("Inner wall speed", "mm/s", 0.0, 10000.0),
        "sparse_infill_speed" to Range("Sparse infill speed", "mm/s", 0.0, 10000.0),
        "initial_layer_speed" to Range("First layer speed", "mm/s", 0.0, 10000.0),
        "travel_speed" to Range("Travel speed", "mm/s", 0.0, 10000.0),
    )

    /** Largest magnitude any number setting may have; far past anything real, below what breaks the engine's arithmetic. */
    const val ABSURD = 1e9

    /** The settings the pre-slice check reads from the profile. */
    val KEYS: List<String> = RANGES.keys.toList() + listOf("sparse_infill_anchor", "sparse_infill_anchor_max", "brim_type")

    /** The plausible range of [key], or null when it has none. */
    fun range(key: String): Range? = RANGES[key]

    /** Why [value] is out of range for [key], without naming the setting ("must be 0.01 to 10 mm"), or null. */
    fun rangeError(key: String, value: Double): String? {
        if (!value.isFinite() || kotlin.math.abs(value) > ABSURD) return "is not a usable number (too large, or not a number)"
        val r = RANGES[key] ?: return null
        return if (value < r.min || value > r.max) {
            "must be ${Format.number(r.min)} to ${Format.number(r.max)}${if (r.unit.isEmpty()) "" else " " + r.unit}"
        } else {
            null
        }
    }

    /** Checks [values] (OrcaSlicer text values, per-filament lists allowed); only keys in [KEYS] are looked at. */
    fun check(values: Map<String, String>): List<Issue> {
        val issues = mutableListOf<Issue>()
        fun number(key: String): Double? {
            val t = values[key]?.substringBefore(',')?.trim()?.removeSuffix("%")?.trim() ?: return null
            if (t.isEmpty()) return null
            return t.toDoubleOrNull() ?: Double.NaN
        }
        for ((key, r) in RANGES) {
            val v = number(key) ?: continue
            val problem = rangeError(key, v)
            if (problem != null) {
                val shown = values.getValue(key).substringBefore(',').trim()
                issues += Issue(key, "${r.label} is $shown. It $problem. ${if (key in ProfileBasics.OWNED_KEYS) "Pick another under Settings, or fix the profile." else "Fix it in the profile or under All settings."}", error = true)
            }
        }
        if (issues.none { it.key == "nozzle_temperature" }) {
            val t = number("nozzle_temperature")
            if (t != null && t < MIN_PRINT_TEMP) {
                issues += Issue(
                    "nozzle_temperature",
                    "Nozzle temperature is ${Format.number(t)} °C, too cold to extrude: the print would not come out. Check the filament settings.",
                    error = false,
                )
            }
        }
        val brim = number("brim_width")
        if (brim == 0.0 && values["brim_type"]?.trim() in SIZED_BRIMS) {
            issues += Issue("brim_width", "Brim width is 0 mm, so the ${values["brim_type"]!!.trim()} brim is not printed. Check the brim settings.", error = false)
        }
        for (key in listOf("sparse_infill_anchor", "sparse_infill_anchor_max")) {
            val a = number(key)
            if (a != null && a.isFinite() && a < 0) {
                issues += Issue(key, "${if (key.endsWith("max")) "Infill anchor length limit" else "Infill anchor length"} is negative (${Format.number(a)}); use 0 for no anchor.", error = false)
            }
        }
        return issues
    }

    private const val MIN_PRINT_TEMP = 150.0
    private val SIZED_BRIMS = setOf("outer_only", "inner_only", "outer_and_inner")
}
