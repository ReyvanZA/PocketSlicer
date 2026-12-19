package io.github.reyvanza.pocketslicer.preview

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI

class FacePickerTest {
    private val outward = intArrayOf(
        0, 3, 2, 0, 2, 1, // bottom
        4, 5, 6, 4, 6, 7, // top
        0, 1, 5, 0, 5, 4, // front (y = 0)
        3, 7, 6, 3, 6, 2, // back
        0, 4, 7, 0, 7, 3, // left
        1, 2, 6, 1, 6, 5, // right
    )

    /** A box with its corner at (x, y, z), [size] mm, as a mesh's vertices (x, y, z) and triangles. */
    private fun box(x: Float, y: Float, z: Float, size: Float, flipped: Boolean = false): Pair<FloatArray, IntArray> {
        val corners = listOf(0 to 0, 1 to 0, 1 to 1, 0 to 1)
        val v = FloatArray(24)
        for (i in 0 until 8) {
            val (cx, cy) = corners[i % 4]
            v[i * 3] = x + cx * size
            v[i * 3 + 1] = y + cy * size
            v[i * 3 + 2] = z + (i / 4) * size
        }
        val t = if (flipped) IntArray(outward.size) { k -> val tri = k / 3; val j = k % 3; outward[tri * 3 + (if (j == 1) 2 else if (j == 2) 1 else 0)] } else outward.copyOf()
        return v to t
    }

