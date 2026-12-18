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
}
