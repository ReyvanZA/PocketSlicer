package io.github.reyvanza.pocketslicer.ui

import android.util.Log
import io.github.reyvanza.pocketslicer.printer.PrinterAddress
import io.github.reyvanza.pocketslicer.printer.PrinterConfig
import io.github.reyvanza.pocketslicer.printer.PrintAction
import io.github.reyvanza.pocketslicer.printer.PrinterLink
import io.github.reyvanza.pocketslicer.printer.WebcamConfig
import io.github.reyvanza.pocketslicer.printer.WebcamSuggestion
import io.github.reyvanza.pocketslicer.printer.PrintSnapshot
import io.github.reyvanza.pocketslicer.printer.PrinterStatus
import io.github.reyvanza.pocketslicer.printer.PrinterStore
import io.github.reyvanza.pocketslicer.printer.UploadCanceledException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface CheckState {
    data object Idle : CheckState
    data object Checking : CheckState
    data class Ok(val status: PrinterStatus) : CheckState
    data class Failed(val error: String) : CheckState
}

/** Sending one G-code to the printer. [gcode] ties the state to the result it belongs to. */
sealed interface SendState {
    data object Idle : SendState
    data class Sending(val gcode: File, val print: Boolean, val percent: Int = 0) : SendState
    data class Sent(
        val gcode: File,
        val print: Boolean,
        /** The file's name on the printer. */
        val remoteName: String,
        val printStarted: Boolean,
        val printQueued: Boolean,
        /** Where it went, for "View in printer". */
        val address: PrinterAddress,
    ) : SendState
    data class Failed(val gcode: File, val print: Boolean, val error: String) : SendState
}

/** Watching the print on the printer. */
sealed interface MonitorState {
    data object Idle : MonitorState
    /** Asked, no answer yet. */
    data object Connecting : MonitorState
    data class Live(val snapshot: PrintSnapshot) : MonitorState
    /** The last reading failed; the earlier one, if any, is kept. */
    data class Lost(val error: String, val last: PrintSnapshot?) : MonitorState
}

/** Looking up the cameras the printer knows. */
sealed interface CameraLookup {
    data object Idle : CameraLookup
    data object Looking : CameraLookup
    data class Found(val cameras: List<WebcamSuggestion>) : CameraLookup
    data class Failed(val error: String) : CameraLookup
}

data class PrinterUiState(
    /** A pause, resume or cancel is on its way to the printer. */
    val controlling: PrintAction? = null,
    val cameraLookup: CameraLookup = CameraLookup.Idle,
    val monitor: MonitorState = MonitorState.Idle,
    /** The saved connection; null until one is set up. */
    val config: PrinterConfig? = null,
    val check: CheckState = CheckState.Idle,
    val send: SendState = SendState.Idle,
    /** A one-off message for the screen; cleared with [PrinterController.messageShown]. */
    val message: String? = null,
)

/**
 * The printer connection (Mainsail / Moonraker): set it up, test it, and send
 * a sliced G-code, with or without starting the print. No Android types, so
 * it is unit-tested on the JVM with a fake [PrinterLink]. Call from the main thread.
 */
