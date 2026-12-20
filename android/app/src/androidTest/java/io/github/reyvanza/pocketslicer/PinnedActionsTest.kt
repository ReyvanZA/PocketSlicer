package io.github.reyvanza.pocketslicer

import android.content.Intent
import androidx.compose.ui.test.assertIsEnabled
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

/** Phase 3 phone layout step 2: the pinned action on each screen and the profile chips with their sheets. */
@RunWith(AndroidJUnit4::class)
class PinnedActionsTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun pinnedButtonsFollowTheJobAndChipsOpenSheets() {
        val uri = TestModels.contentUri("cube_20mm.stl")
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "model/stl")
            .setClass(TestModels.target, MainActivity::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("modelName")).fetchSemanticsNodes().isNotEmpty() }
            // Prepare pins Open model.
            compose.onNodeWithTag("openModel").assertIsEnabled()

            // Slice shows the three chips; the printer chip opens a sheet with the built-in profile selected.
            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithTag("chip:PRINTER").performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("sheetOption:builtin")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("sheetManage").performClick()
            // Manage opens the Profiles screen; Back returns to Slice with its pinned button.
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("importProfile")).fetchSemanticsNodes().isNotEmpty() }
            it.onActivity { activity -> activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("slice")).fetchSemanticsNodes().isNotEmpty() }

            // After slicing the pinned button becomes Send to printer and opens the Print screen.
            compose.onNodeWithTag("slice").assertIsEnabled().performClick()
            compose.waitUntil(120_000) { compose.onAllNodes(hasTestTag("pinnedSend")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("pinnedSend").performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("sendToPrinter")).fetchSemanticsNodes().isNotEmpty() }
        }
    }
}
