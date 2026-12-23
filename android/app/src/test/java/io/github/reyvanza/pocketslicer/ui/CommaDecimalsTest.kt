package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.SettingDef
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.Locale

/** On a phone in German, French, Spanish or Dutch the keyboard types a decimal comma. The engine gets a point. */
class CommaDecimalsTest {
    private val before = Locale.getDefault()

    @Before
    fun aGermanPhone() = Locale.setDefault(Locale.GERMANY)

    @After
    fun back() = Locale.setDefault(before)

    @Test
    fun aTypedCommaIsAPoint() {
        val height = SettingDef(key = "layer_height", label = "Layer height", category = "Quality", type = "float")
        assertEquals("0,2", InputRules.setting(height, "0,2", "0,"))
        assertNull(SettingValues.check(height, "0,2"))
        assertEquals("0.2", SettingValues.normalized(height, "0,2"))
        val density = SettingDef(key = "sparse_infill_density", label = "Density", category = "Strength", type = "percent")
        assertEquals("12.5%", SettingValues.normalized(density, "12,5"))
        assertEquals("100,5", InputRules.scale("100,5", "100,"))
        assertEquals(1.005, Format.parsePercent("100,5")!!, 1e-9)
        assertEquals(0.02, CalibrationText.parse("0,02")!!, 1e-9)
    }

    @Test
    fun numbersForTheEngineAndTheScreenKeepThePoint() {
        assertEquals("0.16", QuickSettings.mm(0.16))
        assertEquals("0.16", Format.number(0.16))
        assertEquals("0.20", Format.layerHeight(0.2f))
        assertEquals("100.5", Format.percent(1.005))
        assertEquals("1.10 m, 3.3 g", Format.filament(1097.66, 3.27))
    }
}
