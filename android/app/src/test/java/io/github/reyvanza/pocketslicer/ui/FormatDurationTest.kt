package io.github.reyvanza.pocketslicer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatDurationTest {
    @Test fun underAnHour() = assertEquals("5 min 07 s", formatDuration(307))
    @Test fun overAnHour() = assertEquals("1 h 02 min", formatDuration(3725))
    @Test fun zero() = assertEquals("0 min 00 s", formatDuration(0))
}
