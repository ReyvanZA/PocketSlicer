package io.github.reyvanza.pocketslicer

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import io.github.reyvanza.pocketslicer.printer.PrinterStore
import io.github.reyvanza.pocketslicer.printer.PrinterType
import io.github.reyvanza.pocketslicer.ui.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread

/**
 * The printer set up as OctoPrint, against a fake OctoPrint on the phone: the connection test finds
 * the kind of printer, and a sliced G-code is printed, paused, resumed and cancelled through
 * OctoPrint's API with the API key.
 */
@RunWith(AndroidJUnit4::class)
class OctoPrintTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val notifications: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
        else GrantPermissionRule.grant()

    private class Seen(val line: String, val key: String?, val body: String)

    private val server = ServerSocket(0)
    private val printerFile = File(TestModels.target.filesDir, "printer.json")
    private var saved: ByteArray? = null
    private val seen = Collections.synchronizedList(mutableListOf<Seen>())
    @Volatile private var jobState = "Operational"
    @Volatile private var completion = "null"

    private fun respond(s: java.net.Socket, code: String, body: String) {
        val bytes = body.toByteArray()
        s.getOutputStream().apply {
            write("HTTP/1.1 $code\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(bytes)
            flush()
        }
    }

    @Before fun start() {
        saved = printerFile.takeIf { it.isFile }?.readBytes()
        printerFile.delete()
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use { s ->
                    val input = s.getInputStream().buffered()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) {
                        val b = input.read()
                        if (b < 0) break
                        head.append(b.toChar())
                    }
                    val length = Regex("(?i)content-length: *(\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                    val bytes = ByteArray(length)
                    var read = 0
                    while (read < length) {
                        val n = input.read(bytes, read, length - read)
                        if (n < 0) break
                        read += n
                    }
                    val line = head.lineSequence().first()
                    val key = Regex("(?i)x-api-key: *(\\S+)").find(head)?.groupValues?.get(1)
                    val body = String(bytes, Charsets.ISO_8859_1)
                    seen += Seen(line, key, body)
                    when {
                        key != KEY -> respond(s, "403 FORBIDDEN", """{"error":"You don't have the permission to access the requested resource."}""")
                        line.startsWith("GET /api/version") -> respond(s, "200 OK", """{"api":"0.1","server":"2.0.3","text":"OctoPrint 2.0.3"}""")
                        line.startsWith("GET /api/connection") -> respond(s, "200 OK", """{"current":{"state":"Operational"},"options":{}}""")
                        line.startsWith("GET /api/job") -> respond(
                            s, "200 OK",
                            """{"error":null,"job":{"file":{"name":"x.gcode"}},"progress":{"completion":$completion,"printTime":65},"state":"$jobState"}""",
                        )
                        line.startsWith("GET /api/printer") -> respond(
                            s, "200 OK",
                            """{"temperature":{"tool0":{"actual":199.5,"target":200.0},"bed":{"actual":60.0,"target":60.0}}}""",
                        )
                        line.startsWith("POST /api/job") -> {
                            when {
                                "\"resume\"" in body -> jobState = "Printing"
                                "\"pause\"" in body -> jobState = "Paused"
                                "\"cancel\"" in body -> { jobState = "Operational"; completion = "null" }
                            }
                            respond(s, "204 NO CONTENT", "")
                        }
                        line.startsWith("POST /api/files/local") -> {
                            val name = Regex("filename=\"([^\"]+)\"").find(body)?.groupValues?.get(1) ?: "x.gcode"
                            val print = body.contains("name=\"print\"\r\n\r\ntrue")
                            if (print) { jobState = "Printing"; completion = "50.0" }
                            respond(s, "201 CREATED", """{"done":true,"effectivePrint":$print,"effectiveSelect":$print,"files":{"local":{"name":"$name","path":"$name"}}}""")
                        }
                        // Anything else, Moonraker's paths among it, is not here, as on a real OctoPrint.
                        else -> respond(s, "404 NOT FOUND", """{"error":"Not found"}""")
                    }
                }
            }
        }
    }

    @After fun stop() {
        server.close()
        saved?.let { printerFile.writeBytes(it) } ?: printerFile.delete()
    }

    private fun waitFor(tag: String, ms: Long = 30_000) =
        compose.waitUntil(ms) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun setUpAsOctoPrintThenPrintPauseResumeAndCancel() {
        val uri = TestModels.contentUri("cube_20mm.stl")
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "model/stl")
            .setClass(TestModels.target, MainActivity::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ActivityScenario.launch<MainActivity>(intent).use {
            waitFor("modelName")
            compose.onNodeWithTag("modelName").performClick()
            waitFor("object")

            // The setup starts as Klipper. The test finds OctoPrint at the address and changes the type.
            compose.onNodeWithTag("menu").performClick()
            waitFor("printerSettings", 5_000)
            compose.onNodeWithTag("printerSettings").performClick()
            waitFor("printerAddress")
            compose.onNodeWithTag("printerType_klipper").assertIsSelected()
            compose.onNodeWithTag("printerAddress").performTextInput("127.0.0.1:${server.localPort}")
            compose.onNodeWithTag("printerApiKey").performTextInput(KEY)
            compose.onNodeWithTag("printerTest").performScrollTo().performClick()
            compose.waitUntil(30_000) { compose.onAllNodes(hasText("The printer is ready (OctoPrint 2.0.3)", substring = true)).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("printerType_octoprint").performScrollTo().assertIsSelected()
            assertEquals(
                listOf("GET /server/info", "GET /api/version", "GET /api/connection"),
                seen.map { it.line.substringBefore(" HTTP") },
            )
            compose.onNodeWithTag("printerSave").performScrollTo().performClick()
            waitFor("navSlice")
            val stored = PrinterStore(printerFile, io.github.reyvanza.pocketslicer.printer.KeystoreSecretBox()).load()
            assertEquals(PrinterType.OCTOPRINT, stored?.type)
            assertEquals(KEY, stored?.apiKey)
            assertTrue("The key is not in the file as it was typed", KEY !in printerFile.readText())
            seen.clear()

            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithTag("slice").assertIsEnabled().performClick()
            waitFor("result", 120_000)
            compose.onNodeWithTag("navPrint").performClick()
            waitFor("printNow")
            compose.onNodeWithTag("printNow").performScrollTo().performClick()
            waitFor("confirmPrint", 5_000)
            compose.onNodeWithTag("confirmPrint").performClick()
            waitFor("pausePrint", 30_000)

            val upload = seen.single { it.line.startsWith("POST /api/files/local ") }
            assertTrue(upload.body.contains("name=\"print\"\r\n\r\ntrue"))
            assertTrue(upload.body.contains("name=\"select\"\r\n\r\ntrue"))
            assertTrue(upload.body.contains("filename=\"cube_20mm_PLA_0.2mm_"))
            assertTrue("The G-code itself is sent", upload.body.contains("\nG1 "))
            compose.onNode(hasText("Printing, 50%")).assertExists()
            compose.onNode(hasText("Nozzle 199 / 200", substring = true)).assertExists()

            compose.onNodeWithTag("pausePrint").performScrollTo().performClick()
            waitFor("resumePrint", 15_000)
            compose.onNode(hasText("Paused at 50%")).assertExists()
            compose.onNodeWithTag("resumePrint").performScrollTo().performClick()
            waitFor("pausePrint", 15_000)

            compose.onNodeWithTag("cancelPrint").performScrollTo().performClick()
            waitFor("confirmCancelPrint", 5_000)
            compose.onNodeWithTag("confirmCancelPrint").performClick()
            compose.waitUntil(15_000) { compose.onAllNodes(hasText("Print cancelled.")).fetchSemanticsNodes().isNotEmpty() }

            val commands = seen.filter { it.line.startsWith("POST /api/job ") }.map { it.body }
            assertEquals(
                listOf("""{"command":"pause","action":"pause"}""", """{"command":"pause","action":"resume"}""", """{"command":"cancel"}"""),
                commands,
            )
            assertTrue("Every request carries the API key", seen.all { it.key == KEY })
            assertTrue("Nothing is asked of Moonraker once the type is OctoPrint", seen.none { "/server/" in it.line || "/printer/" in it.line })
        }
    }

    private companion object {
        const val KEY = "0123456789ABCDEF0123456789ABCDEF"
    }
}
