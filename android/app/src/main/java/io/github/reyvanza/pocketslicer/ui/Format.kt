package io.github.reyvanza.pocketslicer.ui

import java.util.Locale
import kotlin.math.roundToLong

/** Text for the results summary. Unknown (NaN) values show as "–". */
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

    /** An object's size, e.g. "20 × 20 × 12.5 mm": to 0.1 mm, without a needless ".0". */
    fun dimensions(x: Double, y: Double, z: Double): String =
        listOf(x, y, z).joinToString(" × ") { mm(it) } + " mm"

    private fun mm(v: Double): String {
        if (!v.isFinite()) return "–"
        val tenths = (v * 10).roundToLong()
        return if (tenths % 10 == 0L) (tenths / 10).toString() else String.format(Locale.ROOT, "%.1f", tenths / 10.0)
    }

    /** A scale factor as a percentage without needless decimals: 1 -> "100", 25.4 -> "2540", 0.7133 -> "71.3". */
    fun percent(scale: Double): String {
        val tenths = Math.round(scale * 1000)
        return if (tenths % 10 == 0L) (tenths / 10).toString() else String.format(Locale.ROOT, "%.1f", tenths / 10.0)
    }

    /** A typed percentage as a scale factor; null unless a number above 0 (comma or point as decimal mark). */
    fun parsePercent(text: String): Double? {
        val v = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
        val scale = v / 100
        return if (v.isFinite() && scale >= SliceController.MIN_SCALE && scale <= SliceController.MAX_SCALE) scale else null
    }

    /** Why a typed scale is not usable, in words for the field, or null when it is. */
    fun scaleProblem(text: String): String? =
        if (parsePercent(text) != null) null
        else "Enter a scale from ${percent(SliceController.MIN_SCALE)} to ${percent(SliceController.MAX_SCALE)} %"

    /** A plain number without needless decimals: 5 -> "5", 0.25 -> "0.25". */
    fun number(v: Double): String =
        if (v == Math.rint(v) && kotlin.math.abs(v) < 1e15) v.toLong().toString()
        else java.math.BigDecimal(v).round(java.math.MathContext(6)).stripTrailingZeros().toPlainString()

    /** A filament cost; the profile's currency is not known, so no symbol. */
    fun cost(cost: Double): String = String.format(Locale.ROOT, "%.2f", cost)

    /** A layer's height to 0.01 mm, e.g. "0.20" or "12.40"; "–" when unknown. */
    fun layerHeight(z: Float): String = if (z.isFinite()) String.format(Locale.ROOT, "%.2f", z) else "–"
}
