package io.github.reyvanza.pocketslicer.ui

/**
 * How the three destinations are laid out in a window of a given size.
 *
 * A narrow window (a phone held upright, a narrow split screen) keeps the bottom bar and one
 * column. From 600 dp wide (a tablet, an unfolded foldable, a phone on its side) the bar becomes a
 * rail on the left and each destination shows two panes, with the pinned button in the right one.
 */
data class WindowLayout(
    /** A rail on the left and two panes, instead of the bottom bar and one column. */
    val wide: Boolean,
    /** There is room to show the G-code preview under the slice result, in the right pane of Slice. */
    val previewBesideResult: Boolean,
) {
    /**
     * How far above the bottom a short message is shown, so that it does not cover the pinned button and
     * take its taps. The bottom bar of the narrow layout holds the button, and messages stay above that bar already.
     */
    fun messageLiftDp(pinnedShown: Boolean, pinnedHeightDp: Float): Float =
        if (wide && pinnedShown && pinnedHeightDp.isFinite()) pinnedHeightDp.coerceAtLeast(0f) else 0f

    companion object {
        const val WIDE_FROM_DP = 600f

        /**
         * Under this height the right pane of Slice holds the result only, with its Preview button; the
         * preview stays on Prepare. At this height the system's bars, the result's share, the pinned
         * button and the layer controls leave the scene about 150 dp.
         */
        const val TALL_FROM_DP = 700f

        /** The most of the right pane's height the progress and the result take above the G-code preview. */
        const val RESULT_SHARE = 0.35f

        val PHONE = WindowLayout(wide = false, previewBesideResult = false)

        /** The width of Material's navigation rail. */
        const val RAIL_DP = 80f

        /** The right pane of Prepare is never narrower than its row of three tool buttons needs. */
        const val SIDE_PANE_MIN_DP = 280f

        /** Wider than this the model's details gain nothing, and the 3D view gets the rest. */
        const val SIDE_PANE_MAX_DP = 440f

        private const val SIDE_PANE_SHARE = 0.42f

        /**
         * How wide the right pane of Prepare is in a wide window of [widthDp]: a share of what the
         * rail leaves, kept between the two limits above.
         */
        fun sidePaneDp(widthDp: Float): Float {
            if (!widthDp.isFinite()) return SIDE_PANE_MIN_DP
            return ((widthDp - RAIL_DP) * SIDE_PANE_SHARE).coerceIn(SIDE_PANE_MIN_DP, SIDE_PANE_MAX_DP)
        }

        fun of(widthDp: Float, heightDp: Float): WindowLayout {
            val wide = widthDp.isFinite() && widthDp >= WIDE_FROM_DP
            return WindowLayout(wide, wide && heightDp.isFinite() && heightDp >= TALL_FROM_DP)
        }
    }
}
