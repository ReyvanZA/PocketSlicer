package io.github.reyvanza.pocketslicer

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import androidx.compose.ui.test.assertCountEquals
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
import io.github.reyvanza.pocketslicer.printer.WebcamConfig
import io.github.reyvanza.pocketslicer.ui.MainActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread

/**
 * The Print screen against a fake Moonraker and camera on the phone itself (no real
 * printer): the camera shows when it is switched on and not otherwise, and a started
 * print can be paused, resumed and, after a confirmation, cancelled.
 */
@RunWith(AndroidJUnit4::class)
class PrintScreenTest {
    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val notifications: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
        else GrantPermissionRule.grant()

    private val server = ServerSocket(0)
    private val printerFile = File(TestModels.target.filesDir, "printer.json")
    private var saved: ByteArray? = null
    /** Each request line the fake printer got. */
    private val seen = Collections.synchronizedList(mutableListOf<String>())
    @Volatile private var jobState = "printing"
    private val jpeg: ByteArray = ByteArrayOutputStream().also {
        Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }.compress(Bitmap.CompressFormat.JPEG, 80, it)
    }.toByteArray()

    private fun respond(s: java.net.Socket, code: String, type: String, body: ByteArray) {
        s.getOutputStream().apply {
            write("HTTP/1.1 $code\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(body)
            flush()
        }
    }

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
                    val line = head.lineSequence().first()
                    seen += line
                    when {
                        line.startsWith("GET /webcam/") -> respond(s, "200 OK", "image/jpeg", jpeg)
                        line.startsWith("GET /printer/objects/query") -> respond(
                            s, "200 OK", "application/json",
                            """{"result":{"status":{"print_stats":{"state":"$jobState","filename":"x.gcode","print_duration":65},"virtual_sdcard":{"progress":0.5},"extruder":{"temperature":199.5,"target":200},"heater_bed":{"temperature":60,"target":60}}}}""".toByteArray(),
                        )
                        line.startsWith("POST /printer/print/pause") -> { jobState = "paused"; respond(s, "200 OK", "application/json", """{"result":"ok"}""".toByteArray()) }
                        line.startsWith("POST /printer/print/resume") -> { jobState = "printing"; respond(s, "200 OK", "application/json", """{"result":"ok"}""".toByteArray()) }
                        line.startsWith("POST /printer/print/cancel") -> { jobState = "cancelled"; respond(s, "200 OK", "application/json", """{"result":"ok"}""".toByteArray()) }
                        else -> {
                            val name = Regex("filename=\"([^\"]+)\"").find(String(body, Charsets.ISO_8859_1))?.groupValues?.get(1) ?: "x.gcode"
                            respond(s, "201 Created", "application/json", """{"result":{"item":{"path":"$name","root":"gcodes"},"print_started":true,"print_queued":false}}""".toByteArray())
                        }
                    }
                }
            }
        }
    }

    @After fun stop() {
        server.close()
        saved?.let { printerFile.writeBytes(it) } ?: printerFile.delete()
    }

    private fun savePrinter(webcam: WebcamConfig) =
        PrinterStore(printerFile).save(PrinterConfig(PrinterAddress.parse("127.0.0.1:${server.localPort}")!!, webcam = webcam))

    private fun launch() = ActivityScenario.launch(MainActivity::class.java)

    private fun waitFor(tag: String, ms: Long = 30_000) =
        compose.waitUntil(ms) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun theCameraShowsWhenOnAndNotWhenOff() {
        savePrinter(WebcamConfig(true, "/webcam/?action=snapshot"))
        launch().use {
            waitFor("navPrint")
            compose.onNodeWithTag("navPrint").performClick()
            waitFor("webcamFrame")
            assertTrue(seen.any { it.startsWith("GET /webcam/?action=snapshot") })
        }
        savePrinter(WebcamConfig(false, "/webcam/?action=snapshot"))
        seen.clear()
        launch().use {
            waitFor("navPrint")
            compose.onNodeWithTag("navPrint").performClick()
            waitFor("printNothing")
            compose.onAllNodes(hasTestTag("webcam")).assertCountEquals(0)
            assertTrue(seen.none { it.contains("/webcam/") })
        }
    }

    @Test
    fun pauseResumeAndCancelWithConfirm() {
        savePrinter(WebcamConfig())
        val uri = TestModels.contentUri("cube_20mm.stl")
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "model/stl")
            .setClass(TestModels.target, MainActivity::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ActivityScenario.launch<MainActivity>(intent).use {
            waitFor("modelName")
            compose.onNodeWithTag("modelName").performClick()
            waitFor("object")
            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithTag("slice").assertIsEnabled().performClick()
            waitFor("result", 120_000)
            compose.onNodeWithTag("navPrint").performClick()
            waitFor("printNow")
            compose.onNodeWithTag("printNow").performScrollTo().performClick()
            waitFor("confirmPrint", 5_000)
            compose.onNodeWithTag("confirmPrint").performClick()
            waitFor("pausePrint", 30_000)

            compose.onNodeWithTag("pausePrint").performScrollTo().performClick()
            waitFor("resumePrint", 15_000)
            compose.onNode(hasText("Paused at 50%")).assertExists()
            compose.onNodeWithTag("resumePrint").performScrollTo().performClick()
            waitFor("pausePrint", 15_000)

            // Cancel asks first; keeping the print changes nothing.
            compose.onNodeWithTag("cancelPrint").performScrollTo().performClick()
            waitFor("confirmCancelPrint", 5_000)
            compose.onNode(hasText("Keep printing")).performClick()
            assertTrue(seen.none { it.startsWith("POST /printer/print/cancel") })
            compose.onNodeWithTag("cancelPrint").performScrollTo().performClick()
            waitFor("confirmCancelPrint", 5_000)
            compose.onNodeWithTag("confirmCancelPrint").performClick()
            compose.waitUntil(15_000) { compose.onAllNodes(hasText("Print cancelled.")).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(1, seen.count { it.startsWith("POST /printer/print/cancel") })
            assertEquals(1, seen.count { it.startsWith("POST /printer/print/pause") })
            assertEquals(1, seen.count { it.startsWith("POST /printer/print/resume") })
        }
    }
}
