package io.github.reyvanza.pocketslicer.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class OrbitCameraTest {
    private val box = floatArrayOf(0f, 0f, 0f, 220f, 220f, 40f)

    /** Where a point lands in normalised device coordinates (-1 ... 1 is on screen). */
    private fun ndc(c: OrbitCamera, aspect: Float, x: Float, y: Float, z: Float): FloatArray {
        val m = Mat4.multiply(c.projectionMatrix(aspect, OrbitCamera.radius(box)), c.viewMatrix())
        val p = Mat4.transform(m, x, y, z)
        return floatArrayOf(p[0] / p[3], p[1] / p[3], p[2] / p[3])
    }

    private fun corners(b: FloatArray) = listOf(0, 3).flatMap { x -> listOf(1, 4).flatMap { y -> listOf(2, 5).map { z -> Triple(b[x], b[y], b[z]) } } }

    @Test
    fun framingShowsTheWholeBoxInTallAndWideViews() {
        for (aspect in listOf(0.45f, 1f, 2.2f)) {
            val c = OrbitCamera.framing(box, aspect)
            assertEquals(110f, c.targetX, 1e-3f)
            assertEquals(20f, c.targetZ, 1e-3f)
            for ((x, y, z) in corners(box)) {
                val p = ndc(c, aspect, x, y, z)
                assertTrue("aspect $aspect corner $x,$y,$z at ${p.toList()}", p.all { abs(it) <= 1f })
            }
        }
    }

    @Test
    fun theTargetIsInTheMiddleOfTheScreen() {
        val c = OrbitCamera(10f, 20f, 5f, yaw = 0.7f, pitch = 0.3f, distance = 100f)
        val p = ndc(c, 1.5f, 10f, 20f, 5f)
        assertEquals(0f, p[0], 1e-5f)
        assertEquals(0f, p[1], 1e-5f)
        val e = c.eye()
        val d = sqrt((e[0] - 10f) * (e[0] - 10f) + (e[1] - 20f) * (e[1] - 20f) + (e[2] - 5f) * (e[2] - 5f))
        assertEquals(100f, d, 1e-3f)
    }

    @Test
    fun theDefaultViewLooksFromTheFrontAndAbove() {
        val c = OrbitCamera.framing(box, 1f)
        val e = c.eye()
        assertTrue("in front of the bed", e[1] < 0f)
        assertTrue("above it", e[2] > 40f)
        // The bed's front edge is lower on screen than its back edge.
        assertTrue(ndc(c, 1f, 110f, 0f, 0f)[1] < ndc(c, 1f, 110f, 220f, 0f)[1])
    }

    @Test
    fun turningKeepsThePitchShortOfStraightUpOrDown() {
        val c = OrbitCamera()
        val up = c.rotate(0f, 1e6f, 1000f)
        assertEquals(OrbitCamera.MAX_PITCH, up.pitch, 0f)
        val down = c.rotate(0f, -1e6f, 1000f)
        assertEquals(OrbitCamera.MIN_PITCH, down.pitch, 0f)
        // A drag across the whole width turns half a circle.
        val half = c.rotate(1000f, 0f, 1000f)
        val turned = abs(half.yaw - c.yaw)
        assertEquals(Math.PI.toFloat(), minOf(turned, (2 * Math.PI).toFloat() - turned), 1e-4f)
        assertTrue(abs(half.yaw) <= Math.PI.toFloat())
    }

    @Test
    fun zoomStaysWithinItsLimitsAndIgnoresNonsense() {
        val c = OrbitCamera(distance = 100f)
        assertEquals(50f, c.zoom(2f, 10f, 1000f).distance, 1e-4f)
        assertEquals(10f, c.zoom(1000f, 10f, 1000f).distance, 0f)
        assertEquals(1000f, c.zoom(0.0001f, 10f, 1000f).distance, 0f)
        assertEquals(c, c.zoom(0f, 10f, 1000f))
        assertEquals(c, c.zoom(Float.NaN, 10f, 1000f))
    }

    @Test
    fun panningMovesThePlateWithTheFingers() {
        val c = OrbitCamera(110f, 110f, 0f, distance = 300f)
        val aspect = 1f
        val before = ndc(c, aspect, 110f, 110f, 0f)
        // Fingers 100 px right in a 1000 px high view: the target point moves right on screen.
        val moved = c.pan(100f, 0f, 1000f)
        val after = ndc(moved, aspect, 110f, 110f, 0f)
        assertTrue(after[0] > before[0])
        assertEquals(before[1], after[1], 1e-4f)
        assertEquals(0.2f, after[0] - before[0], 0.01f) // 100 of 500 half-height pixels
        // Fingers down: the point moves down on screen.
        val down = ndc(c.pan(0f, 100f, 1000f), aspect, 110f, 110f, 0f)
        assertTrue(down[1] < before[1])
        // The distance does not change.
        assertEquals(c.distance, moved.distance, 0f)
    }
}
