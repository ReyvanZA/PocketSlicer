package io.github.reyvanza.pocketslicer.ui

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Support choices on the quick settings. Painted supports are out of scope, so only automatic ones. */
enum class SupportChoice(val label: String) {
    OFF("Off"),
    NORMAL("Normal"),
    TREE("Tree"),
}

/**
 * The profile's own values behind the quick settings, read from the engine
 * (OrcaSlicer keys in [KEYS]). No Android types, so it is unit-tested on the JVM.
 */
data class ProfileBasics(
    val layerHeight: Double,
    val minLayerHeight: Double,
    val maxLayerHeight: Double,
    val walls: Int,
    val outerWallWidth: Double,
    val innerWallWidth: Double,
    val support: SupportChoice,
    val buildPlateOnly: Boolean,
    /** OrcaSlicer's support_style, e.g. "default", "snug", "tree_hybrid". */
    val supportStyle: String = "default",
    /** support_base_pattern_spacing in mm: the gap between support lines (null when unreadable). */
    val supportSpacing: Double? = null,
    /** The profile's values of [SettingChecks.KEYS], for the check before slicing. */
    val checked: Map<String, String> = emptyMap(),
) {
    companion object {
        val KEYS = listOf(
            "layer_height", "min_layer_height", "max_layer_height", "nozzle_diameter",
            "line_width", "outer_wall_line_width", "inner_wall_line_width", "wall_loops",
            "enable_support", "support_type", "support_style", "support_on_build_plate_only",
            "support_base_pattern_spacing",
        ) + SettingChecks.KEYS.filter { it != "layer_height" }

        /** The settings the quick settings change; the advanced list leaves them to the main screen. */
        val OWNED_KEYS = setOf(
            "layer_height", "wall_loops", "enable_support", "support_type", "support_style", "support_on_build_plate_only",
        )

        /**
         * Support lines with a gap under this (mm) make a support at least a third full,
         * which on thin tree branches looks solid. OrcaSlicer's own default gap is 2.5 mm.
         */
        const val DENSE_SPACING = 1.0

        /** OrcaSlicer's own default spacing for support lines. */
        const val SPARSE_SPACING = "2.5"

        /** Throws [IllegalArgumentException] when a value the screen needs is missing or unreadable. */
        fun from(values: Map<String, String>): ProfileBasics {
            fun text(key: String) = values[key]?.trim().orEmpty()
            fun number(key: String): Double =
                // Per-extruder settings are lists ("0.6,0.6"); the app has one extruder.
                text(key).substringBefore(',').toDoubleOrNull()
                    ?: throw IllegalArgumentException("The profile has no readable $key")

            val nozzle = number("nozzle_diameter")
            require(nozzle > 0) { "The profile's nozzle_diameter is not positive" }
            val layer = number("layer_height")
            require(layer > 0) { "The profile's layer_height is not positive" }
            // 0 means "no limit" in OrcaSlicer; use its usual bounds then.
            val min = number("min_layer_height").takeIf { it > 0 } ?: 0.07
            val max = number("max_layer_height").takeIf { it > 0 } ?: (nozzle * 0.75)
            val walls = text("wall_loops").toIntOrNull()
                ?: throw IllegalArgumentException("The profile has no readable wall_loops")
            val general = width(text("line_width"), nozzle, null)
            val support = when {
                !flag(text("enable_support")) -> SupportChoice.OFF
                text("support_type").startsWith("tree") -> SupportChoice.TREE
                else -> SupportChoice.NORMAL
            }
            return ProfileBasics(
                layerHeight = layer,
                minLayerHeight = minOf(min, layer),
                maxLayerHeight = maxOf(max, layer),
                walls = walls,
                outerWallWidth = width(text("outer_wall_line_width"), nozzle, general),
                innerWallWidth = width(text("inner_wall_line_width"), nozzle, general),
                support = support,
                buildPlateOnly = flag(text("support_on_build_plate_only")),
                supportStyle = text("support_style").ifEmpty { "default" },
                supportSpacing = text("support_base_pattern_spacing").substringBefore(',').toDoubleOrNull(),
                checked = SettingChecks.KEYS.mapNotNull { k -> values[k]?.let { k to it } }.toMap(),
            )
        }

        private fun flag(text: String) = text == "1" || text.equals("true", ignoreCase = true)

        /**
         * A line width in mm. OrcaSlicer writes mm ("0.65") or a percentage of the
         * nozzle ("105%"); 0 means automatic: the general line width, or about the
         * nozzle size when that is automatic too.
         */
        private fun width(text: String, nozzle: Double, general: Double?): Double {
            val mm = if (text.endsWith("%")) {
                text.removeSuffix("%").toDoubleOrNull()?.let { nozzle * it / 100 }
            } else {
                text.toDoubleOrNull()
            }
            return mm?.takeIf { it > 0 } ?: general ?: (nozzle * AUTO_WIDTH)
        }

        private const val AUTO_WIDTH = 1.05
    }
}

