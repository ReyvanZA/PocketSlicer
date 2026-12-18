package io.github.reyvanza.pocketslicer.crash

import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CrashReportsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun reports() = CrashReports(tmp.root.resolve("crash"), about = "PocketSlicer 1.0.0")

    @Test
    fun offByDefaultAndNothingIsKept() {
        val r = reports()
        assertFalse(r.enabled)
        r.recordCrash("app", "main", IllegalStateException("boom"))
        r.recordExit("app:engine", "native crash", "SIGSEGV", 1000)
        assertTrue(r.list().isEmpty())
    }

    @Test
    fun keptWhenOnWithTheStackTrace() {
        val r = reports()
        r.setEnabled(true)
        r.recordCrash("app", "main", IllegalStateException("boom"), nowMs = 0)
        val text = r.list().single().readText()
        assertTrue(text.startsWith("Crash in app (thread main)\nTime (UTC): 1970-01-01T00-00-00.000\nPocketSlicer 1.0.0\n"))
        assertTrue(text.contains("java.lang.IllegalStateException: boom"))
        assertTrue(text.contains("CrashReportsTest"))
    }

    @Test
    fun eachRecordedExitIsKeptOnce() {
        val r = reports()
        r.setEnabled(true)
        r.recordExit("app:engine", "native crash", "SIGSEGV", 1000)
        r.recordExit("app:engine", "native crash", "SIGSEGV", 1000)
        r.recordExit("app:engine", "out of memory", "", 500) // older than the last one seen
        assertEquals(1, r.list().size)
        r.recordExit("app:engine", "out of memory", "", 2000)
        assertEquals(2, r.list().size)
        assertTrue(r.list().first().readText().startsWith("app:engine ended: out of memory"))
        assertTrue(r.list().first().readText().endsWith("(no details)"))
    }

    @Test
    fun onlyTheNewestTenAreKept() {
        val r = reports()
        r.setEnabled(true)
        repeat(12) { r.recordCrash("app", "main", RuntimeException("n$it"), nowMs = it * 1000L) }
        val kept = r.list()
        assertEquals(CrashReports.MAX_REPORTS, kept.size)
        assertTrue(kept.first().readText().contains("n11"))
        assertFalse(kept.any { it.readText().contains("RuntimeException: n0\n") })
    }

    @Test
    fun sameMomentGetsItsOwnFile() {
        val r = reports()
        r.setEnabled(true)
        r.recordCrash("app", "main", RuntimeException("a"), nowMs = 5)
        r.recordCrash("app", "main", RuntimeException("b"), nowMs = 5)
        assertEquals(2, r.list().size)
    }

    @Test
    fun turningOffDeletesTheReports() {
        val r = reports()
        r.setEnabled(true)
        r.recordCrash("app", "main", RuntimeException("a"))
        r.setEnabled(false)
        assertFalse(r.enabled)
        assertTrue(r.list().isEmpty())
    }

    @Test
    fun shareTextJoinsAndCuts() {
        val r = reports()
        r.setEnabled(true)
        r.recordCrash("app", "main", RuntimeException("a"), nowMs = 1)
        r.recordCrash("app", "main", RuntimeException("b"), nowMs = 2)
        val all = r.shareText()
        assertTrue(all.contains("RuntimeException: a") && all.contains("RuntimeException: b"))
        assertTrue(r.shareText(maxChars = 10).endsWith("[cut]"))
    }

    @Test
    fun onlyAbnormalEndsAreReported() {
        assertEquals("native crash", PocketSlicerApp.reasonName(ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertEquals("out of memory", PocketSlicerApp.reasonName(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertNull(PocketSlicerApp.reasonName(ApplicationExitInfo.REASON_USER_REQUESTED))
        assertNull(PocketSlicerApp.reasonName(ApplicationExitInfo.REASON_EXIT_SELF))
    }
}
