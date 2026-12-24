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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.isSystemInDarkTheme
import io.github.reyvanza.pocketslicer.preview.PreviewPalette
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.engine.ModelEdit
import io.github.reyvanza.pocketslicer.preview.AutoOrient
import io.github.reyvanza.pocketslicer.preview.CopySelection
import io.github.reyvanza.pocketslicer.preview.FacePicker
import io.github.reyvanza.pocketslicer.preview.GcodePreview
import io.github.reyvanza.pocketslicer.preview.OrbitCamera
import io.github.reyvanza.pocketslicer.preview.PlatePreview
import io.github.reyvanza.pocketslicer.preview.PreviewRenderer
import io.github.reyvanza.pocketslicer.preview.ToolpathView
import io.github.reyvanza.pocketslicer.preview.ViewEdits
import io.github.reyvanza.pocketslicer.text.Texts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

sealed interface PreviewLoad {
    data object Waiting : PreviewLoad
    data class Ready(val plate: PlatePreview) : PreviewLoad
    data class TooLarge(val triangles: Long) : PreviewLoad
    data class Failed(val error: String) : PreviewLoad

    companion object {
        fun read(file: File): PreviewLoad = try {
            Ready(PlatePreview.read(file).also { it.frameBox })
        } catch (e: PlatePreview.TooLargeException) {
            TooLarge(e.triangles)
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            Failed(Texts.of(R.string.preview_no_memory))
        } catch (e: Exception) {
            Failed(e.message ?: e.javaClass.simpleName)
        }
    }
}

sealed interface ToolpathLoad {
    data object Waiting : ToolpathLoad
    data class Ready(val gcode: GcodePreview) : ToolpathLoad
    data class TooLarge(val segments: Long) : ToolpathLoad
    data class Failed(val error: String) : ToolpathLoad

    companion object {
        fun read(file: File): ToolpathLoad = try {
            Ready(GcodePreview.read(file).also { it.frameBox })
        } catch (e: GcodePreview.TooLargeException) {
            TooLarge(e.segments)
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            Failed(Texts.of(R.string.preview_no_memory))
        } catch (e: Exception) {
            Failed(e.message ?: e.javaClass.simpleName)
        }
    }
}

data class SlicedGcode(val file: File, val sliceId: Long)

class ToolpathCache {
    private var key: SlicedGcode? = null
    private var load: ToolpathLoad? = null
    private var wanted: SlicedGcode? = null

    fun get(gcode: SlicedGcode): ToolpathLoad {
        synchronized(this) {
            if (key == gcode) load?.let { return it }
            key = null; load = null
            wanted = gcode
        }
        val read = ToolpathLoad.read(gcode.file)
        synchronized(this) {
            if (wanted == gcode) { key = gcode; load = read }
        }
        return read
    }

    fun keepOnly(gcode: SlicedGcode?) = synchronized(this) {
        if (key != gcode) { key = null; load = null }
        if (wanted != gcode) wanted = null
    }
}

enum class ViewTool {
    LOOK, LAY_FACE, MOVE;

    companion object {
        val DEFAULT = LOOK
    }
}

class ModelEditActions(
    val onEdit: (ModelEdit) -> Boolean,
    val onUndo: () -> Unit,
    val onResetEdits: () -> Unit,
    val onSelect: (CopyRef?) -> Unit,
) {
    companion object {
        val None = ModelEditActions({ false }, {}, {}, {})
    }
}

enum class PreviewMode { MODEL, GCODE }

/** Where the 3D scene and the controls that belong to it go. The scene takes the modifier it is given. */
typealias PreviewArrangement = @Composable (scene: @Composable (Modifier) -> Unit, controls: @Composable () -> Unit) -> Unit

/**
 * The 3D view of the model or of the sliced G-code, with its controls.
 *
 * [watchOnly] is the view beside a slice's result: the G-code once there is one and the model
 * until then, with nothing to edit and no switch between the two.
 * [arrange] places the scene and the controls; without it the controls sit under the scene.
 */
