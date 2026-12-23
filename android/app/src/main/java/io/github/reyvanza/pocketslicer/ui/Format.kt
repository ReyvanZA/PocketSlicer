package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.text.Texts
import java.util.Locale
import kotlin.math.roundToLong

object Format {
    fun duration(seconds: Double): String {
        if (!seconds.isFinite() || seconds < 0) return "–"
        val total = seconds.roundToLong()
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return when {
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m ${s}s"
            else -> "${s}s"
        }
    }

    fun filament(mm: Double, grams: Double): String {
        val length = if (mm.isFinite()) String.format(Locale.ROOT, "%.2f m", mm / 1000) else "–"
        val weight = if (grams.isFinite() && grams > 0) String.format(Locale.ROOT, ", %.1f g", grams) else ""
        return length + weight
    }

    fun size(bytes: Long): String = when {
        bytes < 0 -> "–"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    fun dimensions(x: Double, y: Double, z: Double): String =
        listOf(x, y, z).joinToString(" × ") { mm(it) } + " mm"

    private fun mm(v: Double): String {
        if (!v.isFinite()) return "–"
        val tenths = (v * 10).roundToLong()
        return if (tenths % 10 == 0L) (tenths / 10).toString() else String.format(Locale.ROOT, "%.1f", tenths / 10.0)
    }

    fun percent(scale: Double): String {
        val tenths = Math.round(scale * 1000)
        return if (tenths % 10 == 0L) (tenths / 10).toString() else String.format(Locale.ROOT, "%.1f", tenths / 10.0)
    }

    fun parsePercent(text: String): Double? {
        val v = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
        val scale = v / 100
        return if (v.isFinite() && scale >= SliceController.MIN_SCALE && scale <= SliceController.MAX_SCALE) scale else null
    }

    fun scaleProblem(text: String): String? =
        if (parsePercent(text) != null) null
        else Texts.of(R.string.scale_range, percent(SliceController.MIN_SCALE), percent(SliceController.MAX_SCALE))

    fun number(v: Double): String =
        if (v == Math.rint(v) && kotlin.math.abs(v) < 1e15) v.toLong().toString()
        else java.math.BigDecimal(v).round(java.math.MathContext(6)).stripTrailingZeros().toPlainString()

    fun cost(cost: Double): String = String.format(Locale.ROOT, "%.2f", cost)

    fun layerHeight(z: Float): String = if (z.isFinite()) String.format(Locale.ROOT, "%.2f", z) else "–"
}
