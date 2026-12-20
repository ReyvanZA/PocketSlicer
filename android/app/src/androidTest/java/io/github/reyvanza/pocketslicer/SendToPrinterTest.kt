package io.github.reyvanza.pocketslicer

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import io.github.reyvanza.pocketslicer.printer.PrinterAddress
import io.github.reyvanza.pocketslicer.printer.PrinterConfig
import io.github.reyvanza.pocketslicer.printer.PrinterStore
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
 * Slices on the phone and sends the G-code to a fake Moonraker on the phone
 * itself, over plain http as a home printer would be: "Send to printer"
 * uploads only, "Print" asks first and then uploads with print=true.
 */
@RunWith(AndroidJUnit4::class)
class SendToPrinterTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val notifications: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
        else GrantPermissionRule.grant()

    /** Each request's head and body as text. */
    private val requests = Collections.synchronizedList(mutableListOf<String>())
    /** The print monitor's status reads, kept apart from the uploads. */
    private val polls = Collections.synchronizedList(mutableListOf<String>())
    private val server = ServerSocket(0)
    private val printerFile = File(TestModels.target.filesDir, "printer.json")
    /** A printer the phone's owner set up; put back afterwards. */
    private var saved: ByteArray? = null

    @Before fun start() {
        saved = printerFile.takeIf { it.isFile }?.readBytes()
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
                    val body = ByteArray(length)
                    var read = 0
                    while (read < length) {
                        val n = input.read(body, read, length - read)
                        if (n < 0) break
                        read += n
                    }
                    val text = head.toString() + String(body, Charsets.ISO_8859_1)
                    if (text.startsWith("GET /printer/objects/query")) {
                        polls += text
                        val snapshot = """{"result":{"status":{"print_stats":{"state":"printing","filename":"x.gcode","print_duration":65},"virtual_sdcard":{"progress":0.5},"extruder":{"temperature":199.5,"target":200},"heater_bed":{"temperature":60,"target":60}}}}""".toByteArray()
                        s.getOutputStream().apply {
                            write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${snapshot.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(snapshot)
                            flush()
                        }
                        return@use
                    }
                    requests += text
                    val print = text.contains("name=\"print\"\r\n\r\ntrue")
                    val name = Regex("filename=\"([^\"]+)\"").find(text)?.groupValues?.get(1) ?: "x.gcode"
                    val json = """{"result":{"item":{"path":"$name","root":"gcodes"},"print_started":$print,"print_queued":false}}"""
                    val bytes = json.toByteArray()
                    s.getOutputStream().apply {
                        write("HTTP/1.1 201 Created\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(bytes)
                        flush()
                    }
                }
            }
        }
        PrinterStore(printerFile).save(PrinterConfig(PrinterAddress.parse("127.0.0.1:${server.localPort}")!!))
    }

    @After fun stop() {
        server.close()
        saved?.let { printerFile.writeBytes(it) } ?: printerFile.delete()
    }

    @Test
    fun sendThenPrint() {
        val uri = TestModels.contentUri("cube_20mm.stl")
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "model/stl")
            .setClass(TestModels.target, MainActivity::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("modelName")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("modelName").performClick()
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("object")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithTag("slice").assertIsEnabled().performClick()
            compose.waitUntil(120_000) { compose.onAllNodes(hasTestTag("result")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("navPrint").performClick()
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("sendToPrinter")).fetchSemanticsNodes().isNotEmpty() }

            compose.onNodeWithTag("sendToPrinter").performScrollTo().performClick()
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("viewInPrinter")).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(1, requests.size)
            val upload = requests.single()
            assertTrue(upload.startsWith("POST /server/files/upload "))
            assertTrue(upload.contains("name=\"print\"\r\n\r\nfalse"))
            assertTrue(upload.contains("filename=\"cube_20mm_PLA_0.2mm_"))
            assertTrue("The G-code itself is sent", upload.contains("\nG1 "))
            compose.onNode(hasText("is on the printer", substring = true)).assertExists()

            // No message may cover Print: the result's card already says it was sent.
            compose.onNode(hasText("to the printer", substring = true)).assertDoesNotExist()
            compose.onNodeWithTag("printNow").performScrollTo().performClick()
            compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("confirmPrint")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("confirmPrint").performClick()
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("openPrinter")).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(2, requests.size)
            assertTrue(requests[1].contains("name=\"print\"\r\n\r\ntrue"))
            compose.onNode(hasText("Printing cube_20mm", substring = true)).assertExists()
            // The monitor reads the printer's status and shows progress and temperatures.
            compose.waitUntil(15_000) { compose.onAllNodes(hasTestTag("monitorState")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasText("Printing, 50%")).assertExists()
            compose.onNode(hasText("Nozzle 199 / 200", substring = true)).assertExists()
            assertTrue(polls.isNotEmpty())
            assertEquals("Only uploads are counted above", 2, requests.size)
        }
    }
}
