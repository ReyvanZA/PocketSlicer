package io.github.reyvanza.pocketslicer.printer

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Where the camera's pictures come from; faked in unit tests. */
fun interface WebcamSource {
    /** JPEG pictures of [url], until the collector stops. A failure ends the flow with a [PrinterException]. */
    fun frames(url: String, config: PrinterConfig): Flow<ByteArray>
}

/**
 * Reads a printer camera over http(s): a multipart/x-mixed-replace (MJPEG) stream
 * is read frame by frame; a single picture (a snapshot address) is fetched again
 * every [snapshotEveryMs]. No redirects. The printer's API key goes only to the
 * printer's own host.
 */
class WebcamClient(
    private val connectTimeoutMs: Int = 5_000,
    private val readTimeoutMs: Int = 10_000,
    private val snapshotEveryMs: Long = 1_000,
) : WebcamSource {

    override fun frames(url: String, config: PrinterConfig): Flow<ByteArray> = flow {
        while (true) {
            val conn = open(url, config)
            try {
                val code = conn.responseCode
                if (code !in 200..299) throw PrinterException("The camera answered with error $code")
                val type = conn.contentType.orEmpty().lowercase()
                if (type.startsWith("multipart/")) {
                    val reader = MjpegReader(conn.inputStream)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        emit(reader.next() ?: throw PrinterException("The camera stream ended"))
                    }
                } else if (type.startsWith("image/")) {
                    emit(conn.inputStream.use { readLimited(it) })
                } else {
                    throw PrinterException("That address is not a camera picture or stream (it gave ${type.ifEmpty { "no type" }})")
                }
            } catch (e: PrinterException) {
                throw e
            } catch (e: IOException) {
                throw PrinterException("Could not read the camera: ${e.message ?: e.javaClass.simpleName}", e)
            } finally {
                conn.disconnect()
            }
            delay(snapshotEveryMs)
        }
    }.flowOn(Dispatchers.IO).conflate()

    private fun readLimited(input: java.io.InputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MjpegReader.MAX_FRAME_BYTES) throw PrinterException("The camera's picture is too large")
        }
        return out.toByteArray()
    }

    private fun open(url: String, config: PrinterConfig): HttpURLConnection {
        val u = URL(url)
        val conn = u.openConnection() as HttpURLConnection
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        conn.instanceFollowRedirects = false
        if (config.apiKey.isNotBlank() && u.host.equals(config.address.host, ignoreCase = true)) {
            conn.setRequestProperty("X-Api-Key", config.apiKey.trim())
        }
        return conn
    }
}
