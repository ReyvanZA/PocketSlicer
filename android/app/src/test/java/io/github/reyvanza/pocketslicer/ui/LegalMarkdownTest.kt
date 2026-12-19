package io.github.reyvanza.pocketslicer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegalMarkdownTest {
    private val md = """
        # Third-party software

        PocketSlicer is free software. Source: [github](https://example.org/x) and **more**.

        ## Slicing engine

        | Component | Licence |
        | --- | --- |
        | OrcaSlicer 2.5.3 `libslic3r` | AGPL-3.0 |
        | Boost | BSL-1.0 |
    """.trimIndent()

    @Test
    fun headingsTablesLinksAndCodeBecomePlainLines() {
        val lines = LegalMarkdown.toLines(md)
        assertEquals(LegalMarkdown.Line("Third-party software", heading = true), lines.first())
        assertTrue(LegalMarkdown.Line("PocketSlicer is free software. Source: github (https://example.org/x) and more.") in lines)
        assertTrue(LegalMarkdown.Line("Slicing engine", heading = true) in lines)
        assertTrue(LegalMarkdown.Line("• OrcaSlicer 2.5.3 libslic3r – AGPL-3.0") in lines)
        assertTrue(LegalMarkdown.Line("• Boost – BSL-1.0") in lines)
        // the header row and the separator are gone
        assertFalse(lines.any { it.text.contains("---") || it.text.contains("Component") })
        assertFalse(lines.any { it.text.contains('|') || it.text.contains('`') || it.text.contains("**") })
    }

    @Test
    fun theBundledNoticesFileHasNoMarkdownLeft() {
        val file = java.io.File("../../THIRD_PARTY_NOTICES.md").takeIf { it.isFile } ?: java.io.File("../THIRD_PARTY_NOTICES.md")
        if (!file.isFile) return // run from another directory
        val lines = LegalMarkdown.toLines(file.readText())
        assertTrue(lines.size > 10)
        assertFalse(lines.any { it.text.startsWith("#") || it.text.contains("](") || it.text.contains("| ---") })
    }

    @Test
    fun codeBlocksAreKeptAsTheyAre() {
        val lines = LegalMarkdown.toLines("Text\n\n```\n#include <x>\n| a | b |\n```\n#nospace")
        assertEquals(listOf("Text", "", "#include <x>", "| a | b |", "#nospace"), lines.map { it.text })
        assertTrue(lines.none { it.heading })
    }

    @Test
    fun noLeadingOrTrailingBlankLines() {
        val lines = LegalMarkdown.toLines("\n\n# A\n\ntext\n\n\n")
        assertEquals(listOf(LegalMarkdown.Line("A", true), LegalMarkdown.Line(""), LegalMarkdown.Line("text")), lines)
    }
}
