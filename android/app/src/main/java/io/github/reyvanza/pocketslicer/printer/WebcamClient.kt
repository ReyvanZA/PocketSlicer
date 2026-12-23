package io.github.reyvanza.pocketslicer.printer

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.text.Texts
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

fun interface WebcamSource {
    fun frames(url: String, config: PrinterConfig): Flow<ByteArray>
}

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
                if (code !in 200..299) throw PrinterException(Texts.of(R.string.camera_error, code))
                val type = conn.contentType.orEmpty().lowercase()
                if (type.startsWith("multipart/")) {
                    val reader = MjpegReader(conn.inputStream)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        emit(reader.next() ?: throw PrinterException(Texts.of(R.string.camera_ended)))
                    }
                } else if (type.startsWith("image/")) {
                    emit(conn.inputStream.use { readLimited(it) })
                } else {
                    throw PrinterException(if (type.isEmpty()) Texts.of(R.string.camera_wrong_answer) else Texts.of(R.string.camera_wrong_type, type))
                }
            } catch (e: PrinterException) {
                throw e
            } catch (e: IOException) {
                throw PrinterException(Texts.of(R.string.camera_unreadable, e.message ?: e.javaClass.simpleName), e)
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
            if (out.size() > MjpegReader.MAX_FRAME_BYTES) throw PrinterException(Texts.of(R.string.camera_image_too_large))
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
