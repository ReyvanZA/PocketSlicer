package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.ObjectSummary
import io.github.reyvanza.pocketslicer.text.Texts
import java.text.NumberFormat
import java.util.Locale

object LargeModel {
    const val BYTES_PER_TRIANGLE = 4096L

    const val MIN_TRIANGLES = 250_000L

    fun triangles(objects: List<ObjectSummary>): Long = objects.sumOf { it.triangles * it.instances.coerceAtLeast(1) }

    fun threshold(totalRamBytes: Long): Long = maxOf(MIN_TRIANGLES, totalRamBytes / BYTES_PER_TRIANGLE)

    fun isLarge(objects: List<ObjectSummary>, totalRamBytes: Long): Boolean = triangles(objects) > threshold(totalRamBytes)

    /** A large number, grouped as the language of the texts does it: 1,234,567 or 1.234.567. */
    fun count(number: Long, language: Locale = Texts.language()): String = NumberFormat.getIntegerInstance(language).format(number)
}
