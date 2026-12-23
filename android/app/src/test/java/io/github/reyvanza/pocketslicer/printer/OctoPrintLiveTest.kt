package io.github.reyvanza.pocketslicer.printer

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runners.MethodSorters

/**
 * The OctoPrint client against a real OctoPrint with its virtual printer. It runs only where
 * OCTOPRINT_URL and OCTOPRINT_KEY name one, as `tools/octoprint_test_server.py` sets them; the
 * server must be on this machine, so that no real printer can be meant.
 */
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class OctoPrintLiveTest {
    @get:Rule val tmp = TemporaryFolder()

    private val url = System.getenv("OCTOPRINT_URL").orEmpty()
    private val key = System.getenv("OCTOPRINT_KEY").orEmpty()
    private val client = OctoPrintClient(connectTimeoutMs = 5_000, readTimeoutMs = 20_000)
    private lateinit var config: PrinterConfig

    @Before fun needsAServerOnThisMachine() {
        assumeTrue("OCTOPRINT_URL and OCTOPRINT_KEY are not set", url.isNotEmpty() && key.isNotEmpty())
        val address = PrinterAddress.parse(url) ?: error("OCTOPRINT_URL is not a printer address: $url")
        check(address.host == "127.0.0.1" || address.host == "localhost") { "The live test only talks to an OctoPrint on this machine" }
        config = PrinterConfig(address, key, type = PrinterType.OCTOPRINT)
    }

    /** Slow moves with a dwell each, so that a print lasts long enough to be paused and cancelled. */
    private fun slowGcode(moves: Int) = buildString {
        append("M105\n")
        for (i in 0 until moves) append("G1 X${i % 100} Y${i % 50} F3000\nG4 P200\n")
    }

    private suspend fun waitFor(what: String, timeoutMs: Long = 30_000, ok: (PrintSnapshot) -> Boolean): PrintSnapshot {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        var last: PrintSnapshot? = null
        while (System.nanoTime() < end) {
            last = client.printSnapshot(config)
            if (ok(last)) return last
            delay(250)
        }
        fail("Timed out waiting for $what; the last reading was $last")
        error("unreachable")
    }

    @Test fun t1_theConnectionTestFindsAReadyOctoPrint() = runBlocking {
        waitFor("the printer to be idle") { it.finished }
        val s = client.status(config)
        assertEquals(PrinterType.OCTOPRINT, s.type)
        assertTrue(s.toString(), s.ready)
        assertEquals("Operational", s.state)
        assertTrue(s.version, Regex("""\d+\.\d+.*""").matches(s.version))
    }

    @Test fun t2_aWrongKeyAndTheWrongKindOfPrinterAreExplained() = runBlocking {
        for ((bad, text) in listOf("" to "asks for an API key", "wrong-key" to "did not accept the API key")) {
            try {
                client.status(config.copy(apiKey = bad))
                fail("expected a PrinterException")
            } catch (e: PrinterException) {
                assertFalse(e is OtherPrinterException)
                assertTrue(e.message.orEmpty(), text in e.message.orEmpty())
            }
        }
        try {
            MoonrakerClient().status(config.copy(type = PrinterType.KLIPPER))
            fail("expected an OtherPrinterException")
        } catch (e: OtherPrinterException) {
            assertTrue(e.message.orEmpty(), "choose OctoPrint as the printer type" in e.message.orEmpty())
        }
    }

    @Test fun t3_anUploadOnlyLeavesThePrinterIdle() = runBlocking {
        waitFor("the printer to be idle") { it.finished }
        val gcode = tmp.newFile("only.gcode").apply { writeText(slowGcode(50)) }
        val progress = mutableListOf<Int>()
        val r = client.upload(config, gcode, "PocketSlicer live upload.gcode", print = false, progress = { progress += it })
        assertFalse(r.printStarted)
        assertFalse(r.printQueued)
        assertTrue(r.remoteName, r.remoteName.endsWith(".gcode"))
        assertEquals(100, progress.last())
        assertTrue(client.printSnapshot(config).finished)
    }

    @Test fun t4_aPrintIsStartedWatchedPausedResumedAndCancelled() = runBlocking {
        waitFor("the printer to be idle") { it.finished }
        val gcode = tmp.newFile("print.gcode").apply { writeText(slowGcode(600)) }
        val r = client.upload(config, gcode, "pocketslicer_live_print.gcode", print = true, progress = {})
        assertTrue("OctoPrint did not start the print", r.printStarted)
        assertEquals("pocketslicer_live_print.gcode", r.remoteName)

        val printing = waitFor("the print to run") { it.state == PrintState.PRINTING && it.progress > 0f }
        assertEquals(r.remoteName, printing.filename)
        assertTrue(printing.toString(), printing.progress < 1f)
        assertTrue(printing.toString(), printing.hotendTemp > 0f && printing.bedTemp > 0f)

        try {
            client.upload(config, gcode, r.remoteName, print = true, progress = {})
            fail("OctoPrint should refuse to overwrite the file it is printing")
        } catch (e: PrinterException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().startsWith("OctoPrint refused: "))
        }

        client.control(config, PrintAction.PAUSE)
        val paused = waitFor("the print to pause") { it.state == PrintState.PAUSED }
        assertFalse(paused.finished)
        client.control(config, PrintAction.RESUME)
        waitFor("the print to go on") { it.state == PrintState.PRINTING }
        client.control(config, PrintAction.CANCEL)
        val over = waitFor("the print to end") { it.finished }
        assertTrue(over.toString(), over.state == PrintState.CANCELLED || over.state == PrintState.IDLE)
        assertEquals(PrintState.IDLE, waitFor("the printer to be idle") { it.state == PrintState.IDLE }.state)

        try {
            client.control(config, PrintAction.PAUSE)
            fail("OctoPrint should refuse to pause when nothing prints")
        } catch (e: PrinterException) {
            assertTrue(e.message.orEmpty(), e.message.orEmpty().startsWith("OctoPrint refused: "))
        }
    }

    @Test fun t5_aPrintThatRunsToItsEndReadsAsComplete() = runBlocking {
        waitFor("the printer to be idle") { it.finished }
        val gcode = tmp.newFile("short.gcode").apply { writeText("M105\nG1 X1 Y1 F3000\nG4 P300\nG1 X2\n") }
        val r = client.upload(config, gcode, "pocketslicer_live_short.gcode", print = true, progress = {})
        assertTrue(r.printStarted)
        val done = waitFor("the print to finish") { it.state == PrintState.COMPLETE }
        assertEquals(1f, done.progress, 0f)
        assertEquals(r.remoteName, done.filename)
    }

    @Test fun t6_theCameraLookupReadsTheSettings() = runBlocking {
        // A fresh OctoPrint has no camera address; the call must still read its settings.
        assertEquals(emptyList<WebcamSuggestion>(), client.webcams(config))
    }
}
