package io.github.reyvanza.pocketslicer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PreparePaneTest {
    private fun cardMax(pane: Int, controls: Int) = PaneHeights.cardMax(pane, controls, sceneMin = 140, cardMin = 130)

    @Test
    fun theOpenedCardLeavesTheSceneItsHeight() {
        assertEquals(260, cardMax(pane = 600, controls = 200))
        assertEquals(140, cardMax(pane = 530, controls = 250)) // a phone with the G-code's controls
    }

    @Test
    fun aLowPaneStillShowsTheCard() {
        assertEquals(130, cardMax(pane = 400, controls = 250))
        assertEquals(50, cardMax(pane = 300, controls = 250)) // never more than there is
        assertEquals(0, cardMax(pane = 200, controls = 250))
    }
}
