package io.github.reyvanza.pocketslicer.preview

import io.github.reyvanza.pocketslicer.engine.ModelEdit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Finds the way to stand one copy on the bed that needs the least support, from the
 * triangles of its [PlatePreview] meshes (bed coordinates, outward winding). The answer is
 * a face to lay on the bed, so it is applied as a [ModelEdit.LayOnFace] and undone like one.
 * Plain maths, no Android types.
 */
object AutoOrient {
    /** A downward face steeper than this from the vertical needs support (45 degrees, OrcaSlicer's default). */
    private const val OVERHANG_COS = 0.7071

    /** A candidate base must be at least this share of the copy's surface, or it would topple. */
    private const val MIN_BASE_SHARE = 0.01

    /** Faces within this of the lowest point count as lying on the bed (mm). */
    private const val BASE_BAND_MM = 0.2

    /** Faces within this angle (cos) of the candidate are its base. */
    private const val BASE_COS = 0.99

    /** An orientation must beat the current one by this much of its score to be offered. */
    const val MIN_GAIN = 0.02

    private const val MAX_CANDIDATES = 32

    /** Most triangles scored per candidate; a larger copy is sampled evenly. */
    private const val MAX_SCORED = 150_000

    class Suggestion(
        /** Outward normal of the face to lay on the bed. */
        val normal: DoubleArray,
        /** Share of the surface that would overhang now and after (0 to 1). */
        val overhangNow: Double,
        val overhangAfter: Double,
    )

    /** What [suggest] found. [Better] carries the orientation; [AlreadyBest] means none gains enough. */
    sealed interface Outcome {
        class Better(val suggestion: Suggestion) : Outcome
        data object AlreadyBest : Outcome
        /** Nothing to orient: no triangles for that copy. */
        data object Empty : Outcome
    }

    fun suggest(plate: PlatePreview, objectIndex: Int, copy: Int): Outcome {
        val tris = collect(plate, objectIndex, copy)
        if (tris.count == 0) return Outcome.Empty
        val current = score(tris, doubleArrayOf(0.0, 0.0, -1.0), requireBase = false)
        var best: Pair<DoubleArray, Score>? = null
        for (n in candidates(tris)) {
            val s = score(tris, n, requireBase = true) ?: continue
            if (best == null || s.value < best.second.value) best = n to s
        }
        val (normal, found) = best ?: return Outcome.AlreadyBest
        val now = current ?: return Outcome.AlreadyBest
        if (now.value - found.value < MIN_GAIN * max(now.value, 0.05)) return Outcome.AlreadyBest
        return Outcome.Better(Suggestion(normal, now.overhang, found.overhang))
    }

    /** The edit that applies [s] to the copy. */
    fun edit(objectIndex: Int, copy: Int, s: Suggestion): ModelEdit =
        ModelEdit.LayOnFace(objectIndex, copy, s.normal[0], s.normal[1], s.normal[2])

    private class Tris(val count: Int, val v: DoubleArray, val normal: DoubleArray, val area: DoubleArray, val totalArea: Double)

    private class Score(val value: Double, val overhang: Double)

    private fun collect(plate: PlatePreview, objectIndex: Int, copy: Int): Tris {
        val vb = plate.vertices
        val ib = plate.indices
        var total = 0
        for (m in plate.meshes) if (m.kind == PlatePreview.Kind.PART && m.objectIndex == objectIndex && m.copy == copy) total += m.count / 3
        if (total == 0) return Tris(0, DoubleArray(0), DoubleArray(0), DoubleArray(0), 0.0)
        // A big copy is sampled by a hash of the triangle's place, not every Nth one: a regular
        // order in the file cannot line up with a regular step.
        val sampled = total > MAX_SCORED
        val threshold = if (sampled) (MAX_SCORED.toLong() * 0x1_0000_0000L / total) else 0x1_0000_0000L
        val kept = if (sampled) MAX_SCORED + MAX_SCORED / 8 + 64 else total
        val v = DoubleArray(kept * 9)
        val normal = DoubleArray(kept * 3)
        val area = DoubleArray(kept)
        var n = 0
        var seen = 0L
        var sum = 0.0
        for (m in plate.meshes) {
            if (m.kind != PlatePreview.Kind.PART || m.objectIndex != objectIndex || m.copy != copy) continue
            var i = m.first
            val end = m.first + m.count
            while (i + 2 < end) {
                val take = !sampled || ((seen * 2654435761L) and 0xFFFFFFFFL) < threshold
                seen++
                if (take && n < kept) {
                    for (k in 0 until 3) {
                        val a = ib.get(i + k) * 3
                        v[n * 9 + k * 3] = vb.get(a).toDouble()
                        v[n * 9 + k * 3 + 1] = vb.get(a + 1).toDouble()
                        v[n * 9 + k * 3 + 2] = vb.get(a + 2).toDouble()
                    }
                    val o = n * 9
                    val e1x = v[o + 3] - v[o]; val e1y = v[o + 4] - v[o + 1]; val e1z = v[o + 5] - v[o + 2]
                    val e2x = v[o + 6] - v[o]; val e2y = v[o + 7] - v[o + 1]; val e2z = v[o + 8] - v[o + 2]
                    val cx = e1y * e2z - e1z * e2y
                    val cy = e1z * e2x - e1x * e2z
                    val cz = e1x * e2y - e1y * e2x
                    val len = sqrt(cx * cx + cy * cy + cz * cz)
                    if (len > 1e-12) {
                        normal[n * 3] = cx / len; normal[n * 3 + 1] = cy / len; normal[n * 3 + 2] = cz / len
                        area[n] = len / 2
                        sum += len / 2
                    }
                    n++
                }
                i += 3
            }
        }
        return Tris(n, v, normal, area, sum)
    }

