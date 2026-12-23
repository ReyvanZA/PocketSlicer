package io.github.reyvanza.pocketslicer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.reyvanza.pocketslicer.model.ImportedModel
import io.github.reyvanza.pocketslicer.preview.OrbitCamera

/**
 * What the user chose in the 3D view: model or G-code, the layer, the tool and the camera.
 *
 * It is kept outside the view so that it survives a rotation, which rebuilds the screen and can
 * move the view to another pane, and so that the views of two destinations show the same thing.
 * Each choice belongs to a model or to one slice of it and is forgotten for the next one, without
 * anything having to reset it: a choice made for another model or slice simply does not count.
 */
@Stable
class PreviewViewState internal constructor(saved: List<Any?> = emptyList()) {
    private class Choice<T>(val owner: String?, val value: T)

    private var modeChoice by mutableStateOf<Choice<PreviewMode>?>(null)
    private var layerChoice by mutableStateOf<Choice<Float>?>(null)
    private var onlyLayerChoice by mutableStateOf<Choice<Boolean>?>(null)
    private var travelChoice by mutableStateOf<Choice<Boolean>?>(null)
    private var toolChoice by mutableStateOf<Choice<ViewTool>?>(null)
    private var modelCamera by mutableStateOf<Choice<OrbitCamera>?>(null)
    private var gcodeCamera by mutableStateOf<Choice<OrbitCamera>?>(null)

    init {
        if (saved.size == SAVED_SIZE) {
            modeChoice = choice(saved[0], PreviewMode.entries.firstOrNull { it.name == saved[1] })
            layerChoice = choice(saved[2], (saved[3] as? Float)?.takeIf { it.isFinite() && it >= 0f })
            onlyLayerChoice = choice(saved[4], saved[5] as? Boolean)
            toolChoice = choice(saved[6], ViewTool.entries.firstOrNull { it.name == saved[7] })
            modelCamera = choice(saved[8], camera(saved[9]))
            gcodeCamera = choice(saved[10], camera(saved[11]))
            travelChoice = choice(saved[12], saved[13] as? Boolean)
        }
    }

    /** G-code is shown after a slice until the user picks the model again; without a slice, always the model. */
    fun mode(slice: String?): PreviewMode =
        if (slice == null) PreviewMode.MODEL else modeChoice?.takeIf { it.owner == slice }?.value ?: PreviewMode.GCODE

    fun setMode(slice: String?, mode: PreviewMode) {
        modeChoice = Choice(slice, mode)
    }

    /** The layer the slider stands on, or null for the top layer. */
    fun layer(slice: String?): Float? = layerChoice?.takeIf { slice != null && it.owner == slice }?.value

    fun setLayer(slice: String?, position: Float) {
        layerChoice = Choice(slice, position)
    }

    fun onlyThisLayer(slice: String?): Boolean = onlyLayerChoice?.takeIf { slice != null && it.owner == slice }?.value ?: false

    fun setOnlyThisLayer(slice: String?, only: Boolean) {
        onlyLayerChoice = Choice(slice, only)
    }

    fun showTravel(slice: String?): Boolean = travelChoice?.takeIf { slice != null && it.owner == slice }?.value ?: false

    fun setShowTravel(slice: String?, show: Boolean) {
        travelChoice = Choice(slice, show)
    }

    fun tool(model: String?): ViewTool = toolChoice?.takeIf { it.owner == model }?.value ?: ViewTool.DEFAULT

    fun setTool(model: String?, tool: ViewTool) {
        toolChoice = Choice(model, tool)
    }

    /** The camera the user set for this model in one of the two scenes, or null to frame the scene. */
    fun camera(model: String?, scene: PreviewMode): OrbitCamera? =
        (if (scene == PreviewMode.GCODE) gcodeCamera else modelCamera)?.takeIf { it.owner == model }?.value

    fun setCamera(model: String?, scene: PreviewMode, camera: OrbitCamera?) {
        val choice = camera?.let { Choice(model, it) }
        if (scene == PreviewMode.GCODE) gcodeCamera = choice else modelCamera = choice
    }

    internal fun save(): List<Any?> = listOf(
        modeChoice?.owner, modeChoice?.value?.name,
        layerChoice?.owner, layerChoice?.value,
        onlyLayerChoice?.owner, onlyLayerChoice?.value,
        toolChoice?.owner, toolChoice?.value?.name,
        modelCamera?.owner, modelCamera?.value?.let(::numbers),
        gcodeCamera?.owner, gcodeCamera?.value?.let(::numbers),
        travelChoice?.owner, travelChoice?.value,
    )

    companion object {
        private const val SAVED_SIZE = 14

        val Saver: Saver<PreviewViewState, Any> = listSaver(save = { it.save() }, restore = { PreviewViewState(it) })

        fun modelKey(model: ImportedModel?): String? = model?.let { "${it.type.name}|${it.sizeBytes}|${it.displayName}" }

        fun sliceKey(gcode: SlicedGcode?): String? = gcode?.let { "${it.sliceId}|${it.file.path}" }

        private fun <T> choice(owner: Any?, value: T?): Choice<T>? =
            if (value == null || (owner != null && owner !is String)) null else Choice(owner as String?, value)

        private fun numbers(c: OrbitCamera): ArrayList<Float> = arrayListOf(c.targetX, c.targetY, c.targetZ, c.yaw, c.pitch, c.distance)

        private fun camera(saved: Any?): OrbitCamera? {
            val n = (saved as? List<*>)?.map { (it as? Float)?.takeIf { f -> f.isFinite() } ?: return null } ?: return null
            if (n.size != 6 || n[5] <= 0f) return null
            return OrbitCamera(n[0], n[1], n[2], n[3], n[4], n[5])
        }
    }
}

@Composable
fun rememberPreviewViewState(): PreviewViewState = rememberSaveable(saver = PreviewViewState.Saver) { PreviewViewState() }
