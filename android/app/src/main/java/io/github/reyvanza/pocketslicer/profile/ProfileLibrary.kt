package io.github.reyvanza.pocketslicer.profile

/**
 * The small ready-made library: a few printers and materials that are applied on top of a
 * profile you already have. A printer sets the bed size and height; a material sets the
 * temperatures, cooling and flow. Everything else (process, start and end G-code, nozzle,
 * retraction, speeds) stays as in the profile it starts from. These are generic, uncalibrated
 * values, not OrcaSlicer's vendor presets. No Android types, so it is unit-tested on the JVM.
 */
object ProfileLibrary {
    enum class Kind { PRINTER, MATERIAL }

    /** How a value is written in OrcaSlicer's .ini (see [ProfileIni]). */
    enum class Shape {
        /** One value ("printable_height = 250"). */
        SCALAR,
        /** A number per extruder ("nozzle_temperature = 215"). */
        NUMBERS,
        /** A name per extruder, quoted ("filament_type = "PLA""). */
        STRINGS,
    }

    data class Setting(val key: String, val value: String, val shape: Shape)

    data class Item(
        val id: String,
        val kind: Kind,
        /** Shown in the list and used to name the profile. */
        val name: String,
        /** One line under the name. */
        val summary: String,
        val settings: List<Setting>,
    )

    private fun scalar(key: String, value: String) = Setting(key, value, Shape.SCALAR)
    private fun num(key: String, value: String) = Setting(key, value, Shape.NUMBERS)
    private fun text(key: String, value: String) = Setting(key, value, Shape.STRINGS)

    private fun printer(id: String, name: String, x: Int, y: Int, z: Int) = Item(
        id, Kind.PRINTER, name, "${x} × $y mm bed, ${z} mm tall",
        listOf(
            scalar("printer_settings_id", name),
            scalar("printable_area", "0x0,${x}x0,${x}x$y,0x$y"),
            scalar("printable_height", z.toString()),
            // A list of points, not one number per extruder. The old exclusion would point into the new bed.
            scalar("bed_exclude_area", "0x0"),
        ),
    )

    private fun material(
        id: String,
        name: String,
        type: String,
        nozzle: Int,
        bed: Int,
        fanMin: Int,
        fanMax: Int,
        closeFan: Int,
        density: String,
        flow: String,
        maxFlow: String,
        range: Pair<Int, Int>,
        summary: String,
    ): Item {
        // The bed temperature goes on every plate type; the profile's own plate type picks one.
        val plates = listOf("hot_plate_temp", "textured_plate_temp", "cool_plate_temp", "eng_plate_temp", "supertack_plate_temp")
        val bedSettings = plates.flatMap { key ->
            listOf(num(key, bed.toString()), num("${key}_initial_layer", bed.toString()))
        }
        return Item(
            id, Kind.MATERIAL, name, summary,
            listOf(
                text("filament_settings_id", name),
                text("filament_type", type),
                num("nozzle_temperature", nozzle.toString()),
                num("nozzle_temperature_initial_layer", nozzle.toString()),
                num("nozzle_temperature_range_low", (range.first).toString()),
                num("nozzle_temperature_range_high", (range.second).toString()),
                num("fan_min_speed", fanMin.toString()),
                num("fan_max_speed", fanMax.toString()),
                num("close_fan_the_first_x_layers", closeFan.toString()),
                num("filament_density", density),
                num("filament_flow_ratio", flow),
                num("filament_max_volumetric_speed", maxFlow),
            ) + bedSettings,
        )
    }

    val printers: List<Item> = listOf(
        printer("ender3", "Creality Ender-3 / Pro / V2", 220, 220, 250),
        printer("ender3s1", "Creality Ender-3 S1", 220, 220, 270),
        printer("cr10", "Creality CR-10", 300, 300, 400),
        printer("k1", "Creality K1", 220, 220, 250),
        printer("mk3s", "Prusa MK3S+", 250, 210, 210),
        printer("generic250", "Generic 250 × 250", 250, 250, 250),
    )

