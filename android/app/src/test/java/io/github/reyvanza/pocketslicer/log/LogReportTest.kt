package io.github.reyvanza.pocketslicer.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogReportTest {
    private val redactor = Redactor(listOf("topsecretkey", "192.168.1.50"))

    @Test
    fun hasAboutCrashReportsAndLogWithSecretsHiddenEverywhere() {
        val text = LogReport.build(
            about = "PocketSlicer 1.0 on a phone",
            appLog = "I SliceService: Send failed: connect to 192.168.1.50 refused\nI X: key topsecretkey",
            crashReports = "Crash in app\njava.io.IOException: http://192.168.1.50/x",
            redactor = redactor,
        )
        assertTrue(text.startsWith("PocketSlicer 1.0 on a phone\n"))
        assertTrue(text.indexOf("== Crash reports ==") < text.indexOf("== App log =="))
        assertTrue(text.contains("Crash in app"))
        assertTrue(text.contains("Send failed: connect to [hidden] refused"))
        assertFalse(text.contains("192.168.1.50"))
        assertFalse(text.contains("topsecretkey"))
    }

    @Test
    fun saysSoWhenThereIsNothing() {
        val text = LogReport.build("about", "  ", "", redactor)
        assertTrue(text.contains("(empty)"))
        assertTrue(text.contains("(none;"))
    }

    @Test
    fun aLongLogKeepsTheNewestLinesWholeAndTheCrashReports() {
        val log = (1..5000).joinToString("\n") { "line $it padding padding padding padding" }
        val text = LogReport.build("about", log, "Crash in app", redactor, maxChars = 20_000)
        assertTrue(text.length <= 20_000)
        assertTrue(text.contains("Crash in app"))
        assertTrue(text.contains("[older lines cut]"))
        assertTrue(text.endsWith("line 5000 padding padding padding padding"))
        assertFalse(text.contains("line 1 padding"))
        // Cut at a line start, not in the middle of one.
        val firstKept = text.substringAfter("[older lines cut]\n").lineSequence().first()
        assertTrue(firstKept.startsWith("line "))
    }

    @Test
    fun aTinyLimitStillGivesSomeLog() {
        val text = LogReport.build("about", "a\nb\nc", "", redactor, maxChars = 10)
        assertEquals(true, text.contains("c"))
    }
}
