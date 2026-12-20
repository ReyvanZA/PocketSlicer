package io.github.reyvanza.pocketslicer.preview

import kotlin.math.max
import kotlin.math.min

/**
 * FRONT / BACK / LEFT / RIGHT drawn as stroked letters lying flat on the build
 * plate's plane, just outside each edge. They are fixed to the plate, not to
 * the camera: each reads correctly for someone standing at its edge looking at
 * the plate, so from the opposite side it is upside down. "Front" is the low-Y
 * edge, the one the default camera looks at.
 */
object PlateLabels {
    private const val W = 0.6f // glyph width as a fraction of its height
    private const val ADVANCE = 0.85f

    /** GL_LINES points (x, y, z) of all four labels around the bed outline [bed] (x, y pairs); empty when there is no bed. */
    fun of(bed: FloatArray): FloatArray {
        if (bed.size < 6) return FloatArray(0)
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in 0 until bed.size / 2) {
            minX = min(minX, bed[2 * i]); maxX = max(maxX, bed[2 * i])
            minY = min(minY, bed[2 * i + 1]); maxY = max(maxY, bed[2 * i + 1])
        }
        val cx = (minX + maxX) / 2
        val cy = (minY + maxY) / 2
        // Text is about 4 heights long; keep it within the shorter edge on tiny beds.
        val short = min(maxX - minX, maxY - minY)
        val h = min((short * 0.06f).coerceIn(5f, 14f), short / 5f)
        val gap = h * 0.6f
        val out = ArrayList<Float>()
        // (text, centre of its baseline, reading direction, glyph-up direction)
        text("FRONT", cx, minY - gap, 1f, 0f, 0f, 1f, h, out)
        text("BACK", cx, maxY + gap, -1f, 0f, 0f, -1f, h, out)
        text("LEFT", minX - gap, cy, 0f, -1f, 1f, 0f, h, out)
        text("RIGHT", maxX + gap, cy, 0f, 1f, -1f, 0f, h, out)
        return out.toFloatArray()
    }

    private fun text(s: String, ox: Float, oy: Float, rx: Float, ry: Float, ux: Float, uy: Float, h: Float, out: MutableList<Float>) {
        // (ox, oy) is the middle of the text's outer edge, (rx, ry) the reading direction and (ux, uy) the glyph-up
        // direction, which points toward the plate. A glyph spans [-h, 0] along up, so the text sits between the
        // gap and the plate's edge, never over the plate.
        val total = (s.length * ADVANCE - (ADVANCE - W)) * h
        for ((i, ch) in s.withIndex()) {
            val gx0 = -total / 2 + i * ADVANCE * h
            for (seg in GLYPHS.getValue(ch)) {
                for (k in 0 until 2) {
                    val gx = gx0 + seg[2 * k] * W * h
                    val gy = seg[2 * k + 1] * h
                    // Up points toward the plate, so the glyph sits between the gap and the edge.
                    out += ox + rx * gx + ux * (gy - h)
                    out += oy + ry * gx + uy * (gy - h)
                    out += 0f
                }
            }
        }
    }

    private fun g(vararg v: Float) = v.toList().chunked(4).map { it.toFloatArray() }

    private val GLYPHS: Map<Char, List<FloatArray>> = mapOf(
        'F' to g(0f, 0f, 0f, 1f, 0f, 1f, 1f, 1f, 0f, .5f, .7f, .5f),
        'R' to g(0f, 0f, 0f, 1f, 0f, 1f, 1f, 1f, 1f, 1f, 1f, .5f, 1f, .5f, 0f, .5f, 0f, .5f, 1f, 0f),
        'O' to g(0f, 0f, 0f, 1f, 0f, 1f, 1f, 1f, 1f, 1f, 1f, 0f, 1f, 0f, 0f, 0f),
        'N' to g(0f, 0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f, 0f, 1f, 1f),
        'T' to g(0f, 1f, 1f, 1f, .5f, 1f, .5f, 0f),
        'B' to g(0f, 0f, 0f, 1f, 0f, 1f, .9f, 1f, .9f, 1f, .9f, .5f, .9f, .5f, 0f, .5f, .9f, .5f, .9f, 0f, .9f, 0f, 0f, 0f),
        'A' to g(0f, 0f, .5f, 1f, .5f, 1f, 1f, 0f, .2f, .4f, .8f, .4f),
        'C' to g(1f, 1f, 0f, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f),
        'K' to g(0f, 0f, 0f, 1f, 1f, 1f, 0f, .5f, 0f, .5f, 1f, 0f),
        'L' to g(0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f),
        'E' to g(1f, 1f, 0f, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, .5f, .7f, .5f),
        'I' to g(0f, 1f, 1f, 1f, .5f, 1f, .5f, 0f, 0f, 0f, 1f, 0f),
        'G' to g(1f, 1f, 0f, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 1f, 0f, 1f, .5f, 1f, .5f, .5f, .5f),
        'H' to g(0f, 0f, 0f, 1f, 1f, 0f, 1f, 1f, 0f, .5f, 1f, .5f),
    )
}
