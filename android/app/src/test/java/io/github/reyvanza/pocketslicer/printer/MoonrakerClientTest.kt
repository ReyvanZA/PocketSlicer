package io.github.reyvanza.pocketslicer.printer

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress
import java.net.ServerSocket

class MoonrakerClientTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Request(val method: String, val path: String, val headers: Map<String, String?>, val body: ByteArray)

    private val requests = mutableListOf<Request>()
    private var answer: (HttpExchange) -> Pair<Int, String> = { 200 to "{}" }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            val body = ex.requestBody.readBytes()
            synchronized(requests) {
                requests += Request(
                    ex.requestMethod,
                    ex.requestURI.path,
                    ex.requestHeaders.mapKeys { it.key.lowercase() }.mapValues { it.value.firstOrNull() },
                    body,
                )
            }
            val (code, text) = answer(ex)
            val bytes = text.toByteArray()
            ex.sendResponseHeaders(code, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        start()
    }
    private val config = PrinterConfig(PrinterAddress.parse("127.0.0.1:${server.address.port}")!!)
    private val client = MoonrakerClient(connectTimeoutMs = 2_000, readTimeoutMs = 5_000)

    @After fun stop() = server.stop(0)

    @Test fun statusReadsKlipperState() = runBlocking {
        answer = { 200 to """{"result":{"klippy_connected":true,"klippy_state":"ready","moonraker_version":"v0.9.3-1"}}""" }
        val s = client.status(config)
        assertTrue(s.ready)
        assertEquals("v0.9.3-1", s.version)
        assertEquals(PrinterType.KLIPPER, s.type)
        assertEquals("ready", s.state)
        assertEquals("/server/info", requests.single().path)
        assertNull(requests.single().headers["x-api-key"])
    }

    @Test fun controlPostsToThePrintEndpoint() = runBlocking {
        answer = { 200 to """{"result":"ok"}""" }
        client.control(config.copy(apiKey = "k"), PrintAction.PAUSE)
        client.control(config, PrintAction.RESUME)
        client.control(config, PrintAction.CANCEL)
        assertEquals(
            listOf("POST /printer/print/pause", "POST /printer/print/resume", "POST /printer/print/cancel"),
            requests.map { "${it.method} ${it.path}" },
        )
        assertEquals("k", requests[0].headers["x-api-key"])
    }

    @Test fun aRefusedControlIsExplained() = runBlocking {
        answer = { 400 to """{"error":{"code":400,"message":"Klippy Disconnected"}}""" }
        assertFails("Klippy Disconnected") { client.control(config, PrintAction.PAUSE) }
    }

    @Test fun webcamsReadsMoonrakersList() = runBlocking {
        answer = { 200 to """{"result":{"webcams":[{"name":"c","service":"mjpegstreamer","enabled":true,"stream_url":"/webcam/?action=stream","snapshot_url":"/webcam/?action=snapshot"}]}}""" }
        assertEquals(listOf(WebcamSuggestion("c", "/webcam/?action=stream")), client.webcams(config))
        assertEquals("/server/webcams/list", requests.single().path)
    }

    @Test fun sendsTheApiKey() = runBlocking {
        answer = { 200 to """{"result":{"klippy_state":"shutdown"}}""" }
        val s = client.status(config.copy(apiKey = " key123 "))
        assertFalse(s.ready)
        assertEquals("shutdown", s.state)
        assertEquals("key123", requests.single().headers["x-api-key"])
    }

    @Test fun refusedKeyIsExplained() = runBlocking {
        answer = { 401 to """{"error":{"code":401,"message":"Unauthorized"}}""" }
        assertFails("asks for an API key") { client.status(config) }
        assertFails("did not accept the API key") { client.status(config.copy(apiKey = "wrong")) }
    }

    @Test fun forbiddenFileIsNotAKeyProblem() = runBlocking {
        answer = { 403 to """{"error":{"code":403,"message":"File currently in use by Klippy"}}""" }
        assertFails("The printer refused: File currently in use by Klippy") { client.status(config) }
        answer = { 403 to "" }
        assertFails("asks for an API key") { client.status(config) }
    }

    @Test fun cancelStopsTheUploadBeforeItIsAllSent() = runBlocking {
        val gcode = tmp.newFile("c.gcode").apply { writeBytes(ByteArray(500_000)) }
        try {
            client.upload(config, gcode, "c.gcode", print = true, progress = {}, canceled = { true })
            fail("Expected the upload to stop")
        } catch (_: UploadCanceledException) {
        }
        assertTrue(requests.isEmpty() || requests.single().body.size < 500_000)
    }

    private fun <T> withAPrinterThatStopsTakingData(block: suspend (PrinterConfig, java.io.File) -> T): T =
        ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { silent ->
            val gcode = tmp.newFile().apply { java.io.RandomAccessFile(this, "rw").use { it.setLength(64L shl 20) } }
            runBlocking { block(PrinterConfig(PrinterAddress.parse("127.0.0.1:${silent.localPort}")!!), gcode) }
        }

    @Test(timeout = 30_000) fun cancelStopsAnUploadThatThePrinterNoLongerTakes() = withAPrinterThatStopsTakingData { stuck, gcode ->
        val patient = MoonrakerClient(connectTimeoutMs = 2_000, readTimeoutMs = 5_000, stallTimeoutMs = 600_000, watchIntervalMs = 20)
        val cancel = java.util.concurrent.atomic.AtomicBoolean(false)
        val sent = mutableListOf<Int>()
        val later = Thread {
            Thread.sleep(700)
            cancel.set(true)
        }.apply { start() }
        try {
            patient.upload(stuck, gcode, "big.gcode", print = false, progress = { sent += it }, canceled = { cancel.get() })
            fail("Expected the upload to stop")
        } catch (_: UploadCanceledException) {
        }
        later.join()
        assertTrue(sent.toString(), sent.last() < 100)
    }

    @Test(timeout = 30_000) fun anUploadThatThePrinterNoLongerTakesEndsWithAnExplanation() = withAPrinterThatStopsTakingData { stuck, gcode ->
        val impatient = MoonrakerClient(connectTimeoutMs = 2_000, readTimeoutMs = 5_000, stallTimeoutMs = 400, watchIntervalMs = 20)
        try {
            impatient.upload(stuck, gcode, "big.gcode", print = false, progress = {})
            fail("Expected the upload to stop")
        } catch (e: UploadCanceledException) {
            fail("A stalled upload is not a canceled one")
        } catch (e: PrinterException) {
            assertTrue(e.message.orEmpty(), "took no data" in e.message.orEmpty())
        }
    }

    @Test fun otherErrorsShowMoonrakersMessage() = runBlocking {
        answer = { 400 to """{"error":{"code":400,"message":"Klippy Disconnected"}}""" }
        assertFails("error 400: Klippy Disconnected") { client.status(config) }
    }

    @Test fun anotherWebServerIsNotTakenForMoonraker() = runBlocking {
        answer = { 200 to "<html>hello</html>" }
        assertFails("not Moonraker's") { client.status(config) }
        answer = { 200 to """{"something":"else"}""" }
        assertFails("not Moonraker's") { client.status(config) }
    }

    @Test fun anAddressWithoutMoonrakerIsToldApartFromOtherFailures() = runBlocking {
        answer = { 404 to "<html>Not found</html>" }
        for (ask in listOf<suspend () -> Unit>({ client.status(config) }, { client.printSnapshot(config) })) {
            try {
                ask()
                fail("expected an OtherPrinterException")
            } catch (e: OtherPrinterException) {
                assertNull(e.actual)
                assertTrue(e.message.orEmpty(), "choose OctoPrint as the printer type" in e.message.orEmpty())
            }
        }
        answer = { 200 to "<html>hello</html>" }
        try {
            client.status(config)
            fail("expected an OtherPrinterException")
        } catch (e: OtherPrinterException) {
            assertNull(e.actual)
        }
        answer = { 500 to "" }
        try {
            client.status(config)
            fail("expected a PrinterException")
        } catch (e: PrinterException) {
            assertFalse(e is OtherPrinterException)
        }
    }

    @Test fun klippersWordsForAPrintBecomeTheAppsStates() {
        assertEquals(
            listOf(PrintState.PRINTING, PrintState.PAUSED, PrintState.COMPLETE, PrintState.CANCELLED, PrintState.ERROR, PrintState.IDLE, PrintState.IDLE, PrintState.IDLE),
            listOf("printing", "paused", "complete", "cancelled", "error", "standby", "", "something new").map(MoonrakerClient::printState),
        )
        assertTrue(PrintState.PRINTING.running && PrintState.PAUSED.running)
        assertEquals(listOf(PrintState.PRINTING, PrintState.PAUSED), PrintState.entries.filter { it.running })
    }

    @Test fun nothingListeningIsExplained() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val nobody = PrinterConfig(PrinterAddress.parse("127.0.0.1:$port")!!)
        assertFails("Could not reach the printer at 127.0.0.1") { client.status(nobody) }
    }

    @Test fun uploadSendsAMultipartFormWithTheFile() = runBlocking {
        answer = {
            201 to """{"item":{"path":"cube.gcode","root":"gcodes"},"print_started":false,"print_queued":false,"action":"create_file"}"""
        }
        val gcode = tmp.newFile("cube.gcode")
        val bytes = ByteArray(300_000) { (it % 251).toByte() }
        gcode.writeBytes(bytes)
        val progress = mutableListOf<Int>()
        val r = client.upload(config, gcode, "cube.gcode", print = false, progress = { progress += it })

        assertEquals(UploadResult("cube.gcode", printStarted = false, printQueued = false), r)
        val req = requests.single()
        assertEquals("POST", req.method)
        assertEquals("/server/files/upload", req.path)
        val type = req.headers["content-type"]!!
        assertTrue(type, type.startsWith("multipart/form-data; boundary="))
        val boundary = type.substringAfter("boundary=")
        val parts = parts(req.body, boundary)
        assertEquals("gcodes", String(parts.getValue("root")))
        assertEquals("false", String(parts.getValue("print")))
        assertArrayEquals(bytes, parts.getValue("file"))
        assertTrue(String(req.body).contains("filename=\"cube.gcode\""))
        assertEquals(0, progress.first())
        assertEquals(100, progress.last())
        assertEquals(progress.sorted(), progress)
    }

    @Test fun uploadAndPrint() = runBlocking {
        answer = { 201 to """{"result":{"item":{"path":"a.gcode"},"print_started":true,"print_queued":false}}""" }
        val gcode = tmp.newFile("a.gcode").apply { writeText("G28\n") }
        val r = client.upload(config, gcode, "a.gcode", print = true, progress = {})
        assertTrue(r.printStarted)
        val boundary = requests.single().headers["content-type"]!!.substringAfter("boundary=")
        assertEquals("true", String(parts(requests.single().body, boundary).getValue("print")))
    }

    @Test fun uploadErrorsAreExplained() = runBlocking {
        answer = { 413 to "" }
        val gcode = tmp.newFile("big.gcode").apply { writeText("G28\n") }
        assertFails("too large") { client.upload(config, gcode, "big.gcode", print = false, progress = {}) }
    }

    @Test fun headerNameCannotBreakTheForm() {
        val head = String(MoonrakerClient.multipartHead("B", "a\"b\r\nc.gcode", print = false))
        assertTrue(head, head.contains("filename=\"a_b__c.gcode\""))
    }

    @Test fun uploadAnswerWithoutItemKeepsTheSentName() {
        assertEquals(UploadResult("x.gcode", false, true), MoonrakerClient.parseUpload("""{"print_queued":true}""", "x.gcode"))
    }

    private suspend fun assertFails(text: String, block: suspend () -> Unit) {
        try {
            block()
            fail("Expected a PrinterException with \"$text\"")
        } catch (e: PrinterException) {
            assertTrue(e.message, e.message!!.contains(text))
        }
    }

    private fun parts(body: ByteArray, boundary: String): Map<String, ByteArray> {
        val text = String(body, Charsets.ISO_8859_1)
        val out = mutableMapOf<String, ByteArray>()
        for (chunk in text.split("--$boundary")) {
            val headerEnd = chunk.indexOf("\r\n\r\n")
            if (headerEnd < 0) continue
            val name = Regex("name=\"([^\"]+)\"").find(chunk.substring(0, headerEnd))?.groupValues?.get(1) ?: continue
            val value = chunk.substring(headerEnd + 4).removeSuffix("\r\n")
            out[name] = value.toByteArray(Charsets.ISO_8859_1)
        }
        return out
    }

    @Test fun printSnapshotReadsJobAndTemperatures() = runBlocking {
        answer = {
            200 to """{"result":{"status":{"print_stats":{"state":"printing","filename":"a.gcode","print_duration":125.7,"message":""},
                "virtual_sdcard":{"progress":0.42},"extruder":{"temperature":199.6,"target":210.0},
                "heater_bed":{"temperature":59.9,"target":60.0}}}}"""
        }
        val s = client.printSnapshot(config)
        assertEquals(PrintState.PRINTING, s.state)
        assertEquals("a.gcode", s.filename)
        assertEquals(0.42f, s.progress, 0.001f)
        assertEquals(125, s.elapsedSeconds)
        assertEquals(210f, s.hotendTarget, 0.01f)
        assertEquals(59.9f, s.bedTemp, 0.01f)
        assertFalse(s.finished)
        assertTrue(requests.single().path.startsWith("/printer/objects/query"))
    }

    @Test fun printSnapshotToleratesMissingObjects() {
        val s = MoonrakerClient.parseSnapshot("""{"result":{"status":{}}}""")
        assertEquals(PrintState.IDLE, s.state)
        assertEquals(0f, s.progress, 0f)
        assertTrue(s.finished)
    }

    @Test fun printSnapshotClampsProgress() {
        val s = MoonrakerClient.parseSnapshot("""{"result":{"status":{"virtual_sdcard":{"progress":7}}}}""")
        assertEquals(1f, s.progress, 0f)
    }

    @Test fun printSnapshotRejectsOtherAnswers() {
        try {
            MoonrakerClient.parseSnapshot("""{"result":{}}""")
            fail()
        } catch (e: PrinterException) {
            assertTrue(e.message!!.contains("Moonraker"))
        }
    }

    @Test fun aRedirectIsReportedWithTheNewAddressAndNotFollowed() = runBlocking {
        answer = { ex ->
            ex.responseHeaders.add("Location", "https://ender3.local/server/info")
            301 to ""
        }
        val e = try {
            client.status(config)
            fail("expected a PrinterException")
            return@runBlocking
        } catch (e: PrinterException) {
            e
        }
        assertTrue(e.message.orEmpty(), "https://ender3.local" in e.message.orEmpty())
        assertTrue(e.message.orEmpty(), "Change the printer address" in e.message.orEmpty())
        assertEquals(1, requests.size)
    }

    @Test fun redirectTargetKeepsOnlySchemeHostAndPort() {
        assertEquals("https://ender3.local", MoonrakerClient.redirectTarget("https://Ender3.local/x?y=1", config))
        assertEquals("https://printer.example:8443", MoonrakerClient.redirectTarget("https://printer.example:8443/a", config))
        assertEquals("http://127.0.0.1:${server.address.port}", MoonrakerClient.redirectTarget("/other/path", config))
        assertNull(MoonrakerClient.redirectTarget(null, config))
        assertNull(MoonrakerClient.redirectTarget("  ", config))
        assertNull(MoonrakerClient.redirectTarget("http://bad host/", config))
    }

    @Test fun aFileThatShrinksOrGrowsDuringTheUploadFailsInsteadOfBeingCut() = runBlocking {
        answer = { 201 to """{"item":{"path":"c.gcode"}}""" }
        val real = tmp.newFile("c.gcode").apply { writeBytes(ByteArray(1000)) }
        val reportsShorter = object : java.io.File(real.path) {
            override fun length() = 500L
        }
        val reportsLonger = object : java.io.File(real.path) {
            override fun length() = 1500L
        }
        for (file in listOf(reportsShorter, reportsLonger)) {
            try {
                client.upload(config, file, "c.gcode", print = false, progress = {})
                fail("expected the upload to fail")
            } catch (e: PrinterException) {
                assertTrue(e.message.orEmpty(), "changed while it was being sent" in e.message.orEmpty())
            }
        }
    }
}
