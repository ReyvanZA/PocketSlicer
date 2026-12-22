package io.github.reyvanza.pocketslicer.printer

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.UUID

data class PrinterConfig(
    val address: PrinterAddress,
    val apiKey: String = "",
    val webcam: WebcamConfig = WebcamConfig(),
)

data class PrinterStatus(
    val klippyState: String,
    val moonrakerVersion: String,
) {
    val ready: Boolean get() = klippyState == "ready"
}

data class PrintSnapshot(
    val state: String,
    val filename: String,
    val progress: Float,
    val elapsedSeconds: Int,
    val hotendTemp: Float,
    val hotendTarget: Float,
    val bedTemp: Float,
    val bedTarget: Float,
    val message: String = "",
) {
    val finished: Boolean get() = state == "complete" || state == "cancelled" || state == "error" || state == "standby"
}

enum class PrintAction(val path: String) {
    PAUSE("/printer/print/pause"),
    RESUME("/printer/print/resume"),
    CANCEL("/printer/print/cancel"),
}

data class UploadResult(val remoteName: String, val printStarted: Boolean, val printQueued: Boolean)

open class PrinterException(message: String, cause: Throwable? = null) : IOException(message, cause)

class UploadCanceledException : PrinterException("Upload canceled")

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

class MoonrakerClient(
    private val connectTimeoutMs: Int = 5_000,
    private val readTimeoutMs: Int = 30_000,
    private val stallTimeoutMs: Long = 30_000,
    private val watchIntervalMs: Long = 200,
) : PrinterLink {

    override suspend fun status(config: PrinterConfig): PrinterStatus {
        val conn = open(config, "/server/info")
        try {
            val body = readResponse(conn, config)
            return parseStatus(body)
        } catch (e: IOException) {
            throw explain(e, config)
        } finally {
            conn.disconnect()
        }
    }

    override suspend fun printSnapshot(config: PrinterConfig): PrintSnapshot {
        val conn = open(config, "/printer/objects/query?print_stats&virtual_sdcard&extruder&heater_bed")
        try {
            return parseSnapshot(readResponse(conn, config))
        } catch (e: IOException) {
            throw explain(e, config)
        } finally {
            conn.disconnect()
        }
    }

    override suspend fun control(config: PrinterConfig, action: PrintAction) {
        val conn = open(config, action.path)
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(0)
            conn.outputStream.close()
            readResponse(conn, config)
        } catch (e: IOException) {
            throw explain(e, config)
        } finally {
            conn.disconnect()
        }
    }

    override suspend fun webcams(config: PrinterConfig): List<WebcamSuggestion> {
        val conn = open(config, "/server/webcams/list")
        try {
            return WebcamConfig.parseList(readResponse(conn, config))
        } catch (e: IOException) {
            throw explain(e, config)
        } finally {
            conn.disconnect()
        }
    }

    override suspend fun upload(
        config: PrinterConfig,
        file: File,
        name: String,
        print: Boolean,
        progress: (Int) -> Unit,
        canceled: () -> Boolean,
    ): UploadResult {
        val boundary = "PocketSlicer" + UUID.randomUUID().toString().replace("-", "")
        val head = multipartHead(boundary, name, print)
        val tail = "\r\n--$boundary--\r\n".toByteArray()
        val size = file.length()
        val conn = open(config, "/server/files/upload")
        val watch = UploadWatch(conn, canceled, stallTimeoutMs, watchIntervalMs)
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            conn.setFixedLengthStreamingMode(head.size + size + tail.size)
            progress(0)
            watch.start()
            conn.outputStream.use { out ->
                out.write(head)
                file.inputStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    var sent = 0L
                    var shown = 0
                    while (sent < size) {
                        if (canceled()) throw UploadCanceledException()
                        val n = input.read(buf, 0, minOf(buf.size.toLong(), size - sent).toInt())
                        if (n < 0) throw PrinterException(FILE_CHANGED)
                        out.write(buf, 0, n)
                        watch.moved()
                        sent += n
                        val pct = if (size == 0L) 100 else (sent * 100 / size).toInt()
                        if (pct != shown) {
                            shown = pct
                            progress(pct)
                        }
                    }
                    if (input.read() >= 0) throw PrinterException(FILE_CHANGED)
                }
                watch.allSent()
                out.write(tail)
            }
            watch.finish()
            watch.stopped?.let { throw IOException(it.name) }
            val body = readResponse(conn, config)
            return parseUpload(body, name)
        } catch (e: IOException) {
            watch.finish()
            throw when (watch.stopped) {
                UploadWatch.Stop.CANCELED -> UploadCanceledException()
                UploadWatch.Stop.STALLED -> PrinterException(
                    "The upload stopped: the printer at ${config.address.host} took no data for ${stallTimeoutMs / 1000} seconds. Is it still on and on the network?",
                    e,
                )
                null -> explain(e, config)
            }
        } finally {
            watch.finish()
            conn.disconnect()
        }
    }

    private class UploadWatch(
        private val conn: HttpURLConnection,
        private val canceled: () -> Boolean,
        private val stallTimeoutMs: Long,
        private val intervalMs: Long,
    ) : Thread("upload-watch") {
        enum class Stop { CANCELED, STALLED }

        @Volatile var stopped: Stop? = null
            private set
        @Volatile private var done = false
        @Volatile private var cancelable = true
        @Volatile private var movedAt = System.nanoTime()
        private val lock = Object()

        init {
            isDaemon = true
        }

        fun moved() {
            movedAt = System.nanoTime()
        }

        fun allSent() {
            cancelable = false
            moved()
        }

        override fun run() {
            while (!done) {
                val stop = when {
                    cancelable && canceled() -> Stop.CANCELED
                    (System.nanoTime() - movedAt) / NANOS_PER_MS >= stallTimeoutMs -> Stop.STALLED
                    else -> null
                }
                if (stop != null) {
                    synchronized(lock) {
                        if (done) return
                        stopped = stop
                    }
                    conn.disconnect()
                    return
                }
                synchronized(lock) { if (!done) lock.wait(intervalMs) }
            }
        }

        fun finish() {
            synchronized(lock) {
                done = true
                lock.notifyAll()
            }
            if (isAlive && currentThread() !== this) join()
        }

        private companion object {
            const val NANOS_PER_MS = 1_000_000L
        }
    }

    private fun open(config: PrinterConfig, path: String): HttpURLConnection {
        val conn = URL(config.address.api(path)).openConnection() as HttpURLConnection
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        conn.instanceFollowRedirects = false
        conn.setRequestProperty("Accept", "application/json")
        if (config.apiKey.isNotBlank()) conn.setRequestProperty("X-Api-Key", config.apiKey.trim())
        return conn
    }

    private fun readResponse(conn: HttpURLConnection, config: PrinterConfig): String {
        val code = conn.responseCode
        if (code in 200..299) return conn.inputStream.use { it.readLimited() }
        val body = conn.errorStream?.use { runCatching { it.readLimited() }.getOrNull() }.orEmpty()
        throw PrinterException(httpError(code, errorMessage(body), config, conn.getHeaderField("Location")))
    }

    private fun explain(e: IOException, config: PrinterConfig): IOException = when (e) {
        is PrinterException -> e
        is UnknownHostException -> PrinterException("Could not find the printer at ${config.address.host}. Check the address.", e)
        is ConnectException, is SocketTimeoutException ->
            PrinterException("Could not reach the printer at ${config.address.host}. Is the phone on the same network, and the printer on?", e)
        else -> PrinterException("Could not talk to the printer: ${e.message ?: e.javaClass.simpleName}", e)
    }

    companion object {
        private const val MAX_RESPONSE_BYTES = 1 shl 20

        private fun InputStream.readLimited(): String {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            while (out.size() < MAX_RESPONSE_BYTES) {
                val n = read(buf, 0, minOf(buf.size, MAX_RESPONSE_BYTES - out.size()))
                if (n < 0) break
                out.write(buf, 0, n)
            }
            return out.toString("UTF-8")
        }

        fun multipartHead(boundary: String, name: String, print: Boolean): ByteArray {
            val safe = name.replace(Regex("[\"\\r\\n]"), "_")
            return buildString {
                field(boundary, "root", "gcodes")
                field(boundary, "print", if (print) "true" else "false")
                append("--$boundary\r\n")
                append("Content-Disposition: form-data; name=\"file\"; filename=\"$safe\"\r\n")
                append("Content-Type: application/octet-stream\r\n\r\n")
            }.toByteArray(Charsets.UTF_8)
        }

        private fun StringBuilder.field(boundary: String, name: String, value: String) {
            append("--$boundary\r\n")
            append("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
            append(value).append("\r\n")
        }

        private fun unwrap(body: String): JSONObject {
            val json = try {
                JSONObject(body)
            } catch (e: JSONException) {
                throw PrinterException("The printer gave an answer that is not Moonraker's. Is this the Mainsail address?", e)
            }
            return json.optJSONObject("result") ?: json
        }

        fun parseStatus(body: String): PrinterStatus {
            val r = unwrap(body)
            if (!r.has("klippy_state")) {
                throw PrinterException("The printer gave an answer that is not Moonraker's. Is this the Mainsail address?")
            }
            return PrinterStatus(r.optString("klippy_state"), r.optString("moonraker_version"))
        }

        fun parseSnapshot(body: String): PrintSnapshot {
            val status = unwrap(body).optJSONObject("status")
                ?: throw PrinterException("The printer gave an answer that is not Moonraker's. Is this the Mainsail address?")
            val stats = status.optJSONObject("print_stats")
            val sd = status.optJSONObject("virtual_sdcard")
            val hot = status.optJSONObject("extruder")
            val bed = status.optJSONObject("heater_bed")
            fun JSONObject?.num(key: String) = this?.optDouble(key, 0.0)?.takeIf { it.isFinite() }?.toFloat() ?: 0f
            return PrintSnapshot(
                state = stats?.optString("state").orEmpty().ifEmpty { "standby" },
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

        private const val FILE_CHANGED = "The G-code changed while it was being sent. Slice again and send it once more."

        fun redirectTarget(location: String?, from: PrinterConfig): String? {
            val text = location?.trim().orEmpty()
            if (text.isEmpty()) return null
            val absolute = try {
                java.net.URI(from.address.base + "/").resolve(text)
            } catch (_: java.net.URISyntaxException) {
                return null
            } catch (_: IllegalArgumentException) {
                return null
            }
            val host = absolute.host ?: return null
            val port = if (absolute.port == -1) "" else ":${absolute.port}"
            return "${absolute.scheme?.lowercase()}://${host.lowercase()}$port"
        }

        fun httpError(code: Int, message: String?, config: PrinterConfig, location: String? = null): String = when (code) {
            301, 302, 303, 307, 308 -> {
                val target = redirectTarget(location, config)
                if (target == null) {
                    "The printer sent the app to another address. Use the address you open Mainsail with."
                } else {
                    "The printer answered from another address, $target. Change the printer address (keep any path you use) and try again. The app does not follow it, so the API key is not sent anywhere else."
                }
            }
            401, 403 -> if (code == 403 && message != null && !message.contains("unauthorized", ignoreCase = true)) {
                "The printer refused: $message"
            } else if (config.apiKey.isBlank()) {
                "The printer asks for an API key. Add it in the printer settings."
            } else {
                "The printer did not accept the API key."
            }
            404 -> "The printer has no Moonraker API at this address. Use the address you open Mainsail with."
            413 -> "The G-code is too large for the printer's web server."
            else -> "The printer answered with error $code" + (message?.let { ": $it" } ?: ".")
        }
    }
}
