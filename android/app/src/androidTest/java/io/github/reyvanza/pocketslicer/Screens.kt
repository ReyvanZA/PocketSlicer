package io.github.reyvanza.pocketslicer

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo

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
