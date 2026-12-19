package io.github.reyvanza.pocketslicer.ui

/**
 * The bundled licence notices are markdown (headings, tables, links, code). The
 * About screen has no markdown renderer, so this turns them into plain lines
 * for it. No Android types: unit-tested on the JVM.
 */
object LegalMarkdown {
    data class Line(val text: String, val heading: Boolean = false)

    private val LINK = Regex("""\[([^\]]*)]\(([^)]*)\)""")
    private val HEADING = Regex("""^#{1,6}\s""")
    private val SEPARATOR = Regex("""^\|?\s*:?-{3,}:?\s*(\|\s*:?-{3,}:?\s*)*\|?$""")

    fun toLines(markdown: String): List<Line> {
        val raw = markdown.lines()
        val out = mutableListOf<Line>()
        var inFence = false
        for ((i, line) in raw.withIndex()) {
            val t = line.trim()
            when {
                t.startsWith("```") -> inFence = !inFence
                inFence -> out += Line(line.trimEnd())
                t.isEmpty() -> if (out.isNotEmpty() && out.last().text.isNotEmpty()) out += Line("")
                SEPARATOR.matches(t) -> Unit
                HEADING.containsMatchIn(t) -> out += Line(inline(t.trimStart('#').trim()), heading = true)
                t.startsWith("|") -> {
                    // A table's header row only labels the columns: the separator right after it marks it.
                    val isHeader = raw.getOrNull(i + 1)?.trim()?.let { SEPARATOR.matches(it) } == true
                    if (!isHeader) {
                        val cells = t.trim('|').split('|').map { inline(it.trim()) }
                        out += Line("• " + cells.joinToString(" – "))
                    }
                }
                else -> out += Line(inline(t))
            }
        }
        while (out.lastOrNull()?.text == "") out.removeAt(out.size - 1)
        return out
    }

    private fun inline(text: String): String =
        LINK.replace(text) { m -> if (m.groupValues[1] == m.groupValues[2]) m.groupValues[2] else "${m.groupValues[1]} (${m.groupValues[2]})" }
            .replace("**", "").replace("`", "")
}
