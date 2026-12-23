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

/** The OctoPrint client against a fake server that gives the answers a real OctoPrint 2.0.3 gave. */
class OctoPrintClientTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Request(val method: String, val path: String, val query: String?, val headers: Map<String, String?>, val body: ByteArray)

    private val requests = mutableListOf<Request>()
    private var answer: (HttpExchange) -> Pair<Int, String> = { 200 to "{}" }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            val body = ex.requestBody.readBytes()
            synchronized(requests) {
                requests += Request(
                    ex.requestMethod,
                    ex.requestURI.path,
                    ex.requestURI.query,
                    ex.requestHeaders.mapKeys { it.key.lowercase() }.mapValues { it.value.firstOrNull() },
                    body,
                )
            }
            val (code, text) = answer(ex)
            val bytes = text.toByteArray()
            ex.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        start()
    }
    private val config = PrinterConfig(PrinterAddress.parse("127.0.0.1:${server.address.port}")!!, "key123", type = PrinterType.OCTOPRINT)
    private val client = OctoPrintClient(connectTimeoutMs = 2_000, readTimeoutMs = 5_000, startPollMs = 5)

    @After fun stop() = server.stop(0)

    private fun byPath(answers: Map<String, Pair<Int, String>>): (HttpExchange) -> Pair<Int, String> = { ex ->
        answers[ex.requestURI.path] ?: (404 to """{"error":"Not found"}""")
    }

    private val version = """{"api":"0.1","server":"2.0.3","text":"OctoPrint 2.0.3"}"""
    private fun connection(state: String) =
        """{"current":{"baudrate":null,"port":null,"printerProfile":null,"state":"$state"},"options":{"ports":["VIRTUAL"]}}"""
    private val refused = """{"error":"You don't have the permission to access the requested resource. It is either read-protected or not readable by the server."}"""

    private fun job(
        state: String,
        completion: String = "null",
        time: String = "null",
        file: String = "null",
        error: String = "null",
        path: String = file,
    ) =
        """{"error":$error,"job":{"estimatedPrintTime":null,"filament":{},"file":{"date":null,"display":$file,"name":$file,"origin":null,"path":$path,"size":null},"lastPrintTime":null,"user":null},
            "progress":{"completion":$completion,"filepos":null,"printTime":$time,"printTimeLeft":null,"printTimeLeftOrigin":null},"state":"$state"}"""

    private val printer = """{"state":{"text":"Printing","flags":{"operational":true,"printing":true}},
        "temperature":{"tool0":{"actual":214.8,"offset":0,"target":220.0},"tool1":{"actual":25.3,"offset":0,"target":null},"bed":{"actual":50.2,"offset":5,"target":null}}}"""

    @Test fun statusReadsTheVersionAndThePrintersConnection() = runBlocking {
        answer = byPath(mapOf("/api/version" to (200 to version), "/api/connection" to (200 to connection("Operational"))))
        val s = client.status(config.copy(apiKey = " key123 "))
        assertEquals(PrinterStatus(PrinterType.OCTOPRINT, ready = true, state = "Operational", version = "2.0.3"), s)
        assertEquals(listOf("GET /api/version", "GET /api/connection"), requests.map { "${it.method} ${it.path}" })
        assertEquals(listOf<String?>("key123", "key123"), requests.map { it.headers["x-api-key"] })
        assertTrue(requests.none { "x-octoprint-api-version" in it.headers })
    }

    @Test fun aPrinterThatIsOffOrBusyIsNotReady() = runBlocking {
        for (state in listOf("Offline", "Printing", "Paused", "Error", "Opening serial connection")) {
            answer = byPath(mapOf("/api/version" to (200 to version), "/api/connection" to (200 to connection(state))))
            val s = client.status(config)
            assertFalse(state, s.ready)
            assertEquals(state, s.state)
        }
    }

    @Test fun aMissingOrWrongKeyIsExplained() = runBlocking {
        answer = { 403 to refused }
        assertFails("OctoPrint asks for an API key") { client.status(config.copy(apiKey = "")) }
        assertFails("did not accept the API key") { client.status(config) }
        assertNull(requests.first().headers["x-api-key"])
    }

    @Test fun moonrakersImitationOfOctoPrintIsAKlipperPrinter() = runBlocking {
        answer = { 200 to """{"server":"1.5.0","api":"0.1","text":"OctoPrint (Moonraker v0.9.3-1)"}""" }
        try {
            client.status(config)
            fail("expected an OtherPrinterException")
        } catch (e: OtherPrinterException) {
            assertEquals(PrinterType.KLIPPER, e.actual)
            assertTrue(e.message.orEmpty(), "Choose Klipper" in e.message.orEmpty())
        }
        assertEquals(1, requests.size)
    }

    @Test fun anotherWebServerIsNotTakenForOctoPrint() = runBlocking {
        for (other in listOf(200 to "<html>hello</html>", 200 to """{"something":"else"}""", 200 to """{"server":"1.0","text":"Some other thing"}""", 404 to "<html>Not found</html>")) {
            answer = { other }
            try {
                client.status(config)
                fail("expected an OtherPrinterException for $other")
            } catch (e: OtherPrinterException) {
                assertNull(e.actual)
            }
        }
        answer = { 500 to "" }
        try {
            client.status(config)
            fail("expected a PrinterException")
        } catch (e: PrinterException) {
            assertFalse(e is OtherPrinterException)
            assertTrue(e.message.orEmpty(), "error 500" in e.message.orEmpty())
        }
    }

    @Test fun nothingListeningIsExplained() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val nobody = config.copy(address = PrinterAddress.parse("127.0.0.1:$port")!!)
        assertFails("Could not reach the printer at 127.0.0.1") { client.status(nobody) }
    }

    @Test fun aRedirectIsReportedWithTheNewAddressAndNotFollowed() = runBlocking {
        answer = { ex ->
            ex.responseHeaders.add("Location", "https://octopi.local/api/version")
            302 to ""
        }
        val e = try {
            client.status(config)
            fail("expected a PrinterException")
            return@runBlocking
        } catch (e: PrinterException) {
            e
        }
        assertTrue(e.message.orEmpty(), "https://octopi.local" in e.message.orEmpty())
        assertTrue(e.message.orEmpty(), "Change the printer address" in e.message.orEmpty())
        assertEquals(1, requests.size)
        assertTrue(OctoPrintClient.httpError(301, null, config, null).contains("you open OctoPrint with"))
    }

    @Test fun printSnapshotReadsJobAndTemperatures() = runBlocking {
        answer = byPath(
            mapOf(
                "/api/job" to (200 to job("Printing", completion = "42.5", time = "125", file = "\"a b.gcode\"")),
                "/api/printer" to (200 to printer),
            ),
        )
        val s = client.printSnapshot(config)
        assertEquals(PrintState.PRINTING, s.state)
        assertEquals("a b.gcode", s.filename)
        assertEquals(0.425f, s.progress, 0.0001f)
        assertEquals(125, s.elapsedSeconds)
        assertEquals(214.8f, s.hotendTemp, 0.01f)
        assertEquals(220f, s.hotendTarget, 0.01f)
        assertEquals(50.2f, s.bedTemp, 0.01f)
        assertEquals(0f, s.bedTarget, 0f)
        assertEquals("", s.message)
        assertFalse(s.finished)
        assertEquals(listOf("/api/job", "/api/printer"), requests.map { it.path })
        assertEquals("exclude=sd", requests[1].query)
    }

    @Test fun aPrinterThatIsNotConnectedHasNoTemperaturesAndThatIsNoFailure() = runBlocking {
        answer = byPath(mapOf("/api/job" to (200 to job("Offline")), "/api/printer" to (409 to """{"error":"Printer is not operational"}""")))
        val s = client.printSnapshot(config)
        assertEquals(PrintState.ERROR, s.state)
        assertEquals("OctoPrint reports: Offline", s.message)
        assertEquals("", s.filename)
        assertEquals(0f, s.hotendTemp, 0f)
        assertTrue(s.finished)
    }

    @Test fun octoPrintsStateTextsBecomeTheAppsStates() {
        fun state(text: String, completion: Float = 10f) = OctoPrintClient.printState(text, completion)
        for (t in listOf("Printing", "Printing from SD", "Starting", "Starting print from SD", "Resuming", "Finishing")) assertEquals(t, PrintState.PRINTING, state(t))
        // A resume is only taken once the print is paused, so Resume is not offered while it is pausing.
        assertEquals(PrintState.PRINTING, state("Pausing"))
        assertEquals(PrintState.PAUSED, state("Paused"))
        assertEquals(PrintState.CANCELLED, state("Cancelling"))
        for (t in listOf("Error", "Error: Too many consecutive timeouts", "Offline", "Offline after error")) assertEquals(t, PrintState.ERROR, state(t))
        assertEquals(PrintState.IDLE, state("Operational"))
        assertEquals(PrintState.IDLE, state("Operational", 99.9f))
        assertEquals(PrintState.COMPLETE, state("Operational", 100f))
        for (t in listOf("Connecting", "Opening serial connection", "Detecting serial connection", "Transferring file to SD", "", "Something new")) {
            assertEquals(t, PrintState.IDLE, state(t, 100f))
        }
    }

    @Test fun aFinishedPrintIsCompleteAndACancelledOneIsIdle() {
        val done = OctoPrintClient.parseSnapshot(job("Operational", completion = "100.0", time = "61", file = "\"short.gcode\""), null)
        assertEquals(PrintState.COMPLETE, done.state)
        assertEquals(1f, done.progress, 0f)
        assertEquals("short.gcode", done.filename)
        val cancelled = OctoPrintClient.parseSnapshot(job("Operational", file = "\"cube test.gcode\""), null)
        assertEquals(PrintState.IDLE, cancelled.state)
        assertEquals(0f, cancelled.progress, 0f)
        assertEquals(PrintState.CANCELLED, OctoPrintClient.parseSnapshot(job("Cancelling", file = "\"cube test.gcode\""), null).state)
    }

    @Test fun anErrorShowsOctoPrintsReason() {
        val s = OctoPrintClient.parseSnapshot(job("Error", error = "\"Too many consecutive timeouts\""), null)
        assertEquals(PrintState.ERROR, s.state)
        assertEquals("Too many consecutive timeouts", s.message)
    }

    @Test fun printSnapshotClampsProgressAndToleratesOddValues() {
        assertEquals(1f, OctoPrintClient.parseSnapshot(job("Printing", completion = "700"), null).progress, 0f)
        assertEquals(0f, OctoPrintClient.parseSnapshot(job("Printing", completion = "-3", time = "-9"), null).progress, 0f)
        assertEquals(0, OctoPrintClient.parseSnapshot(job("Printing", time = "-9"), null).elapsedSeconds)
        val s = OctoPrintClient.parseSnapshot(job("Printing"), "not json")
        assertEquals(0f, s.hotendTemp, 0f)
        assertEquals(0f, OctoPrintClient.parseSnapshot(job("Printing"), """{"temperature":{"tool0":{"actual":"hot"}}}""").hotendTemp, 0f)
    }

    @Test fun printSnapshotRejectsOtherAnswers() {
        for (body in listOf("""{"result":{}}""", "<html>", """{"state":"Printing"}""", """{"job":{}}""")) {
            try {
                OctoPrintClient.parseSnapshot(body, null)
                fail("expected a PrinterException for $body")
            } catch (e: PrinterException) {
                assertTrue(e.message!!.contains("OctoPrint"))
            }
        }
    }

    @Test fun controlPostsTheJobCommand() = runBlocking {
        answer = { 204 to "" }
        client.control(config, PrintAction.PAUSE)
        client.control(config, PrintAction.RESUME)
        client.control(config, PrintAction.CANCEL)
        assertEquals(listOf("POST /api/job", "POST /api/job", "POST /api/job"), requests.map { "${it.method} ${it.path}" })
        assertEquals(
            listOf("""{"command":"pause","action":"pause"}""", """{"command":"pause","action":"resume"}""", """{"command":"cancel"}"""),
            requests.map { String(it.body) },
        )
        assertTrue(requests.all { it.headers["content-type"] == "application/json" && it.headers["x-api-key"] == "key123" })
    }

    @Test fun aRefusedControlIsExplained() = runBlocking {
        answer = { 409 to """{"error":"Printer is neither printing nor paused, 'pause' command cannot be performed"}""" }
        assertFails("OctoPrint refused: Printer is neither printing nor paused") { client.control(config, PrintAction.PAUSE) }
        answer = { 409 to "" }
        assertFails("OctoPrint refused: the printer is busy or not connected.") { client.control(config, PrintAction.CANCEL) }
    }

    private fun uploaded(name: String, select: Boolean?, print: Boolean?) = buildString {
        append("""{"done":true,""")
        if (print != null) append(""""effectivePrint":$print,""")
        if (select != null) append(""""effectiveSelect":$select,""")
        append(""""files":{"local":{"display":"$name","name":"$name","origin":"local","path":"$name","refs":{"resource":"http://x/api/files/local/$name"}}},"folder":null}""")
    }

    @Test fun uploadSendsAMultipartFormWithTheFile() = runBlocking {
        answer = { 201 to uploaded("cube.gcode", select = false, print = false) }
        val gcode = tmp.newFile("cube.gcode")
        val bytes = ByteArray(300_000) { (it % 251).toByte() }
        gcode.writeBytes(bytes)
        val progress = mutableListOf<Int>()
        val r = client.upload(config, gcode, "cube.gcode", print = false, progress = { progress += it })

        assertEquals(UploadResult("cube.gcode", printStarted = false, printQueued = false), r)
        val req = requests.single()
        assertEquals("POST", req.method)
        assertEquals("/api/files/local", req.path)
        assertEquals("key123", req.headers["x-api-key"])
        val type = req.headers["content-type"]!!
        assertTrue(type, type.startsWith("multipart/form-data; boundary="))
        val parts = parts(req.body, type.substringAfter("boundary="))
        assertEquals("false", String(parts.getValue("select")))
        assertEquals("false", String(parts.getValue("print")))
        assertArrayEquals(bytes, parts.getValue("file"))
        assertTrue(String(req.body).contains("filename=\"cube.gcode\""))
        assertEquals(0, progress.first())
        assertEquals(100, progress.last())
        assertEquals(progress.sorted(), progress)
    }

    @Test fun uploadAndPrint() = runBlocking {
        answer = { 201 to uploaded("a.gcode", select = true, print = true) }
        val gcode = tmp.newFile("a.gcode").apply { writeText("G28\n") }
        val r = client.upload(config, gcode, "a.gcode", print = true, progress = {})
        assertEquals(UploadResult("a.gcode", printStarted = true, printQueued = false), r)
        val parts = parts(requests.single().body, requests.single().headers["content-type"]!!.substringAfter("boundary="))
        assertEquals("true", String(parts.getValue("select")))
        assertEquals("true", String(parts.getValue("print")))
    }

    @Test fun aPrintThatOctoPrintDidNotStartIsReportedAsNotStarted() = runBlocking {
        answer = { 201 to uploaded("a.gcode", select = false, print = false) }
        val gcode = tmp.newFile("a.gcode").apply { writeText("G28\n") }
        assertFalse(client.upload(config, gcode, "a.gcode", print = true, progress = {}).printStarted)
        assertEquals(1, requests.size)
    }

    @Test fun octoPrintsOwnNameForTheFileIsKept() = runBlocking {
        answer = { 201 to uploaded("cube_test.gcode", select = false, print = false) }
        val gcode = tmp.newFile("x.gcode").apply { writeText("G28\n") }
        assertEquals("cube_test.gcode", client.upload(config, gcode, "cube test.gcode", print = false, progress = {}).remoteName)
        assertEquals(OctoPrintClient.Sent("sent.gcode", null), OctoPrintClient.parseUpload("{}", "sent.gcode"))
        assertEquals(OctoPrintClient.Sent("sent.gcode", null), OctoPrintClient.parseUpload("""{"files":{"local":{"name":null}},"effectivePrint":null}""", "sent.gcode"))
    }

    private val unsaid = "/api/files/local" to (201 to uploaded("a.gcode", select = null, print = null))

    private fun jobReads() = requests.count { it.path == "/api/job" }

    @Test fun anAnswerThatDoesNotSayWhetherThePrintStartedIsCheckedWithTheJob() = runBlocking {
        val gcode = tmp.newFile("a.gcode").apply { writeText("G28\n") }
        answer = byPath(mapOf(unsaid, "/api/job" to (200 to job("Printing", completion = "0.1", file = "\"a.gcode\""))))
        assertTrue(client.upload(config, gcode, "a.gcode", print = true, progress = {}).printStarted)
        assertEquals(1, jobReads())
        assertTrue("Only the job is asked, not the temperatures", requests.none { it.path == "/api/printer" })

        // Another file prints, or nothing does: the job is read several times before that is believed.
        for (other in listOf(job("Printing", completion = "50", file = "\"other.gcode\""), job("Operational", file = "\"a.gcode\""))) {
            requests.clear()
            answer = byPath(mapOf(unsaid, "/api/job" to (200 to other)))
            assertFalse(client.upload(config, gcode, "a.gcode", print = true, progress = {}).printStarted)
            assertEquals(6, jobReads())
        }

        requests.clear()
        answer = byPath(mapOf(unsaid))
        assertFalse(client.upload(config, gcode, "a.gcode", print = false, progress = {}).printStarted)
        assertEquals(listOf("/api/files/local"), requests.map { it.path })
    }

    @Test fun aPrintThatTakesAMomentToStartIsStillSeen() = runBlocking {
        val gcode = tmp.newFile("a.gcode").apply { writeText("G28\n") }
        var reads = 0
        answer = { ex ->
            when (ex.requestURI.path) {
                "/api/files/local" -> unsaid.second
                "/api/job" -> 200 to (if (++reads < 3) job("Operational", file = "\"a.gcode\"") else job("Starting", file = "\"a.gcode\""))
                else -> 404 to ""
            }
        }
        assertTrue(client.upload(config, gcode, "a.gcode", print = true, progress = {}).printStarted)
        assertEquals(3, reads)
    }

    @Test fun theJobsFileIsComparedByItsPathInTheStorage() = runBlocking {
        val gcode = tmp.newFile("a.gcode").apply { writeText("G28\n") }
        val inFolder = "/api/files/local" to (201 to """{"done":true,"files":{"local":{"name":"a.gcode","path":"folder/a.gcode"}}}""")
        answer = byPath(mapOf(inFolder, "/api/job" to (200 to job("Printing", completion = "1", file = "\"a.gcode\"", path = "\"folder/a.gcode\""))))
        val r = client.upload(config, gcode, "a.gcode", print = true, progress = {})
        assertEquals(UploadResult("folder/a.gcode", printStarted = true, printQueued = false), r)
        // The same name in another folder is another file.
        answer = byPath(mapOf(inFolder, "/api/job" to (200 to job("Printing", completion = "1", file = "\"a.gcode\"", path = "\"a.gcode\""))))
        assertFalse(client.upload(config, gcode, "a.gcode", print = true, progress = {}).printStarted)
        assertEquals(OctoPrintClient.Job(PrintState.PAUSED, "x.gcode"), OctoPrintClient.parseJob(job("Paused", file = "\"x.gcode\"")))
    }

    @Test fun aJobThatCannotBeReadLeavesThePrintAsAsked() = runBlocking {
        val gcode = tmp.newFile("a.gcode").apply { writeText("G28\n") }
        // Nothing is known then: the file was taken with the print asked for, and the progress view shows the rest.
        for (broken in listOf(500 to "", 200 to "<html>", 404 to "")) {
            requests.clear()
            answer = byPath(mapOf(unsaid, "/api/job" to broken))
            assertTrue("$broken", client.upload(config, gcode, "a.gcode", print = true, progress = {}).printStarted)
            assertEquals(6, jobReads())
        }
        // One answer among the failures is knowledge: nothing prints.
        var reads = 0
        answer = { ex ->
            when (ex.requestURI.path) {
                "/api/files/local" -> unsaid.second
                else -> if (++reads == 4) 200 to job("Operational", file = "\"a.gcode\"") else 500 to ""
            }
        }
        assertFalse(client.upload(config, gcode, "a.gcode", print = true, progress = {}).printStarted)
    }

    @Test fun uploadErrorsAreExplained() = runBlocking {
        val gcode = tmp.newFile("big.gcode").apply { writeText("G28\n") }
        answer = { 413 to "" }
        assertFails("too large") { client.upload(config, gcode, "big.gcode", print = false, progress = {}) }
        answer = { 409 to """{"error":"Trying to overwrite file that is currently being printed"}""" }
        assertFails("OctoPrint refused: Trying to overwrite file that is currently being printed") {
            client.upload(config, gcode, "big.gcode", print = true, progress = {})
        }
        answer = { 415 to """{"error":"Could not upload file, invalid type"}""" }
        assertFails("must end in .gcode") { client.upload(config, gcode, "big.txt", print = false, progress = {}) }
        answer = { 500 to """{"error":"Something broke"}""" }
        assertFails("error 500: Something broke") { client.upload(config, gcode, "big.gcode", print = false, progress = {}) }
    }

    @Test fun headerNameCannotBreakTheForm() {
        val head = String(OctoPrintClient.multipartHead("B", "a\"b\r\nc.gcode", print = false))
        assertTrue(head, head.contains("filename=\"a_b__c.gcode\""))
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

    @Test(timeout = 30_000) fun anUploadThatThePrinterNoLongerTakesEndsWithAnExplanation() {
        ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { silent ->
            val gcode = tmp.newFile().apply { java.io.RandomAccessFile(this, "rw").use { it.setLength(64L shl 20) } }
            val stuck = config.copy(address = PrinterAddress.parse("127.0.0.1:${silent.localPort}")!!)
            val impatient = OctoPrintClient(connectTimeoutMs = 2_000, readTimeoutMs = 5_000, stallTimeoutMs = 400, watchIntervalMs = 20)
            try {
                runBlocking { impatient.upload(stuck, gcode, "big.gcode", print = false, progress = {}) }
                fail("Expected the upload to stop")
            } catch (e: UploadCanceledException) {
                fail("A stalled upload is not a canceled one")
            } catch (e: PrinterException) {
                assertTrue(e.message.orEmpty(), "took no data" in e.message.orEmpty())
            }
        }
    }

    @Test fun webcamsReadsTheStreamAddressesFromTheSettings() = runBlocking {
        answer = {
            200 to """{"webcam":{"webcamEnabled":true,"streamUrl":"/webcam/?action=stream","snapshotUrl":"http://127.0.0.1:8080/?action=snapshot",
                "webcams":[{"name":"classic","displayName":"Classic Webcam","compat":{"stream":"/webcam/?action=stream","snapshot":"http://127.0.0.1:8080/?action=snapshot"}},
                           {"name":"second","displayName":"","compat":{"stream":" http://192.168.1.60:8081/stream "}},
                           {"name":"none","displayName":"No stream","compat":{"stream":""}},
                           {"name":"odd","displayName":"No compat"}]}}"""
        }
        assertEquals(
            listOf(WebcamSuggestion("Classic Webcam", "/webcam/?action=stream"), WebcamSuggestion("second", "http://192.168.1.60:8081/stream")),
            client.webcams(config),
        )
        assertEquals("/api/settings", requests.single().path)
    }

    @Test fun webcamsOfOlderVersionsAndOddSettings() {
        assertEquals(
            listOf(WebcamSuggestion("Camera", "/webcam/?action=stream")),
            OctoPrintClient.parseWebcams("""{"webcam":{"streamUrl":"/webcam/?action=stream","snapshotUrl":"x"}}"""),
        )
        assertEquals(emptyList<WebcamSuggestion>(), OctoPrintClient.parseWebcams("""{"webcam":{"webcamEnabled":false,"streamUrl":"/webcam/?action=stream"}}"""))
        assertEquals(emptyList<WebcamSuggestion>(), OctoPrintClient.parseWebcams("""{"webcam":{"streamUrl":"","webcams":[{"compat":{"stream":null}}]}}"""))
        assertEquals(emptyList<WebcamSuggestion>(), OctoPrintClient.parseWebcams("""{"webcam":null}"""))
        assertEquals(emptyList<WebcamSuggestion>(), OctoPrintClient.parseWebcams("<html>"))
    }

    @Test fun errorMessagesAreReadFromOctoPrintsAnswers() {
        assertEquals("Printer is not operational", OctoPrintClient.errorMessage("""{"error":"Printer is not operational"}"""))
        assertNull(OctoPrintClient.errorMessage("""{"error":null}"""))
        assertNull(OctoPrintClient.errorMessage("""{"error":"  "}"""))
        assertNull(OctoPrintClient.errorMessage("<html>"))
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
}