@Composable
fun PreviewTab(
    state: UiState,
    modifier: Modifier = Modifier,
    toolpathCache: ToolpathCache = remember { ToolpathCache() },
    actions: ModelEditActions = ModelEditActions.None,
    view: PreviewViewState = rememberPreviewViewState(),
    watchOnly: Boolean = false,
    arrange: PreviewArrangement = { scene, controls ->
        Column(modifier) {
            scene(Modifier.weight(1f).fillMaxWidth())
            controls()
        }
    },
) {
    if (state.model == null) {
        arrange({ m -> Box(m.padding(16.dp)) { Text(stringResource(R.string.preview_no_model)) } }, {})
        return
    }
    val gcode = (state.phase as? Phase.Sliced)?.let { SlicedGcode(it.gcode, it.sliceId) }
    val modelKey = PreviewViewState.modelKey(state.model)
    val sliceKey = PreviewViewState.sliceKey(gcode)
    val mode = when {
        !watchOnly -> view.mode(sliceKey)
        gcode != null -> PreviewMode.GCODE
        else -> PreviewMode.MODEL
    }
    val load by produceState<PreviewLoad>(PreviewLoad.Waiting, state.preview) {
        val file = state.preview
        value = if (file == null) PreviewLoad.Waiting else withContext(Dispatchers.IO) { PreviewLoad.read(file) }
    }
    val toolpathLoad by produceState<ToolpathLoad>(ToolpathLoad.Waiting, gcode, mode) {
        value = ToolpathLoad.Waiting
        if (gcode != null && mode == PreviewMode.GCODE) value = withContext(Dispatchers.IO) { toolpathCache.get(gcode) }
    }
    val toolpaths = (toolpathLoad as? ToolpathLoad.Ready)?.gcode
    val chosenLayer = view.layer(sliceKey)
    val onlyThisLayer = view.onlyThisLayer(sliceKey)
    val showTravel = view.showTravel(sliceKey)
    val layerCount = toolpaths?.layerCount ?: 1
    val tool = if (watchOnly) ViewTool.LOOK else view.tool(modelKey)
    val editable = !watchOnly && !state.inspecting && state.phase !is Phase.Slicing && state.phase !is Phase.Importing
    val lastLayer = LayerChoice.position(chosenLayer, layerCount)
    val shownLayer = LayerChoice.shown(chosenLayer, layerCount)

    val scene: @Composable (Modifier) -> Unit = { sceneModifier ->
        Column(sceneModifier) {
            if (state.inspecting && mode == PreviewMode.MODEL) LinearProgressIndicator(Modifier.fillMaxWidth())
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val l = load
                val t = toolpathLoad
                when {
                    mode == PreviewMode.GCODE -> when (t) {
                        is ToolpathLoad.Ready -> SceneView(
                            plate = (l as? PreviewLoad.Ready)?.plate,
                            toolpaths = ToolpathView(t.gcode, if (onlyThisLayer) shownLayer else 0, shownLayer, showTravel),
                            resetKey = state.model,
                            camera = { view.camera(modelKey, PreviewMode.GCODE) },
                            onCamera = { view.setCamera(modelKey, PreviewMode.GCODE, it) },
                        )
                        is ToolpathLoad.TooLarge -> Message(stringResource(R.string.toolpaths_too_large, LargeModel.count(t.segments)))
                        is ToolpathLoad.Failed -> Message(stringResource(R.string.toolpaths_failed, t.error))
                        ToolpathLoad.Waiting -> Waiting(stringResource(R.string.toolpaths_waiting))
                    }
                    state.previewError != null && state.preview == null ->
                        Message(stringResource(R.string.preview_failed, state.previewError))
                    l is PreviewLoad.Ready -> SceneView(
                        plate = l.plate,
                        toolpaths = null,
                        resetKey = state.model,
                        camera = { view.camera(modelKey, PreviewMode.MODEL) },
                        onCamera = { view.setCamera(modelKey, PreviewMode.MODEL, it) },
                        tool = tool,
                        editable = editable,
                        selected = if (watchOnly) null else state.selectedCopy,
                        actions = if (watchOnly) ModelEditActions.None else actions,
                    )
                    l is PreviewLoad.TooLarge -> Message(stringResource(R.string.preview_too_large, LargeModel.count(l.triangles)))
                    l is PreviewLoad.Failed -> Message(stringResource(R.string.preview_failed, l.error))
                    else -> Waiting(stringResource(R.string.preview_waiting))
                }
            }
        }
    }
    val controls: @Composable () -> Unit = {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (gcode != null && !watchOnly) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().testTag("previewMode")) {
                    PreviewMode.entries.forEachIndexed { i, m ->
                        SegmentedButton(
                            selected = mode == m,
                            onClick = { view.setMode(sliceKey, m) },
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
                    onPosition = { view.setLayer(sliceKey, it) },
                    onlyThisLayer = onlyThisLayer,
                    onOnlyThisLayer = { view.setOnlyThisLayer(sliceKey, it) },
                    showTravel = showTravel,
                    onShowTravel = { view.setShowTravel(sliceKey, it) },
                )
            } else if (mode == PreviewMode.MODEL) {
                val plates = state.inspection?.info?.plates.orEmpty()
                val plateName = plates.getOrNull(state.plate)?.name?.ifEmpty { null }
                    ?: if (plates.size > 1) stringResource(R.string.plate_name, state.plate + 1) else state.model.title
                Text(stringResource(R.string.preview_caption, plateName), style = MaterialTheme.typography.bodyMedium)
                val ready = load as? PreviewLoad.Ready
                if (ready != null && !watchOnly) EditControls(tool, { view.setTool(modelKey, it) }, state, editable, actions, ready.plate)
                if (ready != null && ready.plate.bed.isNotEmpty() && ready.plate.meshes.any { !it.fits }) {
                    Text(stringResource(R.string.preview_not_fitting), color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(stringResource(R.string.preview_hint), style = MaterialTheme.typography.bodySmall)
        }
    }
    arrange(scene, controls)
}

@Composable
private fun EditControls(tool: ViewTool, onTool: (ViewTool) -> Unit, state: UiState, editable: Boolean, actions: ModelEditActions, plate: PlatePreview) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().testTag("viewTools")) {
        ViewTool.entries.forEachIndexed { i, t ->
            SegmentedButton(
                selected = tool == t,
                onClick = { onTool(t) },
                shape = SegmentedButtonDefaults.itemShape(i, ViewTool.entries.size),
                modifier = Modifier.testTag("tool" + t.name),
            ) {
                Text(stringResource(when (t) { ViewTool.LOOK -> R.string.tool_look; ViewTool.LAY_FACE -> R.string.tool_lay_face; ViewTool.MOVE -> R.string.tool_move }))
            }
        }
    }
    Text(
        stringResource(when (tool) { ViewTool.LOOK -> R.string.tool_hint_look; ViewTool.LAY_FACE -> R.string.tool_hint_lay_face; ViewTool.MOVE -> R.string.tool_hint_move }),
        style = MaterialTheme.typography.bodySmall,
    )
    val target = state.selectedCopy ?: CopyRef(0, 0)
    var note by remember { mutableStateOf<AutoOrientNote?>(null) }
    var orienting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val editCount = state.edits.size
    LaunchedEffect(editCount) { if (note?.afterEdits != editCount) note = null }
    val currentEdits by rememberUpdatedState(editCount)
    val currentTarget by rememberUpdatedState(target)
    val onAutoOrient: () -> Unit = {
        orienting = true
        val startEdits = editCount
        val startTarget = target
        scope.launch {
            try {
                val out = withContext(Dispatchers.Default) { AutoOrient.suggest(plate, startTarget.objectIndex, startTarget.copy) }
                if (currentEdits != startEdits || currentTarget != startTarget) return@launch
                note = when (out) {
                    is AutoOrient.Outcome.Better -> {
                        val taken = actions.onEdit(AutoOrient.edit(startTarget.objectIndex, startTarget.copy, out.suggestion))
                        if (taken) AutoOrientNote.Turned(percent(out.suggestion.overhangNow), percent(out.suggestion.overhangAfter), startEdits + 1) else AutoOrientNote.Refused(startEdits)
                    }
                    AutoOrient.Outcome.AlreadyBest, AutoOrient.Outcome.Empty -> AutoOrientNote.AlreadyBest(startEdits)
                }
            } finally {
                orienting = false
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = { actions.onEdit(ModelEdit.Rotate(target.objectIndex, target.copy, TURN_STEP_DEGREES)); Unit }, enabled = editable, modifier = Modifier.testTag("turnLeft")) {
            Text(stringResource(R.string.tool_turn_left))
        }
        TextButton(onClick = { actions.onEdit(ModelEdit.Rotate(target.objectIndex, target.copy, -TURN_STEP_DEGREES)); Unit }, enabled = editable, modifier = Modifier.testTag("turnRight")) {
            Text(stringResource(R.string.tool_turn_right))
        }
        TextButton(onClick = onAutoOrient, enabled = editable && !orienting, modifier = Modifier.testTag("autoOrient")) {
            Text(stringResource(R.string.tool_auto_orient))
        }
        val here = state.inspection?.info?.objects.orEmpty()
        val total = here.sumOf { it.instances }
        val copiesOfTarget = here.getOrNull(target.objectIndex)?.instances ?: 0
        val single = state.model?.calibration != null
        TextButton(
            onClick = { actions.onEdit(ModelEdit.Duplicate(target.objectIndex, target.copy)); Unit },
            enabled = editable && !single && copiesOfTarget > 0 && total < ModelEdit.MAX_COPIES,
            modifier = Modifier.testTag("duplicateCopy"),
        ) { Text(stringResource(R.string.tool_duplicate)) }
        TextButton(
            onClick = { actions.onEdit(ModelEdit.Remove(target.objectIndex, target.copy)); Unit },
            enabled = editable && !single && copiesOfTarget > 1,
            modifier = Modifier.testTag("removeCopy"),
        ) { Text(stringResource(R.string.tool_remove_copy)) }
        TextButton(
            onClick = { actions.onEdit(ModelEdit.Arrange); Unit },
            enabled = editable && !single && total > 1,
            modifier = Modifier.testTag("arrangeCopies"),
        ) { Text(stringResource(R.string.tool_arrange)) }
        TextButton(onClick = actions.onUndo, enabled = editable && state.edits.isNotEmpty(), modifier = Modifier.testTag("undoEdit")) {
            Text(stringResource(R.string.tool_undo))
        }
        TextButton(onClick = actions.onResetEdits, enabled = editable && state.edits.size > 1, modifier = Modifier.testTag("resetEdits")) {
            Text(stringResource(R.string.tool_reset_edits))
        }
    }
    note?.let {
        Text(
            when (it) {
                is AutoOrientNote.Turned -> stringResource(R.string.auto_orient_done, it.before, it.after)
                is AutoOrientNote.AlreadyBest -> stringResource(R.string.auto_orient_best)
                is AutoOrientNote.Refused -> stringResource(R.string.auto_orient_refused)
            },
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("autoOrientNote"),
        )
    }
}

