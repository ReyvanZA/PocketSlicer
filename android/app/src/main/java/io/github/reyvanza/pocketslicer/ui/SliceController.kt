package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.SliceStats
import io.github.reyvanza.pocketslicer.model.ImportedModel
import io.github.reyvanza.pocketslicer.model.ModelFiles
import io.github.reyvanza.pocketslicer.service.JobResult
import io.github.reyvanza.pocketslicer.service.SliceClient
import io.github.reyvanza.pocketslicer.service.SliceJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

/** Everything the screen shows. */
data class UiState(
    val model: ImportedModel? = null,
    val phase: Phase = Phase.NoModel,
    /** Engine notices about the model and its validation, kept until the next import. */
    val notices: List<EngineMessage> = emptyList(),
    /** A one-off message, e.g. "Saved cube.gcode"; cleared with [SliceController.messageShown]. */
    val message: String? = null,
)

sealed interface Phase {
    data object NoModel : Phase
    data object Importing : Phase
    data object Ready : Phase
    data class Slicing(val percent: Int, val stage: String, val canceling: Boolean = false) : Phase
    data class Sliced(val gcode: File, val gcodeName: String, val stats: SliceStats?, val warnings: List<EngineMessage>) : Phase
    data class Failed(val error: String) : Phase
}

/**
 * The app's flow: import a model, slice it, save or share the G-code. No
 * Android types, so it is unit-tested on the JVM with a fake [SliceClient].
 * Call from the main thread; [io] runs the file work.
 */
class SliceController(
    private val scope: CoroutineScope,
    private val client: SliceClient,
    private val gcodeDir: File,
    private val io: CoroutineDispatcher,
    /** Settings file of the profile to slice with ("" = built-in). */
    private val profilePath: () -> String = { "" },
) {
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var running: SliceJob? = null
    private var nextJobId = System.currentTimeMillis()

    val busy: Boolean get() = _state.value.phase.let { it is Phase.Importing || it is Phase.Slicing }

    /** Imports with [read] (copies the picked file into the cache). Ignored while busy. */
    fun import(read: () -> ImportedModel) {
        if (busy) return
        val previous = _state.value
        _state.update { it.copy(phase = Phase.Importing, message = null) }
        scope.launch {
            val result = runCatching { withContext(io) { read() } }
            result.onSuccess { model ->
                withContext(io) { gcodeDir.listFiles()?.forEach { it.delete() } }
                _state.value = UiState(model = model, phase = Phase.Ready)
            }.onFailure { e ->
                // A failed import keeps the model that was loaded before.
                _state.value = previous.copy(
                    phase = if (previous.model != null) Phase.Ready else Phase.NoModel,
                    message = "Could not open the file: ${e.message ?: e.javaClass.simpleName}",
                )
            }
        }
    }

    fun slice() {
        val s = _state.value
        val model = s.model ?: return
        if (busy) return
        val name = ModelFiles.gcodeName(model.displayName)
        val gcode = File(gcodeDir, name)
        val job = SliceJob(nextJobId++, model.file.path, gcode.path, model.displayName, profilePath())
        _state.update { it.copy(phase = Phase.Slicing(0, ""), message = null) }
        running = job
        scope.launch {
            withContext(io) {
                gcodeDir.mkdirs()
                gcodeDir.listFiles()?.forEach { it.delete() }
            }
            val result = try {
                client.slice(job) { p ->
                    _state.update { st ->
                        val ph = st.phase
                        if (ph is Phase.Slicing && !ph.canceling) st.copy(phase = Phase.Slicing(p.percent, p.stage)) else st
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The engine could not be reached at all; show it like any failed slice.
                JobResult(job.id, JobResult.Status.FAILED, "Could not start slicing: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                running = null
            }
            _state.update { st ->
                st.copy(
                    notices = result.notices,
                    phase = when (result.status) {
                        JobResult.Status.OK -> Phase.Sliced(gcode, name, result.stats, result.warnings)
                        JobResult.Status.CANCELED -> Phase.Ready
                        JobResult.Status.FAILED, JobResult.Status.ENGINE_CRASHED -> Phase.Failed(result.error)
                    },
                    message = if (result.status == JobResult.Status.CANCELED) "Slicing canceled" else null,
                )
            }
        }
    }

    /** Asks the engine to stop; the screen shows "Canceling" until it has. */
    fun cancel() {
        val job = running ?: return
        val ph = _state.value.phase as? Phase.Slicing ?: return
        if (ph.canceling) return
        _state.update { it.copy(phase = ph.copy(canceling = true)) }
        client.cancel(job.id)
    }

    /** Writes the G-code to a stream the user chose (the system's save dialog). */
    fun save(open: () -> OutputStream?, savedName: String) {
        val sliced = _state.value.phase as? Phase.Sliced ?: return
        scope.launch {
            val result = runCatching {
                withContext(io) {
                    val out = open() ?: error("Could not open the destination")
                    out.use { o -> sliced.gcode.inputStream().use { it.copyTo(o) } }
                }
            }
            _state.update {
                it.copy(message = result.fold({ "Saved $savedName" }, { e -> "Could not save: ${e.message ?: e.javaClass.simpleName}" }))
            }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }
}
