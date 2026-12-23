package io.github.reyvanza.pocketslicer

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import io.github.reyvanza.pocketslicer.engine.Placement
import io.github.reyvanza.pocketslicer.model.CalibrationPrint
import io.github.reyvanza.pocketslicer.model.CalibrationTest
import io.github.reyvanza.pocketslicer.profile.PresetStore
import io.github.reyvanza.pocketslicer.service.EngineClient
import io.github.reyvanza.pocketslicer.service.JobResult
import io.github.reyvanza.pocketslicer.service.SliceJob
import io.github.reyvanza.pocketslicer.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

// The calibration prints: made by the engine on the phone from the models in the app, chosen from
// the menu, and their result saved into a profile.
@RunWith(AndroidJUnit4::class)
class CalibrationPrintsTest {
    @get:Rule val onScreen = OnScreen()

    @get:Rule val compose = createEmptyComposeRule()

    @get:Rule val notifications: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
        else GrantPermissionRule.grant()

    private val context get() = TestModels.target

    private fun waitFor(tag: String, ms: Long = 30_000) =
        compose.waitUntil(ms) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    // The active profiles as one text; empty while they are all built in.
    private fun activeText(): String = runCatching {
        PresetStore(File(context.filesDir, "profiles")).activePath().takeIf { it.isNotEmpty() }?.let { File(it).readText() }
    }.getOrNull().orEmpty()

