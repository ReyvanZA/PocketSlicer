package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.ModelEdit
import io.github.reyvanza.pocketslicer.engine.Placement
import io.github.reyvanza.pocketslicer.engine.withEdit
import io.github.reyvanza.pocketslicer.engine.SliceStats
import io.github.reyvanza.pocketslicer.model.ImportedModel
import io.github.reyvanza.pocketslicer.model.ModelFiles
import io.github.reyvanza.pocketslicer.service.JobResult
import io.github.reyvanza.pocketslicer.service.ModelInspection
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
import io.github.reyvanza.pocketslicer.preview.GcodePreview
import io.github.reyvanza.pocketslicer.thumbnail.GcodeThumbnail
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
    /** Plates, objects and load notices; null until the engine has described the model. */
    val inspection: ModelInspection? = null,
    /** An inspection is running. */
    val inspecting: Boolean = false,
    /** The plate to slice, 0-based. */
    val plate: Int = 0,
    /** Move the plate's objects to the middle of the bed before slicing. */
    val centerOnBed: Boolean = false,
    /** Turn each object onto its largest flat face before slicing. */
    val layFlat: Boolean = false,
    /** Uniform scale factor; 1 = as in the file. */
    val scale: Double = 1.0,
    /**
     * What was done to single copies in the 3D view (lay on a face, turn, move),
     * in order, applied after the other model tools. Dropped when plate, lay
     * flat, scale or centring change, as those change what the edits were made on.
     */
    val edits: List<ModelEdit> = emptyList(),
    /** The copy the 3D view's turn and move buttons act on; null = the first. */
    val selectedCopy: CopyRef? = null,
    /** Changes from the advanced list (OrcaSlicer keys and text values); kept across imports. */
    val advanced: Map<String, String> = emptyMap(),
    /** Embed a picture of the part in the G-code (for Mainsail and printer screens); kept across imports. */
    val thumbnail: Boolean = true,
    /** The plate as the next slice would use it, for the 3D viewer; null until the engine has written it. */
    val preview: File? = null,
    /** Why the newest 3D view could not be made; null when it could. */
    val previewError: String? = null,
) {
    val placement: Placement get() = Placement(plate, layFlat, scale, centerOnBed, edits)

    /** The model and choices to keep across the app being ended in the background; null without a model. */
    fun session(): SavedSession? = model?.let {
        SavedSession(it.displayName, it.type, it.file.path, it.sizeBytes, plate, centerOnBed, layFlat, scale, settings, advanced, edits, thumbnail)
    }
}

