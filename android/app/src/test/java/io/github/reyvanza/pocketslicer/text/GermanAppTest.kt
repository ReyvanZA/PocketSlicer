package io.github.reyvanza.pocketslicer.text

import io.github.reyvanza.pocketslicer.profile.PresetEdits
import io.github.reyvanza.pocketslicer.profile.PresetStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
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
    fun theStepsOfASliceAreGerman() {
        assertEquals("Generiere G-Code", EngineTexts.of("Generating G-code"))
        assertEquals(Locale.GERMAN, Texts.language())
    }
}
