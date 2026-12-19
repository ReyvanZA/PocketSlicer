package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.ObjectSummary
import java.util.Locale

/**
 * The large-model warning: a plate whose meshes could need more memory to
 * slice than the phone has. A rough guide, not a limit: slicing still runs.
 */
object LargeModel {
    /**
     * Rough peak engine memory per mesh triangle while slicing (mesh copies,
     * slices, supports). Generous, so the warning comes before a failure.
     */
    const val BYTES_PER_TRIANGLE = 4096L

    /** Below this no phone gets the warning. */
    const val MIN_TRIANGLES = 250_000L

    /** Triangles that the plate's copies slice: every copy counts. */
    fun triangles(objects: List<ObjectSummary>): Long = objects.sumOf { it.triangles * it.instances.coerceAtLeast(1) }

    /** The warning threshold for a phone with [totalRamBytes] of memory (0 when unknown). */
    fun threshold(totalRamBytes: Long): Long = maxOf(MIN_TRIANGLES, totalRamBytes / BYTES_PER_TRIANGLE)

    fun isLarge(objects: List<ObjectSummary>, totalRamBytes: Long): Boolean = triangles(objects) > threshold(totalRamBytes)

    /** "1.2 million" or "850,000". */
    fun count(triangles: Long): String =
        if (triangles >= 1_000_000) {
            String.format(Locale.ROOT, "%.1f million", triangles / 1_000_000.0)
        } else {
            String.format(Locale.ROOT, "%,d", triangles)
        }
}
