package io.github.reyvanza.pocketslicer.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewPaletteTest {
    private fun luma(c: FloatArray) = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]

    private fun all(p: PreviewPalette) = listOf(p.background, p.bedFill, p.grid, p.outline, p.label)

    @Test fun everyColourIsRgbInRange() {
        for (p in listOf(PreviewPalette.LIGHT, PreviewPalette.DARK)) for (c in all(p)) {
            assertEquals(3, c.size)
            assertTrue(c.all { it in 0f..1f })
        }
    }

    @Test fun darkBackgroundIsDarkAndLightIsLight() {
        assertTrue(luma(PreviewPalette.DARK.background) < 0.2f)
        assertTrue(luma(PreviewPalette.LIGHT.background) > 0.8f)
    }

    @Test fun darkLabelsAndOutlineStandOutFromTheBackground() {
        val d = PreviewPalette.DARK
        assertTrue(luma(d.label) - luma(d.background) > 0.4f)
        assertTrue(luma(d.outline) - luma(d.bedFill) > 0.25f)
    }

    @Test fun bedIsLighterThanBackgroundInDark() {
        assertTrue(luma(PreviewPalette.DARK.bedFill) > luma(PreviewPalette.DARK.background))
    }

    @Test fun systemSettingPicksThePalette() {
        assertSame(PreviewPalette.DARK, PreviewPalette.of(true))
        assertSame(PreviewPalette.LIGHT, PreviewPalette.of(false))
    }
}
