package io.github.reyvanza.pocketslicer.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Every language says everything that English says, with the same values in it. */
class TranslationsTest {
    private val english = StringsXml.read(File("src/main/res/values/strings.xml"))
    private val languages = File("src/main/res").listFiles().orEmpty()
        .filter { it.name.startsWith("values-") && File(it, "strings.xml").exists() }
        .associate { it.name.removePrefix("values-") to StringsXml.read(File(it, "strings.xml")) }

    private fun placeholders(text: String) = Regex("""%(\d+\$[sd]|%)""").findAll(text).map { it.value }.toSet()

    @Test
    fun theAppHasTheLanguagesItNames() {
        assertEquals(setOf("de", "es", "fr", "nl", "zh-rCN"), languages.keys)
        val gradle = File("build.gradle.kts").readText()
        val filters = Regex("""localeFilters \+= listOf\((.*)\)""").find(gradle)!!.groupValues[1]
        assertEquals(languages.keys + "en", Regex("\"([^\"]+)\"").findAll(filters).map { it.groupValues[1] }.toSet())
    }

    @Test
    fun everyLanguageHasEveryTextAndNoOther() {
        for ((language, content) in languages) {
            assertEquals(language, english.translated, content.texts.keys)
            assertEquals(language, english.plurals.keys, content.plurals.keys)
        }
    }

    @Test
    fun aTranslationHasTheSamePlaceholdersAsTheEnglish() {
        for ((language, content) in languages) {
            for ((name, text) in content.texts) {
                assertTrue("$language $name is empty", text.isNotBlank())
                assertEquals("$language $name", placeholders(english.texts.getValue(name)), placeholders(text))
            }
            for ((name, forms) in content.plurals) {
                val expected = placeholders(english.plurals.getValue(name).getValue("other"))
                for ((quantity, text) in forms) assertEquals("$language $name $quantity", expected, placeholders(text))
            }
        }
    }

    @Test
    fun pluralsHaveTheFormsOfTheirLanguage() {
        val forms = mapOf(
            "de" to setOf("one", "other"),
            "nl" to setOf("one", "other"),
            "es" to setOf("one", "many", "other"),
            "fr" to setOf("one", "many", "other"),
            "zh-rCN" to setOf("other"),
        )
        for ((language, content) in languages) {
            for ((name, texts) in content.plurals) assertEquals("$language $name", forms.getValue(language), texts.keys)
        }
    }

    @Test
    fun aSentenceNamesAButtonOrScreenByItsOwnWords() {
        // The text that is named, and the sentences that name it.
        val named = mapOf(
            "open_model" to listOf("open_link_hint", "link_needs_sign_in"),
            "scale_to_fit" to listOf("hint_too_big"),
            "scale_inches" to listOf("hint_tiny"),
            "scale_cm" to listOf("hint_tiny"),
            "tool_undo" to listOf("auto_orient_done"),
            "nav_prepare" to listOf("slice_needs_model"),
            "nav_print" to listOf("webcam_switch_help"),
            "settings_title" to listOf("setting_fix_quick"),
            "advanced_title" to listOf("setting_fix_profile"),
        )
        for ((language, content) in languages + ("en" to english)) {
            for ((name, sentences) in named) {
                for (sentence in sentences) {
                    val word = content.texts.getValue(name)
                    assertTrue("$language $sentence does not name \"$word\"", word in content.texts.getValue(sentence))
                }
            }
            val saveAsNew = content.texts.getValue("save_as_new").removeSuffix("…")
            assertTrue("$language edit_builtin_hint", saveAsNew in content.texts.getValue("edit_builtin_hint"))
        }
    }

    @Test
    fun aLanguageUsesItsOwnTableOfEngineTexts() {
        for ((language, content) in languages) {
            assertEquals(language, content.texts["engine_texts_table"])
            assertTrue(language, File("src/main/assets/setting-texts/$language.json").exists())
        }
    }

    @Test
    fun theSentencesOfEveryLanguageCanBeFilled() {
        val values = arrayOf<Any?>("a", "b", "c", "d")
        for ((language, content) in languages) {
            for ((name, text) in content.texts + content.plurals.flatMap { (n, forms) -> forms.map { "$n ${it.key}" to it.value } }) {
                // A text without placeholders is shown as it is, and may have a bare "20 %".
                if (!Regex("%\\d").containsMatchIn(text)) continue
                val numbers = Array<Any?>(4) { i -> if ("%${i + 1}\$d" in text) 7 else values[i] }
                runCatching { String.format(java.util.Locale.ROOT, text, *numbers) }
                    .onFailure { throw AssertionError("$language $name: ${it.message}") }
            }
        }
    }
}
