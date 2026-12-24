package io.github.reyvanza.pocketslicer.preview

/** Colours of the 3D view's background, bed and labels (RGB, 0 to 1), for the light and the dark theme. */
class PreviewPalette(
    val background: FloatArray,
    val bedFill: FloatArray,
    val grid: FloatArray,
    val outline: FloatArray,
    val label: FloatArray,
) {
    companion object {
        fun of(dark: Boolean): PreviewPalette = if (dark) DARK else LIGHT

        val LIGHT = PreviewPalette(
            background = floatArrayOf(0.96f, 0.96f, 0.97f),
            bedFill = floatArrayOf(0.86f, 0.87f, 0.89f),
            grid = floatArrayOf(0.72f, 0.74f, 0.77f),
            outline = floatArrayOf(0.45f, 0.47f, 0.5f),
            label = floatArrayOf(0.3f, 0.33f, 0.38f),
        )
        val DARK = PreviewPalette(
            background = floatArrayOf(0.09f, 0.10f, 0.11f),
            bedFill = floatArrayOf(0.17f, 0.18f, 0.20f),
            grid = floatArrayOf(0.27f, 0.29f, 0.32f),
            outline = floatArrayOf(0.52f, 0.54f, 0.58f),
            label = floatArrayOf(0.72f, 0.74f, 0.78f),
        )
    }
}
