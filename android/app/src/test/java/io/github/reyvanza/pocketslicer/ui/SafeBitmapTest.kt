package io.github.reyvanza.pocketslicer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeBitmapTest {
    @Test
    fun smallImagesAreNotShrunk() {
        assertEquals(1, SafeBitmap.sampleSize(640, 480))
    }

    @Test
    fun hugeImagesAreSampledDownUnderTheLimit() {
        val sample = SafeBitmap.sampleSize(60000, 60000)
        assertTrue(sample > 1)
        assertTrue((60000L / sample) * (60000L / sample) <= SafeBitmap.MAX_PIXELS)
    }

    @Test
    fun emptyOrNegativeSizesAreRefused() {
        assertEquals(0, SafeBitmap.sampleSize(0, 100))
        assertEquals(0, SafeBitmap.sampleSize(100, -1))
    }
}
