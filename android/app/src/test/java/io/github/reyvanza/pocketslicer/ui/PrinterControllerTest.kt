package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.printer.OtherPrinterException
import io.github.reyvanza.pocketslicer.printer.PrintAction
import io.github.reyvanza.pocketslicer.printer.PrintState
import io.github.reyvanza.pocketslicer.printer.PrinterType
import io.github.reyvanza.pocketslicer.printer.PrinterConfig
import io.github.reyvanza.pocketslicer.printer.WebcamConfig
import io.github.reyvanza.pocketslicer.printer.WebcamSuggestion
import io.github.reyvanza.pocketslicer.printer.PrinterException
import io.github.reyvanza.pocketslicer.printer.PrintSnapshot
import io.github.reyvanza.pocketslicer.printer.PrinterLink
import io.github.reyvanza.pocketslicer.printer.PrinterStatus
import io.github.reyvanza.pocketslicer.printer.PrinterStore
import io.github.reyvanza.pocketslicer.printer.UploadCanceledException
import io.github.reyvanza.pocketslicer.printer.UploadResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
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
        var status: Result<PrinterStatus> = Result.success(PrinterStatus(PrinterType.KLIPPER, true, "ready", "v0.9.3"))
        var statusOf: ((PrinterConfig) -> PrinterStatus)? = null
        val statusAsked = mutableListOf<PrinterConfig>()
        var upload: Result<UploadResult>? = null
        val uploads = mutableListOf<Triple<PrinterConfig, String, Boolean>>()
        var gate: CompletableDeferred<Unit>? = null

        val snapshots = ArrayDeque<Result<PrintSnapshot>>()
        var snapshotCalls = 0
        override suspend fun printSnapshot(config: PrinterConfig): PrintSnapshot {
            snapshotCalls++
            return (if (snapshots.size > 1) snapshots.removeFirst() else snapshots.first()).getOrThrow()
        }

        val controls = mutableListOf<PrintAction>()
        var controlFailure: Exception? = null
        override suspend fun control(config: PrinterConfig, action: PrintAction) {
            controls += action
            controlFailure?.let { throw it }
        }

        var cameras: Result<List<WebcamSuggestion>> = Result.success(emptyList())
        override suspend fun webcams(config: PrinterConfig) = cameras.getOrThrow()

        var statusCalls = 0
        override suspend fun status(config: PrinterConfig): PrinterStatus {
            statusCalls++
            statusAsked += config
            return statusOf?.invoke(config) ?: status.getOrThrow()
        }

        var lastPart: CompletableDeferred<Unit>? = null

        override suspend fun upload(
            config: PrinterConfig,
            file: File,
            name: String,
            print: Boolean,
            progress: (Int) -> Unit,
            canceled: () -> Boolean,
        ): UploadResult {
            uploads += Triple(config, name, print)
            progress(0)
            lastPart?.await()
            if (canceled()) throw UploadCanceledException()
            progress(100)
            gate?.await()
            return upload?.getOrThrow() ?: UploadResult(name, printStarted = print, printQueued = false)
        }
    }

    private val link = FakeLink()
    private val storeFile get() = File(tmp.root, "printer.json")

    private fun TestScope.controller() = PrinterController(this, PrinterStore(storeFile), link, StandardTestDispatcher(testScheduler), pollMs = 1_000)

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

    @Test fun aBadPortIsExplainedAndNothingIsTried() = runTest {
        val c = controller()
        for (bad in listOf("192.168.1.50:0", "192.168.1.50:99999")) {
            c.test(bad, "")
            advanceUntilIdle()
            val failed = c.state.value.check as CheckState.Failed
            assertEquals("The port must be a number from 1 to 65535", failed.error)
            assertEquals("The port must be a number from 1 to 65535", c.save(bad, ""))
        }
        assertEquals(null, c.state.value.config)
        assertEquals(CheckState.Failed("The port must be a number from 1 to 65535"), c.state.value.check)
        assertEquals(0, link.statusCalls)
    }

    @Test fun testReportsKlipperState() = runTest {
        val c = controller()
        c.test("192.168.1.50", "")
        assertEquals(CheckState.Checking, c.state.value.check)
        advanceUntilIdle()
        assertEquals(CheckState.Ok(PrinterStatus(PrinterType.KLIPPER, true, "ready", "v0.9.3")), c.state.value.check)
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
        assertEquals("http://192.168.1.50/viewer?filename=gcodes%2Fcube_PLA_0.2mm.gcode", sent.printer.viewerUrl(sent.remoteName))
        assertEquals(Triple(c.state.value.config!!, "cube_PLA_0.2mm.gcode", false), link.uploads.single())
        assertNull(c.state.value.message)
    }

    @Test fun printStartsIt() = runTest {
        val c = controller()
        c.save("192.168.1.50", "")
        c.send(gcode(), print = true)
        advanceUntilIdle()
        val sent = c.state.value.send as SendState.Sent
        assertTrue(sent.print && sent.printStarted)
        assertNull(c.state.value.message)
    }

    @Test fun printThatDidNotStartSaysSo() = runTest {
        link.upload = Result.success(UploadResult("cube_PLA_0.2mm.gcode", printStarted = false, printQueued = false))
        val c = controller()
        c.save("192.168.1.50", "")
        c.send(gcode(), print = true)
        advanceUntilIdle()
        val sent = c.state.value.send as SendState.Sent
        assertTrue(!sent.printStarted && !sent.printQueued)
    }

    @Test fun oneSendAtATimeWithProgressAndCancel() = runTest {
        val part = CompletableDeferred<Unit>().also { link.lastPart = it }
        val c = controller()
        c.save("192.168.1.50", "")
        val g = gcode()
        c.send(g, print = false)
        advanceUntilIdle()
        assertEquals(SendState.Sending(g, false, 0), c.state.value.send)
        c.send(g, print = true)
        c.forget()
        assertNotNull(c.state.value.config)
        assertEquals(1, link.uploads.size)
        c.cancelSend()
        part.complete(Unit)
        advanceUntilIdle()
        assertEquals(SendState.Idle, c.state.value.send)
        assertEquals("Upload canceled", c.state.value.message)
        link.lastPart = null
        c.send(g, print = false)
        advanceUntilIdle()
        assertTrue(c.state.value.send is SendState.Sent)
    }

    @Test fun cancelAfterAllIsSentStillShowsThePrintersAnswer() = runTest {
        val answer = CompletableDeferred<Unit>().also { link.gate = it }
        val c = controller()
        c.save("192.168.1.50", "")
        val g = gcode()
        c.send(g, print = true)
        advanceUntilIdle()
        assertEquals(SendState.Sending(g, true, 100), c.state.value.send)
        c.cancelSend()
        answer.complete(Unit)
        advanceUntilIdle()
        assertTrue((c.state.value.send as SendState.Sent).printStarted)
    }

    @Test fun aNewResultDropsTheOldSend() = runTest {
        val c = controller()
        c.save("192.168.1.50", "")
        c.send(gcode(), print = false)
        advanceUntilIdle()
        assertTrue(c.state.value.send is SendState.Sent)
        c.resultChanged()
        assertEquals(SendState.Idle, c.state.value.send)
    }

    @Test fun resultChangedLeavesASendRunning() = runTest {
        link.gate = CompletableDeferred()
        val c = controller()
        c.save("192.168.1.50", "")
        c.send(gcode(), print = false)
        advanceUntilIdle()
        c.resultChanged()
        assertTrue(c.state.value.send is SendState.Sending)
        link.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("Sent cube_PLA_0.2mm.gcode to the printer", c.state.value.message)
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

    private fun snap(state: PrintState, progress: Float = 0.5f) =
        PrintSnapshot(state, "a.gcode", progress, 60, 200f, 210f, 60f, 60f)

    @Test fun monitoringPollsUntilThePrintIsOver() = runTest {
        val c = controller()
        c.save("192.168.1.50", "")
        link.snapshots += Result.success(snap(PrintState.PRINTING, 0.2f))
        link.snapshots += Result.success(snap(PrintState.COMPLETE, 1f))
        c.startMonitoring()
        runCurrent()
        assertEquals(0.2f, (c.state.value.monitor as MonitorState.Live).snapshot.progress)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(PrintState.COMPLETE, (c.state.value.monitor as MonitorState.Live).snapshot.state)
        val calls = link.snapshotCalls
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(calls, link.snapshotCalls)
    }

    @Test fun monitoringKeepsTheLastReadingWhenTheLinkDrops() = runTest {
        val c = controller()
        c.save("192.168.1.50", "")
        link.snapshots += Result.success(snap(PrintState.PRINTING))
        link.snapshots += Result.failure(java.io.IOException("gone"))
        c.startMonitoring()
        runCurrent()
        advanceTimeBy(1_001)
        runCurrent()
        val m = c.state.value.monitor as MonitorState.Lost
        assertEquals("gone", m.error)
        assertEquals(PrintState.PRINTING, m.last?.state)
        c.stopMonitoring()
    }

    @Test fun stopMonitoringStopsPolling() = runTest {
        val c = controller()
        c.save("192.168.1.50", "")
        link.snapshots += Result.success(snap(PrintState.PRINTING))
        c.startMonitoring()
        runCurrent()
        c.stopMonitoring()
        val calls = link.snapshotCalls
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(calls, link.snapshotCalls)
        assertEquals(MonitorState.Idle, c.state.value.monitor)
    }

    @Test fun monitoringNeedsASavedPrinter() = runTest {
        val c = controller()
        c.startMonitoring()
        assertEquals(MonitorState.Idle, c.state.value.monitor)
    }

    @Test fun monitoringIgnoresThePreviousJobsFinishedState() = runTest {
        val c = controller()
        c.save("192.168.1.50", "")
        link.snapshots += Result.success(snap(PrintState.COMPLETE, 1f))
        link.snapshots += Result.success(snap(PrintState.PRINTING, 0.1f))
        c.startMonitoring()
        runCurrent()
        assertEquals(MonitorState.Connecting, c.state.value.monitor)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(PrintState.PRINTING, (c.state.value.monitor as MonitorState.Live).snapshot.state)
        c.stopMonitoring()
    }

    @Test fun monitoringKeepsTheReadingThroughSeveralFailures() = runTest {
        val c = controller()
        c.save("192.168.1.50", "")
        link.snapshots += Result.success(snap(PrintState.PRINTING))
        link.snapshots += Result.failure(java.io.IOException("gone"))
        c.startMonitoring()
        runCurrent()
        advanceTimeBy(3_001)
        runCurrent()
        assertEquals(PrintState.PRINTING, (c.state.value.monitor as MonitorState.Lost).last?.state)
        c.stopMonitoring()
    }

    @Test fun savingADifferentPrinterStopsMonitoring() = runTest {
        val c = controller()
        c.save("192.168.1.50", "")
        link.snapshots += Result.success(snap(PrintState.PRINTING))
        c.startMonitoring()
        runCurrent()
        c.save("192.168.1.51", "")
        assertEquals(MonitorState.Idle, c.state.value.monitor)
    }

    @Test fun controlsTheRunningPrintAndReadsItAgain() = runTest {
        val c = controller()
        c.save("192.168.1.50", "")
        link.snapshots += Result.success(snap(PrintState.PAUSED))
        c.control(PrintAction.PAUSE)
        runCurrent()
        assertEquals(listOf(PrintAction.PAUSE), link.controls)
        assertNull(c.state.value.controlling)
        assertEquals(PrintState.PAUSED, (c.state.value.monitor as MonitorState.Live).snapshot.state)
    }

    @Test fun aRefusedControlShowsAMessage() = runTest {
        val c = controller()
        c.save("192.168.1.50", "")
        link.snapshots += Result.success(snap(PrintState.PRINTING))
        link.controlFailure = PrinterException("The printer refused")
        c.control(PrintAction.CANCEL)
        runCurrent()
        assertNull(c.state.value.controlling)
        assertEquals("Could not cancel the print: The printer refused", c.state.value.message)
    }

    @Test fun controlWithoutAPrinterDoesNothing() = runTest {
        val c = controller()
        c.control(PrintAction.PAUSE)
        runCurrent()
        assertTrue(link.controls.isEmpty())
    }

    @Test fun theCameraSettingIsSavedWithThePrinter() = runTest {
        val c = controller()
        assertNull(c.save("192.168.1.50", "", true, "/webcam/?action=stream"))
        assertEquals(WebcamConfig(true, "/webcam/?action=stream"), c.state.value.config?.webcam)
        assertEquals(WebcamConfig(true, "/webcam/?action=stream"), PrinterStore(storeFile).load()?.webcam)
    }

    @Test fun anEnabledCameraNeedsAnAddress() = runTest {
        val c = controller()
        assertEquals(WebcamConfig.NEEDS_ADDRESS, c.save("192.168.1.50", "", true, " "))
        assertNull(c.state.value.config)
        assertEquals(WebcamConfig.NOT_AN_ADDRESS, c.save("192.168.1.50", "", true, "ftp://cam/x"))
        assertNull(c.save("192.168.1.50", "", false, "nonsense address"))
    }

    @Test fun findsTheCamerasThePrinterKnows() = runTest {
        val c = controller()
        link.cameras = Result.success(listOf(WebcamSuggestion("Front", "/webcam/?action=stream")))
        c.findCameras("192.168.1.50", "")
        runCurrent()
        assertEquals(CameraLookup.Found(listOf(WebcamSuggestion("Front", "/webcam/?action=stream"))), c.state.value.cameraLookup)
    }

    @Test fun noCamerasListedOrNoAnswerIsAnError() = runTest {
        val c = controller()
        c.findCameras("192.168.1.50", "")
        runCurrent()
        assertTrue(c.state.value.cameraLookup is CameraLookup.Failed)
        link.cameras = Result.failure(PrinterException("Could not reach the printer"))
        c.findCameras("192.168.1.50", "")
        runCurrent()
        assertEquals(CameraLookup.Failed("Could not reach the printer"), c.state.value.cameraLookup)
        c.findCameras("not an address", "")
        assertTrue(c.state.value.cameraLookup is CameraLookup.Failed)
    }

    private val octoStatus = PrinterStatus(PrinterType.OCTOPRINT, true, "Operational", "2.0.3")

    @Test fun aTestFindsAnOctoPrintWhereKlipperWasChosen() = runTest {
        link.statusOf = { if (it.type == PrinterType.OCTOPRINT) octoStatus else throw OtherPrinterException("The printer has no Moonraker API at this address.") }
        val c = controller()
        c.test("192.168.1.50", "key")
        advanceUntilIdle()
        assertEquals(CheckState.Ok(octoStatus), c.state.value.check)
        assertEquals(listOf(PrinterType.KLIPPER, PrinterType.OCTOPRINT), link.statusAsked.map { it.type })
        assertEquals(listOf("key", "key"), link.statusAsked.map { it.apiKey })
        assertEquals(1, link.statusAsked.map { it.address }.distinct().size)
    }

    @Test fun aTestFindsAKlipperPrinterWhereOctoPrintWasChosen() = runTest {
        val klipper = PrinterStatus(PrinterType.KLIPPER, true, "ready", "v0.9.3")
        link.statusOf = { if (it.type == PrinterType.KLIPPER) klipper else throw OtherPrinterException("This is a Klipper printer", PrinterType.KLIPPER) }
        val c = controller()
        c.test("192.168.1.50", "key", PrinterType.OCTOPRINT)
        advanceUntilIdle()
        assertEquals(CheckState.Ok(klipper), c.state.value.check)
    }

    @Test fun whenNeitherKindAnswersTheChosenKindsReasonIsShown() = runTest {
        link.statusOf = {
            if (it.type == PrinterType.KLIPPER) throw OtherPrinterException("no Moonraker here") else throw PrinterException("OctoPrint asks for an API key.")
        }
        val c = controller()
        c.test("192.168.1.50", "")
        advanceUntilIdle()
        assertEquals(CheckState.Failed("no Moonraker here"), c.state.value.check)
        assertEquals(2, link.statusCalls)
    }

    @Test fun anOrdinaryFailureDoesNotAskTheOtherKind() = runTest {
        link.status = Result.failure(PrinterException("Could not reach the printer"))
        val c = controller()
        c.test("192.168.1.50", "", PrinterType.OCTOPRINT)
        advanceUntilIdle()
        assertEquals(CheckState.Failed("Could not reach the printer"), c.state.value.check)
        assertEquals(1, link.statusCalls)
    }

    @Test fun thePrinterTypeIsSavedAndUsedForSending() = runTest {
        val c = controller()
        assertNull(c.save("octopi.local", "key", type = PrinterType.OCTOPRINT))
        assertEquals(PrinterType.OCTOPRINT, controller().state.value.config?.type)
        val g = gcode()
        c.send(g, print = false)
        advanceUntilIdle()
        assertEquals(PrinterType.OCTOPRINT, link.uploads.single().first.type)
        val sent = c.state.value.send as SendState.Sent
        assertEquals("http://octopi.local/", sent.printer.viewerUrl(sent.remoteName))
    }

    @Test fun octoPrintNeedsAnApiKey() = runTest {
        val c = controller()
        assertEquals(PrinterController.NEEDS_KEY, c.save("octopi.local", "  ", type = PrinterType.OCTOPRINT))
        assertNull(c.state.value.config)
        assertNull(c.save("octopi.local", "", type = PrinterType.KLIPPER))
    }

    @Test fun changingOnlyTheTypeIsAChange() = runTest {
        val c = controller()
        assertNull(c.save("192.168.1.50", "key"))
        assertNull(c.save("192.168.1.50", "key", type = PrinterType.OCTOPRINT))
        assertEquals(PrinterType.OCTOPRINT, PrinterStore(storeFile).load()?.type)
    }

    @Test fun theAddressHelpNamesTheChosenKindsWebInterface() = runTest {
        val c = controller()
        assertTrue(c.save("not an address", "k", type = PrinterType.OCTOPRINT)!!.contains("you open OctoPrint with"))
        assertTrue(c.save("not an address", "k")!!.contains("you open Mainsail with"))
    }

    @Test fun aPrintCancelledFromTheAppReadsAsCancelledOnAPrinterThatOnlyGoesIdle() = runTest {
        val c = controller()
        c.save("octopi.local", "key", type = PrinterType.OCTOPRINT)
        link.snapshots += Result.success(snap(PrintState.PRINTING))
        link.snapshots += Result.success(snap(PrintState.IDLE, 0f))
        c.startMonitoring()
        runCurrent()
        c.control(PrintAction.CANCEL)
        runCurrent()
        assertEquals(PrintState.CANCELLED, (c.state.value.monitor as MonitorState.Live).snapshot.state)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(PrintState.CANCELLED, (c.state.value.monitor as MonitorState.Live).snapshot.state)
        val calls = link.snapshotCalls
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(calls, link.snapshotCalls)
    }

    @Test fun anIdlePrinterIsNotCalledCancelledWithoutACancelAndNotForTheNextPrint() = runTest {
        val c = controller()
        c.save("octopi.local", "key", type = PrinterType.OCTOPRINT)
        link.snapshots += Result.success(snap(PrintState.IDLE, 0f))
        c.control(PrintAction.PAUSE)
        runCurrent()
        assertEquals(PrintState.IDLE, (c.state.value.monitor as MonitorState.Live).snapshot.state)
        c.control(PrintAction.CANCEL)
        runCurrent()
        assertEquals(PrintState.CANCELLED, (c.state.value.monitor as MonitorState.Live).snapshot.state)
        c.send(gcode(), print = true)
        advanceUntilIdle()
        c.control(PrintAction.RESUME)
        runCurrent()
        assertEquals(PrintState.IDLE, (c.state.value.monitor as MonitorState.Live).snapshot.state)
    }

    @Test fun aRefusedCancelLeavesAnIdlePrinterIdle() = runTest {
        val c = controller()
        c.save("octopi.local", "key", type = PrinterType.OCTOPRINT)
        link.snapshots += Result.success(snap(PrintState.IDLE, 0f))
        link.controlFailure = PrinterException("OctoPrint refused")
        c.control(PrintAction.CANCEL)
        runCurrent()
        link.controlFailure = null
        c.control(PrintAction.PAUSE)
        runCurrent()
        assertEquals(PrintState.IDLE, (c.state.value.monitor as MonitorState.Live).snapshot.state)
    }
}
