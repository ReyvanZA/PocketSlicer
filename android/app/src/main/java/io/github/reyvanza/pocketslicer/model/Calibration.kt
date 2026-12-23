package io.github.reyvanza.pocketslicer.model

import androidx.annotation.StringRes
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.text.Texts
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode

/** The calibration prints the engine makes. [id] is the engine's name for the test. */
enum class CalibrationTest(val id: String, val ranged: Boolean, @StringRes private val title: Int) {
    TEMPERATURE("temperature", true, R.string.calibration_name_temperature),
    FLOW_RATE_1("flow-rate-1", false, R.string.calibration_name_flow_1),
    FLOW_RATE_2("flow-rate-2", false, R.string.calibration_name_flow_2),
    PRESSURE_ADVANCE("pressure-advance", true, R.string.calibration_name_pressure_advance),
    RETRACTION("retraction", true, R.string.calibration_name_retraction);

    val modelName: String get() = Texts.of(title)

    /** The name its G-code file gets: the same in every language, as printers' screens lack many letters. */
    val fileName: String get() = Texts.english(title)

    val unit: String
        get() = when (this) {
            TEMPERATURE -> "°C"
            RETRACTION -> "mm"
            else -> ""
        }
}

/**
 * One calibration print: the test and the values it steps through from the bottom of the print to
 * its top. The engine reads it from a small file that stands where a model file would ([toJson]).
 */
