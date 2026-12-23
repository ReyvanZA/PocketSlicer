package io.github.reyvanza.pocketslicer

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertTrue

/*
 * What differs between a phone and a tablet, so that the same tests run on both.
 */

/** Opens the model card. On a tablet it is open from the start, and a tap would close it. */
fun ComposeTestRule.openModelCard() {
    val closed = onAllNodes(hasTestTag("modelName") and hasText("▾")).fetchSemanticsNodes().isNotEmpty()
    if (closed) onNodeWithTag("modelName").performClick()
}

/** From a finished slice to its G-code on Prepare: by the result's button, or where a tablet shows the G-code beside the result, by the rail. */
fun ComposeTestRule.showTheGcodeOnPrepare() {
    if (onAllNodes(hasTestTag("previewGcode")).fetchSemanticsNodes().isNotEmpty()) {
        onNodeWithTag("previewGcode").performScrollTo().performClick()
    } else {
        onNodeWithTag("navPrepare").performClick()
    }
}

/** Waits until the slice runs, or has ended already, and says what stands on the screen when it does neither. */
fun ComposeTestRule.waitForTheSliceToStart(ms: Long = 30_000) {
    fun shown(tag: String) = runCatching { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes() }.getOrDefault(emptyList())
    try {
        waitUntil(ms) { listOf("progress", "result", "error").any { shown(it).isNotEmpty() } }
    } catch (e: ComposeTimeoutException) {
        val seen = listOf("slice", "pinnedSend", "readingStatus", "importProgress", "importError", "message", "onePane", "navRail").filter { shown(it).isNotEmpty() }
        val off = shown("slice").any { SemanticsProperties.Disabled in it.config }
        throw AssertionError("The slice did not start. On the screen: $seen" + if (off) ", and Slice is off" else "", e)
    }
    val errors = shown("error").map { it.config.getOrNull(SemanticsProperties.Text)?.joinToString().orEmpty() }
    assertTrue("The slice failed: $errors", errors.isEmpty())
}

/** Waits for the slice to end, and fails with the app's own words when it did not work. */
fun ComposeTestRule.waitForTheResult(ms: Long = 120_000) {
    fun shown(tag: String) = onAllNodes(hasTestTag(tag)).fetchSemanticsNodes()
    waitUntil(ms) { shown("result").isNotEmpty() || shown("error").isNotEmpty() }
    val errors = shown("error").map { it.config.getOrNull(SemanticsProperties.Text)?.joinToString().orEmpty() }
    assertTrue("The slice failed: $errors", errors.isEmpty())
}