    val materials: List<Item> = listOf(
        material("pla", "Generic PLA", "PLA", 215, 60, 100, 100, 1, "1.24", "0.98", "12", 190 to 240, "215 °C nozzle, 60 °C bed"),
        material("petg", "Generic PETG", "PETG", 240, 75, 40, 70, 3, "1.27", "0.95", "9", 220 to 260, "240 °C nozzle, 75 °C bed"),
        material("abs", "Generic ABS", "ABS", 250, 100, 0, 0, 3, "1.04", "0.95", "12", 230 to 280, "250 °C nozzle, 100 °C bed, no fan"),
        material("asa", "Generic ASA", "ASA", 255, 100, 0, 20, 3, "1.07", "0.95", "12", 230 to 285, "255 °C nozzle, 100 °C bed, little fan"),
        material("tpu", "Generic TPU", "TPU", 225, 50, 50, 100, 2, "1.22", "1", "3.2", 200 to 250, "225 °C nozzle, 50 °C bed, slow"),
    )

    fun find(id: String, kind: Kind): Item? = (if (kind == Kind.PRINTER) printers else materials).firstOrNull { it.id == id }

    /** The name of the profile made from [printer] and [material] (either may be null). */
    fun profileName(printer: Item?, material: Item?, base: StoredProfile): String {
        val printerPart = printer?.name ?: base.info.printerName.ifBlank { "Printer" }
        val materialPart = material?.name ?: base.info.filamentName.ifBlank { "Filament" }
        return "$printerPart · $materialPart"
    }

    /** All settings [printer] and [material] change, printer first. */
    fun settings(printer: Item?, material: Item?): List<Setting> = printer?.settings.orEmpty() + material?.settings.orEmpty()
}

/**
 * Changes values in an OrcaSlicer settings file as the engine writes it (`key = value`, one
 * per line, each key once): a key that is there is replaced in place, a missing one is added.
 * Lists with several extruders keep their length. No Android types.
 */
object ProfileIni {
    fun patch(text: String, settings: List<ProfileLibrary.Setting>): String {
        val wanted = LinkedHashMap<String, ProfileLibrary.Setting>()
        for (s in settings) wanted[s.key] = s
        val seen = HashSet<String>()
        val lines = text.split('\n').map { line ->
            val key = keyOf(line)
            val s = key?.let { wanted[it] }
            if (s == null) {
                line
            } else {
                seen += s.key
                "${s.key} = ${render(s, line.substringAfter('=').trim())}"
            }
        }.toMutableList()
        // The last element is empty when the text ends with a newline: keep it last.
        val tail = if (lines.isNotEmpty() && lines.last().isEmpty()) lines.removeAt(lines.size - 1).let { true } else false
        for (s in wanted.values) if (s.key !in seen) lines += "${s.key} = ${render(s, "")}"
        if (tail) lines += ""
        return lines.joinToString("\n")
    }

    private fun keyOf(line: String): String? {
        if (line.isEmpty() || line[0] == '#' || line[0] == ';') return null
        val eq = line.indexOf('=')
        if (eq <= 0) return null
        return line.substring(0, eq).trim().takeIf { it.isNotEmpty() }
    }

    private fun render(s: ProfileLibrary.Setting, old: String): String = when (s.shape) {
        ProfileLibrary.Shape.SCALAR -> s.value
        ProfileLibrary.Shape.NUMBERS -> List(count(old, ',')) { s.value }.joinToString(",")
        ProfileLibrary.Shape.STRINGS -> List(count(old, ';')) { "\"${s.value}\"" }.joinToString(";")
    }

    /** How many entries an existing list value has (1 when empty or not a list). */
    private fun count(old: String, separator: Char): Int {
        if (old.isEmpty()) return 1
        if (separator == ';') {
            // Names are quoted when they hold anything but letters, so split outside quotes.
            var n = 1
            var quoted = false
            for (c in old) {
                if (c == '"') quoted = !quoted else if (c == separator && !quoted) n++
            }
            return n
        }
        return old.count { it == separator } + 1
    }
}
