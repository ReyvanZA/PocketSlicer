package io.github.reyvanza.pocketslicer.preview

import kotlin.math.max
import kotlin.math.min

object PlateLabels {
    private const val W = 0.6f
    private const val ADVANCE = 0.85f

    fun of(bed: FloatArray): FloatArray {
        if (bed.size < 6) return FloatArray(0)
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in 0 until bed.size / 2) {
            minX = min(minX, bed[2 * i]); maxX = max(maxX, bed[2 * i])
            minY = min(minY, bed[2 * i + 1]); maxY = max(maxY, bed[2 * i + 1])
        }
        val cx = (minX + maxX) / 2
        val h = min(((maxX - minX) * 0.06f).coerceIn(5f, 14f), (maxX - minX) / 5f)
        val gap = h * 0.6f
        val out = ArrayList<Float>()
        text("FRONT", cx, minY - gap, 1f, 0f, 0f, 1f, h, out)
        return out.toFloatArray()
    }

    private fun text(s: String, ox: Float, oy: Float, rx: Float, ry: Float, ux: Float, uy: Float, h: Float, out: MutableList<Float>) {
        val total = (s.length * ADVANCE - (ADVANCE - W)) * h
        for ((i, ch) in s.withIndex()) {
            val gx0 = -total / 2 + i * ADVANCE * h
            for (seg in GLYPHS.getValue(ch)) {
                for (k in 0 until 2) {
                    val gx = gx0 + seg[2 * k] * W * h
                    val gy = seg[2 * k + 1] * h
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
    )
}
