package io.github.reyvanza.pocketslicer.model

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** One answer from a server, as [ModelDownloader] needs it. */
class HttpReply(
    val status: Int,
    val location: String?,
    val contentType: String?,
    val contentDisposition: String?,
    val contentLength: Long,
    val body: InputStream,
    val close: () -> Unit = {},
)

/** Makes one GET request without following redirects. Replaced in tests. */
fun interface HttpFetch {
    fun get(url: String): HttpReply
}

/**
 * The real thing: no cookies, no credentials, redirects left to the caller. The
 * host of every request, so every redirect too, must resolve to public addresses only.
 * [hostCheck] returns the reason a host is refused, or null.
 */
class UrlConnectionFetch(
    private val timeoutMs: Int = 20_000,
    private val hostCheck: (String) -> String? = { HostPolicy.refusal(it) },
) : HttpFetch {
    override fun get(url: String): HttpReply {
        // The host is read by the same parser that opens the connection.
        val target = try {
            URL(url)
        } catch (e: java.net.MalformedURLException) {
            throw IOException("This link is not a valid address", e)
        }
        if (target.userInfo != null || target.host.isNullOrEmpty()) throw IOException("This link is not a valid address")
        hostCheck(target.host)?.let { throw IOException(it) }
        val conn = target.openConnection() as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.instanceFollowRedirects = false
        conn.setRequestProperty("User-Agent", "PocketSlicer")
        conn.setRequestProperty("Accept", "*/*")
        val status = conn.responseCode
        val stream = if (status in 200..299) conn.inputStream else (conn.errorStream ?: java.io.ByteArrayInputStream(ByteArray(0)))
        return HttpReply(
            status = status,
            location = conn.getHeaderField("Location"),
            contentType = conn.contentType,
            contentDisposition = conn.getHeaderField("Content-Disposition"),
            contentLength = conn.contentLengthLong,
            body = stream,
            close = { conn.disconnect() },
        )
    }
}

/**
 * Downloads a model file from an https link. Redirects are followed by hand,
 * only to https, so a server cannot send the app to plain http or another
 * scheme. The size is capped while reading, and web pages are refused. The
 * download goes to a ".part" file that only replaces [target] once complete.
 */
class ModelDownloader(
    private val fetch: HttpFetch = UrlConnectionFetch(),
    private val maxBytes: Long = ModelFiles.MAX_MODEL_BYTES,
    private val maxRedirects: Int = 5,
    /** The whole download, redirects included, must finish within this. */
    private val deadlineMs: Long = 10 * 60 * 1000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    class Result(val displayName: String?, val sizeBytes: Long)

    /** Checks cancellation between reads; throws to stop. */
    fun download(url: String, nameHint: String?, target: File, canceled: () -> Boolean = { false }): Result {
        if (!url.startsWith("https://", ignoreCase = true)) throw IOException("Only https links can be downloaded")
        val stopAt = clock() + deadlineMs
        val stop = { canceled() || clock() > stopAt }
        var current = url
        var redirects = 0
        while (true) {
            if (stop()) throw IOException("Canceled or took too long")
            val reply = try {
                fetch.get(current)
            } catch (e: IOException) {
                throw IOException("Could not reach ${hostOf(current)}: ${e.message ?: e.javaClass.simpleName}", e)
            }
            try {
                when (reply.status) {
                    in 200..299 -> return save(reply, current, nameHint, target, stop)
                    301, 302, 303, 307, 308 -> {
                        if (++redirects > maxRedirects) throw IOException("The link redirects too many times")
                        current = redirectTarget(current, reply.location)
                    }
                    401, 403 -> throw IOException("${hostOf(current)} refused the download. It may need a login, so download the file in the browser instead.")
                    404, 410 -> throw IOException("The file was not found. The link may be wrong or removed.")
                    else -> throw IOException("${hostOf(current)} answered with error ${reply.status}")
                }
            } finally {
                reply.close()
            }
        }
    }

    private fun save(reply: HttpReply, url: String, nameHint: String?, target: File, canceled: () -> Boolean): Result {
        val type = reply.contentType?.substringBefore(';')?.trim()?.lowercase()
        if (type != null && (type.startsWith("text/") || type == "application/xhtml+xml" || type == "application/json")) {
            throw IOException("This link is a web page, not a model file. Open the file's own download link.")
        }
        if (reply.contentLength > maxBytes) throw IOException("The file is larger than ${maxBytes / (1024 * 1024)} MB")
        // Only a name that says STL or 3MF is used: a name like "get.php" would make a valid 3MF look wrong.
        val name = listOf(fileNameFrom(reply.contentDisposition), nameHint).firstOrNull { isModelName(it) }
        val size = ModelFiles.copyAtomically(CancelableStream(reply.body, canceled), target, maxBytes)
        return Result(name, size)
    }

    private fun redirectTarget(from: String, location: String?): String {
        if (location.isNullOrBlank()) throw IOException("The server sent a redirect without a destination")
        val next = try {
            URI(from).resolve(location)
        } catch (e: Exception) {
            throw IOException("The server sent a broken redirect")
        }
        if (!next.scheme.equals("https", ignoreCase = true) || next.host == null) {
            throw IOException("The link redirects to an address that is not https, which is refused")
        }
        return next.toString()
    }

    private class CancelableStream(private val inner: InputStream, private val canceled: () -> Boolean) : InputStream() {
        override fun read(): Int = check { inner.read() }
        override fun read(b: ByteArray, off: Int, len: Int): Int = check { inner.read(b, off, len) }
        override fun close() = inner.close()
        private inline fun check(read: () -> Int): Int {
            if (canceled()) throw IOException("Canceled or took too long")
            return read()
        }
    }

    companion object {
        fun isModelName(name: String?): Boolean =
            name != null && name.substringAfterLast('.', "").lowercase().let { it == "stl" || it == "3mf" }

        /** The file name in a Content-Disposition header, or null. Handles filename*=UTF-8''… and filename="…". */
        fun fileNameFrom(header: String?): String? {
            if (header == null) return null
            Regex("""filename\*\s*=\s*[^']*'[^']*'([^;]+)""", RegexOption.IGNORE_CASE).find(header)?.let {
                val decoded = runCatching { java.net.URLDecoder.decode(it.groupValues[1].trim().replace("+", "%2B"), "UTF-8") }.getOrNull()
                if (!decoded.isNullOrBlank()) return decoded
            }
            val m = Regex("""filename\s*=\s*(?:"([^"]*)"|([^;]+))""", RegexOption.IGNORE_CASE).find(header) ?: return null
            return (m.groups[1]?.value ?: m.groups[2]?.value)?.trim()?.takeIf { it.isNotEmpty() }
        }

        private fun hostOf(url: String): String = runCatching { URI(url).host }.getOrNull() ?: "the server"
    }
}
