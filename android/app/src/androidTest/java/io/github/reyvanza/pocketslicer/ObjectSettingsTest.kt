package io.github.reyvanza.pocketslicer

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.ObjectSetting
import io.github.reyvanza.pocketslicer.engine.Placement
import io.github.reyvanza.pocketslicer.service.EngineClient
import io.github.reyvanza.pocketslicer.service.JobResult
import io.github.reyvanza.pocketslicer.service.SliceJob
import io.github.reyvanza.pocketslicer.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

// The settings that the objects of a project carry themselves: read by the engine on the phone,
// used in the slice, and switched off from the model card.
@RunWith(AndroidJUnit4::class)
class ObjectSettingsTest {
    @get:Rule val onScreen = OnScreen()

    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val notifications: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
        else GrantPermissionRule.grant()

    private val context get() = TestModels.target
    private val project = "project_object_settings.3mf"

    @Test
    fun theEngineListsThemUsesThemAndLeavesThemOutOnRequest(): Unit = runBlocking(Dispatchers.Main) {
        val dir = File(context.cacheDir, "object-settings-test").apply { deleteRecursively(); mkdirs() }
        val client = EngineClient(context)
        try {
            val file = withContext(Dispatchers.IO) { TestModels.copyAsset(project, File(dir, project)) }
            val used = withTimeout(60_000) { client.inspect(file.path, "", Placement()) }
            assertTrue(used.error, used.ok)
            assertEquals(
                listOf(
                    ObjectSetting("wide walls", ObjectSetting.OBJECT, "", "outer_wall_line_width", "0.8", 0),
                    ObjectSetting("tower", ObjectSetting.PART, "tower", "inner_wall_line_width", "0.7", 1),
                    ObjectSetting("tower", ObjectSetting.MODIFIER, "wide infill", "sparse_infill_line_width", "0.9", 1),
                    ObjectSetting("tower", ObjectSetting.HEIGHT_RANGE, "20 to 30 mm", "layer_height", "0.16", 1),
                ),
                used.objectSettings,
            )
            assertTrue(used.notices.toString(), used.notices.any { "are used: 4 settings" in it.text })
            assertTrue(used.notices.toString(), used.notices.none { it.severity != EngineMessage.Severity.INFO })
            assertEquals(listOf(0, 1), used.info.objects.map { it.index })

            val ignored = withTimeout(60_000) { client.inspect(file.path, "", Placement(useObjectSettings = false)) }
            assertTrue(ignored.error, ignored.ok)
            assertEquals(used.objectSettings, ignored.objectSettings)
            assertTrue(ignored.notices.toString(), ignored.notices.any { it.text.startsWith("1 modifier ignored") })
            assertTrue(ignored.notices.toString(), ignored.notices.none { "are used" in it.text })
            // What is shown and measured is the same either way.
            assertEquals(used.info, ignored.info)

            val on = File(dir, "on.gcode")
            val off = File(dir, "off.gcode")
            val withThem = withTimeout(180_000) { client.slice(SliceJob(System.nanoTime(), file.path, on.path, project)) {} }
            assertEquals(withThem.error, JobResult.Status.OK, withThem.status)
            val withoutThem = withTimeout(180_000) {
                client.slice(SliceJob(System.nanoTime(), file.path, off.path, project, useObjectSettings = false)) {}
            }
            assertEquals(withoutThem.error, JobResult.Status.OK, withoutThem.status)
            val (onText, offText) = withContext(Dispatchers.IO) { on.readText() to off.readText() }
            assertTrue(";HEIGHT:0.16" in onText)
            assertFalse(";HEIGHT:0.16" in offText)
            assertTrue(withThem.stats!!.filamentMm != withoutThem.stats!!.filamentMm)
        } finally {
            client.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun theModelCardShowsThemAndItsSwitchLeavesThemOut() {
        val uri = TestModels.contentUri(project)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "model/3mf")
            .setClass(context, MainActivity::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("modelName")).fetchSemanticsNodes().isNotEmpty() }
            compose.openModelCard()
            compose.waitUntil(30_000) { compose.onAllNodes(hasTestTag("useObjectSettings")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("useObjectSettings").performScrollTo().assertIsOn()
            compose.onNodeWithTag("objectSettingsNote").performScrollTo().assertTextContains("4 settings", substring = true)
            compose.onNodeWithTag("showObjectSettings").performScrollTo().performClick()
            compose.onNodeWithTag("objectSettings").performScrollTo().assertExists()
            compose.onNode(hasText("Whole object: outer wall line width = 0.8")).assertExists()
            compose.onNode(hasText("From 20 to 30 mm: layer height = 0.16")).assertExists()
            compose.onNode(hasText("Modifier “wide infill”: sparse infill line width = 0.9")).assertExists()

            // The Slice screen says which object does not follow its layer height.
            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithTag("ownValues").performScrollTo().assertExists()
            compose.onNode(hasText("“tower” keeps its own layer height from the project.")).assertExists()

            compose.onNodeWithTag("navPrepare").performClick()
            compose.onNodeWithTag("useObjectSettings").performScrollTo().performClick()
            compose.waitUntil(30_000) {
                compose.onAllNodes(hasTestTag("objectSettingsNote") and hasText("ignored", substring = true)).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("useObjectSettings").assertIsOff()
            compose.waitUntil(30_000) { compose.onAllNodes(hasText("1 modifier ignored", substring = true)).fetchSemanticsNodes().isNotEmpty() }

            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithTag("ownValues").assertDoesNotExist()
            compose.onNodeWithTag("slice").assertIsEnabled().performClick()
            compose.waitUntil(180_000) {
                compose.onAllNodes(hasTestTag("result")).fetchSemanticsNodes().isNotEmpty() ||
                    compose.onAllNodes(hasTestTag("error")).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue("The slice failed", compose.onAllNodes(hasTestTag("error")).fetchSemanticsNodes().isEmpty())
        }
    }
}
