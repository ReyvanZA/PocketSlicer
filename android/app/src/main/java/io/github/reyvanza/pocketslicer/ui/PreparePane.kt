package io.github.reyvanza.pocketslicer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/**
 * Prepare in one column: the 3D scene, its controls, the status of an import and the model card.
 *
 * The scene takes the height the others leave. The opened card gives way first (its details
 * scroll), so that the scene does not shrink to nothing under the many controls of the G-code. In a
 * very low window, such as half a split screen, the controls scroll, so that the status and the
 * card stay in reach.
 */
@Composable
fun PreparePane(
    modifier: Modifier,
    scene: @Composable () -> Unit,
    controls: @Composable () -> Unit,
    status: @Composable () -> Unit,
    card: @Composable () -> Unit,
) {
    val scrolling: @Composable () -> Unit = { Column(Modifier.verticalScroll(rememberScrollState())) { controls() } }
    Layout(contents = listOf(scene, scrolling, status, card), modifier = modifier) { (scenes, controlParts, statusParts, cards), constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        fun Measurable.upTo(max: Int): Placeable = measure(Constraints(minWidth = width, maxWidth = width, maxHeight = max))

        val cardMin = if (cards.isEmpty()) 0 else CARD_MIN.roundToPx()
        val shownStatus = statusParts.map { it.upTo(height) }
        val statusHeight = shownStatus.sumOf { it.height }
        val shownControls = controlParts.map { it.upTo(PaneHeights.controlsMax(height, statusHeight, cardMin)) }
        val taken = statusHeight + shownControls.sumOf { it.height }
        val cardMax = PaneHeights.cardMax(height, taken, SCENE_MIN.roundToPx(), cardMin)
        val shownCard = cards.map { it.upTo(cardMax) }
        val left = (height - taken - shownCard.sumOf { it.height }).coerceAtLeast(0)
        val shownScene = scenes.map { it.measure(Constraints.fixed(width, left)) }
        layout(width, height) {
            shownScene.forEach { it.place(0, 0) }
            var y = left
            for (part in shownControls + shownStatus + shownCard) {
                part.place(0, y)
                y += part.height
            }
        }
    }
}

object PaneHeights {
    /** The most the scene's controls may take: what leaves the card [cardMin] under the status. */
    fun controlsMax(pane: Int, status: Int, cardMin: Int): Int = (pane - status - cardMin).coerceAtLeast(0)

    /** The most the model card may take: what leaves the scene [sceneMin], but [cardMin] where there is so little. */
    fun cardMax(pane: Int, others: Int, sceneMin: Int, cardMin: Int): Int {
        val room = (pane - others).coerceAtLeast(0)
        return maxOf(room - sceneMin, minOf(cardMin, room))
    }
}

private val SCENE_MIN = 140.dp

/** The closed card, and a few lines of its details. */
private val CARD_MIN = 130.dp
