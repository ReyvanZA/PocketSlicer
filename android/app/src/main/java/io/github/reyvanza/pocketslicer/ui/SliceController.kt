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
    /** The profile's values behind the quick settings. */
    val profile: ProfileState = ProfileState.NotLoaded,
    /** The user's quick setting changes; kept across imports. */
    val settings: QuickSettings = QuickSettings(),
)

sealed interface ProfileState {
    data object NotLoaded : ProfileState
    data object Loading : ProfileState
    /** [profilePath]: the profile the values came from ("" = built-in). */
    data class Loaded(val basics: ProfileBasics, val profilePath: String = "") : ProfileState
    data class Failed(val error: String) : ProfileState
}

sealed interface Phase {
    data object NoModel : Phase
    data object Importing : Phase
    data object Ready : Phase
    data class Slicing(val percent: Int, val stage: String, val canceling: Boolean = false) : Phase
    data class Sliced(
        val gcode: File,
        val gcodeName: String,
        val stats: SliceStats?,
        val warnings: List<EngineMessage>,
        /** The settings it was sliced with, e.g. "0.2 mm layers, 3 walls, normal supports". */
        val settingsSummary: String? = null,
    ) : Phase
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
                _state.update { UiState(model = model, phase = Phase.Ready, profile = it.profile, settings = it.settings) }
                loadProfile()
            }.onFailure { e ->
                // A failed import keeps the model that was loaded before. Only the
                // import's own fields go back: the profile may have loaded meanwhile.
                _state.update {
                    it.copy(
                        model = previous.model,
                        phase = if (previous.model != null) Phase.Ready else Phase.NoModel,
                        message = "Could not open the file: ${e.message ?: e.javaClass.simpleName}",
                    )
                }
            }
        }
    }

    fun slice() {
        val s = _state.value
        val model = s.model ?: return
        if (busy) return
        val name = ModelFiles.gcodeName(model.displayName)
        val gcode = File(gcodeDir, name)
        // Values read from another profile than the one sliced with would send wrong changes.
        val basics = (s.profile as? ProfileState.Loaded)?.takeIf { it.profilePath == profilePath() }?.basics
        // Without the profile's values the screen offers no changes, so there are none to send.
        val overrides = basics?.let { s.settings.overrides(it) }.orEmpty()
        val summary = basics?.let { s.settings.summary(it) }
        val job = SliceJob(nextJobId++, model.file.path, gcode.path, model.displayName, overrides, profilePath())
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
                        JobResult.Status.OK -> Phase.Sliced(gcode, name, result.stats, result.warnings, summary)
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

    /**
     * Reads the profile's values for the quick settings, once; again after a
     * failure. Slicing does not wait for it: without them it uses the profile as is.
     */
    fun loadProfile() {
        val st = _state.value.profile
        if (st is ProfileState.Loaded || st is ProfileState.Loading) return
        _state.update { it.copy(profile = ProfileState.Loading) }
        val path = profilePath()
        scope.launch {
            val loaded = try {
                ProfileState.Loaded(ProfileBasics.from(client.profileValues(ProfileBasics.KEYS, path)), path)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ProfileState.Failed(e.message ?: e.javaClass.simpleName)
            }
            _state.update { it.copy(profile = loaded) }
            // The active profile changed while this was read: read the new one.
            if (path != profilePath()) profileChanged()
        }
    }

    /**
     * The active profile changed: the quick settings were changes to the old
     * one, so they start over, and the new profile's values are read. A G-code
     * made with the old profile is no longer the current result.
     */
    fun profileChanged() {
        val loading = _state.value.profile is ProfileState.Loading
        _state.update {
            it.copy(
                profile = if (loading) it.profile else ProfileState.NotLoaded,
                settings = QuickSettings(),
                phase = if (it.phase is Phase.Sliced || it.phase is Phase.Failed) Phase.Ready else it.phase,
            )
        }
        // A read in flight notices the change when it ends and calls this again.
        if (!loading) loadProfile()
    }

    /**
     * Changes the quick settings. Not while importing or slicing. A G-code made
     * with the old settings no longer matches them, so its result is cleared.
     */
    fun changeSettings(change: (QuickSettings) -> QuickSettings) {
        if (busy) return
        val s = _state.value
        val basics = (s.profile as? ProfileState.Loaded)?.basics ?: return
        val next = normalized(change(s.settings), basics)
        if (next == s.settings) return
        _state.update {
            it.copy(
                settings = next,
                phase = if (it.phase is Phase.Sliced || it.phase is Phase.Failed) Phase.Ready else it.phase,
            )
        }
    }

    fun resetSettings() = changeSettings { QuickSettings() }

    /** A value equal to the profile's is stored as "unchanged", so the profile keeps deciding it. */
    private fun normalized(q: QuickSettings, p: ProfileBasics) = QuickSettings(
        layerHeight = q.layerHeight?.takeUnless { QuickSettings.same(it, p.layerHeight) },
        walls = q.walls?.coerceIn(QuickSettings.MIN_WALLS, QuickSettings.MAX_WALLS)?.takeUnless { it == p.walls },
        support = q.support?.takeUnless { it == p.support },
        buildPlateOnly = q.buildPlateOnly?.takeUnless { it == p.buildPlateOnly },
    )

    fun messageShown() = _state.update { it.copy(message = null) }
}
