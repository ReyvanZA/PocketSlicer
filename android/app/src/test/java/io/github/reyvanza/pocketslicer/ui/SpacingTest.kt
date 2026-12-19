package io.github.reyvanza.pocketslicer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpacingTest {
    @Test
    fun spacingIsCompactButNotCramped() {
        for (v in listOf(Spacing.screen, Spacing.section, Spacing.cardPadding, Spacing.inner, Spacing.footerTop)) {
            assertTrue(v.value >= 4f && v.value <= 16f)
        }
    }

    @Test
    fun touchTargetStaysAt48dp() {
        assertEquals(48f, Spacing.minTouchTarget.value, 0f)
    }
}
