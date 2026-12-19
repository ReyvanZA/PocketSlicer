package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.ObjectSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LargeModelTest {
    private fun obj(triangles: Long, instances: Int = 1) = ObjectSummary("o", 10.0, 10.0, 10.0, instances = instances, triangles = triangles)

    @Test
    fun everyCopyCounts() {
        assertEquals(3_000L, LargeModel.triangles(listOf(obj(1_000, 2), obj(1_000))))
    }

    @Test
    fun theThresholdFollowsThePhonesMemory() {
        val gb8 = 8L shl 30
        assertEquals(gb8 / 4096, LargeModel.threshold(gb8)) // about 2.1 million on an S24
        assertEquals(LargeModel.MIN_TRIANGLES, LargeModel.threshold(0)) // unknown memory
        assertEquals(LargeModel.MIN_TRIANGLES, LargeModel.threshold(512L shl 20))
    }

    @Test
    fun smallModelsGetNoWarning() {
        val gb8 = 8L shl 30
        assertFalse(LargeModel.isLarge(listOf(obj(12)), gb8))
        assertFalse(LargeModel.isLarge(listOf(obj(2_000_000)), gb8))
        assertTrue(LargeModel.isLarge(listOf(obj(1_100_000, 2)), gb8))
        assertTrue(LargeModel.isLarge(listOf(obj(300_000)), 0))
        assertFalse(LargeModel.isLarge(emptyList(), 0))
    }

    @Test
    fun countsReadAsWords() {
        assertEquals("850,000", LargeModel.count(850_000))
        assertEquals("1.2 million", LargeModel.count(1_234_567))
        assertEquals("12", LargeModel.count(12))
    }
}