    private fun plate(vararg parts: Triple<Pair<FloatArray, IntArray>, PlatePreview.Kind, Int>): PlatePreview {
        val vs = parts.sumOf { it.first.first.size }
        val ts = parts.sumOf { it.first.second.size }
        val vb = ByteBuffer.allocateDirect(vs * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val ib = ByteBuffer.allocateDirect(ts * 4).order(ByteOrder.nativeOrder()).asIntBuffer()
        val meshes = ArrayList<PlatePreview.Mesh>()
        for ((n, p) in parts.withIndex()) {
            val base = vb.position() / 3
            val first = ib.position()
            vb.put(p.first.first)
            p.first.second.forEach { ib.put(base + it) }
            meshes += PlatePreview.Mesh(p.second, true, n, first, p.first.second.size, copy = p.third)
        }
        vb.flip(); ib.flip()
        return PlatePreview(FloatArray(0), 0f, vb, ib, meshes)
    }

    private val front = OrbitCamera(110f, 110f, 10f, yaw = (-PI / 2).toFloat(), pitch = 0f, distance = 200f)

    @Test
    fun theRayThroughTheMiddleOfTheViewRunsAlongTheCameraAxis() {
        val r = front.ray(50f, 50f, 100f, 100f)
        assertArrayEquals(floatArrayOf(110f, -90f, 10f, 0f, 1f, 0f), r, 1e-4f)
        // Right of the middle is +X seen from the front; up on the screen is +Z.
        val right = front.ray(100f, 50f, 100f, 100f)
        assertTrue(right[3] > 0.1f)
        val up = front.ray(50f, 0f, 100f, 100f)
        assertTrue(up[5] > 0.1f)
        // Unit length, and it agrees with the projection: a point on the ray lands on that pixel.
        val len = Math.sqrt((right[3] * right[3] + right[4] * right[4] + right[5] * right[5]).toDouble())
        assertEquals(1.0, len, 1e-5)
        val m = Mat4.multiply(front.projectionMatrix(1f, 200f), front.viewMatrix())
        val p = Mat4.transform(m, right[0] + right[3] * 150f, right[1] + right[4] * 150f, right[2] + right[5] * 150f)
        assertEquals(1f, p[0] / p[3], 1e-3f)
        assertEquals(0f, p[1] / p[3], 1e-3f)
    }

    @Test
    fun theRayAgreesWithTheProjectionFromAnyAngle() {
        val cam = OrbitCamera(10f, 20f, 5f, yaw = 0.7f, pitch = 0.5f, distance = 120f)
        for ((px, py) in listOf(10f to 20f, 150f to 90f, 99f to 5f)) {
            val r = cam.ray(px, py, 200f, 100f)
            val m = Mat4.multiply(cam.projectionMatrix(2f, 100f), cam.viewMatrix())
            val p = Mat4.transform(m, r[0] + r[3] * 77f, r[1] + r[4] * 77f, r[2] + r[5] * 77f)
            assertEquals(2f * px / 200f - 1f, p[0] / p[3], 1e-3f)
            assertEquals(1f - 2f * py / 100f, p[1] / p[3], 1e-3f)
        }
    }

    @Test
    fun theNearestFaceUnderTheRayIsPickedWithItsNormalTowardsTheViewer() {
        val p = plate(Triple(box(100f, 100f, 0f, 20f), PlatePreview.Kind.PART, 1))
        val hit = FacePicker.pick(p, front.ray(50f, 50f, 100f, 100f))
        assertNotNull(hit)
        assertArrayEquals(floatArrayOf(0f, -1f, 0f), hit!!.normal, 1e-5f)
        assertArrayEquals(floatArrayOf(110f, 100f, 10f), hit.point, 1e-3f)
        assertEquals(190f, hit.distance, 1e-3f)
        assertEquals(1, hit.mesh.copy)
    }

    @Test
    fun theTopIsPickedFromAbove() {
        val above = OrbitCamera(110f, 110f, 10f, yaw = 0f, pitch = OrbitCamera.MAX_PITCH, distance = 200f)
        val p = plate(Triple(box(100f, 100f, 0f, 20f), PlatePreview.Kind.PART, 0))
        val hit = FacePicker.pick(p, above.ray(50f, 50f, 100f, 100f))!!
        assertArrayEquals(floatArrayOf(0f, 0f, 1f), hit.normal, 1e-2f)
    }

    @Test
    fun aMeshWithFlippedTrianglesStillGivesTheVisibleSide() {
        val p = plate(Triple(box(100f, 100f, 0f, 20f, flipped = true), PlatePreview.Kind.PART, 0))
        val hit = FacePicker.pick(p, front.ray(50f, 50f, 100f, 100f))!!
        assertArrayEquals(floatArrayOf(0f, -1f, 0f), hit.normal, 1e-5f)
    }

    @Test
    fun theCloserOfTwoModelsWinsAndNegativeVolumesAreNotTouched() {
        val near = plate(
            Triple(box(100f, 100f, 0f, 20f), PlatePreview.Kind.PART, 0),
            Triple(box(100f, 40f, 0f, 20f), PlatePreview.Kind.PART, 3), // nearer the viewer at y 40..60
            Triple(box(100f, 0f, 0f, 20f), PlatePreview.Kind.NEGATIVE_VOLUME, 5), // nearest, but see-through
        )
        val hit = FacePicker.pick(near, front.ray(50f, 50f, 100f, 100f))!!
        assertEquals(3, hit.mesh.copy)
        assertEquals(40f, hit.point[1], 1e-3f)
    }

    @Test
    fun aRayThatMissesFindsNothing() {
        val p = plate(Triple(box(100f, 100f, 0f, 20f), PlatePreview.Kind.PART, 0))
        assertNull(FacePicker.pick(p, front.ray(2f, 2f, 100f, 100f)))
        assertNull(FacePicker.pick(plate(), front.ray(50f, 50f, 100f, 100f)))
        // Behind the viewer: not a hit.
        val behind = floatArrayOf(110f, 0f, 10f, 0f, -1f, 0f)
        assertNull(FacePicker.pick(p, behind))
    }

    @Test
    fun aRayMeetsAHorizontalPlaneOnlyAheadOfIt() {
        val down = floatArrayOf(10f, 20f, 100f, 0.6f, 0f, -0.8f)
        assertArrayEquals(floatArrayOf(85f, 20f), FacePicker.onPlane(down, 0f)!!, 1e-3f)
        assertNull(FacePicker.onPlane(floatArrayOf(0f, 0f, 10f, 1f, 0f, 0f), 0f)) // level
        assertNull(FacePicker.onPlane(floatArrayOf(0f, 0f, 10f, 0f, 1f, 0.5f), 0f)) // away from it
    }
}
