package io.github.reyvanza.pocketslicer.text

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EngineTextsTest {
    private val german = EngineTexts.Table.parse(File("src/main/assets/setting-texts/de.json").readText())

    @Test
    fun aSettingIsShownInTheLanguageOfTheTable() {
        assertEquals("Schichthöhe", german.of("Layer height"))
        assertEquals("Qualität", german.of("Quality"))
    }

    @Test
    fun aTextThatIsNotInTheTableStaysEnglish() {
        assertEquals("Something new", german.of("Something new"))
        assertEquals("Something new 5", german.of("Something new 5"))
        assertEquals("", german.of(""))
    }

    @Test
    fun aProgressStepKeepsItsLayerNumber() {
        val table = EngineTexts.Table(mapOf("Generating G-code: layer %1%" to "G-Code: Schicht %1%", "holes at layer %d" to "Löcher in Schicht %d"))
        assertEquals("G-Code: Schicht 120", table.of("Generating G-code: layer 120"))
        assertEquals("Löcher in Schicht 7", table.of("holes at layer 7"))
        assertEquals("from 1 to 2", table.of("from 1 to 2"))
        assertTrue(german.of("Generating G-code: layer 120").let { "120" in it && it != "Generating G-code: layer 120" })
    }

    @Test
    fun englishHasNoTable() {
        assertEquals("Layer height", EngineTexts.of("Layer height"))
    }

    @Test
    fun everyTableIsReadableAndHasTheSettingsThatPeopleChangeMost() {
        val files = File("src/main/assets/setting-texts").listFiles().orEmpty()
        assertTrue(files.isNotEmpty())
        for (f in files) {
            val o = JSONObject(f.readText())
            assertTrue("${f.name}: ${o.length()} texts", o.length() > 850)
            for (key in listOf("Layer height", "Wall loops", "Nozzle temperature", "Quality", "Speed")) assertTrue("${f.name}: $key", o.has(key))
        }
    }
}
