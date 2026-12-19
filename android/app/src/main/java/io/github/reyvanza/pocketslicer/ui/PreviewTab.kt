package io.github.reyvanza.pocketslicer.ui

import android.opengl.GLSurfaceView
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.preview.GcodePreview
import io.github.reyvanza.pocketslicer.preview.OrbitCamera
import io.github.reyvanza.pocketslicer.preview.PlatePreview
import io.github.reyvanza.pocketslicer.preview.PreviewRenderer
import io.github.reyvanza.pocketslicer.preview.ToolpathView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** What the 3D view has to show. */
sealed interface PreviewLoad {
    data object Waiting : PreviewLoad
    data class Ready(val plate: PlatePreview) : PreviewLoad
    data class TooLarge(val triangles: Long) : PreviewLoad
    data class Failed(val error: String) : PreviewLoad

    companion object {
        /** Reads [file]; never throws (other than cancellation). */
        fun read(file: File): PreviewLoad = try {
            // The box is worked out here, off the main thread: it reads every vertex.
            Ready(PlatePreview.read(file).also { it.frameBox })
        } catch (e: PlatePreview.TooLargeException) {
            TooLarge(e.triangles)
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            Failed("not enough memory")
        } catch (e: Exception) {
            Failed(e.message ?: e.javaClass.simpleName)
        }
    }
}

/** What the G-code view has to show. */
sealed interface ToolpathLoad {
    data object Waiting : ToolpathLoad
    data class Ready(val gcode: GcodePreview) : ToolpathLoad
    data class TooLarge(val segments: Long) : ToolpathLoad
    data class Failed(val error: String) : ToolpathLoad

    companion object {
        /** Reads [file]; never throws (other than cancellation). */
        fun read(file: File): ToolpathLoad = try {
            Ready(GcodePreview.read(file).also { it.frameBox })
        } catch (e: GcodePreview.TooLargeException) {
            TooLarge(e.segments)
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            Failed("not enough memory")
        } catch (e: Exception) {
            Failed(e.message ?: e.javaClass.simpleName)
        }
    }
}

/** One slice's G-code: a re-slice can write a file of the same name, so the slice counts too. */
data class SlicedGcode(val file: File, val sliceId: Long)

/**
 * Keeps the newest slice's toolpaths, so the 3D view does not read the file
 * again each time it opens. Holds one G-code at most. The lock is held only
 * briefly: reading runs outside it, so the main thread never waits for a read.
 */
class ToolpathCache {
    private var key: SlicedGcode? = null
    private var load: ToolpathLoad? = null
    /** The G-code being read, or wanted; a read for another one is not kept. */
    private var wanted: SlicedGcode? = null

    /** The toolpaths of [gcode], read now unless they were read before. Call off the main thread. */
    fun get(gcode: SlicedGcode): ToolpathLoad {
        synchronized(this) {
            if (key == gcode) load?.let { return it }
            // The old toolpaths go first: two large ones need not fit in memory at once.
            key = null; load = null
            wanted = gcode
        }
        val read = ToolpathLoad.read(gcode.file)
        synchronized(this) {
            if (wanted == gcode) { key = gcode; load = read }
        }
        return read
    }

    /** Forgets everything but [gcode]'s toolpaths (null: forgets everything). */
    fun keepOnly(gcode: SlicedGcode?) = synchronized(this) {
        if (key != gcode) { key = null; load = null }
        if (wanted != gcode) wanted = null
    }
}

/** What the 3D view tab shows: the plate before slicing, or the sliced G-code. */
enum class PreviewMode { MODEL, GCODE }

/**
 * The 3D view tab: the selected plate as the next slice will use it (plate,
 * lay flat, scale, centring), on the printer's bed. After a slice it can show
 * the G-code instead, layer by layer, coloured by feature. Drag to turn, pinch
 * to zoom, two fingers to move.
 */
