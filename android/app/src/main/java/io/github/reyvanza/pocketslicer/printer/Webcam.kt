package io.github.reyvanza.pocketslicer.printer

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.text.Texts
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URISyntaxException

data class WebcamConfig(val enabled: Boolean = false, val url: String = "") {

    fun resolve(address: PrinterAddress): String? = if (enabled) resolveUrl(url, address) else null

    companion object {
        val NEEDS_ADDRESS get() = Texts.of(R.string.camera_needs_address)
        val NEEDS_HTTPS get() = Texts.of(R.string.camera_needs_https)
        val NOT_AN_ADDRESS get() = Texts.of(R.string.camera_not_an_address)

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

        fun problem(enabled: Boolean, url: String, address: PrinterAddress): String? = when {
            !enabled -> null
            url.isBlank() -> NEEDS_ADDRESS
            resolveUrl(url, address) == null -> if (url.trim().startsWith("http://", ignoreCase = true)) NEEDS_HTTPS else NOT_AN_ADDRESS
            else -> null
        }

        fun parseList(body: String): List<WebcamSuggestion> {
            val list = runCatching { JSONObject(body).getJSONObject("result").getJSONArray("webcams") }.getOrNull()
                ?: return emptyList()
            val out = mutableListOf<WebcamSuggestion>()
            for (i in 0 until list.length()) {
                val w = list.optJSONObject(i) ?: continue
                if (!w.optBoolean("enabled", true)) continue
                val stream = w.optString("stream_url")
                val snapshot = w.optString("snapshot_url")
                val mjpeg = w.optString("service").contains("mjpeg", ignoreCase = true) || w.optString("service").isEmpty()
                val url = if (mjpeg && stream.isNotBlank()) stream else snapshot.ifBlank { null } ?: continue
                out += WebcamSuggestion(w.optString("name").ifBlank { Texts.of(R.string.camera_number, i + 1) }, url)
            }
            return out
        }
    }
}

data class WebcamSuggestion(val name: String, val url: String)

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
            if (sb.length >= MAX_HEADER_BYTES) throw IOException(Texts.of(R.string.camera_no_stream))
            sb.append(b.toChar())
        }
    }

    private fun readExactly(n: Int): ByteArray? {
        if (n > maxFrameBytes) throw IOException(Texts.of(R.string.camera_image_too_large))
        val buf = ByteArray(n)
        var read = 0
        while (read < n) {
            val r = input.read(buf, read, n - read)
            if (r < 0) return null
            read += r
        }
        return buf
    }

    private fun readUntilEnd(): ByteArray? {
        val out = ByteArrayOutputStream()
        fun readByte(): Int {
            val b = input.read()
            if (b >= 0) out.write(b)
            if (out.size() > maxFrameBytes) throw IOException(Texts.of(R.string.camera_image_too_large))
            return b
        }
        fun markerAfterSegment(): Int {
            var b = readByte()
            while (b >= 0 && b != 0xFF) b = readByte()
            return if (b < 0) -1 else readByte()
        }
        fun markerAfterScan(): Int {
            while (true) {
                var b = readByte()
                if (b < 0) return -1
                if (b != 0xFF) continue
                b = readByte()
                while (b == 0xFF) b = readByte()
                if (b < 0) return -1
                if (b == 0x00 || b in 0xD0..0xD7) continue
                return b
            }
        }
        val first = readByte()
        val second = if (first < 0) -1 else readByte()
        if (second < 0) return null
        if (first != 0xFF || second != 0xD8) throw IOException(Texts.of(R.string.camera_no_jpeg))
        var marker = markerAfterSegment()
        while (true) {
            while (marker == 0xFF) marker = readByte()
            if (marker < 0) return null
            if (marker == 0xD9) return out.toByteArray()
            if (marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD8) {
                marker = markerAfterScan()
                continue
            }
            val hi = readByte()
            val lo = readByte()
            if (lo < 0) return null
            var left = (hi shl 8 or lo) - 2
            while (left > 0) {
                if (readByte() < 0) return null
                left--
            }
            marker = if (marker == 0xDA) markerAfterScan() else markerAfterSegment()
        }
    }

    companion object {
        const val MAX_FRAME_BYTES = 8 shl 20
        private const val MAX_HEADER_BYTES = 1024
    }
}