private sealed interface AutoOrientNote {
    val afterEdits: Int
    data class Turned(val before: Int, val after: Int, override val afterEdits: Int) : AutoOrientNote
    data class AlreadyBest(override val afterEdits: Int) : AutoOrientNote
    data class Refused(override val afterEdits: Int) : AutoOrientNote
}

private fun percent(share: Double): Int = Math.round(share * 100).toInt()

private const val TURN_STEP_DEGREES = 15.0

private class PickResult(val hit: FacePicker.Hit?)

@Composable
private fun LayerControls(
    gcode: GcodePreview,
    layer: Int,
    position: Float,
    onPosition: (Float) -> Unit,
    onlyThisLayer: Boolean,
    onOnlyThisLayer: (Boolean) -> Unit,
    showTravel: Boolean,
    onShowTravel: (Boolean) -> Unit,
) {
    val count = gcode.layerCount
    if (count == 0) {
        Text(stringResource(R.string.toolpaths_empty), style = MaterialTheme.typography.bodyMedium)
        return
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            stringResource(R.string.toolpaths_layer, layer + 1, count, Format.layerHeight(gcode.layerZ[layer])),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("layerLabel"),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = onlyThisLayer, onCheckedChange = onOnlyThisLayer, modifier = Modifier.testTag("onlyThisLayer"))
            Text(stringResource(R.string.toolpaths_only_this_layer), style = MaterialTheme.typography.bodySmall)
        }
        if (gcode.travelCount > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = showTravel, onCheckedChange = onShowTravel, modifier = Modifier.testTag("showTravel"))
                Text(stringResource(R.string.toolpaths_show_travel), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (count > 1) {
        Slider(
            value = position.coerceIn(0f, (count - 1).toFloat()),
            onValueChange = onPosition,
            valueRange = 0f..(count - 1).toFloat(),
            modifier = Modifier.fillMaxWidth().testTag("layerSlider"),
        )
    }
    if (showTravel && gcode.travelCount > 0 && gcode.travelTruncated) {
        Text(stringResource(R.string.toolpaths_travel_cut), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("travelCut"))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.testTag("toolpathLegend")) {
        for (role in gcode.roles) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(Color(0xFF000000.toInt() or role.rgb)))
                Text(roleName(role), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 4.dp))
            }
        }
        if (showTravel && gcode.travelCount > 0) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(Color(0xFF000000.toInt() or GcodePreview.TRAVEL_RGB)))
                Text(stringResource(R.string.role_travel), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 4.dp))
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

