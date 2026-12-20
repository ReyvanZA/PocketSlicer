package io.github.reyvanza.pocketslicer.profile

import io.github.reyvanza.pocketslicer.engine.SettingDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetEditsTest {
    private fun def(key: String, type: String, part: String, mode: String = "simple", category: String = "C") =
        SettingDef(key, key.replace('_', ' '), category, type = type, part = part, mode = mode)

    private val engineDefs = listOf(
        def("layer_height", "float", "process"),
        def("ironing_speed", "float", "process", mode = "advanced"),
        def("nozzle_temperature", "int", "filament"),
        def("filament_type", "string", "filament", mode = "advanced"),
    )

    @Test
    fun eachKindGetsItsOwnFields() {
        assertEquals(listOf("layer_height", "ironing_speed"), PresetEdits.fields(PresetKind.PROCESS, engineDefs).map { it.key })
        assertEquals(listOf("nozzle_temperature", "filament_type"), PresetEdits.fields(PresetKind.MATERIAL, engineDefs).map { it.key })
        val printer = PresetEdits.fields(PresetKind.PRINTER, engineDefs).map { it.key }
        assertTrue(printer.containsAll(listOf(PresetEdits.BED_WIDTH, "nozzle_diameter", "machine_start_gcode")))
        for (key in printer) if (!key.startsWith("@")) assertEquals(key, PresetKind.PRINTER, PresetKind.of(key))
    }

    @Test
    fun advancedOffShowsSimpleFieldsSearchAndChangedOnes() {
        val defs = PresetEdits.fields(PresetKind.PROCESS, engineDefs)
        assertEquals(listOf("layer_height"), PresetEdits.visible(defs, false, "").flatMap { it.second }.map { it.key })
        assertEquals(listOf("layer_height", "ironing_speed"), PresetEdits.visible(defs, true, "").flatMap { it.second }.map { it.key })
        assertEquals(listOf("ironing_speed"), PresetEdits.visible(defs, false, "ironing").flatMap { it.second }.map { it.key })
        assertEquals(listOf("layer_height", "ironing_speed"),
            PresetEdits.visible(defs, false, "", setOf("ironing_speed")).flatMap { it.second }.map { it.key })
    }

    @Test
    fun valuesAreShownPlain() {
        val e = mapOf(
            "printable_area" to "-5x-5,215x-5,215x225,-5x225",
            "nozzle_temperature" to "215,220",
            "filament_type" to "\"PLA+\";PETG",
            "machine_start_gcode" to "G28\\nG1 Z5",
        )
        val f = PresetEdits.printerFields.associateBy { it.key }
        assertEquals("220", PresetEdits.display(f.getValue(PresetEdits.BED_WIDTH), e))
        assertEquals("230", PresetEdits.display(f.getValue(PresetEdits.BED_DEPTH), e))
        assertEquals("G28\nG1 Z5", PresetEdits.display(f.getValue("machine_start_gcode"), e))
        assertEquals("", PresetEdits.display(f.getValue("z_offset"), e))
        assertEquals("215", PresetEdits.display(engineDefs[2], e))
        assertEquals("PLA+", PresetEdits.display(engineDefs[3], e))
    }

    @Test
    fun changesKeepTheShapeOfEachSetting() {
        val text = PresetIni.render(
            linkedMapOf(
                "printable_area" to "-5x-5,215x-5,215x225,-5x225",
                "nozzle_diameter" to "0.4,0.4",
                "machine_start_gcode" to "G28",
                "gcode_flavor" to "marlin",
                "nozzle_temperature" to "215,215",
                "filament_type" to "PLA;PLA",
                "layer_height" to "0.2",
            ),
        )
        val printer = PresetIni.entries(
            PresetEdits.apply(
                PresetKind.PRINTER, text,
                mapOf(
                    PresetEdits.BED_WIDTH to "300", "nozzle_diameter" to "0.6", "machine_start_gcode" to "G28\nM117 \"hi\"",
                    "gcode_flavor" to "klipper", "layer_height" to "0.3",
                ),
                PresetEdits.printerFields.associate { it.key to it.type },
            ),
        )
        assertEquals("-5x-5,295x-5,295x225,-5x225", printer["printable_area"])
        assertEquals("0.6,0.6", printer["nozzle_diameter"])
        assertEquals("G28\\nM117 \\\"hi\\\"", printer["machine_start_gcode"])
        assertEquals("klipper", printer["gcode_flavor"])
        assertEquals("0.2", printer["layer_height"])

        val material = PresetIni.entries(
            PresetEdits.apply(PresetKind.MATERIAL, text, mapOf("nozzle_temperature" to "230", "filament_type" to "PETG"), mapOf("filament_type" to "string")),
        )
        assertEquals("230,230", material["nozzle_temperature"])
        assertEquals("\"PETG\";\"PETG\"", material["filament_type"])

        val process = PresetIni.entries(PresetEdits.apply(PresetKind.PROCESS, text, mapOf("layer_height" to "0.28", "new_key" to "1")))
        assertEquals("0.28", process["layer_height"])
    }

    @Test
    fun overridesWithoutATypeAreGuessed() {
        assertEquals(ProfileLibrary.Shape.NUMBERS, PresetEdits.shape(PresetKind.MATERIAL, null, "", "230"))
        assertEquals(ProfileLibrary.Shape.STRINGS, PresetEdits.shape(PresetKind.MATERIAL, null, "", "PETG"))
        assertEquals(ProfileLibrary.Shape.SCALAR, PresetEdits.shape(PresetKind.PROCESS, null, "0.2", "0.3"))
        assertEquals(ProfileLibrary.Shape.SCALAR, PresetEdits.shape(PresetKind.PROCESS, null, "15%", "20%"))
        assertEquals(ProfileLibrary.Shape.TEXT, PresetEdits.shape(PresetKind.PROCESS, null, "grid", "tree(auto)"))
        assertEquals(ProfileLibrary.Shape.SCALAR, PresetEdits.shape(PresetKind.PROCESS, "enum", "grid", "tree(auto)"))
    }

    @Test
    fun changesAreGroupedByKind() {
        val g = PresetEdits.byKind(mapOf("layer_height" to "0.3", "nozzle_temperature" to "220", "wall_loops" to "3"))
        assertEquals(setOf(PresetKind.PROCESS, PresetKind.MATERIAL), g.keys)
        assertEquals(mapOf("layer_height" to "0.3", "wall_loops" to "3"), g.getValue(PresetKind.PROCESS))
    }
}
