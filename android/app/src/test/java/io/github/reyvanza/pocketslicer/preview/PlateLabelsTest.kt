package io.github.reyvanza.pocketslicer.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlateLabelsTest {
    private val bed = floatArrayOf(0f, 0f, 220f, 0f, 220f, 220f, 0f, 220f)

    // FRONT: F 3 strokes, R 5, O 4, N 3, T 2; 6 numbers each.
    private val frontNumbers = (3 + 5 + 4 + 3 + 2) * 6

    @Test fun noBedNoLabels() {
        assertEquals(0, PlateLabels.of(FloatArray(0)).size)
    }

    @Test fun onlyTheFrontLabelIsDrawn() {
        assertEquals(frontNumbers, PlateLabels.of(bed).size)
    }

    @Test fun pointsAreWholeLinesOnThePlatePlane() {
        val p = PlateLabels.of(bed)
        assertEquals(0, p.size % 6)
        for (i in 2 until p.size step 3) assertEquals(0f, p[i], 0f)
    }

    @Test fun labelSitsInFrontOfTheFrontEdgeAndReadsLeftToRight() {
        val p = PlateLabels.of(bed)
        for (i in 1 until p.size step 3) assertTrue(p[i] < 0f)
        // F's stem (first stroke) is left of T's bar (last stroke), either side of the plate's middle.
        assertTrue(p[0] < 110f && p[frontNumbers - 6] > 110f)
        // Glyph up is +Y, away from the viewer at the front: the stem rises from y0 to y1 > y0.
        assertTrue(p[4] > p[1])
    }

    @Test fun tinyBedKeepsTheLabelWithinItsEdge() {
        val p = PlateLabels.of(floatArrayOf(0f, 0f, 20f, 0f, 20f, 20f, 0f, 20f))
        for (i in p.indices step 3) assertTrue(p[i] in 0f..20f)
    }
}
