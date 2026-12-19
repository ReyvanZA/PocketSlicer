package io.github.reyvanza.pocketslicer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test
    fun duration() {
        assertEquals("0s", Format.duration(0.2))
        assertEquals("59s", Format.duration(59.0))
        assertEquals("1m 0s", Format.duration(59.6))
        assertEquals("1h 23m", Format.duration(4980.0))
        assertEquals("–", Format.duration(Double.NaN))
        assertEquals("–", Format.duration(-1.0))
    }

    @Test
    fun filamentAndSize() {
        assertEquals("1.23 m, 3.7 g", Format.filament(1234.0, 3.71))
        assertEquals("1.23 m", Format.filament(1234.0, Double.NaN))
        assertEquals("–", Format.filament(Double.NaN, Double.NaN))
        assertEquals("684 B", Format.size(684))
        assertEquals("1.5 KB", Format.size(1536))
        assertEquals("35.0 MB", Format.size(35L * 1024 * 1024))
    }

    @Test
    fun dimensionsToATenthWithoutNeedlessDecimals() {
        assertEquals("20 × 20 × 20 mm", Format.dimensions(20.0, 19.999, 20.04))
        assertEquals("40.5 × 0.1 × 300 mm", Format.dimensions(40.5, 0.06, 300.0))
        assertEquals("– × 1 × 1 mm", Format.dimensions(Double.NaN, 1.0, 1.0))
    }

    @Test
    fun percentShowsAndReadsScales() {
        assertEquals("100", Format.percent(1.0))
        assertEquals("2540", Format.percent(25.4))
        assertEquals("71.3", Format.percent(0.7133))
        assertEquals(0.5, Format.parsePercent(" 50 ")!!, 0.0)
        assertEquals(0.725, Format.parsePercent("72,5")!!, 1e-12)
        for (bad in listOf("", "abc", "0", "-5", "NaN", "Infinity")) assertEquals(bad, null, Format.parsePercent(bad))
    }

    @Test
    fun aScaleOutsideTheAllowedRangeIsRefusedWithAMessage() {
        for (bad in listOf("1e308", "99999999999", "100001", "0.05", "1e-300")) {
            assertEquals(bad, null, Format.parsePercent(bad))
            assertEquals("Enter a scale from 0.1 to 100000 %", Format.scaleProblem(bad))
        }
        assertEquals(1000.0, Format.parsePercent("100000")!!, 0.0)
        assertEquals(0.001, Format.parsePercent("0.1")!!, 1e-12)
        assertEquals(null, Format.scaleProblem("50"))
    }

    @Test
    fun layerHeightShowsHundredths() {
        assertEquals("0.20", Format.layerHeight(0.2f))
        assertEquals("12.40", Format.layerHeight(12.4f))
        assertEquals("–", Format.layerHeight(Float.NaN))
    }
}
