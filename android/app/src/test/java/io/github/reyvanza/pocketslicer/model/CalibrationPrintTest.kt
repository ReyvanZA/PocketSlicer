package io.github.reyvanza.pocketslicer.model

import android.content.ContentResolver
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class CalibrationPrintTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun temperature(start: Double, end: Double) = CalibrationPrint(CalibrationTest.TEMPERATURE, start, end, 5.0)
    private fun advance(start: Double, end: Double, step: Double) = CalibrationPrint(CalibrationTest.PRESSURE_ADVANCE, start, end, step)
    private fun retraction(start: Double, end: Double, step: Double) = CalibrationPrint(CalibrationTest.RETRACTION, start, end, step)

    @Test
    fun theFileNamesTheTestAndItsRangeAndReadsBack() {
        val tower = temperature(230.0, 190.0)
        val json = JSONObject(tower.toJson())
        assertEquals("temperature", json.getString("test"))
        assertEquals(230.0, json.getDouble("start"), 0.0)
        assertEquals(190.0, json.getDouble("end"), 0.0)
        assertEquals(5.0, json.getDouble("step"), 0.0)
        assertEquals(tower, CalibrationPrint.fromJson(tower.toJson()))
        for (test in CalibrationTest.entries) {
            val print = CalibrationPrint.defaults(test)
            assertEquals(print, CalibrationPrint.fromJson(print.toJson()))
            assertNull(test.name, print.problem())
        }
        // A test without a range has none in its file, whatever the object holds.
        val tiles = JSONObject(CalibrationPrint(CalibrationTest.FLOW_RATE_1, 1.0, 2.0, 3.0).toJson())
        assertEquals("flow-rate-1", tiles.getString("test"))
        assertFalse(tiles.has("start"))
        assertEquals(CalibrationPrint(CalibrationTest.FLOW_RATE_2), CalibrationPrint.fromJson("""{"test":"flow-rate-2","start":4}"""))
    }

    @Test
    fun theFilesOfTheTestCorpusAreWhatTheFormStartsWith() {
        val corpus = File("../../tests/corpus/generated")
        val files = mapOf(
            "calibration_temperature.pscal" to CalibrationPrint.defaults(CalibrationTest.TEMPERATURE, "PLA"),
            "calibration_pressure_advance.pscal" to CalibrationPrint.defaults(CalibrationTest.PRESSURE_ADVANCE, extruderType = "Direct Drive"),
            "calibration_retraction.pscal" to CalibrationPrint.defaults(CalibrationTest.RETRACTION),
            "calibration_flow_rate_1.pscal" to CalibrationPrint.defaults(CalibrationTest.FLOW_RATE_1),
            "calibration_flow_rate_2.pscal" to CalibrationPrint.defaults(CalibrationTest.FLOW_RATE_2),
        )
        for ((name, print) in files) assertEquals(name, print, CalibrationPrint.fromJson(File(corpus, name).readText()))
    }

    @Test
    fun textThatIsNotACalibrationFileGivesNothing() {
        for (bad in listOf(null, "", "not json", "[]", "{}", """{"test":"vfa"}""", """{"test":"temperature"}""", """{"test":"retraction","start":"a","end":2,"step":1}""")) {
            assertNull(bad, CalibrationPrint.fromJson(bad))
        }
    }

    @Test
    fun theRangeReadsAsAPersonWritesIt() {
        assertEquals("230 to 190 °C in steps of 5", temperature(230.0, 190.0).range)
        assertEquals("0 to 0.1 in steps of 0.002", advance(0.0, 0.1, 0.002).range)
        assertEquals("0 to 2 mm in steps of 0.1", retraction(0.0, 2.0, 0.1).range)
        assertNull(CalibrationPrint(CalibrationTest.FLOW_RATE_1).range)
        assertEquals("0.3", CalibrationPrint.number(0.1 + 0.2))
        assertEquals("0", CalibrationPrint.number(-0.00001))
        assertEquals("1000", CalibrationPrint.number(1000.0))
        assertEquals("", CalibrationPrint.number(Double.NaN))
    }

    @Test
    fun temperatureRangesFollowTheTower() {
        assertNull(temperature(500.0, 155.0).problem())
        assertNull(temperature(200.0, 195.0).problem())
        assertTrue(temperature(505.0, 200.0).problem()!!.contains("500"))
        assertTrue(temperature(200.0, 150.0).problem()!!.contains("155"))
        assertTrue(temperature(200.0, 200.0).problem()!!.contains("above the end"))
        assertTrue(temperature(190.0, 230.0).problem()!!.contains("above the end"))
        assertTrue(temperature(232.0, 190.0).problem()!!.contains("multiples of 5"))
        assertTrue(temperature(230.0, 192.5).problem()!!.contains("multiples of 5"))
        assertEquals("Enter three numbers", temperature(Double.NaN, 190.0).problem())
    }

    @Test
    fun pressureAdvanceRangesNeedAStepThatFits() {
        assertNull(advance(0.0, 0.001, 0.001).problem())
        assertNull(advance(0.0, 1000.0, 20.0).problem())
        // The whole tower: a millimetre for the start and for each of 59 steps.
        assertNull(advance(0.0, 0.118, 0.002).problem())
        assertNull(advance(0.0, 1.18, 0.02).problem())
        assertTrue(advance(-0.1, 1.0, 0.1).problem()!!.contains("start"))
        assertTrue(advance(0.0, 1.0, 0.0005).problem()!!.contains("step"))
        assertTrue(advance(0.5, 0.55, 0.1).problem()!!.contains("one step above"))
        assertTrue(advance(0.0, 1000.5, 100.0).problem()!!.contains("1000 at most"))
        assertTrue(advance(0.0, 0.12, 0.002).problem()!!.contains("59 steps"))
        assertTrue(advance(0.0, 100.0, 0.001).problem()!!.contains("59 steps"))
        assertEquals("Enter three numbers", advance(0.0, Double.POSITIVE_INFINITY, 0.1).problem())
    }

    @Test
    fun retractionRangesFitTheTower() {
        assertNull(retraction(0.0, 7.9, 0.1).problem())
        assertNull(retraction(1.0, 1.5, 0.5).problem())
        assertTrue(retraction(-1.0, 2.0, 0.1).problem()!!.contains("start"))
        assertTrue(retraction(0.0, 2.0, 0.0).problem()!!.contains("step"))
        assertTrue(retraction(2.0, 2.0, 0.1).problem()!!.contains("one step above"))
        assertTrue(retraction(0.0, 8.0, 0.1).problem()!!.contains("79 steps"))
    }

    @Test
    fun theFormStartsWithTheDesktopsRangeForTheMaterialAndExtruder() {
        fun range(type: String) = CalibrationPrint.defaults(CalibrationTest.TEMPERATURE, type).let { it.start to it.end }
        assertEquals(230.0 to 190.0, range("PLA"))
        assertEquals(230.0 to 190.0, range(""))
        assertEquals(230.0 to 190.0, range("something new"))
        assertEquals(270.0 to 230.0, range("ABS"))
        assertEquals(270.0 to 230.0, range("asa"))
        assertEquals(250.0 to 230.0, range("PETG"))
        assertEquals(280.0 to 240.0, range("PCTG"))
        assertEquals(240.0 to 210.0, range(" TPU "))
        assertEquals(320.0 to 280.0, range("PA-CF"))
        assertEquals(320.0 to 280.0, range("PET-CF"))
        assertEquals(advance(0.0, 0.1, 0.002), CalibrationPrint.defaults(CalibrationTest.PRESSURE_ADVANCE, extruderType = "Direct Drive"))
        assertEquals(advance(0.0, 0.1, 0.002), CalibrationPrint.defaults(CalibrationTest.PRESSURE_ADVANCE))
        assertEquals(advance(0.0, 1.0, 0.02), CalibrationPrint.defaults(CalibrationTest.PRESSURE_ADVANCE, extruderType = "Bowden"))
        assertEquals(retraction(0.0, 2.0, 0.1), CalibrationPrint.defaults(CalibrationTest.RETRACTION))
        for (type in listOf("PLA", "ABS", "PETG", "PCTG", "TPU", "PA-CF")) assertNull(type, CalibrationPrint.defaults(CalibrationTest.TEMPERATURE, type).problem())
    }

    private val profile = mapOf(
        "filament_type" to "PLA", "extruder_type" to "Direct Drive", "nozzle_temperature" to "220", "nozzle_temperature_initial_layer" to "225",
        "enable_pressure_advance" to "0", "pressure_advance" to "0.02", "retraction_length" to "0.8", "filament_retraction_length" to "nil",
        "filament_flow_ratio" to "0.98",
    )

    private fun changes(test: CalibrationTest, value: Double, values: Map<String, String> = profile) =
        CalibrationResult.changes(test, value, values).associate { it.key to (it.old to it.new) }

    @Test
    fun aTemperatureResultKeepsTheFirstLayersDifference() {
        assertEquals(
            mapOf("nozzle_temperature" to ("220" to "205"), "nozzle_temperature_initial_layer" to ("225" to "210")),
            changes(CalibrationTest.TEMPERATURE, 205.0),
        )
        // Two extruders' values: the first one's count.
        val two = profile + mapOf("nozzle_temperature" to "220,240", "nozzle_temperature_initial_layer" to "215,240")
        assertEquals(
            mapOf("nozzle_temperature" to ("220" to "205"), "nozzle_temperature_initial_layer" to ("215" to "200")),
            changes(CalibrationTest.TEMPERATURE, 205.0, two),
        )
        // The first layer stays inside what a nozzle temperature can be, and a profile without values still takes the result.
        assertEquals("155", changes(CalibrationTest.TEMPERATURE, 155.0, profile + ("nozzle_temperature_initial_layer" to "200")).getValue("nozzle_temperature_initial_layer").second)
        assertEquals(
            mapOf("nozzle_temperature" to ("" to "205"), "nozzle_temperature_initial_layer" to ("" to "205")),
            changes(CalibrationTest.TEMPERATURE, 205.0, emptyMap()),
        )
        assertNotNull(CalibrationResult.problem(CalibrationTest.TEMPERATURE, 150.0))
        assertNotNull(CalibrationResult.problem(CalibrationTest.TEMPERATURE, 205.5))
        assertNotNull(CalibrationResult.problem(CalibrationTest.TEMPERATURE, null))
        assertTrue(changes(CalibrationTest.TEMPERATURE, 501.0).isEmpty())
    }

    @Test
    fun aPressureAdvanceResultSwitchesItOnWithTheValue() {
        val found = CalibrationResult.changes(CalibrationTest.PRESSURE_ADVANCE, 0.046, profile)
        assertEquals(mapOf("enable_pressure_advance" to ("off" to "on"), "pressure_advance" to ("0.02" to "0.046")), found.associate { it.key to (it.old to it.new) })
        assertEquals(mapOf("enable_pressure_advance" to "1", "pressure_advance" to "0.046"), CalibrationResult.values(found))
        assertEquals("on" to "on", changes(CalibrationTest.PRESSURE_ADVANCE, 0.0, profile + ("enable_pressure_advance" to "1")).getValue("enable_pressure_advance"))
        assertNotNull(CalibrationResult.problem(CalibrationTest.PRESSURE_ADVANCE, -0.01))
        assertNotNull(CalibrationResult.problem(CalibrationTest.PRESSURE_ADVANCE, 2.5))
        assertNull(CalibrationResult.problem(CalibrationTest.PRESSURE_ADVANCE, 2.0))
    }

    @Test
    fun aRetractionResultGoesWhereTheLengthComesFrom() {
        assertEquals(mapOf("retraction_length" to ("0.8" to "0.6")), changes(CalibrationTest.RETRACTION, 0.6))
        assertEquals(mapOf("retraction_length" to ("0.8" to "0.6")), changes(CalibrationTest.RETRACTION, 0.6, profile - "filament_retraction_length"))
        // A material with a length of its own goes before the printer's, so that is the one to change.
        assertEquals(
            mapOf("filament_retraction_length" to ("1.2" to "0.6")),
            changes(CalibrationTest.RETRACTION, 0.6, profile + ("filament_retraction_length" to "1.2")),
        )
        assertNotNull(CalibrationResult.problem(CalibrationTest.RETRACTION, 20.5))
        assertNull(CalibrationResult.problem(CalibrationTest.RETRACTION, 0.0))
    }

    @Test
    fun aFlowResultIsTheTilesShareOfTheProfilesRatio() {
        assertEquals(listOf(-20, -15, -10, -5, 0, 5, 10, 15, 20), CalibrationResult.tiles(CalibrationTest.FLOW_RATE_1))
        assertEquals((-9..0).toList(), CalibrationResult.tiles(CalibrationTest.FLOW_RATE_2))
        assertTrue(CalibrationResult.tiles(CalibrationTest.TEMPERATURE).isEmpty())
        assertEquals(mapOf("filament_flow_ratio" to ("0.98" to "1.029")), changes(CalibrationTest.FLOW_RATE_1, 5.0))
        assertEquals(mapOf("filament_flow_ratio" to ("0.98" to "0.9506")), changes(CalibrationTest.FLOW_RATE_2, -3.0))
        assertEquals(mapOf("filament_flow_ratio" to ("0.98" to "0.98")), changes(CalibrationTest.FLOW_RATE_2, 0.0))
        // Only the numbers that are on a tile, and only with a ratio to start from.
        assertNotNull(CalibrationResult.problem(CalibrationTest.FLOW_RATE_1, 7.0))
        assertNotNull(CalibrationResult.problem(CalibrationTest.FLOW_RATE_2, 5.0))
        assertNotNull(CalibrationResult.problem(CalibrationTest.FLOW_RATE_2, -2.5))
        assertTrue(changes(CalibrationTest.FLOW_RATE_1, 7.0).isEmpty())
        assertTrue(changes(CalibrationTest.FLOW_RATE_1, 5.0, profile - "filament_flow_ratio").isEmpty())
    }

    @Test
    fun everySettingAResultChangesIsOneTheFormReads() {
        for (test in CalibrationTest.entries) {
            val value = when (test) {
                CalibrationTest.TEMPERATURE -> 200.0
                CalibrationTest.FLOW_RATE_1, CalibrationTest.FLOW_RATE_2 -> 0.0
                else -> 0.5
            }
            val keys = CalibrationResult.changes(test, value, profile + ("filament_retraction_length" to "1")).map { it.key } +
                CalibrationResult.changes(test, value, profile).map { it.key }
            assertTrue(test.name, keys.isNotEmpty() && CalibrationResult.KEYS.containsAll(keys))
        }
    }

    @Test
    fun aCalibrationPrintTakesTheModelsPlace() {
        val dir = tmp.newFolder("import")
        File(dir, "model.stl").writeText("solid")
        val importer = ModelImporter(object : ContentResolver(null) {}, dir)
        val print = CalibrationPrint(CalibrationTest.RETRACTION, 0.0, 2.0, 0.1)
        val model = importer.calibration(print)
        assertEquals(ModelType.CALIBRATION, model.type)
        assertEquals(print, model.calibration)
        assertEquals("Retraction tower", model.displayName)
        assertEquals(File(dir, "model.pscal"), model.file)
        assertEquals(print, CalibrationPrint.fromJson(model.file.readText()))
        assertEquals(model.file.length(), model.sizeBytes)
        assertEquals(listOf("model.pscal"), dir.list()!!.toList())

        // A range that cannot be printed makes no file, and the one before stays.
        val refused = runCatching { importer.calibration(print.copy(step = 0.0)) }.exceptionOrNull()
        assertTrue(refused is IOException && refused.message!!.contains("step"))
        assertEquals(print, CalibrationPrint.fromJson(File(dir, "model.pscal").readText()))
    }

    @Test
    fun aCalibrationFileIsNeverAFileThatIsOpened() {
        assertFalse(ModelType.CALIBRATION.opened)
        assertTrue(ModelType.entries.filter { it != ModelType.CALIBRATION }.all { it.opened })
        assertFalse(ModelDownloader.isModelName("tower.pscal"))
        val text = CalibrationPrint.defaults(CalibrationTest.TEMPERATURE).toJson().toByteArray()
        assertNull(ModelFiles.detect("tower.pscal", text, text.size.toLong()))
        assertNull(ModelFiles.detect(null, text, text.size.toLong()))
    }
}
