package io.github.reyvanza.pocketslicer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/**
 * Prepare in one column: the 3D scene, its controls and the model card, from top to bottom.
 *
 * The scene takes the height the other two leave. The opened card gives way first (its details
 * scroll), so that the scene does not shrink to nothing under the many controls of the G-code.
 */
@Composable
fun PreparePane(modifier: Modifier, scene: @Composable () -> Unit, controls: @Composable () -> Unit, card: @Composable () -> Unit) {
    Layout(contents = listOf(scene, controls, card), modifier = modifier) { (scenes, controlParts, cards), constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val under = controlParts.map { it.measure(Constraints(minWidth = width, maxWidth = width, maxHeight = height)) }
        val underHeight = under.sumOf { it.height }
        val cardMax = PaneHeights.cardMax(height, underHeight, SCENE_MIN.roundToPx(), CARD_MIN.roundToPx())
        val card = cards.map { it.measure(Constraints(minWidth = width, maxWidth = width, maxHeight = cardMax)) }
        val left = (height - underHeight - card.sumOf { it.height }).coerceAtLeast(0)
        val top = scenes.map { it.measure(Constraints.fixed(width, left)) }
        layout(width, height) {
            top.forEach { it.place(0, 0) }
            var y = left
            for (part in under + card) {
                part.place(0, y)
                y += part.height
            }
        }
    }
}

object PaneHeights {
    /** The most the model card may take: what leaves the scene [sceneMin], but [cardMin] where there is so little. */
    fun cardMax(pane: Int, controls: Int, sceneMin: Int, cardMin: Int): Int {
        val room = (pane - controls).coerceAtLeast(0)
        return maxOf(room - sceneMin, minOf(cardMin, room))
    }
}

private val SCENE_MIN = 140.dp

/** The closed card, and a few lines of its details. */
private val CARD_MIN = 130.dp
