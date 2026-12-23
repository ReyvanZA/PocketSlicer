package io.github.reyvanza.pocketslicer.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class LogcatTest {
    @Test
    fun readsWhatTheCommandPrints() {
        assumeTrue(File("/bin/printf").canExecute() || File("/usr/bin/printf").canExecute())
        assertEquals("one\ntwo\n", Logcat(listOf("printf", "one\\ntwo\\n")).read())
    }

    @Test
    fun aMissingCommandGivesAMessageNotACrash() {
        val text = Logcat(listOf("/no/such/logcat-binary")).read()
        assertTrue(text.startsWith("(could not read the log: "))
    }

    @Test
    fun aStalledCommandIsGivenUpOn() {
        assumeTrue(File("/bin/sleep").canExecute() || File("/usr/bin/sleep").canExecute())
        val started = System.nanoTime()
        val text = Logcat(listOf("sleep", "30"), timeoutMs = 300).read()
        assertEquals("(could not read the log: it took too long)", text)
        assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000)
    }

    @Test
    fun anUnclearedLogReadsTheLastLines() {
        assertEquals(listOf("logcat", "-d", "-t", "4000", "-v", "threadtime"), Logcat.commandFor(null))
    }

    @Test
    fun aClearedLogReadsOnlyFromTheClearTime() {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val command = Logcat.commandFor(1_735_000_000_123L, utc)
        assertEquals(listOf("logcat", "-d", "-t", "12-24 00:26:40.123", "-v", "threadtime"), command)
    }

    @Test
    fun theMarkRemembersTheClearTimeUntilReset() {
        LogClearMark.reset()
        assertEquals(null, LogClearMark.clearedAt)
        LogClearMark.clear(42L)
        assertEquals(42L, LogClearMark.clearedAt)
        LogClearMark.reset()
        assertEquals(null, LogClearMark.clearedAt)
    }

    @Test
    fun aLongReadKeepsOnlyTheNewestLines() {
        assumeTrue(File("/usr/bin/seq").canExecute() || File("/bin/seq").canExecute())
        val lines = Logcat(listOf("seq", "1", "5000")).read().lines().filter { it.isNotEmpty() }
        assertEquals(Logcat.LINES, lines.size)
        assertEquals("5000", lines.last())
    }
}