@Composable
fun PreviewTab(state: UiState, modifier: Modifier = Modifier, toolpathCache: ToolpathCache = remember { ToolpathCache() }) {
    if (state.model == null) {
        Box(modifier.padding(16.dp)) { Text(stringResource(R.string.preview_no_model)) }
        return
    }
    val gcode = (state.phase as? Phase.Sliced)?.let { SlicedGcode(it.gcode, it.sliceId) }
    // A fresh slice opens on its G-code.
    var mode by remember(gcode) { mutableStateOf(if (gcode != null) PreviewMode.GCODE else PreviewMode.MODEL) }
    if (gcode == null) mode = PreviewMode.MODEL
    // The last plate stays on screen while a newer one is read. No file means a
    // new model, or a view that could not be made: the old plate is not shown then.
    val load by produceState<PreviewLoad>(PreviewLoad.Waiting, state.preview) {
        val file = state.preview
        value = if (file == null) PreviewLoad.Waiting else withContext(Dispatchers.IO) { PreviewLoad.read(file) }
    }
    val toolpathLoad by produceState<ToolpathLoad>(ToolpathLoad.Waiting, gcode, mode) {
        // Waiting first, so the old toolpaths are let go before the new ones are read.
        value = ToolpathLoad.Waiting
        if (gcode != null && mode == PreviewMode.GCODE) value = withContext(Dispatchers.IO) { toolpathCache.get(gcode) }
    }
    val toolpaths = (toolpathLoad as? ToolpathLoad.Ready)?.gcode
    // The layer shown: the top one for a new G-code.
    // Kept per G-code, not per loaded toolpaths: switching to the model view and back keeps the place.
    var chosenLayer by remember(gcode) { mutableStateOf<Float?>(null) }
    var onlyThisLayer by remember(gcode) { mutableStateOf(false) }
    val layerCount = toolpaths?.layerCount ?: 1
    val lastLayer = LayerChoice.position(chosenLayer, layerCount)
    val shownLayer = LayerChoice.shown(chosenLayer, layerCount)

    Column(modifier) {
        if (state.inspecting && mode == PreviewMode.MODEL) LinearProgressIndicator(Modifier.fillMaxWidth())
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val l = load
            val t = toolpathLoad
            when {
                mode == PreviewMode.GCODE -> when (t) {
                    is ToolpathLoad.Ready -> SceneView(
                        plate = (l as? PreviewLoad.Ready)?.plate,
                        toolpaths = ToolpathView(t.gcode, if (onlyThisLayer) shownLayer else 0, shownLayer),
                        resetKey = state.model,
                    )
                    is ToolpathLoad.TooLarge -> Message(stringResource(R.string.toolpaths_too_large, LargeModel.count(t.segments)))
                    is ToolpathLoad.Failed -> Message(stringResource(R.string.toolpaths_failed, t.error))
                    ToolpathLoad.Waiting -> Waiting(stringResource(R.string.toolpaths_waiting))
                }
                state.previewError != null && state.preview == null ->
                    Message(stringResource(R.string.preview_failed, state.previewError))
                l is PreviewLoad.Ready -> SceneView(plate = l.plate, toolpaths = null, resetKey = state.model)
                l is PreviewLoad.TooLarge -> Message(stringResource(R.string.preview_too_large, LargeModel.count(l.triangles)))
                l is PreviewLoad.Failed -> Message(stringResource(R.string.preview_failed, l.error))
                else -> Waiting(stringResource(R.string.preview_waiting))
            }
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (gcode != null) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().testTag("previewMode")) {
                    PreviewMode.entries.forEachIndexed { i, m ->
                        SegmentedButton(
                            selected = mode == m,
                            onClick = { mode = m },
                            shape = SegmentedButtonDefaults.itemShape(i, PreviewMode.entries.size),
                            modifier = Modifier.testTag(if (m == PreviewMode.MODEL) "previewModeModel" else "previewModeGcode"),
                        ) {
                            Text(stringResource(if (m == PreviewMode.MODEL) R.string.preview_mode_model else R.string.preview_mode_gcode))
                        }
                    }
                }
            }
            if (mode == PreviewMode.GCODE && toolpaths != null) {
                LayerControls(
                    gcode = toolpaths,
                    layer = shownLayer,
                    position = lastLayer,
                    onPosition = { chosenLayer = it },
                    onlyThisLayer = onlyThisLayer,
                    onOnlyThisLayer = { onlyThisLayer = it },
                )
            } else if (mode == PreviewMode.MODEL) {
                val plates = state.inspection?.info?.plates.orEmpty()
                val plateName = plates.getOrNull(state.plate)?.name?.ifEmpty { null }
                    ?: if (plates.size > 1) stringResource(R.string.plate_name, state.plate + 1) else state.model.displayName
                Text(stringResource(R.string.preview_caption, plateName), style = MaterialTheme.typography.bodyMedium)
                val ready = load as? PreviewLoad.Ready
                if (ready != null && ready.plate.bed.isNotEmpty() && ready.plate.meshes.any { !it.fits }) {
                    Text(stringResource(R.string.preview_not_fitting), color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(stringResource(R.string.preview_hint), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** The layer slider, "only this layer" and the colour key. */
@Composable
private fun LayerControls(
    gcode: GcodePreview,
    layer: Int,
    position: Float,
    onPosition: (Float) -> Unit,
    onlyThisLayer: Boolean,
    onOnlyThisLayer: (Boolean) -> Unit,
) {
    val count = gcode.layerCount
    if (count == 0) {
        Text(stringResource(R.string.toolpaths_empty), style = MaterialTheme.typography.bodyMedium)
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.toolpaths_layer, layer + 1, count, Format.layerHeight(gcode.layerZ[layer])),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).testTag("layerLabel"),
        )
        Checkbox(checked = onlyThisLayer, onCheckedChange = onOnlyThisLayer, modifier = Modifier.testTag("onlyThisLayer"))
        Text(stringResource(R.string.toolpaths_only_this_layer), style = MaterialTheme.typography.bodySmall)
    }
    if (count > 1) {
        Slider(
            value = position.coerceIn(0f, (count - 1).toFloat()),
            onValueChange = onPosition,
            valueRange = 0f..(count - 1).toFloat(),
            modifier = Modifier.fillMaxWidth().testTag("layerSlider"),
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.testTag("toolpathLegend")) {
        for (role in gcode.roles) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(Color(0xFF000000.toInt() or role.rgb)))
                Text(roleName(role), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 4.dp))
            }
        }
    }
}

