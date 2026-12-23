package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.ModelEdit
import io.github.reyvanza.pocketslicer.engine.ObjectSetting
import io.github.reyvanza.pocketslicer.engine.Placement
import io.github.reyvanza.pocketslicer.engine.Progress
import io.github.reyvanza.pocketslicer.engine.withEdit
import io.github.reyvanza.pocketslicer.engine.SliceStats
import io.github.reyvanza.pocketslicer.model.ImportedModel
import io.github.reyvanza.pocketslicer.model.ModelFiles
import io.github.reyvanza.pocketslicer.service.JobResult
import io.github.reyvanza.pocketslicer.service.ModelInspection
import io.github.reyvanza.pocketslicer.service.SliceClient
import io.github.reyvanza.pocketslicer.service.SliceJob
import io.github.reyvanza.pocketslicer.text.Texts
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

data class UiState(
    val model: ImportedModel? = null,
    val phase: Phase = Phase.NoModel,
    val notices: List<EngineMessage> = emptyList(),
    val message: String? = null,
    val profile: ProfileState = ProfileState.NotLoaded,
    val settings: QuickSettings = QuickSettings(),
    val inspection: ModelInspection? = null,
    val inspecting: Boolean = false,
    // How far the engine is with reading the model, while that takes long (a STEP file is made into a mesh).
    val reading: Progress? = null,
    val plate: Int = 0,
    val centerOnBed: Boolean = false,
    val layFlat: Boolean = false,
    val scale: Double = 1.0,
    val edits: List<ModelEdit> = emptyList(),
    val selectedCopy: CopyRef? = null,
    val advanced: Map<String, String> = emptyMap(),
    val thumbnail: Boolean = true,
    val preview: File? = null,
    val previewError: String? = null,
    val useObjectSettings: Boolean = true,
) {
    val placement: Placement get() = Placement(plate, layFlat, scale, centerOnBed, edits, useObjectSettings)

    // The own settings of the objects on the chosen plate.
    val objectSettings: List<ObjectSetting>
        get() = inspection?.let { ObjectSettings.onPlate(it.objectSettings, it.info.objects) }.orEmpty()

    fun session(): SavedSession? = model?.let {
        SavedSession(
            it.displayName, it.type, it.file.path, it.sizeBytes, plate, centerOnBed, layFlat, scale, settings, advanced, edits, thumbnail,
            useObjectSettings, it.calibration,
        )
    }
}

data class CopyRef(val objectIndex: Int, val copy: Int)

sealed interface ProfileState {
    data object NotLoaded : ProfileState
    data object Loading : ProfileState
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
        val settingsSummary: String? = null,
        val sliceId: Long = 0,
    ) : Phase
    data class Failed(val error: String) : Phase
}

