package io.github.reyvanza.pocketslicer.model

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.text.Texts
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.SequenceInputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection

class HttpReply(
    val status: Int,
    val location: String?,
    val contentType: String?,
    val contentDisposition: String?,
    val contentLength: Long,
    val body: InputStream,
    val close: () -> Unit = {},
)

fun interface HttpFetch {
    fun get(url: String): HttpReply
}

class UrlConnectionFetch(
    private val timeoutMs: Int = 20_000,
    private val resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
) : HttpFetch {
    override fun get(url: String): HttpReply {
        val target = try {
            URL(url)
        } catch (e: java.net.MalformedURLException) {
            throw IOException(Texts.of(R.string.download_bad_address), e)
        }
        if (!target.protocol.equals("https", ignoreCase = true)) throw IOException(Texts.of(R.string.download_only_https))
        if (target.userInfo != null || target.host.isNullOrEmpty()) throw IOException(Texts.of(R.string.download_bad_address))
        val addresses = resolve(target.host)
        if (addresses.isEmpty()) throw IOException(Texts.of(R.string.download_host_not_found, target.host))
        HostPolicy.refusal(target.host) { addresses }?.let { throw IOException(it) }
        val conn = target.openConnection(Proxy.NO_PROXY) as HttpsURLConnection
        conn.sslSocketFactory = PinnedSslSocketFactory(HttpsURLConnection.getDefaultSSLSocketFactory(), addresses, timeoutMs)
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

class ModelDownloader(
    private val fetch: HttpFetch = UrlConnectionFetch(),
    private val maxBytes: Long = ModelFiles.MAX_MODEL_BYTES,
    private val maxRedirects: Int = 5,
    private val deadlineMs: Long = 10 * 60 * 1000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    class Result(val displayName: String?, val sizeBytes: Long)

    fun download(url: String, nameHint: String?, target: File, canceled: () -> Boolean = { false }): Result {
        if (!url.startsWith("https://", ignoreCase = true)) throw IOException(Texts.of(R.string.download_only_https))
        val stopAt = clock() + deadlineMs
        val stop = { canceled() || clock() > stopAt }
        var current = url
        var redirects = 0
        while (true) {
            if (stop()) throw IOException(Texts.of(R.string.download_stopped))
            val reply = try {
                fetch.get(current)
            } catch (e: IOException) {
                throw IOException(Texts.of(R.string.download_unreachable, hostOf(current), e.message ?: e.javaClass.simpleName), e)
            }
            try {
                when (reply.status) {
                    in 200..299 -> return save(reply, current, nameHint, target, stop)
                    301, 302, 303, 307, 308 -> {
                        if (++redirects > maxRedirects) throw IOException(Texts.of(R.string.download_redirects))
                        current = redirectTarget(current, reply.location)
                    }
                    401, 403 -> throw IOException(Texts.of(R.string.download_refused, hostOf(current)))
                    404, 410 -> throw IOException(Texts.of(R.string.download_not_found))
                    else -> throw IOException(Texts.of(R.string.download_error_status, hostOf(current), reply.status))
                }
            } finally {
                reply.close()
            }
        }
    }

    private fun save(reply: HttpReply, url: String, nameHint: String?, target: File, canceled: () -> Boolean): Result {
        val type = reply.contentType?.substringBefore(';')?.trim()?.lowercase()
        if (type != null && type in PAGE_TYPES) throw IOException(NOT_A_MODEL)
        if (reply.contentLength > maxBytes) throw IOException(Texts.of(R.string.file_too_large, maxBytes / (1024 * 1024)))
        val name = listOf(fileNameFrom(reply.contentDisposition), nameHint).firstOrNull { isModelName(it) }
        val stream = CancelableStream(reply.body, canceled)
        val body = if (type != null && type.startsWith("text/")) {
            val header = ModelFiles.readHeader(stream)
            // Text is taken for a model by what it holds, not by its name. Only an OBJ, which has
            // no signature, also goes by a name that ends in .obj.
            val objName = name?.takeIf { it.endsWith(".obj", ignoreCase = true) }
            val found = ModelFiles.detect(objName, header, 0) ?: throw IOException(NOT_A_MODEL)
            // The importer goes by the name first: text that reads as an OBJ under another model's name would fail there.
            if (found == ModelType.OBJ && name != null && objName == null) throw IOException(NOT_A_MODEL)
            SequenceInputStream(ByteArrayInputStream(header), stream)
        } else {
            stream
        }
        val size = ModelFiles.copyAtomically(body, target, maxBytes)
        return Result(name, size)
    }

    private fun redirectTarget(from: String, location: String?): String {
        if (location.isNullOrBlank()) throw IOException(Texts.of(R.string.download_redirect_empty))
        val next = try {
            URI(from).resolve(location)
        } catch (e: Exception) {
            throw IOException(Texts.of(R.string.download_redirect_broken))
        }
        if (!next.scheme.equals("https", ignoreCase = true) || next.host == null) {
            throw IOException(Texts.of(R.string.download_redirect_http))
        }
        return next.toString()
    }

    private class CancelableStream(private val inner: InputStream, private val canceled: () -> Boolean) : InputStream() {
        override fun read(): Int = check { inner.read() }
        override fun read(b: ByteArray, off: Int, len: Int): Int = check { inner.read(b, off, len) }
        override fun close() = inner.close()
        private inline fun check(read: () -> Int): Int {
            if (canceled()) throw IOException(Texts.of(R.string.download_stopped))
            return read()
        }
    }

    companion object {
        private val NOT_A_MODEL get() = Texts.of(R.string.download_web_page)
        private val PAGE_TYPES = setOf("text/html", "application/xhtml+xml", "application/json")

        fun isModelName(name: String?): Boolean =
            name != null && name.substringAfterLast('.', "").lowercase().let { ext -> ModelType.entries.any { it.opened && ext in it.extensions } }

        fun fileNameFrom(header: String?): String? {
            if (header == null) return null
            Regex("""filename\*\s*=\s*[^']*'[^']*'([^;]+)""", RegexOption.IGNORE_CASE).find(header)?.let {
                val decoded = runCatching { java.net.URLDecoder.decode(it.groupValues[1].trim().replace("+", "%2B"), "UTF-8") }.getOrNull()
                if (!decoded.isNullOrBlank()) return decoded
            }
            val m = Regex("""filename\s*=\s*(?:"([^"]*)"|([^;]+))""", RegexOption.IGNORE_CASE).find(header) ?: return null
            return (m.groups[1]?.value ?: m.groups[2]?.value)?.trim()?.takeIf { it.isNotEmpty() }
        }

        private fun hostOf(url: String): String = runCatching { URI(url).host }.getOrNull() ?: Texts.of(R.string.download_the_server)
    }
}
