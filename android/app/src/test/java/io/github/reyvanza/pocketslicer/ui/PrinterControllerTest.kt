package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.printer.PrinterConfig
import io.github.reyvanza.pocketslicer.printer.PrinterException
import io.github.reyvanza.pocketslicer.printer.PrinterLink
import io.github.reyvanza.pocketslicer.printer.PrinterStatus
import io.github.reyvanza.pocketslicer.printer.PrinterStore
import io.github.reyvanza.pocketslicer.printer.UploadResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class PrinterControllerTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeLink : PrinterLink {
        var status: Result<PrinterStatus> = Result.success(PrinterStatus("ready", "v0.9.3"))
        var upload: Result<UploadResult>? = null
        val uploads = mutableListOf<Triple<PrinterConfig, String, Boolean>>()
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun status(config: PrinterConfig) = status.getOrThrow()

        override suspend fun upload(config: PrinterConfig, file: File, name: String, print: Boolean, progress: (Int) -> Unit): UploadResult {
            uploads += Triple(config, name, print)
            progress(0)
            gate?.await()
            progress(100)
            return upload?.getOrThrow() ?: UploadResult(name, printStarted = print, printQueued = false)
        }
    }

    private val link = FakeLink()
    private val storeFile get() = File(tmp.root, "printer.json")

    private fun TestScope.controller() = PrinterController(this, PrinterStore(storeFile), link, StandardTestDispatcher(testScheduler))

    private fun gcode() = tmp.newFile("cube_PLA_0.2mm.gcode").apply { writeText("G28\n") }

    @Test fun startsWithTheSavedPrinter() = runTest {
        assertNull(controller().state.value.config)
        controller().save("ender3.local", "key")
        assertEquals("http://ender3.local", controller().state.value.config?.address.toString())
        assertEquals("key", controller().state.value.config?.apiKey)
    }

    @Test fun saveRejectsABadAddress() = runTest {
        val c = controller()
        assertNotNull(c.save("not an address", ""))
        assertNull(c.state.value.config)
        assertNull(PrinterStore(storeFile).load())
    }

    @Test fun forgetRemovesIt() = runTest {
        val c = controller()
        c.save("192.168.1.50", "")
        c.forget()
        assertNull(c.state.value.config)
        assertNull(PrinterStore(storeFile).load())
    }

    @Test fun testReportsKlipperState() = runTest {
        val c = controller()
        c.test("192.168.1.50", "")
        assertEquals(CheckState.Checking, c.state.value.check)
        advanceUntilIdle()
        assertEquals(CheckState.Ok(PrinterStatus("ready", "v0.9.3")), c.state.value.check)
        // Testing does not save.
        assertNull(c.state.value.config)
    }

    @Test fun testFailureShowsTheReason() = runTest {
        link.status = Result.failure(PrinterException("Could not reach the printer"))
        val c = controller()
        c.test("192.168.1.50", "")
        advanceUntilIdle()
        assertEquals(CheckState.Failed("Could not reach the printer"), c.state.value.check)
        c.test("bad address here", "")
        assertTrue(c.state.value.check is CheckState.Failed)
        c.clearCheck()
        assertEquals(CheckState.Idle, c.state.value.check)
    }

    @Test fun sendWithoutAPrinterDoesNothing() = runTest {
        val c = controller()
        c.send(gcode(), print = false)
        advanceUntilIdle()
        assertEquals(SendState.Idle, c.state.value.send)
        assertTrue(link.uploads.isEmpty())
    }

    @Test fun sendUploadsOnly() = runTest {
        val c = controller()
        c.save("192.168.1.50", "k")
        val g = gcode()
        c.send(g, print = false)
        assertEquals(SendState.Sending(g, false), c.state.value.send)
        advanceUntilIdle()
        val sent = c.state.value.send as SendState.Sent
        assertEquals(g, sent.gcode)
        assertEquals("cube_PLA_0.2mm.gcode", sent.remoteName)
        assertEquals(false, sent.print)
        assertEquals("http://192.168.1.50/viewer?filename=gcodes%2Fcube_PLA_0.2mm.gcode", sent.address.viewerUrl(sent.remoteName))
        assertEquals(Triple(c.state.value.config!!, "cube_PLA_0.2mm.gcode", false), link.uploads.single())
        assertEquals("Sent cube_PLA_0.2mm.gcode to the printer", c.state.value.message)
    }

    @Test fun printStartsIt() = runTest {
        val c = controller()
        c.save("192.168.1.50", "")
        c.send(gcode(), print = true)
        advanceUntilIdle()
        val sent = c.state.value.send as SendState.Sent
        assertTrue(sent.print && sent.printStarted)
        assertEquals("Printing cube_PLA_0.2mm.gcode", c.state.value.message)
    }

    @Test fun printThatDidNotStartSaysSo() = runTest {
        link.upload = Result.success(UploadResult("cube_PLA_0.2mm.gcode", printStarted = false, printQueued = false))
        val c = controller()
        c.save("192.168.1.50", "")
        c.send(gcode(), print = true)
        advanceUntilIdle()
        assertTrue(c.state.value.message!!.contains("did not start"))
    }

    @Test fun oneSendAtATimeWithProgressAndCancel() = runTest {
        link.gate = CompletableDeferred()
        val c = controller()
        c.save("192.168.1.50", "")
        val g = gcode()
        c.send(g, print = false)
        advanceUntilIdle()
        assertEquals(SendState.Sending(g, false, 0), c.state.value.send)
        c.send(g, print = true) // ignored while sending
        c.forget() // ignored while sending
        assertNotNull(c.state.value.config)
        assertEquals(1, link.uploads.size)
        c.cancelSend()
        advanceUntilIdle()
        assertEquals(SendState.Idle, c.state.value.send)
        assertEquals("Upload canceled", c.state.value.message)
    }

    @Test fun failedSendShowsTheReason() = runTest {
        link.upload = Result.failure(PrinterException("The G-code is too large for the printer's web server."))
        val c = controller()
        c.save("192.168.1.50", "")
        val g = gcode()
        c.send(g, print = false)
        advanceUntilIdle()
        assertEquals(SendState.Failed(g, false, "The G-code is too large for the printer's web server."), c.state.value.send)
    }
}
