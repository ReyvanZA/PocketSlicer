package io.github.reyvanza.pocketslicer

import android.util.Log
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.reyvanza.pocketslicer.log.LogClearMark
import io.github.reyvanza.pocketslicer.ui.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LogViewerTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun showsTheAppLogWithTheAddressHidden() {
        Log.i("LogViewerTest", "marker-line to http://192.168.77.5:7125/upload with X-Api-Key: onphonesecret")
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithTag("menu").performClick()
            compose.onNodeWithTag("log").performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasText("Loading…")).fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("logText").performScrollToNode(hasText("marker-line", substring = true))
            compose.onNode(hasText("marker-line", substring = true)).assertExists()
            compose.onNode(hasText("192.168.77.5", substring = true)).assertDoesNotExist()
            compose.onNode(hasText("onphonesecret", substring = true)).assertDoesNotExist()
            compose.onNodeWithTag("logShare").assertExists()
            compose.onNodeWithTag("logSave").assertExists()
            compose.onNodeWithText("‹ Back").performClick()
            compose.onNodeWithTag("menu").assertExists()
        }
    }

    @Test
    fun clearEmptiesTheLogUntilNewLinesArrive() {
        Log.i("LogViewerTest", "before-clear-line")
        LogClearMark.reset()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithTag("menu").performClick()
            compose.onNodeWithTag("log").performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasText("Loading…")).fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithTag("logText").performScrollToNode(hasText("before-clear-line", substring = true))
            Thread.sleep(50)
            compose.onNodeWithTag("logClear").performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasText("before-clear-line", substring = true)).fetchSemanticsNodes().isEmpty() }
        }
    }
}
