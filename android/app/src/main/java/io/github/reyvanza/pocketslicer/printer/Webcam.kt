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
                    if ('.' in first || ':' in first) "http://$t" else address.base + "/" + t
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
            return full
        }

        /** An error for the settings screen when [url] cannot be read as a camera address, else null. */
        fun problem(enabled: Boolean, url: String, address: PrinterAddress): String? = when {
            !enabled -> null
            url.isBlank() -> NEEDS_ADDRESS
            resolveUrl(url, address) == null -> NOT_AN_ADDRESS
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
class MjpegReader(source: InputStream, private val maxFrameBytes: Int = MAX_FRAME_BYTES) {
    private val input: InputStream = if (source is java.io.BufferedInputStream) source else java.io.BufferedInputStream(source, 16 * 1024)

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

    /**
     * A JPEG with no length: read by its segments, so a FF D9 inside an embedded
     * thumbnail (EXIF) does not end it. Ends at the real end-of-image marker.
     */
    private fun readUntilEnd(): ByteArray? {
        val out = ByteArrayOutputStream()
        fun next(): Int {
            val b = input.read()
            if (b >= 0) out.write(b)
            if (out.size() > maxFrameBytes) throw IOException("The camera's image is too large")
            return b
        }
        // Start of image.
        var b = next()
        while (b >= 0 && b != 0xFF) b = next()
        if (b < 0) return null
        var marker = next()
        if (marker < 0) return null
        while (true) {
            // Fill bytes: any run of FF before the marker code.
            while (marker == 0xFF) marker = next()
            if (marker < 0) return null
            when {
                marker == 0xD9 -> return out.toByteArray()
                marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD8 -> marker = skipToMarker(::next)
                else -> {
                    val hi = next()
                    val lo = next()
                    if (lo < 0) return null
                    var left = (hi shl 8 or lo) - 2
                    while (left > 0) {
                        if (next() < 0) return null
                        left--
                    }
                    marker = if (marker == 0xDA) skipToMarker(::next) else expectMarker(::next)
                }
            }
            if (marker < 0) return null
        }
    }

    /** After a segment the next byte must be FF; anything else is not a JPEG. */
    private fun expectMarker(next: () -> Int): Int {
        val b = next()
        if (b < 0) return -1
        if (b != 0xFF) throw IOException("The camera sent a damaged image")
        return next()
    }

    /** Inside scan data: bytes up to the next marker (not FF 00 and not a restart marker). */
    private fun skipToMarker(next: () -> Int): Int {
        while (true) {
            var b = next()
            if (b < 0) return -1
            if (b != 0xFF) continue
            b = next()
            while (b == 0xFF) b = next()
            if (b < 0) return -1
            if (b == 0x00 || b in 0xD0..0xD7) continue
            return b
        }
    }

    companion object {
        const val MAX_FRAME_BYTES = 8 shl 20
        private const val MAX_HEADER_BYTES = 1024
    }
}
