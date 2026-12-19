package io.github.reyvanza.pocketslicer.ui

import org.junit.Assert.assertTrue
import org.junit.Test

class SpacingTest {
    @Test
    fun spacingIsOnlySlightlyTighterThanTheOldLayout() {
        // Old values: screen 16, section 12, card 16, inner 8, footer 24.
        assertTrue(Spacing.screen.value in 12f..16f)
        assertTrue(Spacing.section.value in 8f..12f)
        assertTrue(Spacing.cardPadding.value in 12f..16f)
        assertTrue(Spacing.inner.value in 4f..8f)
        assertTrue(Spacing.footerTop.value in 16f..24f)
    }
}
