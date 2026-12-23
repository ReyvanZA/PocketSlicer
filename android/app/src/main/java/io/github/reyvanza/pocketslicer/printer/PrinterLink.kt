package io.github.reyvanza.pocketslicer.printer

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.text.Texts
import java.io.File
import java.io.IOException

/** The software on the printer that the app talks to. [id] is what the saved printer file holds. */
enum class PrinterType(val id: String) {
    /** Klipper with Moonraker, as Mainsail and Fluidd use it. */
    KLIPPER("klipper"),
    OCTOPRINT("octoprint"),
    ;

    companion object {
        /** A file from before the type was saved is a Klipper printer, the only kind there was. */
        fun fromId(id: String?): PrinterType = entries.firstOrNull { it.id == id } ?: KLIPPER
    }
}

data class PrinterConfig(
    val address: PrinterAddress,
    val apiKey: String = "",
    val webcam: WebcamConfig = WebcamConfig(),
    val type: PrinterType = PrinterType.KLIPPER,
) {
    /** The page of the printer's own web interface that shows an uploaded file, or its front page. */
    fun viewerUrl(remoteName: String): String = when (type) {
        PrinterType.KLIPPER -> address.viewerUrl(remoteName)
        PrinterType.OCTOPRINT -> address.dashboardUrl
    }
}

/**
 * What a connection test found. [ready] says that a print can start now; [state] is the printer's own
 * word for its state, shown when it is not ready; [version] is that of Moonraker or OctoPrint.
 */
data class PrinterStatus(
    val type: PrinterType,
    val ready: Boolean,
    val state: String,
    val version: String,
)

/** The state of a print, in words of the app's own that every kind of printer is mapped to. */
enum class PrintState {
    PRINTING,
    PAUSED,
    COMPLETE,
    CANCELLED,
    ERROR,
    IDLE,
    ;

    /** A print is on the printer: it can be paused, resumed or cancelled. */
    val running: Boolean get() = this == PRINTING || this == PAUSED
}

data class PrintSnapshot(
    val state: PrintState,
    val filename: String,
    val progress: Float,
    val elapsedSeconds: Int,
    val hotendTemp: Float,
    val hotendTarget: Float,
    val bedTemp: Float,
    val bedTarget: Float,
    val message: String = "",
) {
    val finished: Boolean get() = !state.running
}

enum class PrintAction { PAUSE, RESUME, CANCEL }

data class UploadResult(val remoteName: String, val printStarted: Boolean, val printQueued: Boolean)

open class PrinterException(message: String, cause: Throwable? = null) : IOException(message, cause)

class UploadCanceledException : PrinterException(Texts.of(R.string.upload_canceled))

/**
 * The address answers, but not as the kind of printer that was asked. [actual] is the kind the answer
 * shows it to be, or null when the answer does not tell.
 */
class OtherPrinterException(message: String, val actual: PrinterType? = null, cause: Throwable? = null) :
    PrinterException(message, cause)

interface PrinterLink {
    suspend fun status(config: PrinterConfig): PrinterStatus

    suspend fun printSnapshot(config: PrinterConfig): PrintSnapshot

    suspend fun control(config: PrinterConfig, action: PrintAction)

    suspend fun webcams(config: PrinterConfig): List<WebcamSuggestion>

    suspend fun upload(
        config: PrinterConfig,
        file: File,
        name: String,
        print: Boolean,
        progress: (Int) -> Unit,
        canceled: () -> Boolean = { false },
    ): UploadResult
}

/** Sends every call to the client for the printer's type. */
class PrinterLinks(
    private val klipper: PrinterLink = MoonrakerClient(),
    private val octoPrint: PrinterLink = OctoPrintClient(),
) : PrinterLink {
    private fun of(config: PrinterConfig): PrinterLink = when (config.type) {
        PrinterType.KLIPPER -> klipper
        PrinterType.OCTOPRINT -> octoPrint
    }

    override suspend fun status(config: PrinterConfig) = of(config).status(config)

    override suspend fun printSnapshot(config: PrinterConfig) = of(config).printSnapshot(config)

    override suspend fun control(config: PrinterConfig, action: PrintAction) = of(config).control(config, action)

    override suspend fun webcams(config: PrinterConfig) = of(config).webcams(config)

    override suspend fun upload(
        config: PrinterConfig,
        file: File,
        name: String,
        print: Boolean,
        progress: (Int) -> Unit,
        canceled: () -> Boolean,
    ) = of(config).upload(config, file, name, print, progress, canceled)
}