    /** Down directions to try: the biggest groups of faces, and the six axes. */
    private fun candidates(t: Tris): List<DoubleArray> {
        val groups = HashMap<Long, DoubleArray>() // quantised normal -> area, nx, ny, nz sums
        for (i in 0 until t.count) {
            if (t.area[i] <= 0.0) continue
            val nx = t.normal[i * 3]; val ny = t.normal[i * 3 + 1]; val nz = t.normal[i * 3 + 2]
            val key = (q(nx) shl 32) or (q(ny) shl 16) or q(nz)
            val g = groups.getOrPut(key) { DoubleArray(4) }
            g[0] += t.area[i]; g[1] += nx * t.area[i]; g[2] += ny * t.area[i]; g[3] += nz * t.area[i]
        }
        val out = ArrayList<DoubleArray>()
        for (g in groups.values.sortedByDescending { it[0] }.take(MAX_CANDIDATES)) {
            val len = sqrt(g[1] * g[1] + g[2] * g[2] + g[3] * g[3])
            if (len > 1e-9) out += doubleArrayOf(g[1] / len, g[2] / len, g[3] / len)
        }
        for (axis in 0 until 3) for (sign in doubleArrayOf(1.0, -1.0)) {
            out += DoubleArray(3).also { it[axis] = sign }
        }
        return out
    }

    private fun q(x: Double): Long = Math.round(x * 10.0) + 16 // 0..32, fits 16 bits

    /**
     * How bad standing the copy with the face of outward normal [n] on the bed is: the share of
     * its surface that overhangs, with a little for height (a taller print is slower and wobblier)
     * and less for a bigger base. Null when [requireBase] and the base is too small to stand on.
     */
    private fun score(t: Tris, n: DoubleArray, requireBase: Boolean): Score? {
        // Height above the bed along up = -n.
        var lowest = Double.MAX_VALUE
        var highest = -Double.MAX_VALUE
        for (i in 0 until t.count * 3) {
            val h = -(t.v[i * 3] * n[0] + t.v[i * 3 + 1] * n[1] + t.v[i * 3 + 2] * n[2])
            if (h < lowest) lowest = h
            if (h > highest) highest = h
        }
        var overhang = 0.0
        var base = 0.0
        for (i in 0 until t.count) {
            val a = t.area[i]
            if (a <= 0.0) continue
            val d = t.normal[i * 3] * n[0] + t.normal[i * 3 + 1] * n[1] + t.normal[i * 3 + 2] * n[2] // 1 = faces the bed
            if (d <= OVERHANG_COS) continue
            var top = Double.MAX_VALUE
            for (k in 0 until 3) {
                val o = i * 9 + k * 3
                top = minOf(top, -(t.v[o] * n[0] + t.v[o + 1] * n[1] + t.v[o + 2] * n[2]))
            }
            val onBed = top - lowest <= BASE_BAND_MM && highestOf(t, i, n) - lowest <= BASE_BAND_MM
            if (onBed && d >= BASE_COS) base += a else if (!onBed) overhang += a
        }
        if (t.totalArea <= 0.0) return null
        val baseShare = base / t.totalArea
        if (requireBase && baseShare < MIN_BASE_SHARE) return null
        val overhangShare = overhang / t.totalArea
        val size = max(highest - lowest, 1e-6)
        val widest = maxExtent(t)
        val value = overhangShare + 0.05 * (size / widest) - 0.05 * baseShare
        return Score(value, overhangShare)
    }

    private fun highestOf(t: Tris, i: Int, n: DoubleArray): Double {
        var h = -Double.MAX_VALUE
        for (k in 0 until 3) {
            val o = i * 9 + k * 3
            h = max(h, -(t.v[o] * n[0] + t.v[o + 1] * n[1] + t.v[o + 2] * n[2]))
        }
        return h
    }

    private fun maxExtent(t: Tris): Double {
        val lo = doubleArrayOf(Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE)
        val hi = doubleArrayOf(-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE)
        for (i in 0 until t.count * 3) for (a in 0 until 3) {
            val x = t.v[i * 3 + a]
            if (x < lo[a]) lo[a] = x
            if (x > hi[a]) hi[a] = x
        }
        return max(1e-6, maxOf(hi[0] - lo[0], hi[1] - lo[1], hi[2] - lo[2]).let { abs(it) })
    }
}
