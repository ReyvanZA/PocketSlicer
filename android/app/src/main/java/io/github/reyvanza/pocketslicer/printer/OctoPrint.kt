package io.github.reyvanza.pocketslicer.printer

import kotlinx.coroutines.delay
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * A printer behind OctoPrint, through its REST API as documented for versions before 2.0.0. OctoPrint
 * 2 answers in that form as long as no API version is asked for, so one form serves both.
 */
class OctoPrintClient(
    connectTimeoutMs: Int = 5_000,
    readTimeoutMs: Int = 30_000,
    stallTimeoutMs: Long = 30_000,
    watchIntervalMs: Long = 200,
    private val startPollMs: Long = 500,
) : PrinterLink {
    private val http = PrinterHttp(connectTimeoutMs, readTimeoutMs, stallTimeoutMs, watchIntervalMs) { code, body, config, location ->
        val text = httpError(code, errorMessage(body), config, location)
        if (code == 404) OtherPrinterException(text) else PrinterException(text)
    }

    override suspend fun status(config: PrinterConfig): PrinterStatus {
        val version = parseVersion(http.get(config, "/api/version").body)
        val state = parseConnection(http.get(config, "/api/connection").body)
        return PrinterStatus(PrinterType.OCTOPRINT, ready = state == "Operational", state = state, version = version)
    }

    override suspend fun printSnapshot(config: PrinterConfig): PrintSnapshot {
        val job = http.get(config, "/api/job").body
        // OctoPrint answers 409 for a printer that is not connected: there are no temperatures then.
        val printer = http.get(config, "/api/printer?exclude=sd", tolerate = NOT_OPERATIONAL)
        return parseSnapshot(job, printer.body.takeIf { printer.code != NOT_OPERATIONAL })
    }

    override suspend fun control(config: PrinterConfig, action: PrintAction) {
        http.post(config, "/api/job", command(action).toByteArray(), "application/json")
    }

    override suspend fun webcams(config: PrinterConfig): List<WebcamSuggestion> = parseWebcams(http.get(config, "/api/settings").body)

    override suspend fun upload(
        config: PrinterConfig,
        file: File,
        name: String,
        print: Boolean,
        progress: (Int) -> Unit,
        canceled: () -> Boolean,
    ): UploadResult {
        val answer = http.upload(config, "/api/files/local", { multipartHead(it, name, print) }, file, progress, canceled)
        val sent = parseUpload(answer.body, name)
        val started = sent.printStarted ?: (print && startedByTheJob(config, sent.remoteName))
        return UploadResult(sent.remoteName, printStarted = started, printQueued = false)
    }

    /**
     * For an upload answer that does not say whether the print started: the job is read for a few
     * seconds, until it runs this file. When the job cannot be read at all, nothing is known; the
     * print was asked for and the file was taken, so it counts as started and the progress view
     * shows what the printer really does once it can be read.
     */
    private suspend fun startedByTheJob(config: PrinterConfig, remotePath: String): Boolean {
        var answered = false
        repeat(START_POLLS) { i ->
            if (i > 0) delay(startPollMs)
            val job = try {
                parseJob(http.get(config, "/api/job").body)
            } catch (_: IOException) {
                null
            }
            if (job != null) {
                answered = true
                if (job.state.running && job.path == remotePath) return true
            }
        }
        return !answered
    }

    /** What an upload answered: [printStarted] is null when the answer does not say (older versions). */
    data class Sent(val remoteName: String, val printStarted: Boolean?)

    /** The job's state and the path of its file in OctoPrint's storage, as an upload's answer gives it. */
    data class Job(val state: PrintState, val path: String)

    companion object {
        private const val NOT_OPERATIONAL = 409
        private const val START_POLLS = 6
        private const val NOT_OCTOPRINT = "The printer gave an answer that is not OctoPrint's. Is this the address you open OctoPrint with?"

        fun command(action: PrintAction): String = when (action) {
            PrintAction.PAUSE -> """{"command":"pause","action":"pause"}"""
            PrintAction.RESUME -> """{"command":"pause","action":"resume"}"""
            PrintAction.CANCEL -> """{"command":"cancel"}"""
        }

        fun multipartHead(boundary: String, name: String, print: Boolean): ByteArray {
            val flag = if (print) "true" else "false"
            return PrinterHttp.multipartHead(boundary, listOf("select" to flag, "print" to flag), name)
        }

        private fun json(body: String): JSONObject = try {
            JSONObject(body)
        } catch (e: JSONException) {
            throw OtherPrinterException(NOT_OCTOPRINT, cause = e)
        }

        /** A text of the answer, or "" when it is absent or JSON's null (which optString reads as "null"). */
        private fun JSONObject?.text(key: String): String = if (this == null || isNull(key)) "" else optString(key)

        private fun JSONObject?.num(key: String): Float = this?.optDouble(key, 0.0)?.takeIf { it.isFinite() }?.toFloat() ?: 0f

        /**
         * The server's version from /api/version. Moonraker can imitate this part of OctoPrint's API for
         * slicers; it says so in its text, and such a printer is a Klipper printer.
         */
        fun parseVersion(body: String): String {
            val o = json(body)
            val server = o.text("server")
            val text = o.text("text")
            if ("moonraker" in text.lowercase()) {
                throw OtherPrinterException("This is a Klipper printer (Moonraker). Choose Klipper as the printer type.", PrinterType.KLIPPER)
            }
            if (server.isEmpty() || !text.startsWith("OctoPrint")) throw OtherPrinterException(NOT_OCTOPRINT)
            return server
        }

        /** OctoPrint's word for its connection to the printer, such as Operational, Printing or Offline. */
        fun parseConnection(body: String): String {
            val current = json(body).optJSONObject("current") ?: throw PrinterException(NOT_OCTOPRINT)
            return current.text("state").ifEmpty { "Unknown" }
        }

        /**
         * OctoPrint's state text mapped to a state of a print. OctoPrint goes back to "Operational" after
         * a print, whether it finished or was cancelled; only a finished one keeps its file at 100 %.
         * "Pausing" still counts as printing: OctoPrint takes a resume only once the print is paused
         * (seen with OctoPrint 2.0.3, which answers 204 to a resume while pausing and stays paused).
         */
        fun printState(text: String, completion: Float): PrintState {
            val t = text.lowercase()
            return when {
                t.startsWith("printing") || t.startsWith("starting") || t.startsWith("resuming") || t.startsWith("finishing") ||
                    t.startsWith("pausing") -> PrintState.PRINTING
                t.startsWith("paused") -> PrintState.PAUSED
                t.startsWith("cancelling") -> PrintState.CANCELLED
                t.startsWith("error") || t.startsWith("offline") || t.startsWith("closed") -> PrintState.ERROR
                t.startsWith("operational") && completion >= 100f -> PrintState.COMPLETE
                else -> PrintState.IDLE
            }
        }

        fun parseJob(body: String): Job {
            val file = json(body).optJSONObject("job")?.optJSONObject("file")
            return Job(parseSnapshot(body, null).state, file.text("path").ifEmpty { file.text("name") })
        }

        /** [job] is the answer of /api/job, [printer] that of /api/printer or null without a connected printer. */
        fun parseSnapshot(job: String, printer: String?): PrintSnapshot {
            val j = json(job)
            val about = j.optJSONObject("job")
            if (about == null || !j.has("state")) throw PrinterException(NOT_OCTOPRINT)
            val progress = j.optJSONObject("progress")
            val completion = progress.num("completion").coerceIn(0f, 100f)
            val text = j.text("state")
            val state = printState(text, completion)
            val temps = printer?.let { runCatching { JSONObject(it) }.getOrNull() }?.optJSONObject("temperature")
            val hot = temps?.optJSONObject("tool0")
            val bed = temps?.optJSONObject("bed")
            return PrintSnapshot(
                state = state,
                filename = about.optJSONObject("file").text("name"),
                progress = if (state == PrintState.COMPLETE) 1f else completion / 100f,
                elapsedSeconds = progress.num("printTime").toInt().coerceAtLeast(0),
                hotendTemp = hot.num("actual"),
                hotendTarget = hot.num("target"),
                bedTemp = bed.num("actual"),
                bedTarget = bed.num("target"),
                message = if (state == PrintState.ERROR) j.text("error").ifEmpty { "OctoPrint reports: $text" } else "",
            )
        }

        fun parseUpload(body: String, sentName: String): Sent {
            val o = json(body)
            val local = o.optJSONObject("files")?.optJSONObject("local")
            val name = local.text("path").ifEmpty { local.text("name") }.ifEmpty { sentName }
            return Sent(name, if (o.has("effectivePrint") && !o.isNull("effectivePrint")) o.optBoolean("effectivePrint") else null)
        }

        /**
         * The cameras in OctoPrint's settings: each webcam's stream address, or the single one of versions
         * before 1.9. A camera without a stream address, or one that is switched off, is left out.
         */
        fun parseWebcams(body: String): List<WebcamSuggestion> {
            val cam = runCatching { JSONObject(body) }.getOrNull()?.optJSONObject("webcam") ?: return emptyList()
            if (!cam.optBoolean("webcamEnabled", true)) return emptyList()
            val out = mutableListOf<WebcamSuggestion>()
            val list = cam.optJSONArray("webcams")
            if (list != null) {
                for (i in 0 until list.length()) {
                    val w = list.optJSONObject(i) ?: continue
                    val url = w.optJSONObject("compat").text("stream").trim()
                    if (url.isEmpty()) continue
                    out += WebcamSuggestion(w.text("displayName").ifBlank { w.text("name") }.ifBlank { "Camera ${i + 1}" }, url)
                }
            }
            val single = cam.text("streamUrl").trim()
            if (single.isNotEmpty() && out.none { it.url == single }) out += WebcamSuggestion("Camera", single)
            return out
        }

        fun errorMessage(body: String): String? = runCatching {
            val o = JSONObject(body)
            (if (o.isNull("error")) null else o.optString("error"))?.takeIf { it.isNotBlank() }
        }.getOrNull()

        fun httpError(code: Int, message: String?, config: PrinterConfig, location: String? = null): String = when {
            PrinterHttp.isRedirect(code) -> PrinterHttp.redirectMessage(location, config, "OctoPrint")
            code == 401 || code == 403 -> if (config.apiKey.isBlank()) {
                "OctoPrint asks for an API key. Add it in the printer settings."
            } else {
                "OctoPrint did not accept the API key, or the key may not do this."
            }
            code == 404 -> "The printer has no OctoPrint API at this address. Use the address you open OctoPrint with, or choose Klipper as the printer type if it runs Mainsail."
            code == 409 -> "OctoPrint refused" + (message?.let { ": $it" } ?: ": the printer is busy or not connected.")
            code == 413 -> "The G-code is too large for the printer's web server."
            code == 415 -> "OctoPrint does not take this kind of file. The file name must end in .gcode."
            else -> "The printer answered with error $code" + (message?.let { ": $it" } ?: ".")
        }
    }
}
