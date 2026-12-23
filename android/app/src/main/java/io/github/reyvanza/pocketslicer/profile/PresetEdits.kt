package io.github.reyvanza.pocketslicer.profile

import androidx.annotation.StringRes
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.engine.SettingDef
import io.github.reyvanza.pocketslicer.text.EngineTexts
import io.github.reyvanza.pocketslicer.text.Texts
import java.util.Locale

object PresetEdits {
    const val BED_WIDTH = "@bed_width"
    const val BED_DEPTH = "@bed_depth"
    const val GCODE = "gcode"

    private const val AREA = "printable_area"

    val printerFields: List<SettingDef> get() = listOf(
        def(BED_WIDTH, R.string.field_bed_width, R.string.field_group_bed, "float", "mm", min = 10.0, max = 2000.0),
        def(BED_DEPTH, R.string.field_bed_depth, R.string.field_group_bed, "float", "mm", min = 10.0, max = 2000.0),
        def("printable_height", R.string.field_height, R.string.field_group_bed, "float", "mm", min = 1.0, max = 2000.0),
        def("nozzle_diameter", R.string.field_nozzle, R.string.field_group_extruder, "float", "mm", min = 0.1, max = 2.0),
        def("retraction_length", R.string.setting_retraction_length, R.string.field_group_extruder, "float", "mm", mode = "advanced", min = 0.0, max = 20.0),
        def("retraction_speed", R.string.field_retraction_speed, R.string.field_group_extruder, "float", "mm/s", mode = "advanced", min = 1.0, max = 200.0),
        def("z_hop", R.string.field_z_hop, R.string.field_group_extruder, "float", "mm", mode = "advanced", min = 0.0, max = 10.0),
        def("z_offset", R.string.field_z_offset, R.string.field_group_machine, "float", "mm", mode = "advanced", min = -10.0, max = 10.0),
        SettingDef(
            "gcode_flavor", Texts.of(R.string.field_gcode_flavour), Texts.of(R.string.field_group_machine), type = "enum", part = "printer", mode = "advanced",
            enumValues = listOf("marlin", "marlin2", "klipper", "reprapfirmware"),
            enumLabels = listOf("Marlin (legacy)", "Marlin 2", "Klipper", "RepRapFirmware"),
            english = english(R.string.field_gcode_flavour, R.string.field_group_machine),
        ),
        def("machine_max_speed_x", R.string.field_max_speed_x, R.string.field_group_limits, "float", "mm/s", mode = "advanced", min = 1.0, max = 2000.0),
        def("machine_max_speed_y", R.string.field_max_speed_y, R.string.field_group_limits, "float", "mm/s", mode = "advanced", min = 1.0, max = 2000.0),
        def("machine_max_acceleration_extruding", R.string.field_max_acceleration, R.string.field_group_limits, "float", "mm/s²",
            mode = "advanced", min = 1.0, max = 100000.0),
        def("machine_start_gcode", R.string.field_start_gcode, R.string.field_group_gcode, GCODE, mode = "advanced"),
        def("machine_end_gcode", R.string.field_end_gcode, R.string.field_group_gcode, GCODE, mode = "advanced"),
    )

    private fun def(
        key: String, @StringRes label: Int, @StringRes category: Int, type: String, unit: String = "",
        mode: String = "simple", min: Double? = null, max: Double? = null,
    ) = SettingDef(key, Texts.of(label), Texts.of(category), type = type, unit = unit, part = "printer", mode = mode, min = min, max = max,
        english = english(label, category))

    private fun english(@StringRes label: Int, @StringRes category: Int) = "${Texts.english(label)} ${Texts.english(category)}"

    fun fields(kind: PresetKind, engineDefs: List<SettingDef>): List<SettingDef> = when (kind) {
        PresetKind.PRINTER -> printerFields
        else -> engineDefs.filter { it.part == kind.enginePart && it.key != kind.idKey }
    }