/**
 * What the user changed on the quick settings. A null field keeps the
 * profile's value, so a setting the user did not touch never becomes an override.
 */
data class QuickSettings(
    val layerHeight: Double? = null,
    val walls: Int? = null,
    val support: SupportChoice? = null,
    val buildPlateOnly: Boolean? = null,
) {
    fun layerHeight(p: ProfileBasics) = layerHeight ?: p.layerHeight
    fun walls(p: ProfileBasics) = walls ?: p.walls
    fun support(p: ProfileBasics) = support ?: p.support
    fun buildPlateOnly(p: ProfileBasics) = buildPlateOnly ?: p.buildPlateOnly

    /** Engine overrides: only the settings that differ from the profile, in OrcaSlicer's text format. */
    fun overrides(p: ProfileBasics): Map<String, String> {
        val out = linkedMapOf<String, String>()
        if (!same(layerHeight(p), p.layerHeight)) out["layer_height"] = mm(layerHeight(p))
        if (walls(p) != p.walls) out["wall_loops"] = walls(p).toString()
        val support = support(p)
        if (support != p.support) {
            out["enable_support"] = if (support == SupportChoice.OFF) "0" else "1"
            if (support != SupportChoice.OFF) {
                val tree = support == SupportChoice.TREE
                out["support_type"] = if (tree) "tree(auto)" else "normal(auto)"
                // Styles belong to one family (grid and snug to normal supports,
                // organic and tree_* to tree ones), and the engine does not fix a
                // mismatch as the desktop's settings screen does.
                if (!styleFits(p.supportStyle, tree)) out["support_style"] = "default"
            }
        }
        // Some profiles (Creality's among them) leave only 0.2 mm between support lines, which
        // makes supports, trees included, nearly solid. Space them out like OrcaSlicer's default.
        // A value set under All settings wins (see SliceController).
        if (support != SupportChoice.OFF && p.supportSpacing != null && p.supportSpacing < ProfileBasics.DENSE_SPACING) {
            out["support_base_pattern_spacing"] = ProfileBasics.SPARSE_SPACING
        }
        if (support != SupportChoice.OFF && buildPlateOnly(p) != p.buildPlateOnly) {
            out["support_on_build_plate_only"] = if (buildPlateOnly(p)) "1" else "0"
        }
        return out
    }

    fun isChanged(p: ProfileBasics) = overrides(p).isNotEmpty()

    /** Wall thickness in mm: the outer wall plus the inner ones. */
    fun wallThickness(p: ProfileBasics): Double {
        val n = walls(p)
        return if (n <= 0) 0.0 else p.outerWallWidth + (n - 1) * p.innerWallWidth
    }

    /** One line for the results card, e.g. "0.28 mm layers, 2 walls, tree supports". */
    fun summary(p: ProfileBasics): String {
        val walls = walls(p)
        val support = when (support(p)) {
            SupportChoice.OFF -> "no supports"
            SupportChoice.NORMAL -> "normal supports"
            SupportChoice.TREE -> "tree supports"
        } + if (support(p) != SupportChoice.OFF && buildPlateOnly(p)) " from the build plate" else ""
        return "${mm(layerHeight(p))} mm layers, $walls wall${if (walls == 1) "" else "s"}, $support"
    }

    companion object {
        const val MIN_WALLS = 1
        const val MAX_WALLS = 10
        private val STANDARD_LAYERS = listOf(0.08, 0.12, 0.16, 0.2, 0.24, 0.28, 0.32, 0.36, 0.4, 0.48)

        /** Layer heights to offer: the usual steps the printer allows, plus the profile's own. */
        fun layerChoices(p: ProfileBasics): List<Double> =
            (STANDARD_LAYERS.filter { it >= p.minLayerHeight - EPS && it <= p.maxLayerHeight + EPS } + p.layerHeight)
                .sorted()
                .fold(mutableListOf<Double>()) { acc, v -> if (acc.isEmpty() || !same(acc.last(), v)) acc += v; acc }

        /** Shortest text for a height in mm, at most 3 decimals: 0.2, 0.28, 0.125. */
        fun mm(value: Double): String {
            val thousandths = (value * 1000).roundToInt()
            return String.format(Locale.ROOT, "%d.%03d", thousandths / 1000, thousandths % 1000)
                .trimEnd('0').trimEnd('.')
        }

        fun same(a: Double, b: Double) = abs(a - b) < EPS

        private const val EPS = 1e-6

        private fun styleFits(style: String, tree: Boolean) =
            style == "default" || if (tree) style == "organic" || style.startsWith("tree_") else style == "grid" || style == "snug"
    }
}
