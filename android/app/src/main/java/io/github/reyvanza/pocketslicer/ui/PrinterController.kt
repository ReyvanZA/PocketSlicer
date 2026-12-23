package io.github.reyvanza.pocketslicer.ui

import android.util.Log
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.printer.OtherPrinterException
import io.github.reyvanza.pocketslicer.printer.PrintState
import io.github.reyvanza.pocketslicer.printer.PrinterAddress
import io.github.reyvanza.pocketslicer.printer.PrinterType
import io.github.reyvanza.pocketslicer.printer.PrinterConfig
import io.github.reyvanza.pocketslicer.printer.PrintAction
import io.github.reyvanza.pocketslicer.printer.PrinterLink
import io.github.reyvanza.pocketslicer.printer.WebcamConfig
import io.github.reyvanza.pocketslicer.printer.WebcamSuggestion
import io.github.reyvanza.pocketslicer.printer.PrintSnapshot
import io.github.reyvanza.pocketslicer.printer.PrinterStatus
import io.github.reyvanza.pocketslicer.printer.PrinterStore
import io.github.reyvanza.pocketslicer.printer.UploadCanceledException
import io.github.reyvanza.pocketslicer.text.Texts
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

sealed interface SendState {
    data object Idle : SendState
    data class Sending(val gcode: File, val print: Boolean, val percent: Int = 0) : SendState
    data class Sent(
        val gcode: File,
        val print: Boolean,
        val remoteName: String,
        val printStarted: Boolean,
        val printQueued: Boolean,
        val printer: PrinterConfig,
    ) : SendState
    data class Failed(val gcode: File, val print: Boolean, val error: String) : SendState
}

sealed interface MonitorState {
    data object Idle : MonitorState
    data object Connecting : MonitorState
    data class Live(val snapshot: PrintSnapshot) : MonitorState
    data class Lost(val error: String, val last: PrintSnapshot?) : MonitorState
}

sealed interface CameraLookup {
    data object Idle : CameraLookup
    data object Looking : CameraLookup
    data class Found(val cameras: List<WebcamSuggestion>) : CameraLookup
    data class Failed(val error: String) : CameraLookup
}

