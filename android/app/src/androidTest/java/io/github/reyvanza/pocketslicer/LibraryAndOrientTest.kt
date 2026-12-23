package io.github.reyvanza.pocketslicer

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import io.github.reyvanza.pocketslicer.ui.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryAndOrientTest {
    @get:Rule val compose = createEmptyComposeRule()

    // The first slice asks to show notifications. That question would stand over the app.
    @get:Rule val notifications: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
        else GrantPermissionRule.grant()

    private fun open(name: String, mime: String = "model/stl") = ActivityScenario.launch<MainActivity>(
        Intent(Intent.ACTION_VIEW).setDataAndType(TestModels.contentUri(name), mime)
            .setClass(TestModels.target, MainActivity::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
    )

    private fun waitFor(tag: String, ms: Long = 30_000) =
        compose.waitUntil(ms) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun theLibraryOpensFromTheChipSheetAndNeedsAChoice() {
        open("cube_20mm.stl").use {
            waitFor("modelName")
            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithTag("chip:PRINTER").performClick()
            waitFor("sheetLibrary", 10_000)
            compose.onNodeWithTag("sheetLibrary").performClick()
            waitFor("library:printer:cr10", 10_000)
            compose.onNodeWithTag("libraryAdd").assertIsNotEnabled()
        }
    }

    @Test
    fun aLibraryPrinterAndMaterialAreAddedSeparatelyAndSlice() {
        val before = TestModels.profiles()
        try {
            open("cube_20mm.stl").use {
                waitFor("modelName")
                compose.onNodeWithTag("navSlice").performClick()
                compose.onNodeWithTag("chip:PRINTER").performClick()
                waitFor("sheetLibrary", 10_000)
                compose.onNodeWithTag("sheetLibrary").performClick()
                waitFor("library:printer:cr10", 10_000)
                compose.onNodeWithTag("library:printer:cr10").performClick()
                compose.onNodeWithTag("libraryAdd").performClick()
                compose.waitUntil(30_000) {
                    compose.onAllNodes(hasContentDescription("Printer: Creality CR-10")).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithTag("chip:MATERIAL").performClick()
                waitFor("sheetLibrary", 10_000)
                compose.onNodeWithTag("sheetLibrary").performClick()
                waitFor("library:material:petg", 10_000)
                compose.onNodeWithTag("library:material:petg").performClick()
                compose.onNodeWithTag("libraryAdd").performClick()
                compose.waitUntil(30_000) {
                    compose.onAllNodes(hasContentDescription("Material: Generic PETG")).fetchSemanticsNodes().isNotEmpty() &&
                        compose.onAllNodes(hasContentDescription("Printer: Creality CR-10")).fetchSemanticsNodes().isNotEmpty() &&
                        compose.onAllNodes(hasContentDescription("Process: PLA 0.20mm 0.6")).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithTag("slice").assertIsEnabled().performClick()
                compose.waitForTheResult()
                waitFor("pinnedSend")
                compose.onNodeWithTag("chip:PRINTER").performClick()
                waitFor("sheetOption:builtin-printer", 10_000)
                compose.onNodeWithTag("sheetOption:builtin-printer").performClick()
                compose.waitUntil(10_000) {
                    compose.onAllNodes(hasContentDescription("Printer: Ender-3 Pro 0.6 nozzle")).fetchSemanticsNodes().isNotEmpty() &&
                        compose.onAllNodes(hasContentDescription("Material: Generic PETG")).fetchSemanticsNodes().isNotEmpty()
                }
            }
        } finally {
            TestModels.restoreProfiles(before)
        }
    }

    @Test
    fun autoOrientTurnsATiltedModelAndUndoGoesBack() {
        open("tilted_cylinder.stl").use {
            waitFor("modelName")
            waitFor("autoOrient")
            compose.waitUntil(30_000) { runCatching { compose.onNodeWithTag("autoOrient").assertIsEnabled() }.isSuccess }
            compose.onNodeWithTag("undoEdit").assertIsNotEnabled()
            compose.onNodeWithTag("autoOrient").performClick()
            waitFor("autoOrientNote", 30_000)
            // Not before the engine has turned the model, which takes a slow device a moment.
            compose.waitUntil(30_000) { runCatching { compose.onNodeWithTag("undoEdit").assertIsEnabled() }.isSuccess }
            compose.onNodeWithTag("undoEdit").performClick()
        }
    }
}
