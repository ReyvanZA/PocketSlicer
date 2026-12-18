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
}