    fun visible(
        defs: List<SettingDef>,
        advanced: Boolean,
        query: String,
        changed: Set<String> = emptySet(),
    ): List<Pair<String, List<SettingDef>>> {
        val words = query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
        return defs.asSequence()
            .filter { advanced || words.isNotEmpty() || it.mode == "simple" || it.key in changed }
            .filter { d ->
                // English too: guides and videos name most settings in English.
                val shown = listOf(d.label, d.category, d.tooltip)
                val text = (shown + shown.map(EngineTexts::of) + d.english + d.key).joinToString(" ").lowercase(Locale.ROOT)
                words.all { it in text }
            }
            .groupBy { it.category }
            .toList()
    }

    fun display(def: SettingDef, entries: Map<String, String>): String {
        when (def.key) {
            BED_WIDTH -> return area(entries[AREA])?.let { num(it.third - it.first) }.orEmpty()
            BED_DEPTH -> return area(entries[AREA])?.let { num(it.fourth - it.second) }.orEmpty()
        }
        val raw = entries[def.key] ?: return ""
        return when (def.type) {
            "string", GCODE -> if (raw.startsWith('"')) PresetIni.firstString(raw) else PresetIni.unescape(raw)
            "enum" -> raw
            else -> PresetIni.firstNumber(raw)
        }
    }

    fun shape(kind: PresetKind, type: String?, old: String, value: String): ProfileLibrary.Shape {
        val text = when (type) {
            null -> value.toDoubleOrNull() == null && value != "" && !value.endsWith('%')
            "string", GCODE -> true
            else -> false
        }
        return when {
            type == "enum" -> ProfileLibrary.Shape.SCALAR
            text && (old.startsWith('"') || (kind == PresetKind.MATERIAL && type != GCODE)) -> ProfileLibrary.Shape.STRINGS
            text -> ProfileLibrary.Shape.TEXT
            kind == PresetKind.MATERIAL || ',' in old -> ProfileLibrary.Shape.NUMBERS
            else -> ProfileLibrary.Shape.SCALAR
        }
    }

    fun apply(kind: PresetKind, text: String, changes: Map<String, String>, types: Map<String, String> = emptyMap()): String {
        val all = PresetIni.entries(text)
        val width = changes[BED_WIDTH]?.toDoubleOrNull()
        val depth = changes[BED_DEPTH]?.toDoubleOrNull()
        if (width != null || depth != null) {
            val (x0, y0, x1, y1) = area(all[AREA]) ?: Quad(0.0, 0.0, 220.0, 220.0)
            val w = width ?: (x1 - x0)
            val d = depth ?: (y1 - y0)
            all[AREA] = "${num(x0)}x${num(y0)},${num(x0 + w)}x${num(y0)},${num(x0 + w)}x${num(y0 + d)},${num(x0)}x${num(y0 + d)}"
        }
        for ((key, value) in changes) {
            if (key == BED_WIDTH || key == BED_DEPTH || PresetKind.of(key) != kind) continue
            val old = all[key].orEmpty()
            val type = types[key]
            val shape = shape(kind, type, old, value)
            val plain = if (shape == ProfileLibrary.Shape.STRINGS && value.startsWith('"')) PresetIni.firstString(value) else value
            all[key] = PresetIni.encode(plain, shape, old)
        }
        return PresetIni.render(all)
    }

    fun byKind(changes: Map<String, String>): Map<PresetKind, Map<String, String>> =
        changes.entries.groupBy({ PresetKind.of(it.key) }, { it.key to it.value }).mapValues { it.value.toMap() }

    data class Quad(val first: Double, val second: Double, val third: Double, val fourth: Double)

    private fun area(raw: String?): Quad? {
        val points = raw?.split(',')?.mapNotNull { p ->
            val xy = p.trim().split('x')
            if (xy.size != 2) null else xy[0].toDoubleOrNull()?.let { x -> xy[1].toDoubleOrNull()?.let { y -> x to y } }
        }
        if (points.isNullOrEmpty()) return null
        return Quad(points.minOf { it.first }, points.minOf { it.second }, points.maxOf { it.first }, points.maxOf { it.second })
    }

    private fun num(v: Double): String =
        if (v == Math.rint(v)) v.toLong().toString() else String.format(Locale.ROOT, "%.3f", v).trimEnd('0').trimEnd('.')
}
