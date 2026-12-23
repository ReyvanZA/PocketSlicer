package io.github.reyvanza.pocketslicer

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import io.github.reyvanza.pocketslicer.printer.PrinterAddress
import io.github.reyvanza.pocketslicer.printer.PrinterConfig
import io.github.reyvanza.pocketslicer.printer.PrinterStore
import io.github.reyvanza.pocketslicer.ui.MainActivity
import java.io.File
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PinnedActionsTest {
    @get:Rule val compose = createEmptyComposeRule()

    // The first slice asks to show notifications. That question would stand over the app.
    @get:Rule val notifications: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
        else GrantPermissionRule.grant()

    private val printerFile = File(TestModels.target.filesDir, "printer.json")
    private var saved: ByteArray? = null

    @Before fun savePrinter() {
        saved = printerFile.takeIf { it.isFile }?.readBytes()
        PrinterStore(printerFile).save(PrinterConfig(PrinterAddress.parse("127.0.0.1:7125")!!))
    }

    @After fun restorePrinter() {
        saved?.let { printerFile.writeBytes(it) } ?: printerFile.delete()
    }

    @Test
    fun pinnedButtonsFollowTheJobAndChipsOpenSheets() {
        val uri = TestModels.contentUri("cube_20mm.stl")
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "model/stl")
            .setClass(TestModels.target, MainActivity::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("modelName")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("openModel").assertIsEnabled()

            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithTag("chip:PRINTER").performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("sheetOption:builtin-printer")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("sheetManage").performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("importProfile")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("profilesTab:PRINTER").assertIsSelected()
            it.onActivity { activity -> activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("slice")).fetchSemanticsNodes().isNotEmpty() }

            compose.onNodeWithTag("slice").assertIsEnabled().performClick()
            compose.waitUntil(120_000) { compose.onAllNodes(hasTestTag("pinnedSend")).fetchSemanticsNodes().isNotEmpty() }
            // Progress/result must be on screen on the Slice tab without scrolling.
            compose.waitForIdle()
            compose.onNodeWithTag("result").assertIsDisplayed()
            compose.onNodeWithTag("pinnedSend").performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("sendToPrinter")).fetchSemanticsNodes().isNotEmpty() }
        }
    }
}