data class CalibrationPrint(
    val test: CalibrationTest,
    val start: Double = 0.0,
    val end: Double = 0.0,
    val step: Double = 0.0,
) {
    fun toJson(): String {
        val o = JSONObject().put("test", test.id)
        if (test.ranged) o.put("start", start).put("end", end).put("step", step)
        return o.toString()
    }

    /** "230 to 190 °C in steps of 5", or nothing for a test without a range. */
    val range: String?
        get() {
            if (!test.ranged) return null
            val unit = if (test.unit.isEmpty()) "" else " ${test.unit}"
            return Texts.of(R.string.calibration_range_text, number(start), number(end), unit, number(step))
        }

    /** What is wrong with the range, in the words of the form, or null. The engine checks the same. */
    fun problem(): String? {
        if (!test.ranged) return null
        if (!start.isFinite() || !end.isFinite() || !step.isFinite()) return Texts.of(R.string.calibration_enter_three)
        return when (test) {
            CalibrationTest.TEMPERATURE -> when {
                start > MAX_TEMPERATURE -> Texts.of(R.string.calibration_start_at_most, MAX_TEMPERATURE)
                end < MIN_TEMPERATURE -> Texts.of(R.string.calibration_end_at_least, MIN_TEMPERATURE)
                end > start - TEMPERATURE_STEP -> Texts.of(R.string.calibration_starts_hot, TEMPERATURE_STEP)
                start % TEMPERATURE_STEP != 0.0 || end % TEMPERATURE_STEP != 0.0 -> Texts.of(R.string.calibration_multiples, TEMPERATURE_STEP)
                else -> null
            }
            CalibrationTest.PRESSURE_ADVANCE -> when {
                start < 0 -> Texts.of(R.string.calibration_start_from_zero)
                step < MIN_PRESSURE_ADVANCE_STEP -> Texts.of(R.string.calibration_step_at_least, MIN_PRESSURE_ADVANCE_STEP)
                end < start + step -> Texts.of(R.string.calibration_one_step)
                end > MAX_PRESSURE_ADVANCE -> Texts.of(R.string.calibration_end_at_most, number(MAX_PRESSURE_ADVANCE))
                (end - start) / step > PRESSURE_ADVANCE_TOWER_STEPS + 1e-4 -> Texts.of(R.string.calibration_too_many_steps, PRESSURE_ADVANCE_TOWER_STEPS)
                else -> null
            }
            CalibrationTest.RETRACTION -> when {
                start < 0 -> Texts.of(R.string.calibration_start_from_zero_mm)
                step <= 0 -> Texts.of(R.string.calibration_step_above_zero)
                end < start + step -> Texts.of(R.string.calibration_one_step)
                (end - start) / step > RETRACTION_TOWER_STEPS + 1e-4 -> Texts.of(R.string.calibration_too_many_steps, RETRACTION_TOWER_STEPS)
                else -> null
            }
            else -> null
        }
    }

    companion object {
        const val FILE_EXTENSION = "pscal"
        const val MIN_TEMPERATURE = 155
        const val MAX_TEMPERATURE = 500
        const val TEMPERATURE_STEP = 5
        const val MIN_PRESSURE_ADVANCE_STEP = 0.001
        const val MAX_PRESSURE_ADVANCE = 1000.0

        // Each tower prints a millimetre for the start and for every step, which is how the result
        // is read off it. The engine refuses more steps than a tower has room for.
        const val PRESSURE_ADVANCE_TOWER_STEPS = 59
        const val RETRACTION_TOWER_STEPS = 79

        fun fromJson(text: String?): CalibrationPrint? = runCatching {
            val o = JSONObject(text ?: return null)
            val test = CalibrationTest.entries.first { it.id == o.getString("test") }
            if (test.ranged) CalibrationPrint(test, o.getDouble("start"), o.getDouble("end"), o.getDouble("step")) else CalibrationPrint(test)
        }.getOrNull()

        /**
         * The range OrcaSlicer's dialog starts with: by the material for the temperature tower, by
         * the kind of extruder for pressure advance. [filamentType] and [extruderType] are the
         * profile's values ("PLA", "Direct Drive").
         */
        fun defaults(test: CalibrationTest, filamentType: String = "", extruderType: String = ""): CalibrationPrint = when (test) {
            CalibrationTest.TEMPERATURE -> {
                val (start, end) = temperatures(filamentType)
                CalibrationPrint(test, start, end, TEMPERATURE_STEP.toDouble())
            }
            CalibrationTest.PRESSURE_ADVANCE ->
                if (extruderType.trim().equals("Bowden", ignoreCase = true)) CalibrationPrint(test, 0.0, 1.0, 0.02) else CalibrationPrint(test, 0.0, 0.1, 0.002)
            CalibrationTest.RETRACTION -> CalibrationPrint(test, 0.0, 2.0, 0.1)
            else -> CalibrationPrint(test)
        }

        private fun temperatures(filamentType: String): Pair<Double, Double> {
            val type = filamentType.trim().uppercase()
            return when {
                type.startsWith("PA-CF") || type.startsWith("PET-CF") || type.startsWith("PA6-CF") -> 320.0 to 280.0
                type.startsWith("ABS") || type.startsWith("ASA") -> 270.0 to 230.0
                type.startsWith("PCTG") -> 280.0 to 240.0
                type.startsWith("PETG") || type == "PET" -> 250.0 to 230.0
                type.startsWith("TPU") -> 240.0 to 210.0
                else -> 230.0 to 190.0
            }
        }

        /** A number as a person writes it: no exponent, no zeros after the last digit. */
        fun number(value: Double): String {
            if (!value.isFinite()) return ""
            val text = BigDecimal(value).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
            return if (text == "-0") "0" else text
        }
    }
}

/**
 * What a calibration print's result changes in the active profiles. The value is what the user
 * read off the print: the best block's temperature, pressure advance or retraction length, or the
 * number on the best tile of a flow rate test.
 */
object CalibrationResult {
    /** The profile values that the form and the result need. */
    val KEYS = listOf(
        "filament_type", "extruder_type", "nozzle_temperature", "nozzle_temperature_initial_layer", "enable_pressure_advance",
        "pressure_advance", "retraction_length", "filament_retraction_length", "filament_flow_ratio",
    )

    /** The numbers on the tiles: per cent over or under the profile's flow ratio. */
    val FLOW_TILES_1 = listOf(-20, -15, -10, -5, 0, 5, 10, 15, 20)
    val FLOW_TILES_2 = listOf(-9, -8, -7, -6, -5, -4, -3, -2, -1, 0)

    data class Change(val key: String, val label: String, val old: String, val new: String)

    fun tiles(test: CalibrationTest): List<Int> = when (test) {
        CalibrationTest.FLOW_RATE_1 -> FLOW_TILES_1
        CalibrationTest.FLOW_RATE_2 -> FLOW_TILES_2
        else -> emptyList()
    }