class PrinterController(
    private val scope: CoroutineScope,
    private val store: PrinterStore,
    private val link: PrinterLink,
    private val io: CoroutineDispatcher,
    private val pollMs: Long = 3_000,
) {
    private val _state = MutableStateFlow(PrinterUiState(config = store.load()))
    val state: StateFlow<PrinterUiState> = _state.asStateFlow()

    private var checking: Job? = null
    /** Set by [cancelSend]; the upload checks it between chunks. */
    @Volatile private var cancelRequested = false
    /** The result being sent left the screen during the upload, so its outcome goes in a message. */
    private var resultGone = false

    val sendingNow: Boolean get() = _state.value.send is SendState.Sending

    /** Reads the settings form; an error message for the screen when the address is not one. */
    fun configFrom(addressText: String, apiKey: String): Result<PrinterConfig> {
        val address = PrinterAddress.parse(addressText)
            ?: return Result.failure(
                IllegalArgumentException(
                    PrinterAddress.portProblem(addressText)
                        ?: PrinterAddress.cleartextProblem(addressText)
                        ?: "Enter the address you open Mainsail with, e.g. 192.168.1.50 or ender3.local",
                ),
            )
        return Result.success(PrinterConfig(address, apiKey.trim()))
    }

    /** Saves the connection. Returns an error for the screen, or null when saved. */
    fun save(addressText: String, apiKey: String, webcamEnabled: Boolean = false, webcamUrl: String = ""): String? {
        val parsed = configFrom(addressText, apiKey).getOrElse { return it.message }
        WebcamConfig.problem(webcamEnabled, webcamUrl, parsed.address)?.let { return it }
        val config = parsed.copy(webcam = WebcamConfig(webcamEnabled, webcamUrl.trim()))
        if (config == _state.value.config) return null
        stopMonitoring()
        val saved = runCatching { store.save(config) }
        saved.exceptionOrNull()?.let { return it.message ?: "Could not save the printer settings" }
        _state.update { it.copy(config = config, message = "Printer saved") }
        return null
    }

    /** Forgets the connection. Not while a G-code is being sent. */
    fun forget() {
        if (sendingNow) return
        checking?.cancel()
        stopMonitoring()
        store.clear()
        _state.update { PrinterUiState(message = "Printer removed") }
    }

    /** Tests a connection (the one being typed, saved or not): reaches Moonraker and reads Klipper's state. */
    fun test(addressText: String, apiKey: String) {
        val config = configFrom(addressText, apiKey).getOrElse { e ->
            _state.update { it.copy(check = CheckState.Failed(e.message.orEmpty())) }
            return
        }
        checking?.cancel()
        _state.update { it.copy(check = CheckState.Checking) }
        checking = scope.launch {
            val result = try {
                CheckState.Ok(withContext(io) { link.status(config) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CheckState.Failed(e.message ?: e.javaClass.simpleName)
            }
            _state.update { it.copy(check = result) }
        }
    }

    /** The test result belongs to the values tested; editing them clears it. */
    fun clearCheck() {
        checking?.cancel()
        _state.update { it.copy(check = CheckState.Idle) }
    }

    /**
     * Uploads [gcode] to the saved printer's G-code folder under its own name,
     * and starts printing it when [print] is true. One at a time.
     */
    fun send(gcode: File, print: Boolean) {
        val config = _state.value.config ?: return
        if (sendingNow) return
        cancelRequested = false
        resultGone = false
        _state.update { it.copy(send = SendState.Sending(gcode, print), message = null) }
        Log.i(TAG, "Sending ${gcode.name} to the printer" + if (print) " and printing" else "")
        scope.launch {
            val next = try {
                val r = withContext(io) {
                    link.upload(config, gcode, gcode.name, print, progress = { pct ->
                        _state.update { st ->
                            val s = st.send
                            if (s is SendState.Sending && s.gcode == gcode) st.copy(send = s.copy(percent = pct)) else st
                        }
                    }, canceled = { cancelRequested })
                }
                SendState.Sent(gcode, print, r.remoteName, r.printStarted, r.printQueued, config.address)
            } catch (e: CancellationException) {
                throw e
            } catch (_: UploadCanceledException) {
                _state.update { it.copy(send = SendState.Idle, message = "Upload canceled") }
                return@launch
            } catch (e: Exception) {
                SendState.Failed(gcode, print, e.message ?: e.javaClass.simpleName)
            }
            Log.i(TAG, if (next is SendState.Failed) "Send failed: ${next.error}" else "Send finished")
            // The result's card shows the outcome; a message too would cover the buttons
            // under it. Only a result that has left the screen needs the message.
            _state.update { it.copy(send = next, message = if (resultGone) sentMessage(next) else null) }
        }
    }

    /**
     * Stops the upload while the file is still being sent. Once all of it is
     * sent the printer may already be printing it, so the answer is awaited and shown.
     */
    fun cancelSend() {
        if (sendingNow) cancelRequested = true
    }

    /**
     * The sliced result changed (a new slice, an import, or changed settings):
     * a finished send belonged to the old one. While sending, the outcome is
     * kept and also shown as a message, since its card is gone.
     */
    fun resultChanged() {
        if (sendingNow) {
            resultGone = true
            return
        }
        if (_state.value.send != SendState.Idle) _state.update { it.copy(send = SendState.Idle) }
    }

    private var monitoring: Job? = null

    /**
     * Reads the printer's print job every few seconds until [stopMonitoring],
     * or until the job is over (complete, cancelled, error). Safe to call again.
     */
    fun startMonitoring() {
        val config = _state.value.config ?: return
        if (monitoring?.isActive == true) return
        _state.update { it.copy(monitor = MonitorState.Connecting) }
        monitoring = scope.launch {
            var seenActive = false
            var polls = 0
            while (true) {
                polls++
                try {
                    val snap = withContext(io) { link.printSnapshot(config) }
                    if (!snap.finished) seenActive = true
                    // Right after a print starts the printer can still report the last job's
                    // "complete" or "standby"; wait for it to move on before believing it.
                    val stale = snap.finished && !seenActive && polls <= STALE_POLLS
                    if (!stale) _state.update { it.copy(monitor = MonitorState.Live(snap)) }
                    if (snap.finished && !stale) return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _state.update {
                        val kept = when (val m = it.monitor) {
                            is MonitorState.Live -> m.snapshot
                            is MonitorState.Lost -> m.last
                            else -> null
                        }
                        it.copy(monitor = MonitorState.Lost(e.message ?: e.javaClass.simpleName, kept))
                    }
                }
                delay(pollMs)
            }
        }
    }

    /**
     * Pauses, resumes or cancels the running print, then reads the printer once
     * so the screen shows the new state. One at a time.
     */
    fun control(action: PrintAction) {
        val config = _state.value.config ?: return
        if (_state.value.controlling != null) return
        _state.update { it.copy(controlling = action) }
        Log.i(TAG, "Print control: $action")
        scope.launch {
            var message: String? = null
            try {
                withContext(io) { link.control(config, action) }
                try {
                    val snap = withContext(io) { link.printSnapshot(config) }
                    _state.update { it.copy(monitor = MonitorState.Live(snap)) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The next poll shows the state; the control itself went through.
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "Could not ${action.name.lowercase()} the print: ${e.message ?: e.javaClass.simpleName}"
            }
            _state.update { it.copy(controlling = null, message = message ?: it.message) }
        }
    }

    private var looking: Job? = null

    /** Asks the printer at the address and key being typed (saved or not) which cameras it knows, to fill in the camera address. */
    fun findCameras(addressText: String, apiKey: String) {
        val config = configFrom(addressText, apiKey).getOrElse { e ->
            _state.update { it.copy(cameraLookup = CameraLookup.Failed(e.message.orEmpty())) }
            return
        }
        looking?.cancel()
        _state.update { it.copy(cameraLookup = CameraLookup.Looking) }
        looking = scope.launch {
            val result = try {
                val found = withContext(io) { link.webcams(config) }
                if (found.isEmpty()) CameraLookup.Failed("The printer lists no camera. Enter the address yourself.") else CameraLookup.Found(found)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CameraLookup.Failed(e.message ?: e.javaClass.simpleName)
            }
            _state.update { it.copy(cameraLookup = result) }
        }
    }

    fun clearCameraLookup() {
        looking?.cancel()
        _state.update { it.copy(cameraLookup = CameraLookup.Idle) }
    }

    fun stopMonitoring() {
        monitoring?.cancel()
        monitoring = null
        _state.update { it.copy(monitor = MonitorState.Idle) }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun sentMessage(s: SendState): String? = when (s) {
        is SendState.Sent -> when {
            !s.print -> "Sent ${s.remoteName} to the printer"
            s.printStarted -> "Printing ${s.remoteName}"
            s.printQueued -> "Sent ${s.remoteName}; it is in the printer's queue"
            else -> "Sent ${s.remoteName}, but the printer did not start it. It may be busy or not ready."
        }
        is SendState.Failed -> "Could not send ${s.gcode.name}: ${s.error}"
        else -> null
    }

    private companion object {
        const val TAG = "PrinterController"
        /** Polls that may still show the previous job before a finished state is believed. */
        const val STALE_POLLS = 5
    }
}
