package io.github.reyvanza.pocketslicer

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.reyvanza.pocketslicer.ui.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Turning the phone rebuilds the screen in the other layout. Nothing the user had going may be lost. */
@RunWith(AndroidJUnit4::class)
class RotationTest {
    @get:Rule val compose = createEmptyComposeRule()

    // The first slice asks to show notifications. That question would stand over the app.
    @get:Rule val notifications: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
        else GrantPermissionRule.grant()

    private fun launch(model: String, type: String): ActivityScenario<MainActivity> {
        val uri = TestModels.contentUri(model)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
            .setClass(TestModels.target, MainActivity::class.java).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return ActivityScenario.launch(intent)
    }

    /** Between two screens, while the phone turns, there is no Compose content at all: that is no failure yet. */
    private fun waitFor(tag: String, ms: Long = 30_000) =
        compose.waitUntil(ms) { runCatching { shows(tag) }.getOrDefault(false) }

    private fun shows(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun ActivityScenario<MainActivity>.onItsSide() {
        turn(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_LANDSCAPE)
        waitFor("navRail")
    }

    private fun ActivityScenario<MainActivity>.upright() {
        turn(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT)
        // A tablet is wide enough for the rail when it is held upright too.
        compose.waitUntil(30_000) { runCatching { shows("onePane") || shows("navRail") }.getOrDefault(false) }
    }

    /**
     * Turns the phone and waits, without Compose's help, until the new screen has stood for half a
     * second. Compose's own waiting can go on for ever when the screen under it is replaced.
     */
    private fun ActivityScenario<MainActivity>.turn(request: Int, wanted: Int) {
        onActivity { it.requestedOrientation = request }
        val end = SystemClock.uptimeMillis() + 15_000
        var last: MainActivity? = null
        var still = 0
        while (still < 5) {
            check(SystemClock.uptimeMillis() < end) { "the screen did not turn" }
            SystemClock.sleep(100)
            val now = turnedScreen(wanted)
            still = if (now != null && now === last) still + 1 else 0
            last = now
        }
    }

    /** The app's screen, once it is in front and laid out in that orientation. */
    private fun turnedScreen(wanted: Int): MainActivity? {
        var found: MainActivity? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().singleOrNull()
            val view = activity?.window?.decorView
            val sideways = wanted == Configuration.ORIENTATION_LANDSCAPE
            if (view != null && activity.resources.configuration.orientation == wanted &&
                view.isAttachedToWindow && !view.isLayoutRequested && (view.width > view.height) == sideways
            ) {
                found = activity
            }
        }
        return found
    }

    @Test
    fun aSliceGoesOnWhileThePhoneIsTurned() {
        launch("m_test_supports.3mf", "model/3mf").use { scenario ->
            waitFor("modelName", 60_000)
            compose.onNodeWithTag("navSlice").performClick()
            compose.waitUntil(60_000) { runCatching { compose.onNodeWithTag("slice").assertIsEnabled() }.isSuccess }
            compose.onNodeWithTag("slice").performClick()
            compose.waitForTheSliceToStart()

            scenario.onItsSide()
            assertTrue("the slice is neither running nor done after the turn", shows("progress") || shows("result"))
            compose.onAllNodes(hasTestTag("error")).assertCountEquals(0)

            scenario.upright()
            assertTrue("the slice is neither running nor done after the turn back", shows("progress") || shows("result"))
            waitFor("result", 300_000)
            compose.onAllNodes(hasTestTag("error")).assertCountEquals(0)

            scenario.onItsSide()
            compose.onNodeWithTag("result").assertIsDisplayed()
            compose.onNodeWithTag("pinnedSend").assertIsDisplayed()
        }
    }