@Composable
private fun roleName(role: GcodePreview.Role): String = stringResource(
    when (role) {
        GcodePreview.Role.OUTER_WALL -> R.string.role_outer_wall
        GcodePreview.Role.INNER_WALL -> R.string.role_inner_wall
        GcodePreview.Role.OVERHANG_WALL -> R.string.role_overhang_wall
        GcodePreview.Role.SPARSE_INFILL -> R.string.role_sparse_infill
        GcodePreview.Role.INTERNAL_SOLID_INFILL -> R.string.role_internal_solid_infill
        GcodePreview.Role.TOP_SURFACE -> R.string.role_top_surface
        GcodePreview.Role.BOTTOM_SURFACE -> R.string.role_bottom_surface
        GcodePreview.Role.BRIDGE -> R.string.role_bridge
        GcodePreview.Role.INTERNAL_BRIDGE -> R.string.role_internal_bridge
        GcodePreview.Role.GAP_INFILL -> R.string.role_gap_infill
        GcodePreview.Role.IRONING -> R.string.role_ironing
        GcodePreview.Role.SKIRT -> R.string.role_skirt
        GcodePreview.Role.BRIM -> R.string.role_brim
        GcodePreview.Role.SUPPORT -> R.string.role_support
        GcodePreview.Role.SUPPORT_INTERFACE -> R.string.role_support_interface
        GcodePreview.Role.SUPPORT_TRANSITION -> R.string.role_support_transition
        GcodePreview.Role.PRIME_TOWER -> R.string.role_prime_tower
        GcodePreview.Role.CUSTOM -> R.string.role_custom
        GcodePreview.Role.OTHER -> R.string.role_other
    },
)

