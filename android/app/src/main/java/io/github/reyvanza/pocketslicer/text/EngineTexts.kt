package io.github.reyvanza.pocketslicer.text

import io.github.reyvanza.pocketslicer.R
import org.json.JSONObject

/**
 * The engine's names, helps, choices and progress steps in the app's language. The engine sends them
 * in English; the tables are OrcaSlicer's own translations, made by tools/setting_texts.py. A text
 * that is not in the table stays English.
 */
object EngineTexts {
    private const val FOLDER = "setting-texts"

    @Volatile private var loaded: Pair<String, Table>? = null

    fun of(english: String): String = table().of(english)

    /** Reads the table of the current language, so that the first text on a screen does not wait for it. */
    fun prepare() {
        table()
    }

    private fun table(): Table {
        // A values folder names its table, so these texts always have the language of the others.
        val language = Texts.of(R.string.engine_texts_table)
        loaded?.let { (of, table) -> if (of == language) return table }
        val table = if (language.isEmpty()) Table(emptyMap()) else Table.parse(Texts.asset("$FOLDER/$language.json"))
        loaded = language to table
        return table
    }

    class Table(private val texts: Map<String, String>) {
        fun of(english: String): String {
            texts[english]?.let { return it }
            // "Generating G-code: layer 12" is in the table as "Generating G-code: layer %1%".
            val number = NUMBER.findAll(english).singleOrNull()?.value ?: return english
            for (sign in PLACEHOLDERS) texts[english.replace(number, sign)]?.let { return it.replace(sign, number) }
            return english
        }

        companion object {
            private val NUMBER = Regex("[0-9]+")
            private val PLACEHOLDERS = listOf("%1%", "%d")

            fun parse(json: String): Table {
                val o = JSONObject(json)
                return Table(o.keys().asSequence().associateWith { o.getString(it) })
            }
        }
    }
}
