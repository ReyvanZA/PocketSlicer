package io.github.reyvanza.pocketslicer.ui

import android.opengl.GLSurfaceView
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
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
import io.github.reyvanza.pocketslicer.preview.OrbitCamera
import io.github.reyvanza.pocketslicer.preview.PlatePreview
import io.github.reyvanza.pocketslicer.preview.PreviewRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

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

/**
 * The 3D view tab: the selected plate as the next slice will use it (plate,
 * lay flat, scale, centring), on the printer's bed. Drag to turn, pinch to
 * zoom, two fingers to move.
 */
@Composable
fun PreviewTab(state: UiState, modifier: Modifier = Modifier) {
    if (state.model == null) {
        Box(modifier.padding(16.dp)) { Text(stringResource(R.string.preview_no_model)) }
        return
    }
    // The last plate stays on screen while a newer one is read. No file means a
    // new model, or a view that could not be made: the old plate is not shown then.
    val load by produceState<PreviewLoad>(PreviewLoad.Waiting, state.preview) {
        val file = state.preview
        value = if (file == null) PreviewLoad.Waiting else withContext(Dispatchers.IO) { PreviewLoad.read(file) }
    }
    Column(modifier) {
        if (state.inspecting) LinearProgressIndicator(Modifier.fillMaxWidth())
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val l = load
            when {
                state.previewError != null && state.preview == null ->
                    Message(stringResource(R.string.preview_failed, state.previewError))
                l is PreviewLoad.Ready -> PlateView(l.plate, resetKey = state.model)
                l is PreviewLoad.TooLarge -> Message(stringResource(R.string.preview_too_large, LargeModel.count(l.triangles)))
                l is PreviewLoad.Failed -> Message(stringResource(R.string.preview_failed, l.error))
                else -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.preview_waiting), Modifier.padding(top = 8.dp))
                }
            }
        }
        val plates = state.inspection?.info?.plates.orEmpty()
        val plateName = plates.getOrNull(state.plate)?.name?.ifEmpty { null }
            ?: if (plates.size > 1) stringResource(R.string.plate_name, state.plate + 1) else state.model.displayName
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.preview_caption, plateName), style = MaterialTheme.typography.bodyMedium)
            val ready = load as? PreviewLoad.Ready
            if (ready != null && ready.plate.bed.isNotEmpty() && ready.plate.meshes.any { !it.fits }) {
                Text(stringResource(R.string.preview_not_fitting), color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.preview_hint), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Message(text: String) {
    Text(text, Modifier.padding(16.dp).testTag("previewMessage"), color = MaterialTheme.colorScheme.error)
}

/** The OpenGL view of [plate] with its touch controls. A new [resetKey] (another model) frames it afresh. */
@Composable
private fun PlateView(plate: PlatePreview, resetKey: Any?) {
    val renderer = remember { PreviewRenderer() }
    var view by remember { mutableStateOf<GLSurfaceView?>(null) }
    var aspect by remember { mutableFloatStateOf(1f) }
    var width by remember { mutableFloatStateOf(1f) }
    var height by remember { mutableFloatStateOf(1f) }
    val radius = PreviewRenderer.sceneRadius(plate)
    var camera by remember(resetKey) { mutableStateOf<OrbitCamera?>(null) }
    val shown = camera ?: OrbitCamera.framing(plate.frameBox, aspect)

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
                .pointerInput(resetKey, plate) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            val current = camera ?: OrbitCamera.framing(plate.frameBox, aspect)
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

private const val MIN_ZOOM = 0.05f
private const val MAX_ZOOM = 10f
