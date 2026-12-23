package io.github.reyvanza.pocketslicer.printer

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class WebcamClientTest {
    private val keys = mutableListOf<String?>()
    private var handler: (HttpExchange) -> Unit = {}
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            keys += ex.requestHeaders.getFirst("X-Api-Key")
            handler(ex)
            ex.close()
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val config = PrinterConfig(PrinterAddress.parse("127.0.0.1:${server.address.port}")!!, apiKey = "k")
    private val client = WebcamClient(connectTimeoutMs = 2_000, readTimeoutMs = 3_000, snapshotEveryMs = 10)

    @After fun stop() = server.stop(0)

    private val jpeg1 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 0xFF.toByte(), 0xD9.toByte())
    private val jpeg2 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 2, 0xFF.toByte(), 0xD9.toByte())
    private val jpeg3 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 3, 0xFF.toByte(), 0xD9.toByte())

    private fun send(ex: HttpExchange, type: String, body: ByteArray, code: Int = 200) {
        ex.responseHeaders.add("Content-Type", type)
        ex.sendResponseHeaders(code, body.size.toLong())
        ex.responseBody.write(body)
    }

    @Test fun readsAnMjpegStream() = runBlocking {
        val lastFrameSeen = CountDownLatch(1)
        handler = { ex ->
            ex.responseHeaders.add("Content-Type", "multipart/x-mixed-replace;boundary=f")
            ex.sendResponseHeaders(200, 0)
            for (j in listOf(jpeg1, jpeg2, jpeg3)) {
                ex.responseBody.write("--f\r\nContent-Type: image/jpeg\r\nContent-Length: ${j.size}\r\n\r\n".toByteArray())
                ex.responseBody.write(j)
                ex.responseBody.write("\r\n".toByteArray())
            }
            ex.responseBody.flush()
            lastFrameSeen.await(10, TimeUnit.SECONDS)
        }
        val frames = mutableListOf<ByteArray>()
        client.frames("$base/webcam/?action=stream", config).catch { }.collect {
            frames += it
            if (it.contentEquals(jpeg3)) lastFrameSeen.countDown()
        }
        assertEquals(jpeg3.toList(), frames.last().toList())
        val sent = listOf(jpeg1, jpeg2, jpeg3).map { it.toList() }
        assertTrue(frames.all { it.toList() in sent })
        assertEquals("k", keys.first())
    }

    @Test fun aStreamThatEndsIsAnError() = runBlocking {
        handler = { ex -> send(ex, "multipart/x-mixed-replace;boundary=f", ByteArray(0)) }
        try {
            client.frames("$base/webcam/?action=stream", config).toList()
            fail()
        } catch (e: PrinterException) {
            assertEquals("The camera stream ended", e.message)
        }
    }

    @Test fun fetchesASnapshotAgainAndAgain() = runBlocking {
        handler = { ex -> send(ex, "image/jpeg", jpeg1) }
        val frames = client.frames("$base/snap", config).take(3).toList()
        assertEquals(3, frames.size)
        assertTrue(keys.size >= 3)
    }

    @Test fun theKeyGoesOnlyToThePrinterHost() = runBlocking {
        handler = { ex -> send(ex, "image/jpeg", jpeg1) }
        val url = "http://localhost:${server.address.port}/snap"
        client.frames(url, config).take(1).toList()
        assertNull(keys.single())
    }

    @Test fun otherAnswersAreErrors() = runBlocking {
        handler = { ex -> send(ex, "text/html", "<html>".toByteArray()) }
        try {
            client.frames("$base/x", config).take(1).toList()
            fail()
        } catch (e: PrinterException) {
            assertTrue(e.message!!.contains("not a camera"))
        }
        handler = { ex -> send(ex, "text/plain", ByteArray(0), 404) }
        try {
            client.frames("$base/x", config).take(1).toList()
            fail()
        } catch (e: PrinterException) {
            assertEquals("The camera answered with error 404", e.message)
        }
    }

    @Test fun nothingListeningIsAnError() = runBlocking {
        server.stop(0)
        try {
            client.frames("$base/x", config).take(1).toList()
            fail()
        } catch (e: PrinterException) {
            assertTrue(e.message!!.startsWith("Could not read the camera"))
        }
    }

    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private val jpegWithThumbnail = b(
        0xFF, 0xD8,
        0xFF, 0xE1, 0x00, 0x0A, 0xFF, 0xD8, 1, 2, 0xFF, 0xD9, 3, 4,
        0xFF, 0xDA, 0x00, 0x04, 0x01, 0x02,
        9, 9, 0xFF, 0x00, 8, 0xFF, 0xD0, 7,
        0xFF, 0xD9,
    )

    @Test fun aPartWithoutLengthIsNotCutAtAnFfD9InsideAThumbnail() {
        val stream = "--f\r\nContent-Type: image/jpeg\r\n\r\n".toByteArray() + jpegWithThumbnail +
            "\r\n--f\r\nContent-Type: image/jpeg\r\n\r\n".toByteArray() + jpeg1
        val reader = MjpegReader(java.io.ByteArrayInputStream(stream))
        org.junit.Assert.assertArrayEquals(jpegWithThumbnail, reader.next())
        org.junit.Assert.assertArrayEquals(jpeg1, reader.next())
        assertNull(reader.next())
    }

    @Test fun aTruncatedLengthlessPartEndsTheStreamWithoutHanging() {
        val stream = "--f\r\n\r\n".toByteArray() + jpegWithThumbnail.copyOf(12)
        assertNull(MjpegReader(java.io.ByteArrayInputStream(stream)).next())
    }
}
