package io.github.reyvanza.pocketslicer

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import io.github.reyvanza.pocketslicer.ui.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** "Open with" and the share sheet hand a model to the app, which slices it. */
@RunWith(AndroidJUnit4::class)
class OpenWithTest {
    @get:Rule val compose = createEmptyComposeRule()

    // The first Slice asks for the notification permission; its system dialog
    // would cover the app and hide the screen from the test.
    @get:Rule val notifications: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
        else GrantPermissionRule.grant()

    private fun launch(intent: Intent) = ActivityScenario.launch<MainActivity>(
        intent.setClass(TestModels.target, MainActivity::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
    )

    @Test
    fun openWithThenSlice() {
        val uri = TestModels.contentUri("cube_20mm.stl")
        launch(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "model/stl")).use {
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("modelName")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("cube_20mm.stl").assertExists()
            // The model check's result lengthens the screen and can push Slice below
            // the bottom edge, where a tap lands outside the window: wait for it, then scroll.
            // The model card is collapsed; open it to see the model check's result.
            compose.onNodeWithTag("modelName").performClick()
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("object")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithText("Powered by the OrcaSlicer engine").performScrollTo().assertExists()
            compose.onNodeWithTag("slice").assertIsEnabled().performClick()
            // Waits for the result or an error, and names the error instead of timing out.
            compose.waitUntil(120_000) {
                compose.onAllNodes(hasTestTag("result")).fetchSemanticsNodes().isNotEmpty() ||
                    compose.onAllNodes(hasTestTag("error")).fetchSemanticsNodes().isNotEmpty()
            }
            val errors = compose.onAllNodes(hasTestTag("error")).fetchSemanticsNodes()
                .map { it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString().orEmpty() }
            org.junit.Assert.assertTrue("Slice failed: $errors", errors.isEmpty())
            // Named like the desktop: model, filament, layer height, time.
            compose.onNode(hasText("cube_20mm_PLA_0.2mm_", substring = true)).assertExists()
        }
    }

    @Test
    fun shareSheet() {
        val uri = TestModels.contentUri("tilted_cylinder.stl")
        launch(Intent(Intent.ACTION_SEND).setType("application/octet-stream").putExtra(Intent.EXTRA_STREAM, uri)).use {
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("modelName")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("tilted_cylinder.stl").assertExists()
        }
    }

    @Test
    fun notAModelShowsAnError() {
        val dir = java.io.File(TestModels.target.cacheDir, "gcode").apply { mkdirs() }
        val junk = java.io.File(dir, "notes.txt").apply { writeText("hello") }
        val uri = androidx.core.content.FileProvider.getUriForFile(TestModels.target, "${TestModels.target.packageName}.files", junk)
        launch(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/octet-stream")).use {
            compose.waitUntil(10_000) {
                compose.onAllNodes(androidx.compose.ui.test.hasText("not an STL or 3MF", substring = true)).fetchSemanticsNodes().isNotEmpty()
            }
        }
    }
}
