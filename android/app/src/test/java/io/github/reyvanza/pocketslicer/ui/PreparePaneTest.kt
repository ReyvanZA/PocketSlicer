package io.github.reyvanza.pocketslicer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PreparePaneTest {
    private fun cardMax(pane: Int, others: Int) = PaneHeights.cardMax(pane, others, sceneMin = 140, cardMin = 130)

    @Test
    fun theOpenedCardLeavesTheSceneItsHeight() {
        assertEquals(260, cardMax(pane = 600, others = 200))
        assertEquals(140, cardMax(pane = 530, others = 250)) // a phone with the G-code's controls
    }

    @Test
    fun aLowPaneStillShowsTheCard() {
        assertEquals(130, cardMax(pane = 400, others = 250))
        // Half a split screen: the controls scroll in what the status and the card leave.
        val controls = PaneHeights.controlsMax(pane = 200, status = 40, cardMin = 130)
        assertEquals(30, controls)
        assertEquals(130, cardMax(pane = 200, others = 40 + controls))
        assertEquals(0, PaneHeights.controlsMax(pane = 150, status = 40, cardMin = 130))
        assertEquals(110, cardMax(pane = 150, others = 40)) // never more than there is
    }
}
