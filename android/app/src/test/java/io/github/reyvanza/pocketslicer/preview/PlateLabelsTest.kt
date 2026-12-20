package io.github.reyvanza.pocketslicer.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlateLabelsTest {
    private val bed = floatArrayOf(0f, 0f, 220f, 0f, 220f, 220f, 0f, 220f)

    @Test fun noBedNoLabels() {
        assertEquals(0, PlateLabels.of(FloatArray(0)).size)
    }

    @Test fun pointsAreWholeLinesOnThePlatePlane() {
        val p = PlateLabels.of(bed)
        assertEquals(0, p.size % 6)
        for (i in 2 until p.size step 3) assertEquals(0f, p[i], 0f)
    }

    // FRONT's coordinates: F 3 strokes, R 5, O 4, N 3, T 2 strokes, 6 numbers each.
    private val frontNumbers = (3 + 5 + 4 + 3 + 2) * 6

    @Test fun frontLabelSitsInFrontOfTheFrontEdgeAndReadsLeftToRight() {
        val p = PlateLabels.of(bed)
        val ys = (1 until frontNumbers step 3).map { p[it] }
        assertTrue(ys.all { it < 0f })
        // F's stem (first stroke) is left of T's bar (last stroke), both about the plate's middle.
        val fStemX = p[0]
        val tBarX = p[frontNumbers - 6]
        assertTrue(fStemX < 110f && tBarX > 110f && fStemX < tBarX)
        // Glyph up is +Y: the stem rises from y0 to y1 > y0.
        assertTrue(p[4] > p[1])
    }

    @Test fun backLabelIsTurnedAroundSoItReadsFromTheBack() {
        val p = PlateLabels.of(bed)
        val n = frontNumbers
        // BACK: B's stem (first stroke) runs along glyph-up = -Y and sits at the largest x.
        val bx0 = p[n]; val by0 = p[n + 1]; val bx1 = p[n + 3]; val by1 = p[n + 4]
        assertEquals(bx0, bx1, 1e-3f)
        assertTrue(by1 < by0)
        assertTrue(bx0 > 110f)
        assertTrue(by0 > 220f)
    }

    @Test fun allLabelsStayCloseToThePlate() {
        val p = PlateLabels.of(bed)
        for (i in p.indices step 3) {
            assertTrue(p[i] > -40f && p[i] < 260f)
            assertTrue(p[i + 1] > -40f && p[i + 1] < 260f)
        }
    }
}
