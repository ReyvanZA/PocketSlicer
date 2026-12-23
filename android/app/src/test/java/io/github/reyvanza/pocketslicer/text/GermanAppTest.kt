package io.github.reyvanza.pocketslicer.text

import io.github.reyvanza.pocketslicer.model.CalibrationPrint
import io.github.reyvanza.pocketslicer.model.CalibrationTest
import io.github.reyvanza.pocketslicer.model.ImportedModel
import io.github.reyvanza.pocketslicer.model.ModelType
import io.github.reyvanza.pocketslicer.profile.PresetEdits
import io.github.reyvanza.pocketslicer.profile.PresetStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.Locale

/** What the app does with its texts when they are not English. */
class GermanAppTest {
    @Before
    fun speakGerman() = Texts.use(StringsXml("values-de"))

    @After
    fun speakEnglishAgain() = Texts.use(null)

    private fun find(query: String) = PresetEdits.visible(PresetEdits.printerFields, true, query).flatMap { it.second }.map { it.key }

    @Test
    fun aPrinterSettingIsFoundByItsGermanAndItsEnglishName() {
        assertTrue("machine_max_speed_x" in find("maximum speed x"))
        assertEquals(listOf("nozzle_diameter"), find("nozzle diameter"))
        assertEquals(listOf("nozzle_diameter"), find("Düsendurchmesser"))
        assertTrue("machine_max_speed_x" in find("Machine limits"))
        assertEquals(emptyList<String>(), find("no such setting"))
    }

    @Test
    fun theNameOfACopyKeepsItsWholeEnding() {
        assertEquals("PLA (Kopie)", PresetStore.copyName("PLA"))
        for (length in 45..70) {
            val name = PresetStore.copyName("x".repeat(length))
            assertTrue("$length: $name", name.endsWith(" (Kopie)") && name.length <= PresetStore.MAX_NAME)
            assertEquals("kept whole when it is saved", name, PresetStore.capName(name))
        }
    }

    @Test
    fun aCalibrationPrintIsShownInGermanAndItsFileIsNamedInEnglish() {
        val print = CalibrationPrint(CalibrationTest.TEMPERATURE, 230.0, 190.0, 5.0)
        val model = ImportedModel(print.test.fileName, ModelType.CALIBRATION, File("model.pscal"), 1, print)
        assertEquals("Temperature tower", model.displayName)
        assertEquals(print.test.modelName, model.title)
        assertNotEquals(model.displayName, model.title)
        assertEquals("cube.stl", ImportedModel("cube.stl", ModelType.STL, File("cube.stl"), 1).title)
    }

    @Test
    fun theStepsOfASliceAreGerman() {
        assertEquals("Generiere G-Code", EngineTexts.of("Generating G-code"))
        assertEquals(Locale.GERMAN, Texts.language())
    }
}