data class PrinterUiState(
    val controlling: PrintAction? = null,
    val cameraLookup: CameraLookup = CameraLookup.Idle,
    val monitor: MonitorState = MonitorState.Idle,
    val config: PrinterConfig? = null,
    val check: CheckState = CheckState.Idle,
    val send: SendState = SendState.Idle,
    val message: String? = null,
)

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
    @Volatile private var cancelRequested = false
    private var resultGone = false

    // OctoPrint has no state for a cancelled print: it is idle again. A cancel that the printer took
    // from this app is remembered, so that the print it ended reads as cancelled.
    @Volatile private var cancelTaken = false

    val sendingNow: Boolean get() = _state.value.send is SendState.Sending

    fun configFrom(addressText: String, apiKey: String, type: PrinterType = PrinterType.KLIPPER): Result<PrinterConfig> {
        val address = PrinterAddress.parse(addressText)
            ?: return Result.failure(
                IllegalArgumentException(
                    PrinterAddress.portProblem(addressText)
                        ?: PrinterAddress.cleartextProblem(addressText)
                        ?: Texts.of(R.string.printer_enter_address, webInterface(type)),
                ),
            )
        return Result.success(PrinterConfig(address, apiKey.trim(), type = type))
    }

    fun save(
        addressText: String,
        apiKey: String,
        webcamEnabled: Boolean = false,
        webcamUrl: String = "",
        type: PrinterType = PrinterType.KLIPPER,
    ): String? {
        val parsed = configFrom(addressText, apiKey, type).getOrElse { return it.message }
        if (type == PrinterType.OCTOPRINT && parsed.apiKey.isEmpty()) return NEEDS_KEY
        WebcamConfig.problem(webcamEnabled, webcamUrl, parsed.address)?.let { return it }
        val config = parsed.copy(webcam = WebcamConfig(webcamEnabled, webcamUrl.trim()))
        if (config == _state.value.config) return null
        stopMonitoring()
        val saved = runCatching { store.save(config) }
        saved.exceptionOrNull()?.let { return it.message ?: Texts.of(R.string.printer_not_saved) }
        _state.update { it.copy(config = config, message = Texts.of(R.string.printer_saved)) }
        return null
    }

    fun forget() {
        if (sendingNow) return
        checking?.cancel()
        stopMonitoring()
        store.clear()
        _state.update { PrinterUiState(message = Texts.of(R.string.printer_removed)) }
    }

    /**
     * Asks the printer at the address for its state as a printer of [type]. When it answers as the
     * other kind, that kind is asked, and the result carries the type that was found.
     */
    fun test(addressText: String, apiKey: String, type: PrinterType = PrinterType.KLIPPER) {
        val config = configFrom(addressText, apiKey, type).getOrElse { e ->
            _state.update { it.copy(check = CheckState.Failed(e.message.orEmpty())) }
            return
        }
        checking?.cancel()
        _state.update { it.copy(check = CheckState.Checking) }
        checking = scope.launch {
            val result = try {
                CheckState.Ok(withContext(io) { statusOfEitherType(config) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CheckState.Failed(e.message ?: e.javaClass.simpleName)
            }
            _state.update { it.copy(check = result) }
        }
    }

    private suspend fun statusOfEitherType(config: PrinterConfig): PrinterStatus = try {
        link.status(config)
    } catch (e: OtherPrinterException) {
        val other = e.actual ?: PrinterType.entries.first { it != config.type }
        if (other == config.type) throw e
        try {
            link.status(config.copy(type = other))
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            // The first answer is about the type that was chosen, so it is the one to show.
            throw e
        }
    }

    fun clearCheck() {
        checking?.cancel()
        _state.update { it.copy(check = CheckState.Idle) }
    }

    fun send(gcode: File, print: Boolean) {
        val config = _state.value.config ?: return
        if (sendingNow) return
        cancelRequested = false
        resultGone = false
        cancelTaken = false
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
                SendState.Sent(gcode, print, r.remoteName, r.printStarted, r.printQueued, config)
            } catch (e: CancellationException) {
                throw e
            } catch (_: UploadCanceledException) {
                _state.update { it.copy(send = SendState.Idle, message = Texts.of(R.string.upload_canceled)) }
                return@launch
            } catch (e: Exception) {
                SendState.Failed(gcode, print, e.message ?: e.javaClass.simpleName)
            }
            Log.i(TAG, if (next is SendState.Failed) "Send failed: ${next.error}" else "Send finished")
            _state.update { it.copy(send = next, message = if (resultGone) sentMessage(next) else null) }
        }
    }

    fun cancelSend() {
        if (sendingNow) cancelRequested = true
    }

    fun resultChanged() {
        if (sendingNow) {
            resultGone = true
            return
        }
        if (_state.value.send != SendState.Idle) _state.update { it.copy(send = SendState.Idle) }
    }

    private var monitoring: Job? = null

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
                    val snap = shown(withContext(io) { link.printSnapshot(config) })
                    if (!snap.finished) seenActive = true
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

    fun control(action: PrintAction) {
        val config = _state.value.config ?: return
        if (_state.value.controlling != null) return
        _state.update { it.copy(controlling = action) }
        Log.i(TAG, "Print control: $action")
        scope.launch {
            var message: String? = null
            try {
                withContext(io) { link.control(config, action) }
                if (action == PrintAction.CANCEL) cancelTaken = true
                try {
                    val snap = shown(withContext(io) { link.printSnapshot(config) })
                    _state.update { it.copy(monitor = MonitorState.Live(snap)) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = Texts.of(
                    when (action) {
                        PrintAction.PAUSE -> R.string.print_not_paused
                        PrintAction.RESUME -> R.string.print_not_resumed
                        PrintAction.CANCEL -> R.string.print_not_canceled
                    },
                    e.message ?: e.javaClass.simpleName,
                )
            }
            _state.update { it.copy(controlling = null, message = message ?: it.message) }
        }
    }

    private var looking: Job? = null

    private fun shown(snap: PrintSnapshot): PrintSnapshot =
        if (cancelTaken && snap.state == PrintState.IDLE) snap.copy(state = PrintState.CANCELLED) else snap

    fun findCameras(addressText: String, apiKey: String, type: PrinterType = PrinterType.KLIPPER) {
        val config = configFrom(addressText, apiKey, type).getOrElse { e ->
            _state.update { it.copy(cameraLookup = CameraLookup.Failed(e.message.orEmpty())) }
            return
        }
        looking?.cancel()
        _state.update { it.copy(cameraLookup = CameraLookup.Looking) }
        looking = scope.launch {
            val result = try {
                val found = withContext(io) { link.webcams(config) }
                if (found.isEmpty()) CameraLookup.Failed(Texts.of(R.string.camera_none_listed)) else CameraLookup.Found(found)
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
            !s.print -> Texts.of(R.string.sent_uploaded, s.remoteName)
            s.printStarted -> Texts.of(R.string.sent_printing, s.remoteName)
            s.printQueued -> Texts.of(R.string.sent_queued, s.remoteName)
            else -> Texts.of(R.string.sent_not_started, s.remoteName)
        }
        is SendState.Failed -> Texts.of(R.string.sent_failed, s.gcode.name, s.error)
        else -> null
    }

    companion object {
        val NEEDS_KEY get() = Texts.of(R.string.octoprint_needs_key)
        private const val TAG = "PrinterController"
        private const val STALE_POLLS = 5

        /** The web interface a printer of this type is opened with, as the address help names it. */
        fun webInterface(type: PrinterType): String = when (type) {
            PrinterType.KLIPPER -> "Mainsail"
            PrinterType.OCTOPRINT -> "OctoPrint"
        }
    }
}
