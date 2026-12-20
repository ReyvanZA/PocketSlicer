package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.ObjectSummary
import java.util.Locale

object LargeModel {
    const val BYTES_PER_TRIANGLE = 4096L

    const val MIN_TRIANGLES = 250_000L

    fun triangles(objects: List<ObjectSummary>): Long = objects.sumOf { it.triangles * it.instances.coerceAtLeast(1) }

    fun threshold(totalRamBytes: Long): Long = maxOf(MIN_TRIANGLES, totalRamBytes / BYTES_PER_TRIANGLE)

    fun isLarge(objects: List<ObjectSummary>, totalRamBytes: Long): Boolean = triangles(objects) > threshold(totalRamBytes)

    fun count(triangles: Long): String =
        if (triangles >= 1_000_000) {
            String.format(Locale.ROOT, "%.1f million", triangles / 1_000_000.0)
        } else {
            String.format(Locale.ROOT, "%,d", triangles)
        }
}