@Composable
private fun SceneView(
    plate: PlatePreview?,
    toolpaths: ToolpathView?,
    resetKey: Any?,
    camera: () -> OrbitCamera?,
    onCamera: (OrbitCamera?) -> Unit,
    tool: ViewTool = ViewTool.LOOK,
    editable: Boolean = false,
    selected: CopyRef? = null,
    actions: ModelEditActions = ModelEditActions.None,
) {
    val renderer = remember { PreviewRenderer() }
    val palette = if (isSystemInDarkTheme()) PreviewPalette.DARK else PreviewPalette.LIGHT
    val frameBox = toolpaths?.gcode?.frameBox ?: plate!!.frameBox
    val lineWidth = with(LocalDensity.current) { TOOLPATH_LINE_WIDTH.toPx() }
    var view by remember { mutableStateOf<GLSurfaceView?>(null) }
    var aspect by remember { mutableFloatStateOf(1f) }
    var width by remember { mutableFloatStateOf(1f) }
    var height by remember { mutableFloatStateOf(1f) }
    val radius = if (toolpaths != null) PreviewRenderer.sceneRadius(toolpaths.gcode) else PreviewRenderer.sceneRadius(plate!!)
    // Read through the holder at each use: within one drag, several moves can arrive before the next recomposition.
    val readCamera by rememberUpdatedState(camera)
    val setCamera by rememberUpdatedState(onCamera)
    var drag by remember(plate) { mutableStateOf<CopySelection?>(null) }
    val scope = rememberCoroutineScope()
    val tapPick = remember { AtomicReference<kotlinx.coroutines.Job?>(null) }
    val slop = LocalViewConfiguration.current.touchSlop
    val currentActions by rememberUpdatedState(actions)
    val shown = camera() ?: OrbitCamera.framing(frameBox, aspect)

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
                renderer.palette = palette
                renderer.plate = plate
                renderer.toolpaths = toolpaths
                renderer.lineWidth = lineWidth
                renderer.camera = shown
                renderer.selection = if (toolpaths != null) null else drag ?: selected?.let { CopySelection(it.objectIndex, it.copy) }
                v.requestRender()
            },
            onRelease = { view = null },
            modifier = Modifier.fillMaxSize().testTag("previewView"),
        )
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged {
                    width = it.width.toFloat().coerceAtLeast(1f)
                    height = it.height.toFloat().coerceAtLeast(1f)
                    aspect = width / height
                }
                .pointerInput(resetKey, plate, toolpaths?.gcode, tool, editable) {
                    val canEdit = editable && plate != null && toolpaths == null
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val startPosition = down.position
                        var moved = false
                        var multi = false
                        var grabbed: PlatePreview.Mesh? = null
                        var planeZ = 0f
                        var from: FloatArray? = null
                        var to: FloatArray? = null
                        val downRay = (readCamera() ?: OrbitCamera.framing(frameBox, aspect)).ray(startPosition.x, startPosition.y, width, height)
                        val pending = if (canEdit && tool == ViewTool.MOVE) AtomicReference<PickResult?>() else null
                        val picking = pending?.let { box -> scope.launch(Dispatchers.Default) { box.set(PickResult(FacePicker.pick(plate!!, downRay))) } }
                        var resolved = pending == null
                        do {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.size >= 2) multi = true
                            if (pressed.size == 1 && (pressed[0].position - startPosition).getDistance() > slop) moved = true
                            val current = readCamera() ?: OrbitCamera.framing(frameBox, aspect)
                            val picked = if (!resolved) pending!!.get() else null
                            if (picked != null) {
                                resolved = true
                                val hit = picked.hit
                                if (hit != null) {
                                    planeZ = hit.point[2]
                                    from = FacePicker.onPlane(downRay, planeZ)
                                    if (from != null) grabbed = hit.mesh
                                }
                            }
                            when {
                                !resolved && pressed.size == 1 -> Unit
                                pressed.size >= 2 -> {
                                    grabbed = null
                                    drag = null
                                    val pan = event.calculatePan()
                                    setCamera(
                                        current.zoom(event.calculateZoom(), radius * MIN_ZOOM, radius * MAX_ZOOM).pan(pan.x, pan.y, height),
                                    )
                                }
                                pressed.size == 1 && grabbed != null && !multi -> {
                                    if (moved) {
                                        val p = pressed[0].position
                                        val point = FacePicker.onPlane(current.ray(p.x, p.y, width, height), planeZ)
                                        if (point != null) {
                                            to = point
                                            drag = CopySelection(grabbed!!.objectIndex, grabbed!!.copy, point[0] - from!![0], point[1] - from!![1])
                                        }
                                    }
                                }
                                pressed.size == 1 -> {
                                    val d = pressed[0].positionChange()
                                    setCamera(current.rotate(d.x, d.y, width))
                                }
                            }
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })

                        picking?.cancel()
                        val mesh = grabbed
                        if (mesh != null && !multi && moved) {
                            val edit = if (from != null && to != null) ViewEdits.move(mesh, from, to!!) else null
                            if (edit == null || !currentActions.onEdit(edit)) drag = null
                        } else if (!moved && !multi && canEdit && plate != null) {
                            val cam = readCamera() ?: OrbitCamera.framing(frameBox, aspect)
                            val ray = cam.ray(startPosition.x, startPosition.y, width, height)
                            tapPick.getAndSet(
                                scope.launch {
                                    val hit = withContext(Dispatchers.Default) { FacePicker.pick(plate, ray) }
                                    currentActions.onSelect(hit?.let { CopyRef(it.mesh.objectIndex, it.mesh.copy) })
                                    if (hit != null && tool == ViewTool.LAY_FACE) currentActions.onEdit(ViewEdits.layOnFace(hit))
                                },
                            )?.cancel()
                        }
                    }
                },
        )
        Row(Modifier.align(Alignment.TopEnd)) {
            TextButton(onClick = { onCamera(null) }, modifier = Modifier.testTag("previewReset")) {
                Text(stringResource(R.string.preview_reset))
            }
        }
    }
}

private val TOOLPATH_LINE_WIDTH = 1.5.dp
private const val MIN_ZOOM = 0.05f
private const val MAX_ZOOM = 10f

object LayerChoice {
    fun position(chosen: Float?, layerCount: Int): Float {
        val top = (layerCount - 1).coerceAtLeast(0).toFloat()
        return chosen?.coerceIn(0f, top) ?: top
    }

    fun shown(chosen: Float?, layerCount: Int): Int = position(chosen, layerCount).roundToInt().coerceIn(0, (layerCount - 1).coerceAtLeast(0))
}