class SliceController(
    private val scope: CoroutineScope,
    private val client: SliceClient,
    private val gcodeDir: File,
    private val io: CoroutineDispatcher,
    private val previewDir: File? = null,
    private val profilePath: () -> String = { "" },
    private val uploading: () -> Boolean = { false },
) {
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var running: SliceJob? = null
    private var inspectGeneration = 0
    private var nextJobId = System.currentTimeMillis()

    val busy: Boolean get() = _state.value.phase.let { it is Phase.Importing || it is Phase.Slicing }

    // A calibration print is as large as its range and stands as it must: it is moved and turned, no more.
    private val isCalibration: Boolean get() = _state.value.model?.calibration != null

    fun import(read: () -> ImportedModel) {
        if (busy) return
        if (uploading()) {
            _state.update { it.copy(message = Texts.of(R.string.slice_wait_upload)) }
            return
        }
        val previous = _state.value
        _state.update { it.copy(phase = Phase.Importing, message = null) }
        scope.launch {
            val result = runCatching { withContext(io) { read() } }
            result.onSuccess { model ->
                // The engine does one thing at a time: the new model must not wait for one that is no
                // longer wanted. That holds from the moment the old one was asked for, before the
                // engine has said how far it is with it.
                val old = _state.value
                if (previous.inspecting || old.inspecting || previous.reading != null || old.reading != null) client.cancelReading()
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
                _state.update {
                    it.copy(
                        model = previous.model,
                        phase = if (previous.model != null) Phase.Ready else Phase.NoModel,
                        message = Texts.of(R.string.file_not_opened_why, ErrorText.clean(e.message ?: e.javaClass.simpleName)),
                    )
                }
            }
        }
    }

    fun restore(session: SavedSession): Boolean {
        if (_state.value.model != null || busy) return false
        val file = session.model().file
        if (!file.isFile || file.length() != session.modelSize) return false
        _state.update {
            UiState(
                model = session.model(), phase = Phase.Ready, settings = session.settings, advanced = session.advanced, thumbnail = session.thumbnail,
                plate = session.plate, centerOnBed = session.centerOnBed, layFlat = session.layFlat, scale = session.scale, edits = session.edits,
                useObjectSettings = session.useObjectSettings,
            )
        }
        val restored = _state.value
        scope.launch {
            resumeRunning(restored)
            loadProfile()
            inspect()
        }
        return true
    }

    /**
     * The active profiles' values of some settings, for a form that starts from them. Null when
     * they cannot be read; the form then starts from the usual values.
     */
    suspend fun profileValues(keys: List<String>): Map<String, String>? = try {
        client.profileValues(keys, profilePath())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    fun stopStraySlice() {
        scope.launch {
            try {
                client.resumeRunning({ false }) {}
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@launch
            }
        }
    }

    private suspend fun resumeRunning(restored: UiState) {
        val model = restored.model ?: return
        var resumed: SliceJob? = null
        val result = try {
            client.resumeRunning(
                accept = { job ->
                    val s = _state.value
                    val mine = !busy && s.model == model && job.modelPath == model.file.path && job.profilePath == profilePath() && job.placement == s.placement
                    if (mine) {
                        resumed = job
                        running = job
                        _state.update { it.copy(phase = Phase.Slicing(0, ""), message = null) }
                    }
                    mine
                },
                onProgress = ::showProgress,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            resumed?.let { JobResult(it.id, JobResult.Status.FAILED, Texts.of(R.string.slice_lost_why, e.message ?: e.javaClass.simpleName)) }
        }
        val job = resumed ?: return
        running = null
        finish(
            job, model, File(job.gcodePath), restored.thumbnail, null, emptyList(),
            result ?: JobResult(job.id, JobResult.Status.FAILED, Texts.of(R.string.slice_lost)),
        )
    }

    private fun showProgress(p: Progress) {
        _state.update { st ->
            val ph = st.phase
            if (ph is Phase.Slicing && !ph.canceling) st.copy(phase = Phase.Slicing(p.percent, p.stage)) else st
        }
    }

    fun slice() {
        val s = _state.value
        val model = s.model ?: return
        // A model that is still being read cannot be sliced: the slice would wait for it without a word.
        if (busy || uploading() || s.reading != null) return
        val name = ModelFiles.gcodeName(model.displayName)
        val gcode = File(gcodeDir, name)
        val path = profilePath()
        val known = s.profile as? ProfileState.Loaded
        val loaded = known?.takeIf { it.profilePath == path }?.basics
        val chosen = if (known != null && loaded == null) QuickSettings() else s.settings
        val queued = SliceJob(
            nextJobId++, model.file.path, gcode.path, model.title, s.advanced, path,
            plateIndex = s.plate, centerOnBed = s.centerOnBed, layFlat = s.layFlat, scale = s.scale, edits = s.edits,
            useObjectSettings = s.useObjectSettings,
        )
        _state.update { it.copy(phase = Phase.Slicing(0, ""), message = null) }
        running = queued
        scope.launch {
            var unread: Exception? = null
            val fetched = if (loaded != null) {
                null
            } else {
                try {
                    client.profileValues(ProfileBasics.KEYS, path)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    unread = e
                    null
                }
            }
            val basics = loaded ?: fetched?.let { values ->
                try {
                    ProfileBasics.from(values)
                } catch (e: IllegalArgumentException) {
                    unread = e
                    null
                }
            }
            if (basics == null && chosen != QuickSettings()) {
                running = null
                val reason = ErrorText.clean(unread?.message ?: Texts.of(R.string.unknown_error))
                _state.update { it.copy(phase = Phase.Failed(Texts.of(R.string.slice_profile_not_read, reason))) }
                return@launch
            }
            if (loaded == null && basics != null && path == profilePath()) {
                _state.update { if (it.profile is ProfileState.Loaded || it.profile is ProfileState.Loading) it else it.copy(profile = ProfileState.Loaded(basics, path)) }
            }
            val overrides = basics?.let { chosen.overrides(it) }.orEmpty() + s.advanced
            val summary = basics?.let { chosen.summary(it) }
            val job = queued.copy(overrides = overrides)
            val profileChecked = basics?.checked ?: fetched?.filterKeys { it in SettingChecks.KEYS }.orEmpty()
            val issues = SettingChecks.check(profileChecked + overrides)
            issues.firstOrNull { it.error }?.let { first ->
                val more = issues.count { it.error } - 1
                running = null
                _state.update {
                    it.copy(phase = Phase.Failed(if (more > 0) "${first.text} ${Texts.plural(R.plurals.settings_more_to_fix, more, more)}" else first.text))
                }
                return@launch
            }
            val checkWarnings = issues.map { it.toMessage() }
            val prepared = try {
                withContext(io) {
                    gcodeDir.mkdirs()
                    gcodeDir.listFiles()?.forEach { it.delete() }
                }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Texts.of(R.string.slice_no_folder, e.message ?: e.javaClass.simpleName)
            }
            if (prepared != null) {
                running = null
                _state.update { it.copy(phase = Phase.Failed(prepared)) }
                return@launch
            }
            val result = try {
                client.slice(job, ::showProgress)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JobResult(job.id, JobResult.Status.FAILED, Texts.of(R.string.slice_not_started, e.message ?: e.javaClass.simpleName))
            } finally {
                running = null
            }
            finish(job, model, gcode, s.thumbnail, summary, checkWarnings, result)
        }
    }

    private suspend fun finish(
        job: SliceJob,
        model: ImportedModel,
        gcode: File,
        thumbnail: Boolean,
        summary: String?,
        checkWarnings: List<EngineMessage>,
        result: JobResult,
    ) {
        var thumbnailWarning: EngineMessage? = null
        val finished = if (result.status == JobResult.Status.OK) {
            try {
                withContext(io) {
                    if (thumbnail) thumbnailWarning = addThumbnail(gcode)
                    named(gcode, model.displayName, result.stats)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                gcode
            }
        } else {
            gcode
        }
        _state.update { st ->
            st.copy(
                notices = if (result.status == JobResult.Status.OK) {
                    result.notices
                } else {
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
                message = if (result.status == JobResult.Status.CANCELED) Texts.of(R.string.slice_canceled) else null,
            )
        }
    }

    private fun addThumbnail(gcode: File): EngineMessage? = try {
        GcodeThumbnail.embed(gcode)
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: GcodePreview.TooLargeException) {
        EngineMessage(EngineMessage.Severity.WARNING, Texts.of(R.string.thumbnail_too_many_moves))
    } catch (e: Exception) {
        EngineMessage(EngineMessage.Severity.WARNING, Texts.of(R.string.thumbnail_failed, ErrorText.clean(e.message ?: e.javaClass.simpleName)))
    } catch (e: OutOfMemoryError) {
        EngineMessage(EngineMessage.Severity.WARNING, Texts.of(R.string.thumbnail_no_memory))
    }

    fun setThumbnail(on: Boolean) {
        if (busy) return
        _state.update { it.copy(thumbnail = on, phase = staleResult(it.phase)) }
    }

    private fun named(gcode: File, displayName: String, stats: SliceStats?): File {
        if (stats == null) return gcode
        val target = File(gcode.parentFile, ModelFiles.resultName(displayName, stats.filamentType, stats.layerHeight, stats.printTimeS))
        return if (target == gcode || gcode.renameTo(target)) target else gcode
    }

    fun cancel() {
        val job = running ?: return
        val ph = _state.value.phase as? Phase.Slicing ?: return
        if (ph.canceling) return
        _state.update { it.copy(phase = ph.copy(canceling = true)) }
        client.cancel(job.id)
    }

    fun save(open: () -> OutputStream?, savedName: String) {
        val sliced = _state.value.phase as? Phase.Sliced ?: return
        scope.launch {
            val result = runCatching {
                withContext(io) {
                    val out = open() ?: error(Texts.of(R.string.save_no_destination))
                    out.use { o -> sliced.gcode.inputStream().use { it.copyTo(o) } }
                }
            }
            _state.update {
                it.copy(message = result.fold({ Texts.of(R.string.save_done, savedName) }, { e -> Texts.of(R.string.save_failed, e.message ?: e.javaClass.simpleName) }))
            }
        }
    }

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
            if (path != profilePath()) profileChanged()
        }
    }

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
        if (!loading) loadProfile()
        inspect()
    }

    fun inspect() {
        val s = _state.value
        val model = s.model ?: return
        val generation = ++inspectGeneration
        _state.update { it.copy(inspecting = true) }
        val path = profilePath()
        val previewFile = previewDir?.let { File(it, "$PREVIEW_PREFIX$generation$PREVIEW_SUFFIX") }
        scope.launch {
            val inspection = try {
                previewDir?.let { withContext(io) { it.mkdirs() } }
                client.inspect(model.file.path, path, s.placement, previewFile?.path ?: "") { p ->
                    // Of an older check of this model too: the engine reads the model once, for the first of them.
                    _state.update { if (it.model == model && it.inspecting) it.copy(reading = p) else it }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ModelInspection(false, e.message ?: e.javaClass.simpleName)
            }
            val preview = inspection.previewPath.takeIf { inspection.ok && it.isNotEmpty() }?.let(::File)
            if (generation != inspectGeneration || _state.value.model != model) {
                preview?.let { withContext(io) { it.delete() } }
                if (generation == inspectGeneration) _state.update { it.copy(inspecting = false, reading = null) }
                return@launch
            }
            if (inspection.ok) previewDir?.let { dir -> withContext(io) { deleteOlderPreviews(dir, generation) } }
            val droppedEdits = !inspection.ok && s.edits.isNotEmpty() && _state.value.edits == s.edits
            // A copy or an arrangement that does not fit takes only itself back; the rest of the work stays.
            val noRoom = droppedEdits && s.edits.last().needsRoom && NO_ROOM_ERRORS.any { inspection.error.contains(it) }
            _state.update { st ->
                if (st.model != model) return@update st.copy(inspecting = false, reading = null)
                st.copy(
                    reading = null,
                    edits = if (noRoom) st.edits.dropLast(1) else if (droppedEdits) emptyList() else st.edits,
                    selectedCopy = if (noRoom) s.edits.last().let { e -> if (e is ModelEdit.Duplicate) CopyRef(e.objectIndex, e.copy) else st.selectedCopy } else if (droppedEdits) null else st.selectedCopy,
                    message = if (noRoom) Texts.of(R.string.edits_no_room) else if (droppedEdits) Texts.of(R.string.edits_dropped) else st.message,
                    inspecting = false,
                    preview = if (inspection.ok) preview else st.preview,
                    previewError = when {
                        !inspection.ok -> st.previewError
                        preview == null && previewDir != null -> inspection.previewError.ifEmpty { null }
                        else -> null
                    },
                    inspection = inspection.takeIf { it.ok }
                        ?: st.inspection?.let { it.copy(info = it.info.copy(fitScale = 0.0)) },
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

    /**
     * Stops the reading of a model that takes long (a STEP file) and closes the model: without its
     * mesh there is nothing to show or to slice.
     */
    fun cancelReading() {
        val s = _state.value
        if (s.model == null || s.reading == null || busy) return
        inspectGeneration++
        client.cancelReading()
        _state.update {
            UiState(
                phase = Phase.NoModel, profile = it.profile, settings = it.settings, advanced = it.advanced, thumbnail = it.thumbnail,
                message = Texts.of(R.string.reading_stopped, s.model.title),
            )
        }
    }

    fun selectPlate(index: Int) {
        if (busy) return
        val s = _state.value
        val plates = s.inspection?.info?.plates ?: return
        if (index !in plates.indices || index == s.plate) return
        _state.update { it.copy(plate = index, edits = emptyList(), selectedCopy = null, phase = staleResult(it.phase)) }
        inspect()
    }

    fun setCenterOnBed(center: Boolean) {
        if (busy || _state.value.centerOnBed == center || _state.value.model == null) return
        _state.update { it.copy(centerOnBed = center, edits = emptyList(), phase = staleResult(it.phase)) }
        inspect()
    }

    fun setAdvanced(key: String, value: String?, profileValue: String? = null) {
        if (busy || key in ProfileBasics.OWNED_KEYS) return
        val current = _state.value.advanced
        val next = if (value == null || value == profileValue) current - key else current + (key to value)
        if (next == current) return
        _state.update { it.copy(advanced = next, phase = staleResult(it.phase)) }
    }

    fun resetAdvanced() {
        if (busy || _state.value.advanced.isEmpty()) return
        _state.update { it.copy(advanced = emptyMap(), phase = staleResult(it.phase)) }
    }

    fun setLayFlat(flat: Boolean) {
        if (busy || _state.value.layFlat == flat || _state.value.model == null || isCalibration) return
        _state.update { it.copy(layFlat = flat, edits = emptyList(), phase = staleResult(it.phase)) }
        inspect()
    }

    // Whether the objects of a project keep the settings they carry themselves. Nothing moves, so the
    // changes made in the 3D view stay.
    fun setUseObjectSettings(use: Boolean) {
        if (busy || _state.value.useObjectSettings == use || _state.value.model == null) return
        _state.update { it.copy(useObjectSettings = use, phase = staleResult(it.phase)) }
        inspect()
    }

    fun edit(edit: ModelEdit): Boolean {
        val s = _state.value
        if (busy || s.model == null || s.inspecting) return false
        if (isCalibration && edit is ModelEdit.LayOnFace) {
            _state.update { it.copy(message = Texts.of(R.string.calibration_upright)) }
            return false
        }
        if (isCalibration && (edit is ModelEdit.Duplicate || edit is ModelEdit.Remove || edit == ModelEdit.Arrange)) {
            _state.update { it.copy(message = Texts.of(R.string.calibration_single)) }
            return false
        }
        val next = s.edits.withEdit(edit)
        if (next == s.edits) {
            if (ModelEdit.valid(edit) && s.edits.size >= ModelEdit.MAX_EDITS) {
                _state.update { it.copy(message = Texts.of(R.string.edits_too_many)) }
            }
            return false
        }
        val selected = when (edit) {
            is ModelEdit.Duplicate -> CopyRef(edit.objectIndex, s.inspection?.info?.objects?.getOrNull(edit.objectIndex)?.instances ?: (edit.copy + 1))
            is ModelEdit.Remove -> CopyRef(edit.objectIndex, maxOf(0, edit.copy - 1))
            ModelEdit.Arrange, is ModelEdit.SetObject -> s.selectedCopy
            else -> CopyRef(edit.objectIndex, edit.copy)
        }
        _state.update { it.copy(edits = next, selectedCopy = selected, phase = staleResult(it.phase)) }
        inspect()
        return true
    }

    // Several edits made together, such as the settings of one object from its dialog, with one new view.
    fun editAll(edits: List<ModelEdit>): Boolean {
        val s = _state.value
        if (busy || s.model == null || s.inspecting || edits.isEmpty() || isCalibration) return false
        var next = s.edits
        for (e in edits) next = next.withEdit(e)
        if (s.edits.size + edits.size > ModelEdit.MAX_EDITS) {
            _state.update { it.copy(message = Texts.of(R.string.edits_too_many)) }
            return false
        }
        if (next == s.edits) {
            if (next.size >= ModelEdit.MAX_EDITS) _state.update { it.copy(message = Texts.of(R.string.edits_too_many)) }
            return false
        }
        _state.update { it.copy(edits = next, phase = staleResult(it.phase)) }
        inspect()
        return true
    }

    fun undoEdit() {
        val s = _state.value
        if (busy || s.model == null || s.inspecting || s.edits.isEmpty()) return
        _state.update { it.copy(edits = it.edits.dropLast(1), phase = staleResult(it.phase)) }
        inspect()
    }

    fun resetEdits() {
        val s = _state.value
        if (busy || s.model == null || s.inspecting || s.edits.isEmpty()) return
        _state.update { it.copy(edits = emptyList(), selectedCopy = null, phase = staleResult(it.phase)) }
        inspect()
    }

    fun selectCopy(copy: CopyRef?) {
        _state.update { it.copy(selectedCopy = copy) }
    }

    fun setScale(scale: Double) {
        if (busy || _state.value.model == null || isCalibration) return
        if (!scale.isFinite() || scale < MIN_SCALE || scale > MAX_SCALE) return
        if (scale == _state.value.scale) return
        _state.update { it.copy(scale = scale, edits = emptyList(), phase = staleResult(it.phase)) }
        inspect()
    }

    fun scaleBy(factor: Double) = setScale(roundScale(_state.value.scale * factor))

    fun scaleToFit() {
        val s = _state.value
        val fit = s.inspection?.info?.fitScale ?: return
        if (busy || s.inspecting || !(fit > 0) || isCalibration) return
        val scale = kotlin.math.floor(s.scale * fit * 1000) / 1000
        if (scale < MIN_SCALE || scale > MAX_SCALE) return
        _state.update { it.copy(scale = scale, centerOnBed = true, edits = emptyList(), phase = staleResult(it.phase)) }
        inspect()
    }

    private fun deleteOlderPreviews(dir: File, generation: Int) {
        dir.listFiles()?.forEach { f ->
            val n = f.name.removePrefix(PREVIEW_PREFIX).substringBefore(PREVIEW_SUFFIX).toIntOrNull()
            if (n == null || n < generation) f.delete()
        }
    }

    companion object {
        private val NO_ROOM_ERRORS = listOf("no room on the plate", "holds at most")
        const val MIN_SCALE = 0.001
        private const val PREVIEW_PREFIX = "plate-"
        private const val PREVIEW_SUFFIX = ".preview"
        const val MAX_SCALE = 1000.0

        fun roundScale(scale: Double) = Math.round(scale * 1000) / 1000.0
    }

    private fun staleResult(phase: Phase) = if (phase is Phase.Sliced || phase is Phase.Failed) Phase.Ready else phase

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

    fun pendingChanges(s: UiState = _state.value): Map<String, String> {
        val basics = (s.profile as? ProfileState.Loaded)?.basics
        val automatic = basics?.let { QuickSettings().overrides(it) }.orEmpty()
        val chosen = basics?.let { s.settings.overrides(it) }.orEmpty().filter { (k, v) -> automatic[k] != v }
        return chosen + s.advanced
    }

    private fun normalized(q: QuickSettings, p: ProfileBasics) = QuickSettings(
        layerHeight = q.layerHeight?.takeUnless { QuickSettings.same(it, p.layerHeight) },
        walls = q.walls?.coerceIn(QuickSettings.MIN_WALLS, QuickSettings.MAX_WALLS)?.takeUnless { it == p.walls },
        support = q.support?.takeUnless { it == p.support },
        buildPlateOnly = q.buildPlateOnly?.takeUnless { it == p.buildPlateOnly },
        printByObject = q.printByObject?.takeUnless { it == p.printByObject },
    )

    fun messageShown() = _state.update { it.copy(message = null) }
}
