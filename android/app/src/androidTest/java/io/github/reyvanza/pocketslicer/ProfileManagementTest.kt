package io.github.reyvanza.pocketslicer

import android.content.Intent
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.reyvanza.pocketslicer.profile.PresetKind
import io.github.reyvanza.pocketslicer.profile.PresetStore
import io.github.reyvanza.pocketslicer.ui.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ProfileManagementTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun open(name: String = "cube_20mm.stl") = ActivityScenario.launch<MainActivity>(
        Intent(Intent.ACTION_VIEW).setDataAndType(TestModels.contentUri(name), "model/stl")
            .setClass(TestModels.target, MainActivity::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
    )

    private fun waitFor(tag: String, ms: Long = 30_000) =
        compose.waitUntil(ms) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForDescription(text: String, ms: Long = 30_000) =
        compose.waitUntil(ms) { compose.onAllNodes(hasContentDescription(text)).fetchSemanticsNodes().isNotEmpty() }

    private fun activeText(): String {
        val store = PresetStore(File(TestModels.target.filesDir, "profiles"))
        return File(store.activePath()).readText()
    }

    @Test
    fun aMaterialIsEditedAndSavedAsANewMaterialOnly() {
        val before = TestModels.profiles()
        try {
            open().use {
                waitFor("modelName")
                compose.onNodeWithTag("navSlice").performClick()
                compose.onNodeWithTag("chip:MATERIAL").performClick()
                waitFor("sheetOption:builtin-material", 10_000)
                compose.onAllNodes(hasTestTag("sheetOption:builtin-printer")).fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
                compose.onNodeWithTag("sheetEdit").performClick()
                waitFor("editName", 10_000)
                waitFor("setting:nozzle_temperature", 60_000)
                compose.onNodeWithTag("editSave").assertIsNotEnabled()
                compose.onNodeWithTag("editSearch").performTextReplacement("nozzle_temperature")
                val field = hasSetTextAction() and hasAnyAncestor(hasTestTag("setting:nozzle_temperature"))
                compose.onNode(field).performTextReplacement("221")
                compose.onNode(field).performImeAction()
                waitFor("reset:nozzle_temperature", 10_000)
                compose.onNodeWithTag("editSaveAs").performClick()
                waitFor("saveAsName", 10_000)
                compose.onNodeWithTag("saveAsName").performTextReplacement("Test PLA 221")
                compose.onNodeWithTag("saveAsName:ok").performClick()
                waitForDescription("Material: Test PLA 221")
                waitForDescription("Printer: Ender-3 Pro 0.6 nozzle", 1_000)
                waitForDescription("Process: PLA 0.20mm 0.6", 1_000)
            }
            assertTrue(activeText().contains("nozzle_temperature = 221"))
        } finally {
            TestModels.restoreProfiles(before)
        }
    }

    @Test
    fun thePrinterEditScreenHidesAdvancedSettingsUntilAsked() {
        open().use {
            waitFor("modelName")
            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithTag("chip:PRINTER").performClick()
            waitFor("sheetEdit", 10_000)
            compose.onNodeWithTag("sheetEdit").performClick()
            waitFor("setting:@bed_width", 30_000)
            compose.onNodeWithTag("editSave").assertIsNotEnabled()
            assertTrue(compose.onAllNodes(hasTestTag("setting:machine_start_gcode")).fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag("editAdvanced").performClick()
            compose.onNodeWithTag("editSearch").performTextReplacement("start g-code")
            waitFor("gcode:machine_start_gcode", 10_000)
        }
    }

    @Test
    fun sliceSettingsSaveIntoANewProcess() {
        val before = TestModels.profiles()
        try {
            open().use {
                waitFor("modelName")
                compose.onNodeWithTag("navSlice").performClick()
                waitFor("wallsUp", 30_000)
                compose.onNodeWithTag("wallsUp").performScrollTo().performClick()
                waitFor("saveToProfile", 10_000)
                compose.onNodeWithTag("saveToProfile").performScrollTo().performClick()
                waitFor("saveName:${PresetKind.PROCESS.name}", 10_000)
                compose.onNodeWithTag("saveName:${PresetKind.PROCESS.name}").performTextReplacement("Test strong")
                compose.onNodeWithTag("saveConfirm").performClick()
                waitForDescription("Process: Test strong")
                compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("saveToProfile")).fetchSemanticsNodes().isEmpty() }
            }
            val store = PresetStore(File(TestModels.target.filesDir, "profiles"))
            val builtIn = store.text(PresetStore.builtInId(PresetKind.PROCESS)).lines().first { it.startsWith("wall_loops = ") }
            val walls = builtIn.substringAfter("= ").trim().toInt() + 1
            val text = activeText()
            assertTrue(text.contains("print_settings_id = Test strong"))
            assertTrue(text.contains("wall_loops = $walls"))
        } finally {
            TestModels.restoreProfiles(before)
        }
    }
}
