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

@RunWith(AndroidJUnit4::class)
class OpenWithTest {
    @get:Rule val compose = createEmptyComposeRule()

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
            compose.onNodeWithTag("modelName").performClick()
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("object")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithText("Powered by the OrcaSlicer engine").performScrollTo().assertExists()
            compose.onNodeWithTag("slice").assertIsEnabled().performClick()
            compose.waitUntil(120_000) {
                compose.onAllNodes(hasTestTag("result")).fetchSemanticsNodes().isNotEmpty() ||
                    compose.onAllNodes(hasTestTag("error")).fetchSemanticsNodes().isNotEmpty()
            }
            val errors = compose.onAllNodes(hasTestTag("error")).fetchSemanticsNodes()
                .map { it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString().orEmpty() }
            org.junit.Assert.assertTrue("Slice failed: $errors", errors.isEmpty())
            compose.onNode(hasText("cube_20mm_PLA_0.2mm_", substring = true)).assertExists()
        }
    }

    @Test
    fun openAnObjThenSlice() {
        val uri = TestModels.contentUri("cube_20mm_quads.obj")
        launch(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "model/obj")).use {
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("modelName")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("cube_20mm_quads.obj").assertExists()
            compose.onNodeWithTag("modelName").performClick()
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("object")).fetchSemanticsNodes().isNotEmpty() }
            org.junit.Assert.assertTrue(compose.onAllNodes(hasText("20 × 20 × 20 mm", substring = true)).fetchSemanticsNodes().isNotEmpty())
            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithTag("slice").assertIsEnabled().performClick()
            compose.waitUntil(120_000) {
                compose.onAllNodes(hasTestTag("result")).fetchSemanticsNodes().isNotEmpty() ||
                    compose.onAllNodes(hasTestTag("error")).fetchSemanticsNodes().isNotEmpty()
            }
            val errors = compose.onAllNodes(hasTestTag("error")).fetchSemanticsNodes()
                .map { it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString().orEmpty() }
            org.junit.Assert.assertTrue("Slice failed: $errors", errors.isEmpty())
            compose.onNode(hasText("cube_20mm_quads_PLA_0.2mm_", substring = true)).assertExists()
        }
    }

    @Test
    fun openAStepAssemblyThenSlice() {
        // A plate with a peg on it: two parts of one CAD assembly, which the engine makes into a mesh.
        val uri = TestModels.contentUri("assembly.step")
        launch(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/octet-stream")).use {
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("modelName")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("assembly.step").assertExists()
            compose.onNodeWithTag("modelName").performClick()
            compose.waitUntil(120_000) { compose.onAllNodes(hasTestTag("object")).fetchSemanticsNodes().isNotEmpty() }
            org.junit.Assert.assertTrue(compose.onAllNodes(hasText("30 × 20 × 16 mm", substring = true)).fetchSemanticsNodes().isNotEmpty())
            org.junit.Assert.assertTrue(compose.onAllNodes(hasText("2 parts", substring = true)).fetchSemanticsNodes().isNotEmpty())
            // The reading is over: its line and its Cancel are gone.
            org.junit.Assert.assertTrue(compose.onAllNodes(hasTestTag("readingStatus")).fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithTag("slice").assertIsEnabled().performClick()
            compose.waitUntil(120_000) {
                compose.onAllNodes(hasTestTag("result")).fetchSemanticsNodes().isNotEmpty() ||
                    compose.onAllNodes(hasTestTag("error")).fetchSemanticsNodes().isNotEmpty()
            }
            val errors = compose.onAllNodes(hasTestTag("error")).fetchSemanticsNodes()
                .map { it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Text) { null }?.joinToString().orEmpty() }
            org.junit.Assert.assertTrue("Slice failed: $errors", errors.isEmpty())
            compose.onNode(hasText("assembly_PLA_0.2mm_", substring = true)).assertExists()
        }
    }

    @Test
    fun aStepFileUnderTheShortEndingOpens() {
        val uri = TestModels.contentUri("cylinder.stp")
        launch(Intent(Intent.ACTION_SEND).setType("application/octet-stream").putExtra(Intent.EXTRA_STREAM, uri)).use {
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("modelName")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("cylinder.stp").assertExists()
            compose.onNodeWithTag("modelName").performClick()
            compose.waitUntil(120_000) { compose.onAllNodes(hasTestTag("object")).fetchSemanticsNodes().isNotEmpty() }
            org.junit.Assert.assertTrue(compose.onAllNodes(hasText("20 × 20 × 15 mm", substring = true)).fetchSemanticsNodes().isNotEmpty())
        }
    }

    @Test
    fun aStepFileThatBrokeOffShowsAnErrorAndTheAppGoesOn() {
        val broken = TestModels.contentUri("cut_short.step")
        launch(Intent(Intent.ACTION_VIEW).setDataAndType(broken, "application/octet-stream")).use {
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("modelName")).fetchSemanticsNodes().isNotEmpty() }
            compose.waitUntil(120_000) {
                compose.onAllNodes(hasText("STEP file could not be read", substring = true)).fetchSemanticsNodes().isNotEmpty()
            }
        }
        // The engine is still there for the next model.
        val uri = TestModels.contentUri("box.step")
        launch(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/octet-stream")).use {
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("modelName")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("modelName").performClick()
            compose.waitUntil(120_000) { compose.onAllNodes(hasTestTag("object")).fetchSemanticsNodes().isNotEmpty() }
            org.junit.Assert.assertTrue(compose.onAllNodes(hasText("20 × 20 × 10 mm", substring = true)).fetchSemanticsNodes().isNotEmpty())
        }
    }

    @Test
    fun anObjSharedAsTextOpensAsAModel() {
        val uri = TestModels.contentUri("cube_20mm.obj")
        launch(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)).use {
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("modelName")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("cube_20mm.obj").assertExists()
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
                compose.onAllNodes(androidx.compose.ui.test.hasText("not an STL, OBJ, STEP or 3MF", substring = true)).fetchSemanticsNodes().isNotEmpty()
            }
        }
    }
}
