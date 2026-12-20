package io.github.reyvanza.pocketslicer.printer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class WebcamTest {
    private val address = PrinterAddress.parse("192.168.1.50")!!

    private fun resolve(text: String) = WebcamConfig.resolveUrl(text, address)

    @Test fun aPathGoesOnThePrintersAddress() {
        assertEquals("http://192.168.1.50/webcam/?action=stream", resolve("/webcam/?action=stream"))
        assertEquals("http://192.168.1.50/webcam/?action=snapshot", resolve(" webcam/?action=snapshot "))
    }

    @Test fun aFullAddressIsKeptAndAHostGetsHttp() {
        assertEquals("http://192.168.1.60:8080/?action=stream", resolve("http://192.168.1.60:8080/?action=stream"))
        assertEquals("https://cam.example.com/s", resolve("https://cam.example.com/s"))
        assertEquals("http://192.168.1.60:8080/?action=stream", resolve("192.168.1.60:8080/?action=stream"))
        assertEquals("http://cam.local/stream", resolve("cam.local/stream"))
    }

    @Test fun plainHttpCamerasMustBeOnTheHomeNetwork() {
        assertNull(resolve("http://cam.example.com/s"))
        assertNull(resolve("http://8.8.8.8:8080/s"))
        assertEquals("https://cam.example.com/s", resolve("cam.example.com/s"))
        assertEquals("http://ender3:8080/s", resolve("ender3:8080/s"))
    }

    @Test fun bracketedIpv6CamerasGetTheRightScheme() {
        assertEquals("https://[2606:4700::1111]:8443/stream", resolve("[2606:4700::1111]:8443/stream"))
        assertEquals("http://[fd12::1]:8080/s", resolve("[fd12::1]:8080/s"))
    }

    @Test fun aRefusedPlainHttpCameraSaysWhy() {
        assertEquals(WebcamConfig.NEEDS_HTTPS, WebcamConfig.problem(true, "http://cam.example.com/s", address))
        assertEquals(WebcamConfig.NOT_AN_ADDRESS, WebcamConfig.problem(true, "two words", address))
    }

    @Test fun otherThingsAreNotCameraAddresses() {
        assertNull(resolve(""))
        assertNull(resolve("ftp://cam/x"))
        assertNull(resolve("file:///sdcard/x"))
        assertNull(resolve("http://user:pw@cam/x"))
        assertNull(resolve("two words"))
    }

    @Test fun aPathMayHoldAnAddressInItsQuery() {
        assertEquals("http://192.168.1.50/cam?u=http://x/s", resolve("/cam?u=http://x/s"))
    }

    @Test fun offResolvesToNothing() {
        assertNull(WebcamConfig(false, "/webcam/?action=stream").resolve(address))
        assertEquals("http://192.168.1.50/a", WebcamConfig(true, "/a").resolve(address))
    }

    @Test fun problemOnlyWhenOn() {
        assertNull(WebcamConfig.problem(false, "", address))
        assertEquals("Enter the camera's stream or snapshot address", WebcamConfig.problem(true, "", address))
        assertNull(WebcamConfig.problem(true, "/a", address))
    }

    @Test fun parsesMoonrakersCameraList() {
        val body = """{"result":{"webcams":[
            {"name":"front","service":"mjpegstreamer","enabled":true,"stream_url":"/webcam/?action=stream","snapshot_url":"/webcam/?action=snapshot"},
            {"name":"rtc","service":"webrtc-camerastreamer","enabled":true,"stream_url":"/webrtc","snapshot_url":"/snap"},
            {"name":"off","service":"mjpegstreamer","enabled":false,"stream_url":"/x"},
            {"name":"none","service":"mjpegstreamer","enabled":true}]}}"""
        assertEquals(
            listOf(WebcamSuggestion("front", "/webcam/?action=stream"), WebcamSuggestion("rtc", "/snap")),
            WebcamConfig.parseList(body),
        )
        assertEquals(emptyList<WebcamSuggestion>(), WebcamConfig.parseList("not json"))
        assertEquals(emptyList<WebcamSuggestion>(), WebcamConfig.parseList("""{"result":{}}"""))
    }

    private fun jpeg(vararg body: Int): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + ByteArray(body.size) { body[it].toByte() } + byteArrayOf(0xFF.toByte(), 0xD9.toByte())

    private fun part(data: ByteArray, withLength: Boolean = true) =
        ("--frame\r\nContent-Type: image/jpeg\r\n" + (if (withLength) "Content-Length: ${data.size}\r\n" else "") + "\r\n").toByteArray() + data + "\r\n".toByteArray()

    @Test fun readsFramesByContentLength() {
        // A length-delimited frame may hold FF D9 inside (an embedded thumbnail).
        val a = jpeg(1, 2, 0xFF, 0xD9, 3)
        val b = jpeg(4)
        val reader = MjpegReader(ByteArrayInputStream(part(a) + part(b)))
        assertEquals(a.toList(), reader.next()?.toList())
        assertEquals(b.toList(), reader.next()?.toList())
        assertNull(reader.next())
    }

    @Test fun readsFramesWithoutALengthUpToTheirEnd() {
        val a = jpeg(7, 8)
        val b = jpeg(9)
        val reader = MjpegReader(ByteArrayInputStream(part(a, false) + part(b, false)))
        assertEquals(a.toList(), reader.next()?.toList())
        assertEquals(b.toList(), reader.next()?.toList())
        assertNull(reader.next())
    }

    @Test fun aCutOffFrameEndsTheStream() {
        val a = jpeg(1, 2, 3, 4)
        val cut = part(a).copyOf(part(a).size - 6)
        assertNull(MjpegReader(ByteArrayInputStream(cut)).next())
    }

    @Test fun refusesHugeFramesAndNonStreams() {
        val big = part(jpeg(1, 2, 3))
        assertThrows(IOException::class.java) { MjpegReader(ByteArrayInputStream(big), maxFrameBytes = 3).next() }
        assertThrows(IOException::class.java) { MjpegReader(ByteArrayInputStream(ByteArray(5_000) { 'x'.code.toByte() })).next() }
    }
}
