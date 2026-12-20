package io.github.reyvanza.pocketslicer

import android.content.Intent
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.reyvanza.pocketslicer.ui.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Layout step 4: the profile library behind the chips, and Auto-orient in the 3D view. */
@RunWith(AndroidJUnit4::class)
class LibraryAndOrientTest {
    @get:Rule val compose = createEmptyComposeRule()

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
            compose.onNodeWithTag("libraryAdd").assertIsNotEnabled() // nothing chosen yet
        }
    }

    @Test
    fun theNewProfileIsActiveAndSlices() {
        open("cube_20mm.stl").use {
            waitFor("modelName")
            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithTag("chip:PRINTER").performClick()
            waitFor("sheetLibrary", 10_000)
            compose.onNodeWithTag("sheetLibrary").performClick()
            waitFor("library:printer:cr10", 10_000)
            compose.onNodeWithTag("library:printer:cr10").performClick()
            compose.onNodeWithTag("library:material:petg").performClick()
            compose.onNodeWithTag("libraryAdd").performClick()
            // The chips name the new profile's printer and material.
            compose.waitUntil(30_000) {
                compose.onAllNodes(hasContentDescription("Printer: Creality CR-10")).fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodes(hasContentDescription("Material: Generic PETG")).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("slice").assertIsEnabled().performClick()
            waitFor("pinnedSend", 120_000)
            // The new profile stays saved and active on the phone, which would rename every later test's
            // G-code: put the built-in profile back, and delete the added one.
            compose.onNodeWithTag("chip:PRINTER").performClick()
            waitFor("sheetOption:builtin", 10_000)
            compose.onNodeWithTag("sheetOption:builtin").performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Printer: Ender-3 Pro 0.6 nozzle")).fetchSemanticsNodes().isNotEmpty() }
        }
        deleteLibraryProfiles()
    }

    /** Removes the profiles this test added (their file name starts with the library's printer name). */
    private fun deleteLibraryProfiles() {
        val store = io.github.reyvanza.pocketslicer.profile.ProfileStore(java.io.File(TestModels.target.filesDir, "profiles"))
        store.profiles().filter { it.importedFrom == "Library" }.forEach { store.delete(it.id) }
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
            // One tap made one change, which Undo takes back.
            compose.onNodeWithTag("undoEdit").assertIsEnabled().performClick()
        }
    }
}