/** One copy of an object on the plate, as the engine counts them (see [ModelEdit]). */
data class CopyRef(val objectIndex: Int, val copy: Int)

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
        /** Unique to this slice: a later slice can write a file of the same name. */
        val sliceId: Long = 0,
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
    /** Where the engine writes the plate for the 3D viewer; null = no viewer. */
    private val previewDir: File? = null,
    /** Settings file of the profile to slice with ("" = built-in). */
    private val profilePath: () -> String = { "" },
    /** The G-code is being sent to the printer: a new import or slice would delete it. */
    private val uploading: () -> Boolean = { false },
) {
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var running: SliceJob? = null
    /** Only the newest inspection's answer counts: plate and profile can change while one runs. */
    private var inspectGeneration = 0
    private var nextJobId = System.currentTimeMillis()

    val busy: Boolean get() = _state.value.phase.let { it is Phase.Importing || it is Phase.Slicing }

    /** Imports with [read] (copies the picked file into the cache). Ignored while busy or uploading. */
    fun import(read: () -> ImportedModel) {
        if (busy) return
        if (uploading()) {
            _state.update { it.copy(message = "Wait for the upload to the printer to finish") }
            return
        }
        val previous = _state.value
        _state.update { it.copy(phase = Phase.Importing, message = null) }
        scope.launch {
            val result = runCatching { withContext(io) { read() } }
            result.onSuccess { model ->
                withContext(io) {
                    gcodeDir.listFiles()?.forEach { it.delete() }
                    previewDir?.listFiles()?.forEach { it.delete() }
                }
                _state.update {
                    UiState(model = model, phase = Phase.Ready, profile = it.profile, settings = it.settings, advanced = it.advanced, thumbnail = it.thumbnail)
                }
                loadProfile()
                inspect()
            }.onFailure { e ->
                // A failed import keeps the model that was loaded before. Only the
                // import's own fields go back: the profile may have loaded meanwhile.
                _state.update {
                    it.copy(
                        model = previous.model,
                        phase = if (previous.model != null) Phase.Ready else Phase.NoModel,
                        message = "Could not open the file: ${ErrorText.clean(e.message ?: e.javaClass.simpleName)}",
                    )
                }
            }
        }
    }

    /**
     * Brings back a [session] after the app was ended in the background: the
     * model and the user's choices. Nothing happens when a model is already
     * loaded or its copy is gone (then the screen starts empty).
     */
    fun restore(session: SavedSession) {
        if (_state.value.model != null || busy) return
        // The copy must still be the saved one: a later import reuses the same path.
        val file = session.model().file
        if (!file.isFile || file.length() != session.modelSize) return
        _state.update {
            UiState(
                model = session.model(), phase = Phase.Ready, settings = session.settings, advanced = session.advanced, thumbnail = session.thumbnail,
                plate = session.plate, centerOnBed = session.centerOnBed, layFlat = session.layFlat, scale = session.scale, edits = session.edits,
            )
        }
        loadProfile()
        inspect()
    }

    fun slice() {
        val s = _state.value
        val model = s.model ?: return
        if (busy || uploading()) return
        val name = ModelFiles.gcodeName(model.displayName)
        val gcode = File(gcodeDir, name)
        // Values read from another profile than the one sliced with would send wrong changes.
        val basics = (s.profile as? ProfileState.Loaded)?.takeIf { it.profilePath == profilePath() }?.basics
        // Without the profile's values the screen offers no changes, so there are none to send.
        // Advanced changes never hold a quick setting's keys; they win on the one key the two share
        // (the support line spacing).
        val overrides = basics?.let { s.settings.overrides(it) }.orEmpty() + s.advanced
        val summary = basics?.let { s.settings.summary(it) }
        val job = SliceJob(
            nextJobId++, model.file.path, gcode.path, model.displayName, overrides, profilePath(),
            plateIndex = s.plate, centerOnBed = s.centerOnBed, layFlat = s.layFlat, scale = s.scale, edits = s.edits,
        )
        _state.update { it.copy(phase = Phase.Slicing(0, ""), message = null) }
        running = job
        scope.launch {
            // Nonsense values are named here; the engine's own refusal does not say which setting it dislikes.
            // Without the quick settings' read of the profile, the profile is read now.
            val profileChecked = basics?.checked ?: try {
                client.profileValues(SettingChecks.KEYS, profilePath())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyMap() // the engine's own checks still apply
            }
            val issues = SettingChecks.check(profileChecked + overrides)
            issues.firstOrNull { it.error }?.let { first ->
                val more = issues.count { it.error } - 1
                running = null
                _state.update {
                    it.copy(phase = Phase.Failed(first.text + if (more > 0) " ($more more setting${if (more == 1) "" else "s"} to fix.)" else ""))
                }
                return@launch
            }
            val checkWarnings = issues.map { it.toMessage() }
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
            // Renamed once, off the main thread and outside update {}, which may run its lambda again.
            var thumbnailWarning: EngineMessage? = null
            val finished = if (result.status == JobResult.Status.OK) {
                withContext(io) {
                    if (s.thumbnail) thumbnailWarning = addThumbnail(gcode)
                    named(gcode, model.displayName, result.stats)
                }
            } else {
                gcode
            }
            _state.update { st ->
                st.copy(
                    // A job that stopped before loading reports no notices: keep the
                    // inspection's, but not an old inspection error.
                    notices = if (result.status == JobResult.Status.OK) {
                        result.notices
                    } else {
                        // The failure itself is shown on its own: not again among the notices.
                        if (result.notices.isEmpty()) {
                            st.notices.filter { it.severity != EngineMessage.Severity.ERROR }
                        } else {
                            result.notices.filterNot { it.severity == EngineMessage.Severity.ERROR && it.text == result.error }
                        }
                    },
                    phase = when (result.status) {
                        JobResult.Status.OK -> Phase.Sliced(finished, finished.name, result.stats, checkWarnings + result.warnings + listOfNotNull(thumbnailWarning), summary, job.id)
                        JobResult.Status.CANCELED -> Phase.Ready
                        JobResult.Status.FAILED, JobResult.Status.ENGINE_CRASHED -> Phase.Failed(ErrorText.clean(result.error))
                    },
                    message = if (result.status == JobResult.Status.CANCELED) "Slicing canceled" else null,
                )
            }
        }
    }

    /** Puts the thumbnail into [gcode]; a warning to show when that did not work: the G-code is fine without it. */
    private fun addThumbnail(gcode: File): EngineMessage? = try {
        GcodeThumbnail.embed(gcode)
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: GcodePreview.TooLargeException) {
        EngineMessage(EngineMessage.Severity.WARNING, "The G-code has no thumbnail: the part has too many moves to draw")
    } catch (e: Exception) {
        EngineMessage(EngineMessage.Severity.WARNING, "The G-code has no thumbnail: ${ErrorText.clean(e.message ?: e.javaClass.simpleName)}")
    } catch (e: OutOfMemoryError) {
        EngineMessage(EngineMessage.Severity.WARNING, "The G-code has no thumbnail: the phone ran out of memory drawing it")
    }

    /** Turns the G-code thumbnail on or off for the next slice. */
    fun setThumbnail(on: Boolean) {
        if (busy) return
        _state.update { it.copy(thumbnail = on, phase = staleResult(it.phase)) }
    }

    /**
     * The G-code under its finished name (model, filament, layer height, time),
     * or as it is when the rename fails: the name is only a convenience.
     */
    private fun named(gcode: File, displayName: String, stats: SliceStats?): File {
        if (stats == null) return gcode
        val target = File(gcode.parentFile, ModelFiles.resultName(displayName, stats.filamentType, stats.layerHeight, stats.printTimeS))
        return if (target == gcode || gcode.renameTo(target)) target else gcode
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
                advanced = emptyMap(),
                phase = if (it.phase is Phase.Sliced || it.phase is Phase.Failed) Phase.Ready else it.phase,
            )
        }
        // A read in flight notices the change when it ends and calls this again.
        if (!loading) loadProfile()
        // The fit depends on the printer's bed.
        inspect()
    }

    /**
     * Asks the engine for the model's plates, objects and notices, for the plate
     * and placement the next slice would use. Slicing does not wait for it.
     */
    fun inspect() {
        val s = _state.value
        val model = s.model ?: return
        val generation = ++inspectGeneration
        _state.update { it.copy(inspecting = true) }
        val path = profilePath()
        // Each inspection writes its own file, so a newer one never overwrites a file being shown.
        val previewFile = previewDir?.let { File(it, "$PREVIEW_PREFIX$generation$PREVIEW_SUFFIX") }
        scope.launch {
            val inspection = try {
                previewDir?.let { withContext(io) { it.mkdirs() } }
                client.inspect(model.file.path, path, s.placement, previewFile?.path ?: "")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ModelInspection(false, e.message ?: e.javaClass.simpleName)
            }
            val preview = inspection.previewPath.takeIf { inspection.ok && it.isNotEmpty() }?.let(::File)
            if (generation != inspectGeneration || _state.value.model != model) {
                preview?.let { withContext(io) { it.delete() } }
                if (generation == inspectGeneration) _state.update { it.copy(inspecting = false) }
                return@launch
            }
            // The files of older inspections are no longer shown (a failed one keeps the last view).
            if (inspection.ok) previewDir?.let { dir -> withContext(io) { deleteOlderPreviews(dir, generation) } }
            // Edits the engine cannot apply (a saved session for a changed file) must not block the view for good.
            val droppedEdits = !inspection.ok && s.edits.isNotEmpty() && _state.value.edits == s.edits
            _state.update { st ->
                if (st.model != model) return@update st.copy(inspecting = false)
                st.copy(
                    edits = if (droppedEdits) emptyList() else st.edits,
                    selectedCopy = if (droppedEdits) null else st.selectedCopy,
                    message = if (droppedEdits) "Changes made in the 3D view could not be applied and were dropped." else st.message,
                    inspecting = false,
                    // A failed inspection keeps the last view, as it keeps the last description.
                    preview = if (inspection.ok) preview else st.preview,
                    previewError = when {
                        !inspection.ok -> st.previewError
                        preview == null && previewDir != null -> inspection.previewError.ifEmpty { null }
                        else -> null
                    },
                    // A failed description keeps the last one for the screen, but its
                    // fit factor was for other choices: Scale to fit must not use it.
                    inspection = inspection.takeIf { it.ok }
                        ?: st.inspection?.let { it.copy(info = it.info.copy(fitScale = 0.0)) },
                    // The engine falls back to the first plate when the choice no longer exists.
                    plate = if (inspection.ok) inspection.info.selected else st.plate,
                    notices = when {
                        st.phase is Phase.Sliced -> st.notices
                        inspection.ok -> inspection.notices
                        else -> inspection.notices + EngineMessage(EngineMessage.Severity.ERROR, ErrorText.clean(inspection.error))
                    },
                )
            }
            if (droppedEdits && _state.value.model == model) inspect()
        }
    }

    /** Chooses the project plate to slice. Not while busy. */
    fun selectPlate(index: Int) {
        if (busy) return
        val s = _state.value
        val plates = s.inspection?.info?.plates ?: return
        if (index !in plates.indices || index == s.plate) return
        _state.update { it.copy(plate = index, edits = emptyList(), selectedCopy = null, phase = staleResult(it.phase)) }
        inspect()
    }

    /** Centres the plate's objects on the bed before slicing (or keeps the file's placement). */
    fun setCenterOnBed(center: Boolean) {
        if (busy || _state.value.centerOnBed == center || _state.value.model == null) return
        _state.update { it.copy(centerOnBed = center, edits = emptyList(), phase = staleResult(it.phase)) }
        inspect()
    }

    /**
     * Changes one setting of the advanced list; null (or the profile's own
     * value, [profileValue]) takes the change back. Not while busy, and never a
     * quick setting's key: those belong to the main screen.
     */
    fun setAdvanced(key: String, value: String?, profileValue: String? = null) {
        if (busy || key in ProfileBasics.OWNED_KEYS) return
        val current = _state.value.advanced
        val next = if (value == null || value == profileValue) current - key else current + (key to value)
        if (next == current) return
        _state.update { it.copy(advanced = next, phase = staleResult(it.phase)) }
    }

    /** Takes back every advanced change. */
    fun resetAdvanced() {
        if (busy || _state.value.advanced.isEmpty()) return
        _state.update { it.copy(advanced = emptyMap(), phase = staleResult(it.phase)) }
    }

    /** Turns each object onto its largest flat face before slicing, or not. */
    fun setLayFlat(flat: Boolean) {
        if (busy || _state.value.layFlat == flat || _state.value.model == null) return
        _state.update { it.copy(layFlat = flat, edits = emptyList(), phase = staleResult(it.phase)) }
        inspect()
    }

    /**
     * Adds a change made in the 3D view (lay a face on the bed, turn, move) to
     * those before it, and asks the engine for the new view and fit. Not while
     * busy, or while the view of the earlier changes is still being made (a
     * change is measured on what the view shows). Returns whether it was taken.
     */
    fun edit(edit: ModelEdit): Boolean {
        val s = _state.value
        if (busy || s.model == null || s.inspecting) return false
        val next = s.edits.withEdit(edit)
        if (next == s.edits) {
            if (ModelEdit.valid(edit) && s.edits.size >= ModelEdit.MAX_EDITS) {
                _state.update { it.copy(message = "Too many changes to the model. Undo some first.") }
            }
            return false
        }
        _state.update { it.copy(edits = next, selectedCopy = CopyRef(edit.objectIndex, edit.copy), phase = staleResult(it.phase)) }
        inspect()
        return true
    }

    /** Takes back the last change made in the 3D view. */
    fun undoEdit() {
        val s = _state.value
        if (busy || s.model == null || s.inspecting || s.edits.isEmpty()) return
        _state.update { it.copy(edits = it.edits.dropLast(1), phase = staleResult(it.phase)) }
        inspect()
    }

    /** Takes back every change made in the 3D view. */
    fun resetEdits() {
        val s = _state.value
        if (busy || s.model == null || s.inspecting || s.edits.isEmpty()) return
        _state.update { it.copy(edits = emptyList(), selectedCopy = null, phase = staleResult(it.phase)) }
        inspect()
    }

    /** Chooses the copy the turn and move buttons act on. */
    fun selectCopy(copy: CopyRef?) {
        _state.update { it.copy(selectedCopy = copy) }
    }

    /**
     * Sets the uniform scale, 1 = as in the file. Values outside
     * [MIN_SCALE]..[MAX_SCALE] or not finite are ignored.
     */
    fun setScale(scale: Double) {
        if (busy || _state.value.model == null) return
        if (!scale.isFinite() || scale < MIN_SCALE || scale > MAX_SCALE) return
        if (scale == _state.value.scale) return
        _state.update { it.copy(scale = scale, edits = emptyList(), phase = staleResult(it.phase)) }
        inspect()
    }

    /** Multiplies the scale, e.g. by 25.4 for a model drawn in inches. */
    fun scaleBy(factor: Double) = setScale(roundScale(_state.value.scale * factor))

    /**
     * Scales the plate's objects to the largest size that fits the bed, and
     * centres them. Needs a finished description of the model.
     */
    fun scaleToFit() {
        val s = _state.value
        val fit = s.inspection?.info?.fitScale ?: return
        if (busy || s.inspecting || !(fit > 0)) return
        // Rounded down, so the rounding never makes it too big.
        val scale = kotlin.math.floor(s.scale * fit * 1000) / 1000
        if (scale < MIN_SCALE || scale > MAX_SCALE) return
        _state.update { it.copy(scale = scale, centerOnBed = true, edits = emptyList(), phase = staleResult(it.phase)) }
        inspect()
    }

    /** Deletes the preview files of inspections before [generation]. */
    private fun deleteOlderPreviews(dir: File, generation: Int) {
        dir.listFiles()?.forEach { f ->
            val n = f.name.removePrefix(PREVIEW_PREFIX).substringBefore(PREVIEW_SUFFIX).toIntOrNull()
            if (n == null || n < generation) f.delete()
        }
    }

    companion object {
        const val MIN_SCALE = 0.001
        private const val PREVIEW_PREFIX = "plate-"
        private const val PREVIEW_SUFFIX = ".preview"
        const val MAX_SCALE = 1000.0

        /** To 0.1 %: 25.4 × 0.1 stays 2.54, and float noise does not pile up over repeated taps. */
        fun roundScale(scale: Double) = Math.round(scale * 1000) / 1000.0
    }

    /** A G-code made with other choices is no longer the current result. */
    private fun staleResult(phase: Phase) = if (phase is Phase.Sliced || phase is Phase.Failed) Phase.Ready else phase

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