@Composable
private fun Waiting(text: String) {
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Text(text, Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
private fun Message(text: String) {
    Text(text, Modifier.padding(16.dp).testTag("previewMessage"), color = MaterialTheme.colorScheme.error)
}

/**
 * The OpenGL view of [plate], or of [toolpaths] when set, with its touch
 * controls. A new [resetKey] (another model) frames it afresh.
 */
@Composable
private fun SceneView(plate: PlatePreview?, toolpaths: ToolpathView?, resetKey: Any?) {
    val renderer = remember { PreviewRenderer() }
    val frameBox = toolpaths?.gcode?.frameBox ?: plate!!.frameBox
    val lineWidth = with(LocalDensity.current) { TOOLPATH_LINE_WIDTH.toPx() }
    var view by remember { mutableStateOf<GLSurfaceView?>(null) }
    var aspect by remember { mutableFloatStateOf(1f) }
    var width by remember { mutableFloatStateOf(1f) }
    var height by remember { mutableFloatStateOf(1f) }
    val radius = if (toolpaths != null) PreviewRenderer.sceneRadius(toolpaths.gcode) else PreviewRenderer.sceneRadius(plate!!)
    var camera by remember(resetKey) { mutableStateOf<OrbitCamera?>(null) }
    val shown = camera ?: OrbitCamera.framing(frameBox, aspect)

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, view) {
        val v = view
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> v?.onPause()
                Lifecycle.Event.ON_RESUME -> v?.onResume()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { context ->
                GLSurfaceView(context).apply {
                    setEGLContextClientVersion(3)
                    setEGLConfigChooser(8, 8, 8, 8, 16, 0)
                    preserveEGLContextOnPause = true
                    setRenderer(renderer)
                    renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                    view = this
                }
            },
            update = { v ->
                renderer.plate = plate
                renderer.toolpaths = toolpaths
                renderer.lineWidth = lineWidth
                renderer.camera = shown
                v.requestRender()
            },
            onRelease = { view = null },
            modifier = Modifier.fillMaxSize().testTag("previewView"),
        )
        // On top of the GL view, which would otherwise take the touches.
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged {
                    width = it.width.toFloat().coerceAtLeast(1f)
                    height = it.height.toFloat().coerceAtLeast(1f)
                    aspect = width / height
                }
                // Restarted for a new plate or model, so it uses their camera and limits.
                .pointerInput(resetKey, plate, toolpaths?.gcode) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            val current = camera ?: OrbitCamera.framing(frameBox, aspect)
                            camera = when {
                                pressed.size >= 2 -> {
                                    val pan = event.calculatePan()
                                    current.zoom(event.calculateZoom(), radius * MIN_ZOOM, radius * MAX_ZOOM)
                                        .pan(pan.x, pan.y, height)
                                }
                                pressed.size == 1 -> {
                                    val d = pressed[0].positionChange()
                                    current.rotate(d.x, d.y, width)
                                }
                                else -> current
                            }
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    }
                },
        )
        Row(Modifier.align(Alignment.TopEnd)) {
            TextButton(onClick = { camera = null }, modifier = Modifier.testTag("previewReset")) {
                Text(stringResource(R.string.preview_reset))
            }
        }
    }
}

private val TOOLPATH_LINE_WIDTH = 1.5.dp
private const val MIN_ZOOM = 0.05f
private const val MAX_ZOOM = 10f

/** Which layer the G-code view shows: the one the user picked, or the top one while none is picked. No Android types. */
object LayerChoice {
    /** The slider's position: [chosen], or the top layer. */
    fun position(chosen: Float?, layerCount: Int): Float {
        val top = (layerCount - 1).coerceAtLeast(0).toFloat()
        return chosen?.coerceIn(0f, top) ?: top
    }

    /** The layer index shown, within the G-code's layers. */
    fun shown(chosen: Float?, layerCount: Int): Int = position(chosen, layerCount).roundToInt().coerceIn(0, (layerCount - 1).coerceAtLeast(0))
}
