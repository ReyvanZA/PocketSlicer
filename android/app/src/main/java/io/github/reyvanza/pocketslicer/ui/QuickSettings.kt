package io.github.reyvanza.pocketslicer.ui

import androidx.annotation.StringRes
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.text.Texts
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class SupportChoice(@StringRes private val title: Int) {
    OFF(R.string.support_off),
    NORMAL(R.string.support_normal),
    TREE(R.string.support_tree),
    ;

    val label: String get() = Texts.of(title)

    /** The choice as part of a sentence: "tree supports from the build plate". */
    fun describe(buildPlateOnly: Boolean): String = Texts.of(
        when (this) {
            OFF -> R.string.support_text_off
            NORMAL -> if (buildPlateOnly) R.string.support_text_normal_plate else R.string.support_text_normal
            TREE -> if (buildPlateOnly) R.string.support_text_tree_plate else R.string.support_text_tree
        },
    )
}

data class ProfileBasics(
    val layerHeight: Double,
    val minLayerHeight: Double,
    val maxLayerHeight: Double,
    val walls: Int,
    val outerWallWidth: Double,
    val innerWallWidth: Double,
    val support: SupportChoice,
    val buildPlateOnly: Boolean,
    val supportStyle: String = "default",
    val supportSpacing: Double? = null,
    val checked: Map<String, String> = emptyMap(),
    val manualSupport: Boolean = false,
    val printByObject: Boolean = false,
    val infill: Double = DEFAULT_INFILL,
) {
    companion object {
        val KEYS = listOf(
            "layer_height", "min_layer_height", "max_layer_height", "nozzle_diameter",
            "line_width", "outer_wall_line_width", "inner_wall_line_width", "wall_loops",
            "enable_support", "support_type", "support_style", "support_on_build_plate_only",
            "support_base_pattern_spacing", "print_sequence", "sparse_infill_density",
        ) + SettingChecks.KEYS.filter { it != "layer_height" }

        val OWNED_KEYS = setOf(
            "layer_height", "wall_loops", "enable_support", "support_type", "support_style", "support_on_build_plate_only",
            "print_sequence",
        )

        const val DENSE_SPACING = 1.0

        const val SPARSE_SPACING = "2.5"

        fun from(values: Map<String, String>): ProfileBasics {
            fun text(key: String) = values[key]?.trim().orEmpty()
            fun number(key: String): Double =
                text(key).substringBefore(',').toDoubleOrNull()
                    ?: throw IllegalArgumentException(Texts.of(R.string.profile_key_unreadable, key))

            val nozzle = number("nozzle_diameter")
            require(nozzle > 0) { Texts.of(R.string.profile_nozzle_not_positive) }
            val layer = number("layer_height")
            require(layer > 0) { Texts.of(R.string.profile_layer_not_positive) }
            val min = number("min_layer_height").takeIf { it > 0 } ?: 0.07
            val max = number("max_layer_height").takeIf { it > 0 } ?: (nozzle * 0.75)
            val walls = text("wall_loops").toIntOrNull()
                ?: throw IllegalArgumentException(Texts.of(R.string.profile_key_unreadable, "wall_loops"))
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
                manualSupport = text("support_type").endsWith(MANUAL),
                printByObject = text("print_sequence") == BY_OBJECT,
                infill = text("sparse_infill_density").removeSuffix("%").trim().toDoubleOrNull()?.takeIf { it in 0.0..100.0 } ?: DEFAULT_INFILL,
            )
        }

        private fun flag(text: String) = text == "1" || text.equals("true", ignoreCase = true)

        private fun width(text: String, nozzle: Double, general: Double?): Double {
            val mm = if (text.endsWith("%")) {
                text.removeSuffix("%").toDoubleOrNull()?.let { nozzle * it / 100 }
            } else {
                text.toDoubleOrNull()
            }
            return mm?.takeIf { it > 0 } ?: general ?: (nozzle * AUTO_WIDTH)
        }

        private const val AUTO_WIDTH = 1.05
        private const val MANUAL = "(manual)"
        const val DEFAULT_INFILL = 15.0
        const val BY_OBJECT = "by object"
        const val BY_LAYER = "by layer"
    }
}

data class QuickSettings(
    val layerHeight: Double? = null,
    val walls: Int? = null,
    val support: SupportChoice? = null,
    val buildPlateOnly: Boolean? = null,
    val printByObject: Boolean? = null,
) {
    fun layerHeight(p: ProfileBasics) = layerHeight ?: p.layerHeight
    fun walls(p: ProfileBasics) = walls ?: p.walls
    fun support(p: ProfileBasics) = support ?: p.support
    fun buildPlateOnly(p: ProfileBasics) = buildPlateOnly ?: p.buildPlateOnly
    fun printByObject(p: ProfileBasics) = printByObject ?: p.printByObject

    fun overrides(p: ProfileBasics): Map<String, String> {
        val out = linkedMapOf<String, String>()
        if (!same(layerHeight(p), p.layerHeight)) out["layer_height"] = mm(layerHeight(p))
        if (walls(p) != p.walls) out["wall_loops"] = walls(p).toString()
        val support = support(p)
        if (support != p.support) out["enable_support"] = if (support == SupportChoice.OFF) "0" else "1"
        if (support != SupportChoice.OFF && (support != p.support || p.manualSupport)) {
            val tree = support == SupportChoice.TREE
            out["support_type"] = if (tree) "tree(auto)" else "normal(auto)"
            if (!styleFits(p.supportStyle, tree)) out["support_style"] = "default"
        }
        if (support != SupportChoice.OFF && p.supportSpacing != null && p.supportSpacing < ProfileBasics.DENSE_SPACING) {
            out["support_base_pattern_spacing"] = ProfileBasics.SPARSE_SPACING
        }
        if (support != SupportChoice.OFF && buildPlateOnly(p) != p.buildPlateOnly) {
            out["support_on_build_plate_only"] = if (buildPlateOnly(p)) "1" else "0"
        }
        if (printByObject(p) != p.printByObject) {
            out["print_sequence"] = if (printByObject(p)) ProfileBasics.BY_OBJECT else ProfileBasics.BY_LAYER
        }
        return out
    }

    fun isChanged(p: ProfileBasics) = overrides(p) != QuickSettings().overrides(p)

    fun wallThickness(p: ProfileBasics): Double {
        val n = walls(p)
        return if (n <= 0) 0.0 else p.outerWallWidth + (n - 1) * p.innerWallWidth
    }

    fun summary(p: ProfileBasics): String {
        val walls = walls(p)
        return Texts.of(
            R.string.settings_summary, mm(layerHeight(p)), Texts.plural(R.plurals.walls, walls, walls), support(p).describe(buildPlateOnly(p)),
        )
    }

    companion object {
        const val MIN_WALLS = 1
        const val MAX_WALLS = 10
        private val STANDARD_LAYERS = listOf(0.08, 0.12, 0.16, 0.2, 0.24, 0.28, 0.32, 0.36, 0.4, 0.48)

        fun layerChoices(p: ProfileBasics): List<Double> =
            (STANDARD_LAYERS.filter { it >= p.minLayerHeight - EPS && it <= p.maxLayerHeight + EPS } + p.layerHeight)
                .sorted()
                .fold(mutableListOf<Double>()) { acc, v -> if (acc.isEmpty() || !same(acc.last(), v)) acc += v; acc }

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
