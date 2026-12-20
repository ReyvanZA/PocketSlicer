package io.github.reyvanza.pocketslicer.printer

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException

/**
 * The printer's camera: off, or on with the address of its stream or snapshot
 * as typed, e.g. `/webcam/?action=stream` (on the printer's own address) or a full
 * `http://192.168.1.50:8080/?action=stream`.
 */
data class WebcamConfig(val enabled: Boolean = false, val url: String = "") {

    /** The full address to read, or null when it is off or [url] is not an address. */
    fun resolve(address: PrinterAddress): String? = if (enabled) resolveUrl(url, address) else null

    companion object {
        const val NEEDS_ADDRESS = "Enter the camera's stream or snapshot address"
        const val NEEDS_HTTPS = "http is only for cameras on your own network. Use https:// for other addresses"
        const val NOT_AN_ADDRESS = "That is not a camera address. Try /webcam/?action=stream"

        /**
         * A full http(s) address is kept; a path starting with "/" or a word without
         * a dot or colon ("webcam/?action=stream") goes on the printer's address; a
         * host with a dot or port ("192.168.1.60:8080/?action=stream") gets "http://".
         */
        fun resolveUrl(text: String, address: PrinterAddress): String? {
            val t = text.trim()
            if (t.isEmpty() || t.any { it.isWhitespace() }) return null
            val full = when {
                t.startsWith("/") -> address.base + t
                "://" in t -> t
                else -> {
                    val first = t.substringBefore('/').substringBefore('?')
                    if ('.' in first || ':' in first) "${PrinterAddress.defaultScheme(t)}://$t" else address.base + "/" + t
                }
            }
            val uri = try {
                URI(full)
            } catch (_: URISyntaxException) {
                return null
            }
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            if (uri.host.isNullOrEmpty() || uri.userInfo != null) return null
            if (scheme == "http" && !PrinterAddress.isLocalHost(uri.host)) return null
            return full
        }

        /** An error for the settings screen when [url] cannot be read as a camera address, else null. */
        fun problem(enabled: Boolean, url: String, address: PrinterAddress): String? = when {
            !enabled -> null
            url.isBlank() -> NEEDS_ADDRESS
            resolveUrl(url, address) == null -> if (url.trim().startsWith("http://", ignoreCase = true)) NEEDS_HTTPS else NOT_AN_ADDRESS
            else -> null
        }

        /**
         * Cameras in Moonraker's `/server/webcams/list` answer, as addresses to
         * show: the MJPEG stream where there is one, else the snapshot.
         */
        fun parseList(body: String): List<WebcamSuggestion> {
            val list = runCatching { JSONObject(body).getJSONObject("result").getJSONArray("webcams") }.getOrNull()
                ?: return emptyList()
            val out = mutableListOf<WebcamSuggestion>()
            for (i in 0 until list.length()) {
                val w = list.optJSONObject(i) ?: continue
                if (!w.optBoolean("enabled", true)) continue
                val stream = w.optString("stream_url")
                val snapshot = w.optString("snapshot_url")
                // WebRTC and HLS streams are not MJPEG: use the snapshot for those.
                val mjpeg = w.optString("service").contains("mjpeg", ignoreCase = true) || w.optString("service").isEmpty()
                val url = if (mjpeg && stream.isNotBlank()) stream else snapshot.ifBlank { null } ?: continue
                out += WebcamSuggestion(w.optString("name").ifBlank { "Camera ${i + 1}" }, url)
            }
            return out
        }
    }
}

/** A camera Moonraker knows, to fill in the address. */
data class WebcamSuggestion(val name: String, val url: String)

/**
 * Reads JPEG frames out of a multipart/x-mixed-replace (MJPEG) stream. A part
 * has headers, a blank line and the JPEG; its Content-Length is used when given,
 * otherwise the JPEG ends at its FF D9 marker. Returns null at the end of the stream.
 */
class MjpegReader(private val input: InputStream, private val maxFrameBytes: Int = MAX_FRAME_BYTES) {

    fun next(): ByteArray? {
        var length = -1
        var sawHeader = false
        while (true) {
            val line = readLine() ?: return null
            if (line.isEmpty()) {
                if (sawHeader) break else continue
            }
            if (line.startsWith("--")) continue
            sawHeader = true
            val colon = line.indexOf(':')
            if (colon > 0 && line.substring(0, colon).trim().equals("Content-Length", ignoreCase = true)) {
                length = line.substring(colon + 1).trim().toIntOrNull() ?: -1
            }
        }
        return if (length >= 0) readExactly(length) else readUntilEnd()
    }

    private fun readLine(): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length >= MAX_HEADER_BYTES) throw IOException("The camera did not send an image stream")
            sb.append(b.toChar())
        }
    }

    private fun readExactly(n: Int): ByteArray? {
        if (n > maxFrameBytes) throw IOException("The camera's image is too large")
        val buf = ByteArray(n)
        var read = 0
        while (read < n) {
            val r = input.read(buf, read, n - read)
            if (r < 0) return null
            read += r
        }
        return buf
    }

    /** A JPEG with no length: up to and including its FF D9. */
    private fun readUntilEnd(): ByteArray? {
        val out = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b < 0) return null
            out.write(b)
            if (prev == 0xFF && b == 0xD9) return out.toByteArray()
            if (out.size() > maxFrameBytes) throw IOException("The camera's image is too large")
            prev = b
        }
    }

    companion object {
        const val MAX_FRAME_BYTES = 8 shl 20
        private const val MAX_HEADER_BYTES = 1024
    }
}
