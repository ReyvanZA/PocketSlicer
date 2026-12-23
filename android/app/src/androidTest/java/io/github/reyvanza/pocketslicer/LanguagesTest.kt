package io.github.reyvanza.pocketslicer

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Android itself picks the texts of each language, and a language the app does not have gets English. */
@RunWith(AndroidJUnit4::class)
class LanguagesTest {
    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun speaking(vararg tags: String): Context =
        app.createConfigurationContext(
            Configuration(app.resources.configuration).apply { setLocales(LocaleList.forLanguageTags(tags.joinToString(","))) },
        )

    @Test
    fun aPhoneGetsItsOwnLanguage() {
        val cancelPrint = mapOf(
            "en-GB" to "Cancel print",
            "de-AT" to "Druck abbrechen",
            "nl-NL" to "Print annuleren",
            "fr-CA" to "Annuler l’impression",
            "es-MX" to "Cancelar impresión",
            "zh-Hans-CN" to "取消打印",
            "it-IT" to "Cancel print",
        )
        for ((tag, text) in cancelPrint) assertEquals(tag, text, speaking(tag).getString(R.string.cancel_print))
        assertEquals("the second language of the phone", "Druck abbrechen", speaking("it-IT", "de-DE").getString(R.string.cancel_print))
    }

    @Test
    fun numbersAndPluralsAreFilledIn() {
        assertEquals("1 Objekt", speaking("de").resources.getQuantityString(R.plurals.plate_objects, 1, 1))
        assertEquals("3 Objekte", speaking("de").resources.getQuantityString(R.plurals.plate_objects, 3, 3))
        assertEquals("3 个对象", speaking("zh-CN").resources.getQuantityString(R.plurals.plate_objects, 3, 3))
        assertTrue("45 %" in speaking("fr").getString(R.string.monitor_printing, 45))
    }

    @Test
    fun everyLanguageHasItsTableOfEngineTextsInTheApp() {
        for (tag in listOf("de", "nl", "fr", "es", "zh-CN")) {
            val table = speaking(tag).getString(R.string.engine_texts_table)
            val texts = JSONObject(app.assets.open("setting-texts/$table.json").use { it.readBytes().decodeToString() })
            assertTrue(tag, texts.getString("Layer height").isNotEmpty())
        }
        assertEquals("", speaking("en").getString(R.string.engine_texts_table))
    }
}
