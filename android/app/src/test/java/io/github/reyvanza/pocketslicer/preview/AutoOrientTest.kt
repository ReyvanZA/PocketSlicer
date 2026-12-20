package io.github.reyvanza.pocketslicer.preview

import io.github.reyvanza.pocketslicer.engine.ModelEdit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AutoOrientTest {
    private val outward = intArrayOf(
        0, 3, 2, 0, 2, 1, 4, 5, 6, 4, 6, 7, 0, 1, 5, 0, 5, 4, 3, 7, 6, 3, 6, 2, 0, 4, 7, 0, 7, 3, 1, 2, 6, 1, 6, 5,
    )

    /** An axis-aligned box from (x0, y0, z0) of size (sx, sy, sz): vertices and outward triangles. */
    private fun box(x0: Float, y0: Float, z0: Float, sx: Float, sy: Float, sz: Float): Pair<FloatArray, IntArray> {
        val corners = listOf(0 to 0, 1 to 0, 1 to 1, 0 to 1)
        val v = FloatArray(24)
        for (i in 0 until 8) {
            val (cx, cy) = corners[i % 4]
            v[i * 3] = x0 + cx * sx; v[i * 3 + 1] = y0 + cy * sy; v[i * 3 + 2] = z0 + (i / 4) * sz
        }
        return v to outward.copyOf()
    }

    private fun plate(vararg parts: Triple<Pair<FloatArray, IntArray>, Int, Int>): PlatePreview {
        val vs = parts.sumOf { it.first.first.size }
        val ts = parts.sumOf { it.first.second.size }
        val vb = ByteBuffer.allocateDirect(vs * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val ib = ByteBuffer.allocateDirect(ts * 4).order(ByteOrder.nativeOrder()).asIntBuffer()
        val meshes = ArrayList<PlatePreview.Mesh>()
        for (p in parts) {
            val base = vb.position() / 3
            val first = ib.position()
            vb.put(p.first.first)
            p.first.second.forEach { ib.put(base + it) }
            meshes += PlatePreview.Mesh(PlatePreview.Kind.PART, true, p.second, first, p.first.second.size, copy = p.third)
        }
        vb.flip(); ib.flip()
        return PlatePreview(FloatArray(0), 0f, vb, ib, meshes)
    }

    @Test
    fun aCubeIsAlreadyBest() {
        val p = plate(Triple(box(0f, 0f, 0f, 20f, 20f, 20f), 0, 0))
        assertTrue(AutoOrient.suggest(p, 0, 0) is AutoOrient.Outcome.AlreadyBest)
    }

    @Test
    fun aMushroomStandingOnItsStemIsTurnedOntoItsCap() {
        val stem = box(10f, 10f, 0f, 10f, 10f, 20f)
        val cap = box(0f, 0f, 20f, 30f, 30f, 5f)
        val p = plate(Triple(stem, 0, 0), Triple(cap, 0, 0))
        val out = AutoOrient.suggest(p, 0, 0)
        assertTrue(out is AutoOrient.Outcome.Better)
        val s = (out as AutoOrient.Outcome.Better).suggestion
        // The cap's flat top goes on the bed.
        assertEquals(1.0, s.normal[2], 1e-6)
        assertTrue(s.overhangNow > 0.1)
        // What is left is the stem's end, which the two boxes of this test hide inside the cap.
        assertTrue(s.overhangAfter < 0.05)
        val edit = AutoOrient.edit(3, 1, s)
        assertEquals(ModelEdit.LayOnFace(3, 1, s.normal[0], s.normal[1], s.normal[2]), edit)
    }

    @Test
    fun aMushroomAlreadyOnItsCapIsLeftAlone() {
        val stem = box(10f, 10f, 5f, 10f, 10f, 20f)
        val cap = box(0f, 0f, 0f, 30f, 30f, 5f)
        val p = plate(Triple(stem, 0, 0), Triple(cap, 0, 0))
        assertTrue(AutoOrient.suggest(p, 0, 0) is AutoOrient.Outcome.AlreadyBest)
    }

    @Test
    fun aTiltedBoxIsLaidOnItsBiggestFace() {
        // A slab 40 x 40 x 4 turned about X by 30 degrees: its 40 x 40 face is the one to lay down.
        val (v, t) = box(0f, 0f, 0f, 40f, 40f, 4f)
        val c = Math.cos(Math.toRadians(30.0)).toFloat()
        val s = Math.sin(Math.toRadians(30.0)).toFloat()
        for (i in 0 until 8) {
            val y = v[i * 3 + 1]; val z = v[i * 3 + 2]
            v[i * 3 + 1] = y * c - z * s
            v[i * 3 + 2] = y * s + z * c + 30f
        }
        val out = AutoOrient.suggest(plate(Triple(v to t, 0, 0)), 0, 0)
        assertTrue(out is AutoOrient.Outcome.Better)
        val n = (out as AutoOrient.Outcome.Better).suggestion.normal
        // Down face normal: the slab's bottom, (0, sin30, -cos30)... either big face.
        assertEquals(1.0, Math.abs(n[1] * -s + n[2] * c), 1e-3)
    }

    @Test
    fun onlyTheNamedCopyIsLookedAt() {
        val p = plate(Triple(box(0f, 0f, 0f, 20f, 20f, 20f), 0, 0))
        assertTrue(AutoOrient.suggest(p, 0, 1) is AutoOrient.Outcome.Empty)
        assertTrue(AutoOrient.suggest(p, 1, 0) is AutoOrient.Outcome.Empty)
    }

    @Test
    fun aVeryFineMeshIsSampledAndStillGivesTheRightAnswer() {
        // A flat 100 x 100 mm slab on the bed with a top cut into 180,000 triangles, over the sampling limit
        val n = 300
        val verts = ArrayList<Float>()
        val tris = ArrayList<Int>()
        for (j in 0..n) for (i in 0..n) { verts += i * 100f / n; verts += j * 100f / n; verts += 4f }
        for (j in 0 until n) for (i in 0 until n) {
            val a = j * (n + 1) + i; val b = a + 1; val c = a + n + 1; val d = c + 1
            tris += listOf(a, b, d, a, d, c)
        }
        val base = verts.size / 3
        // The bottom and the four sides, as a coarse box under the top.
        val (bv, bt) = box(0f, 0f, 0f, 100f, 100f, 4f)
        // Only the box's faces other than the top are kept.
        val keep = bt.toList().chunked(3).filterIndexed { k, _ -> k != 2 && k != 3 }.flatten()
        verts += bv.toList(); tris += keep.map { it + base }
        val p = plate(Triple(verts.toFloatArray() to tris.toIntArray(), 0, 0))
        assertTrue(tris.size / 3 > 150_000)
        assertTrue(AutoOrient.suggest(p, 0, 0) is AutoOrient.Outcome.AlreadyBest)
    }
}
