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
}
