package io.github.reyvanza.pocketslicer.text

import io.github.reyvanza.pocketslicer.R
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The texts of res/values/strings.xml for unit tests, which have no Android resources, so that they
 * check the sentences a person reads. Found by Texts through META-INF/services.
 */
class StringsXml(folder: String) : Texts.Source {
    // ServiceLoader needs a constructor without arguments.
    constructor() : this("values")

    private val content = read(File("src/main/res/$folder/strings.xml"))
    private val english = read(File("src/main/res/values/strings.xml"))
    private val names: Map<Int, String> = (R.string::class.java.fields + R.plurals::class.java.fields).associate { it.getInt(null) to it.name }

    override fun text(id: Int, args: Array<out Any?>): String = fill(content.texts.getValue(names.getValue(id)), args)

    override fun english(id: Int): String = english.texts.getValue(names.getValue(id))

    override fun plural(id: Int, count: Int, args: Array<out Any?>): String =
        fill(content.plurals.getValue(names.getValue(id)).getValue(if (count == 1) "one" else "other"), args)

    override fun asset(path: String): String = File("src/main/assets/$path").readText()

    private fun fill(text: String, args: Array<out Any?>) = if (args.isEmpty()) text else String.format(Locale.ROOT, text, *args)

    /** The names in translated are the texts that a language must have; a few, such as the app's name, are the same in all. */
    class Content(val translated: Set<String>, val texts: Map<String, String>, val plurals: Map<String, Map<String, String>>)

    companion object {
        fun read(file: File): Content {
            val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
            fun elements(of: Element, tag: String) = of.getElementsByTagName(tag).let { l -> (0 until l.length).map { l.item(it) as Element } }
            return Content(
                elements(root, "string").filter { it.getAttribute("translatable") != "false" }.map { it.getAttribute("name") }.toSet(),
                elements(root, "string").associate { it.getAttribute("name") to unescape(it.textContent) },
                elements(root, "plurals").associate { p ->
                    p.getAttribute("name") to elements(p, "item").associate { it.getAttribute("quantity") to unescape(it.textContent) }
                },
            )
        }

        /** As Android reads the text of a string: white space around it is dropped, \' and \u0020 stand for a character. */
        private fun unescape(raw: String): String = Regex("""\\(u[0-9a-fA-F]{4}|.)""").replace(raw.trim().replace(Regex("\\s+"), " ")) {
            val c = it.groupValues[1]
            when {
                c.length == 5 -> c.drop(1).toInt(16).toChar().toString()
                c == "n" -> "\n"
                else -> c
            }
        }
    }
}
