package io.github.reyvanza.pocketslicer.printer

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.UUID

/**
 * The HTTP calls that every kind of printer shares: requests go to the printer's own address only,
 * with its API key, and a redirect is never followed; an upload can be canceled and ends when the
 * printer stops taking data. [failure] turns an error answer into the words of that kind of printer.
 */
internal class PrinterHttp(
    private val connectTimeoutMs: Int,
    private val readTimeoutMs: Int,
    private val stallTimeoutMs: Long,
    private val watchIntervalMs: Long,
    private val failure: (code: Int, body: String, config: PrinterConfig, location: String?) -> PrinterException,
) {
    class Answer(val code: Int, val body: String)

    /** [tolerate] is an error code that is an answer here, not a failure. */
    fun get(config: PrinterConfig, path: String, tolerate: Int? = null): Answer {
        val conn = open(config, path)
        try {
            return read(conn, config, tolerate)
        } catch (e: IOException) {
            throw explain(e, config)
        } finally {
            conn.disconnect()
        }
    }

    fun post(config: PrinterConfig, path: String, body: ByteArray = ByteArray(0), contentType: String? = null): Answer {
        val conn = open(config, path)
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            if (contentType != null) conn.setRequestProperty("Content-Type", contentType)
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
            return read(conn, config, null)
        } catch (e: IOException) {
            throw explain(e, config)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Sends [file] as the last part of a multipart form. [head] makes the form's other fields and the
     * opening of the file part for a boundary.
     */
    fun upload(
        config: PrinterConfig,
        path: String,
        head: (boundary: String) -> ByteArray,
        file: File,
        progress: (Int) -> Unit,
        canceled: () -> Boolean,
    ): Answer {
        val boundary = "PocketSlicer" + UUID.randomUUID().toString().replace("-", "")
        val start = head(boundary)
        val tail = "\r\n--$boundary--\r\n".toByteArray()
        val size = file.length()
        val conn = open(config, path)
        val watch = UploadWatch(conn, canceled, stallTimeoutMs, watchIntervalMs)
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            conn.setFixedLengthStreamingMode(start.size + size + tail.size)
            progress(0)
            watch.start()
            conn.outputStream.use { out ->
                out.write(start)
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
            return read(conn, config, null)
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

    private fun read(conn: HttpURLConnection, config: PrinterConfig, tolerate: Int?): Answer {
        val code = conn.responseCode
        if (code in 200..299) return Answer(code, conn.inputStream.use { it.readLimited() })
        val body = conn.errorStream?.use { runCatching { it.readLimited() }.getOrNull() }.orEmpty()
        if (code == tolerate) return Answer(code, body)
        throw failure(code, body, config, conn.getHeaderField("Location"))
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
        private const val FILE_CHANGED = "The G-code changed while it was being sent. Slice again and send it once more."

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

        /** One multipart form: [fields] in order, then the opening of the file part named "file". */
        fun multipartHead(boundary: String, fields: List<Pair<String, String>>, fileName: String): ByteArray {
            val safe = fileName.replace(Regex("[\"\\r\\n]"), "_")
            return buildString {
                for ((name, value) in fields) {
                    append("--$boundary\r\n")
                    append("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                    append(value).append("\r\n")
                }
                append("--$boundary\r\n")
                append("Content-Disposition: form-data; name=\"file\"; filename=\"$safe\"\r\n")
                append("Content-Type: application/octet-stream\r\n\r\n")
            }.toByteArray(Charsets.UTF_8)
        }

        /** Where a redirect points, as scheme, host and port only, or null when it cannot be read. */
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

        /** What to say about a redirect; [opensWith] names the web interface of that kind of printer. */
        fun redirectMessage(location: String?, config: PrinterConfig, opensWith: String): String {
            val target = redirectTarget(location, config)
            return if (target == null) {
                "The printer sent the app to another address. Use the address you open $opensWith with."
            } else {
                "The printer answered from another address, $target. Change the printer address (keep any path you use) and try again. The app does not follow it, so the API key is not sent anywhere else."
            }
        }

        fun isRedirect(code: Int): Boolean = code == 301 || code == 302 || code == 303 || code == 307 || code == 308
    }
}