    /** What is wrong with a result, or null. */
    fun problem(test: CalibrationTest, value: Double?): String? {
        if (value == null || !value.isFinite()) return Texts.of(R.string.calibration_enter_number)
        return when (test) {
            CalibrationTest.TEMPERATURE ->
                if (value < CalibrationPrint.MIN_TEMPERATURE || value > CalibrationPrint.MAX_TEMPERATURE || value != Math.rint(value)) {
                    Texts.of(R.string.calibration_whole_degrees, CalibrationPrint.MIN_TEMPERATURE, CalibrationPrint.MAX_TEMPERATURE)
                } else {
                    null
                }
            CalibrationTest.PRESSURE_ADVANCE -> if (value < 0 || value > 2) Texts.of(R.string.calibration_zero_to_two) else null
            CalibrationTest.RETRACTION -> if (value < 0 || value > 20) Texts.of(R.string.calibration_zero_to_twenty) else null
            CalibrationTest.FLOW_RATE_1, CalibrationTest.FLOW_RATE_2 ->
                if (value != Math.rint(value) || value.toInt() !in tiles(test)) Texts.of(R.string.calibration_choose_tile) else null
        }
    }

    /**
     * The settings to save, with the values they have now. [profile] holds the active profiles'
     * values of [KEYS] as the engine writes them (lists as "220,220", a value a material leaves
     * to the printer as "nil"). Empty when the result or the profile cannot be used.
     */
    fun changes(test: CalibrationTest, value: Double, profile: Map<String, String>): List<Change> {
        if (problem(test, value) != null) return emptyList()
        fun first(key: String) = profile[key]?.substringBefore(',')?.trim().orEmpty()
        fun number(key: String) = first(key).toDoubleOrNull()
        return when (test) {
            CalibrationTest.TEMPERATURE -> {
                val old = number("nozzle_temperature")
                val oldFirst = number("nozzle_temperature_initial_layer")
                // A first layer that is printed hotter or cooler stays as much hotter or cooler.
                val first = if (old != null && oldFirst != null) value + (oldFirst - old) else value
                listOf(
                    Change("nozzle_temperature", Texts.of(R.string.setting_nozzle_temperature), first("nozzle_temperature"), CalibrationPrint.number(value)),
                    Change(
                        "nozzle_temperature_initial_layer", Texts.of(R.string.setting_nozzle_temperature_first), first("nozzle_temperature_initial_layer"),
                        CalibrationPrint.number(first.coerceIn(CalibrationPrint.MIN_TEMPERATURE.toDouble(), CalibrationPrint.MAX_TEMPERATURE.toDouble())),
                    ),
                )
            }
            CalibrationTest.PRESSURE_ADVANCE -> listOf(
                Change("enable_pressure_advance", Texts.of(R.string.setting_pressure_advance), onOff(first("enable_pressure_advance")), Texts.of(R.string.value_on)),
                Change("pressure_advance", Texts.of(R.string.setting_pressure_advance_value), first("pressure_advance"), CalibrationPrint.number(value)),
            )
            CalibrationTest.RETRACTION -> {
                // A material can have a retraction length of its own, which then goes before the printer's.
                val own = number("filament_retraction_length")
                if (own != null) {
                    listOf(Change("filament_retraction_length", Texts.of(R.string.setting_retraction_material), first("filament_retraction_length"), CalibrationPrint.number(value)))
                } else {
                    listOf(Change("retraction_length", Texts.of(R.string.setting_retraction_length), first("retraction_length"), CalibrationPrint.number(value)))
                }
            }
            CalibrationTest.FLOW_RATE_1, CalibrationTest.FLOW_RATE_2 -> {
                val old = number("filament_flow_ratio") ?: return emptyList()
                listOf(Change("filament_flow_ratio", Texts.of(R.string.setting_flow_ratio), first("filament_flow_ratio"), CalibrationPrint.number(old * (100 + value) / 100)))
            }
        }
    }

    /** The changes as the profile editing takes them: setting and new value. */
    fun values(changes: List<Change>): Map<String, String> = changes.associate { it.key to if (it.key == "enable_pressure_advance") "1" else it.new }

    private fun onOff(raw: String) = when (raw) {
        "1", "true" -> Texts.of(R.string.value_on)
        "0", "false" -> Texts.of(R.string.value_off)
        else -> raw
    }
}
