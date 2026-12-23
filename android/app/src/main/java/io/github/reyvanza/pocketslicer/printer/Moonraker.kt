package io.github.reyvanza.pocketslicer.printer

import org.json.JSONException
import org.json.JSONObject
import java.io.File

/** A Klipper printer through Moonraker's HTTP API, as Mainsail uses it. */
class MoonrakerClient(
    connectTimeoutMs: Int = 5_000,
    readTimeoutMs: Int = 30_000,
    stallTimeoutMs: Long = 30_000,
    watchIntervalMs: Long = 200,
) : PrinterLink {
    private val http = PrinterHttp(connectTimeoutMs, readTimeoutMs, stallTimeoutMs, watchIntervalMs) { code, body, config, location ->
        val text = httpError(code, errorMessage(body), config, location)
        if (code == 404) OtherPrinterException(text) else PrinterException(text)
    }

    override suspend fun status(config: PrinterConfig): PrinterStatus = parseStatus(http.get(config, "/server/info").body)

    override suspend fun printSnapshot(config: PrinterConfig): PrintSnapshot =
        parseSnapshot(http.get(config, "/printer/objects/query?print_stats&virtual_sdcard&extruder&heater_bed").body)

    override suspend fun control(config: PrinterConfig, action: PrintAction) {
        http.post(config, path(action))
    }

    override suspend fun webcams(config: PrinterConfig): List<WebcamSuggestion> =
        WebcamConfig.parseList(http.get(config, "/server/webcams/list").body)

    override suspend fun upload(
        config: PrinterConfig,
        file: File,
        name: String,
        print: Boolean,
        progress: (Int) -> Unit,
        canceled: () -> Boolean,
    ): UploadResult {
        val answer = http.upload(config, "/server/files/upload", { multipartHead(it, name, print) }, file, progress, canceled)
        return parseUpload(answer.body, name)
    }

    companion object {
        private const val NOT_MOONRAKER = "The printer gave an answer that is not Moonraker's. Is this the Mainsail address?"

        fun path(action: PrintAction): String = when (action) {
            PrintAction.PAUSE -> "/printer/print/pause"
            PrintAction.RESUME -> "/printer/print/resume"
            PrintAction.CANCEL -> "/printer/print/cancel"
        }

        fun multipartHead(boundary: String, name: String, print: Boolean): ByteArray =
            PrinterHttp.multipartHead(boundary, listOf("root" to "gcodes", "print" to if (print) "true" else "false"), name)

        private fun unwrap(body: String): JSONObject {
            val json = try {
                JSONObject(body)
            } catch (e: JSONException) {
                throw OtherPrinterException(NOT_MOONRAKER, cause = e)
            }
            return json.optJSONObject("result") ?: json
        }

        fun parseStatus(body: String): PrinterStatus {
            val r = unwrap(body)
            if (!r.has("klippy_state")) throw OtherPrinterException(NOT_MOONRAKER)
            val state = r.optString("klippy_state")
            return PrinterStatus(PrinterType.KLIPPER, ready = state == "ready", state = state, version = r.optString("moonraker_version"))
        }

        /** Klipper's own words for the state of a print. One it does not know reads as nothing printing. */
        fun printState(word: String): PrintState = when (word) {
            "printing" -> PrintState.PRINTING
            "paused" -> PrintState.PAUSED
            "complete" -> PrintState.COMPLETE
            "cancelled" -> PrintState.CANCELLED
            "error" -> PrintState.ERROR
            else -> PrintState.IDLE
        }

        fun parseSnapshot(body: String): PrintSnapshot {
            val status = unwrap(body).optJSONObject("status") ?: throw PrinterException(NOT_MOONRAKER)
            val stats = status.optJSONObject("print_stats")
            val sd = status.optJSONObject("virtual_sdcard")
            val hot = status.optJSONObject("extruder")
            val bed = status.optJSONObject("heater_bed")
            fun JSONObject?.num(key: String) = this?.optDouble(key, 0.0)?.takeIf { it.isFinite() }?.toFloat() ?: 0f
            return PrintSnapshot(
                state = printState(stats?.optString("state").orEmpty()),
                filename = stats?.optString("filename").orEmpty(),
                progress = sd.num("progress").coerceIn(0f, 1f),
                elapsedSeconds = stats.num("print_duration").toInt().coerceAtLeast(0),
                hotendTemp = hot.num("temperature"),
                hotendTarget = hot.num("target"),
                bedTemp = bed.num("temperature"),
                bedTarget = bed.num("target"),
                message = stats?.optString("message").orEmpty(),
            )
        }

        fun parseUpload(body: String, sentName: String): UploadResult {
            val r = unwrap(body)
            val path = r.optJSONObject("item")?.optString("path")?.takeIf { it.isNotEmpty() } ?: sentName
            return UploadResult(path, r.optBoolean("print_started"), r.optBoolean("print_queued"))
        }

        fun errorMessage(body: String): String? = runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
        }.getOrNull()

        fun redirectTarget(location: String?, from: PrinterConfig): String? = PrinterHttp.redirectTarget(location, from)

        fun httpError(code: Int, message: String?, config: PrinterConfig, location: String? = null): String = when {
            PrinterHttp.isRedirect(code) -> PrinterHttp.redirectMessage(location, config, "Mainsail")
            code == 401 || code == 403 -> if (code == 403 && message != null && !message.contains("unauthorized", ignoreCase = true)) {
                "The printer refused: $message"
            } else if (config.apiKey.isBlank()) {
                "The printer asks for an API key. Add it in the printer settings."
            } else {
                "The printer did not accept the API key."
            }
            code == 404 -> "The printer has no Moonraker API at this address. Use the address you open Mainsail with, or choose OctoPrint as the printer type if it runs OctoPrint."
            code == 413 -> "The G-code is too large for the printer's web server."
            else -> "The printer answered with error $code" + (message?.let { ": $it" } ?: ".")
        }
    }
}