    @Test
    fun anOpenSheetStaysOpenWhenThePhoneIsTurned() {
        launch("cube_20mm.stl", "model/stl").use { scenario ->
            waitFor("modelName")
            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithTag("chip:PROCESS").performClick()
            waitFor("sheetManage", 10_000)

            scenario.onItsSide()
            waitFor("sheetManage", 10_000)
            compose.onNodeWithTag("chip:PROCESS").assertExists() // still on Slice

            scenario.upright()
            waitFor("sheetManage", 10_000)
            compose.onNodeWithTag("chip:PROCESS").assertExists()
        }
    }

    @Test
    fun theLayerAndTheViewingAngleStayWhenThePhoneIsTurned() {
        launch("cube_20mm.stl", "model/stl").use { scenario ->
            waitFor("modelName")
            waitFor("previewView")
            compose.waitUntil(10_000) { colouredPixels(view()) > 100 }
            val untouched = stillView()
            // An eighth of a turn: a quarter turn of the square bed and the cube looks the same as before.
            compose.onNodeWithTag("previewView").performTouchInput { swipeLeft(startX = centerX + width / 8f, endX = centerX - width / 8f) }
            compose.waitUntil(10_000) { differing(untouched, view()) > 0.02 }
            val turned = stillView()

            scenario.onItsSide()
            waitFor("previewView")
            scenario.upright()
            waitFor("previewView")
            compose.waitUntil(10_000) { colouredPixels(view()) > 100 }
            compose.waitUntil(10_000) { differing(turned, view()) < 0.01 }
            assertTrue("the view went back to where it started", differing(untouched, view()) > 0.02)

            compose.onNodeWithTag("navSlice").performClick()
            compose.onNodeWithTag("slice").performClick()
            compose.waitForTheResult()
            compose.showTheGcodeOnPrepare()
            waitFor("layerSlider")
            compose.onNodeWithTag("layerSlider").performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
            compose.waitUntil(5_000) { layerIs("Layer 1 of 100") }
            compose.onNodeWithTag("onlyThisLayer").performClick()

            scenario.onItsSide()
            waitFor("layerSlider")
            assertTrue(layerIs("Layer 1 of 100"))
            compose.onNodeWithTag("onlyThisLayer").performScrollTo().assertIsOn()

            scenario.upright()
            waitFor("layerSlider")
            assertTrue(layerIs("Layer 1 of 100"))
            compose.onNodeWithTag("onlyThisLayer").assertIsOn()
        }
    }

    private fun layerIs(text: String) =
        runCatching { compose.onNodeWithTag("layerLabel").assertTextContains(text, substring = true) }.isSuccess

    private fun view(): Bitmap =
        compose.onNodeWithTag("previewView").captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)

    /** The view once it has stopped changing: it is drawn on a thread of its own, a little after the touch. */
    private fun stillView(): Bitmap {
        var last = view()
        compose.waitUntil(10_000) {
            Thread.sleep(200)
            val now = view()
            (differing(last, now) == 0.0).also { last = now }
        }
        return last
    }

    private fun pixels(bitmap: Bitmap) = IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }

    /** Pixels of the model: clearly blue, as PreviewTest counts them. */
    private fun colouredPixels(bitmap: Bitmap): Int = pixels(bitmap).count { p ->
        val r = (p shr 16) and 0xff
        val g = (p shr 8) and 0xff
        val b = p and 0xff
        b > 100 && b > r + 40 && b > g
    }

    /** The share of pixels that clearly differ between two pictures of the same size; 1 when the sizes differ. */
    private fun differing(a: Bitmap, b: Bitmap): Double {
        if (a.width != b.width || a.height != b.height) return 1.0
        val pa = pixels(a)
        val pb = pixels(b)
        var n = 0
        for (i in pa.indices) {
            val dr = ((pa[i] shr 16) and 0xff) - ((pb[i] shr 16) and 0xff)
            val dg = ((pa[i] shr 8) and 0xff) - ((pb[i] shr 8) and 0xff)
            val db = (pa[i] and 0xff) - (pb[i] and 0xff)
            if (dr * dr + dg * dg + db * db > 30 * 30) n++
        }
        return n.toDouble() / pa.size
    }
}