    @Test
    fun theEngineMakesEveryTestFromTheModelsInTheApp(): Unit = runBlocking(Dispatchers.Main) {
        val dir = File(context.cacheDir, "calibration-test").apply { deleteRecursively(); mkdirs() }
        val client = EngineClient(context)
        try {
            val objects = mutableMapOf<CalibrationTest, Int>()
            for (test in CalibrationTest.entries) {
                val print = CalibrationPrint.defaults(test, "PLA", "Direct Drive")
                val file = File(dir, "${test.id}.${CalibrationPrint.FILE_EXTENSION}")
                withContext(Dispatchers.IO) { file.writeText(print.toJson()) }
                val made = withTimeout(60_000) { client.inspect(file.path, "", Placement()) }
                assertTrue("${test.id}: ${made.error}", made.ok)
                assertTrue(test.id, made.objectSettings.isEmpty())
                objects[test] = made.info.objects.size
            }
            assertEquals(
                mapOf(
                    CalibrationTest.TEMPERATURE to 1, CalibrationTest.FLOW_RATE_1 to 9, CalibrationTest.FLOW_RATE_2 to 10,
                    CalibrationTest.PRESSURE_ADVANCE to 1, CalibrationTest.RETRACTION to 1,
                ),
                objects,
            )

            // A short tower, sliced: the value goes up with the height.
            val tower = File(dir, "short.${CalibrationPrint.FILE_EXTENSION}")
            withContext(Dispatchers.IO) { tower.writeText(CalibrationPrint(CalibrationTest.PRESSURE_ADVANCE, 0.0, 0.5, 0.125).toJson()) }
            val gcode = File(dir, "short.gcode")
            val sliced = withTimeout(180_000) { client.slice(SliceJob(System.nanoTime(), tower.path, gcode.path, "Pressure advance tower")) {} }
            assertEquals(sliced.error, JobResult.Status.OK, sliced.status)
            val text = withContext(Dispatchers.IO) { gcode.readText() }
            assertTrue("SET_PRESSURE_ADVANCE ADVANCE=0.125;" in text)
            assertTrue("SET_PRESSURE_ADVANCE ADVANCE=0.5;" in text)

            // A range the tower cannot hold is refused with the reason.
            withContext(Dispatchers.IO) { tower.writeText("""{"test":"retraction","start":0,"end":9,"step":0.1}""") }
            val refused = withTimeout(60_000) { client.inspect(tower.path, "", Placement()) }
            assertTrue(refused.error, !refused.ok && "79 steps" in refused.error)
        } finally {
            client.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun aTowerIsMadeFromTheMenuSlicedAndItsResultSavedIntoTheMaterial() {
        val before = TestModels.profiles()
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(TestModels.contentUri("cube_20mm.stl"), "model/stl")
            .setClass(context, MainActivity::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            ActivityScenario.launch<MainActivity>(intent).use {
                waitFor("modelName")
                compose.onNodeWithTag("menu").performClick()
                compose.onNodeWithTag("calibration").performClick()
                waitFor("calibrationTest:retraction", 10_000)
                // The first choice is the temperature tower, with the built-in PLA's range.
                compose.onNodeWithTag("calibrationStart").performScrollTo().assertTextContains("230")
                compose.onNodeWithTag("calibrationEnd").assertTextContains("190")
                assertTrue(compose.onAllNodes(hasTestTag("calibrationStep")).fetchSemanticsNodes().isEmpty())

                compose.onNodeWithTag("calibrationTest:retraction").performScrollTo().performClick()
                compose.onNodeWithTag("calibrationStep").performScrollTo().assertTextContains("0.1")
                compose.onNodeWithTag("calibrationEnd").performScrollTo().performTextReplacement("0")
                compose.onNodeWithTag("calibrationProblem").performScrollTo().assertTextContains("one step above", substring = true)
                compose.onNodeWithTag("calibrationCreate").assertIsNotEnabled()
                compose.onNodeWithTag("calibrationEnd").performScrollTo().performTextReplacement("1")
                assertTrue(compose.onAllNodes(hasTestTag("calibrationProblem")).fetchSemanticsNodes().isEmpty())
                compose.onNodeWithTag("calibrationCreate").assertIsEnabled().performClick()

                compose.waitUntil(60_000) {
                    compose.onAllNodes(hasText("Retraction tower", substring = true)).fetchSemanticsNodes().isNotEmpty()
                }
                compose.openModelCard()
                waitFor("calibrationResult", 60_000)
                compose.onNodeWithTag("calibrationRange").performScrollTo().assertTextContains("0 to 1 mm in steps of 0.1", substring = true)
                // It keeps its size and stands as it must.
                assertTrue(compose.onAllNodes(hasTestTag("layFlat")).fetchSemanticsNodes().isEmpty())

                compose.onNodeWithTag("navSlice").performClick()
                compose.onNodeWithTag("slice").assertIsEnabled().performClick()
                compose.waitUntil(180_000) {
                    compose.onAllNodes(hasTestTag("result")).fetchSemanticsNodes().isNotEmpty() ||
                        compose.onAllNodes(hasTestTag("error")).fetchSemanticsNodes().isNotEmpty()
                }
                assertTrue("The slice failed", compose.onAllNodes(hasTestTag("error")).fetchSemanticsNodes().isEmpty())

                // The result: the built-in material has a retraction length of its own, so that is what changes.
                compose.onNodeWithTag("navPrepare").performClick()
                waitFor("calibrationResult", 10_000)
                compose.onNodeWithTag("calibrationResult").performScrollTo().performClick()
                waitFor("calibrationValue", 10_000)
                compose.onNodeWithTag("calibrationSave").assertIsNotEnabled()
                compose.onNodeWithTag("calibrationValue").performTextReplacement("0.6")
                waitFor("calibrationChange:filament_retraction_length", 30_000)
                compose.onNodeWithTag("calibrationChange:filament_retraction_length").assertTextContains("1 → 0.6", substring = true)
                compose.onNodeWithTag("calibrationSave").assertIsEnabled().performClick()
                // A built-in profile is not changed: the result goes into a copy, which becomes the active one.
                waitFor("saveName:MATERIAL", 10_000)
                assertTrue(compose.onAllNodes(hasTestTag("saveName:PRINTER")).fetchSemanticsNodes().isEmpty())
                compose.onNodeWithTag("saveConfirm").performClick()
                compose.waitUntil(30_000) { activeText().contains("filament_retraction_length = 0.6") }
                // The tower is still there, for the next result.
                waitFor("calibrationResult", 60_000)
            }
        } finally {
            TestModels.restoreProfiles(before)
        }
    }
}
