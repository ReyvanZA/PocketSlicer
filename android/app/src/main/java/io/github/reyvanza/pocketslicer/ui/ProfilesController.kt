package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.profile.Preset
import io.github.reyvanza.pocketslicer.profile.PresetEdits
import io.github.reyvanza.pocketslicer.profile.PresetIni
import io.github.reyvanza.pocketslicer.profile.PresetKind
import io.github.reyvanza.pocketslicer.profile.PresetStore
import io.github.reyvanza.pocketslicer.profile.ProfileIni
import io.github.reyvanza.pocketslicer.profile.ProfileLibrary
import io.github.reyvanza.pocketslicer.service.ProfileImporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

data class ImportReport(
    val names: List<String>,
    val source: String,
    val unknownKeys: List<String>,
    val problems: List<String>,
)

data class ProfilesState(
    val presets: Map<PresetKind, List<Preset>> = PresetKind.entries.associateWith { listOf(PresetStore.BUILT_IN.getValue(it)) },
    val active: Map<PresetKind, Preset> = PresetStore.BUILT_IN,
    val profileKey: String = "",
    val profilePath: String = "",
    val manageKind: PresetKind = PresetKind.PRINTER,
    val busy: Boolean = false,
    val report: ImportReport? = null,
    val message: String? = null,
) {
    fun active(kind: PresetKind): Preset = active.getValue(kind)
    fun presets(kind: PresetKind): List<Preset> = presets.getValue(kind)
}

data class PickedProfileFile(val displayName: String, val file: File)

class ProfilesController(
    private val scope: CoroutineScope,
    private val store: PresetStore,
    private val importer: ProfileImporter,
    private val io: CoroutineDispatcher,
    private val work: File,
    private val builtInVersion: String = "",
) {
    private val builtInLock = Mutex()
    private val _state = MutableStateFlow(ProfilesState())
    val state: StateFlow<ProfilesState> = _state.asStateFlow()

    init {
        _state.value = snapshot(ProfilesState())
        if (!store.hasBuiltInTexts(builtInVersion)) run(null) { ensureBuiltIns(); null }
    }

    fun activeProfilePath(): String = _state.value.profilePath

    fun showKind(kind: PresetKind) = _state.update { it.copy(manageKind = kind) }

    suspend fun textOf(id: String): String {
        ensureBuiltIns()
        return withContext(io) { store.text(id) }
    }

    fun import(pick: () -> PickedProfileFile) = run(null) {
        val picked = withContext(io) { pick() }
        val target = File(work, "import.ini")
        withContext(io) { work.mkdirs() }
        try {
            val outcome = try {
                importer.importProfile(picked.file.path, target.path)
            } finally {
                withContext(NonCancellable + io) { picked.file.delete() }
            }
            if (!outcome.ok) error(outcome.error.ifEmpty { "No OrcaSlicer settings found in this file" })
            val names = withContext(io) {
                val parts = PresetIni.split(target.readText())
                val wanted = mapOf(
                    PresetKind.PRINTER to outcome.info.printerName,
                    PresetKind.MATERIAL to outcome.info.filamentName,
                    PresetKind.PROCESS to outcome.info.processName,
                )
                val fallback = picked.displayName.substringBeforeLast('.').ifBlank { "Imported" }
                PresetKind.entries.map { kind ->
                    store.add(kind, wanted.getValue(kind).ifBlank { fallback }, parts.getValue(kind), origin = picked.displayName).name
                }
            }
            _state.update {
                it.copy(
                    report = ImportReport(
                        names,
                        picked.displayName,
                        outcome.unknownKeys,
                        outcome.problems.filter { p -> p.severity == EngineMessage.Severity.ERROR }.map { p -> p.text },
                    ),
                )
            }
            "Imported ${names.joinToString(" · ")}"
        } finally {
            withContext(NonCancellable + io) { target.delete() }
        }
    }

    fun select(kind: PresetKind, id: String) = run(null) {
        if (PresetStore.isBuiltIn(id)) ensureBuiltIns()
        withContext(io) { store.setActive(kind, id) }
        null
    }

    fun rename(id: String, name: String) = run(null) {
        withContext(io) { store.rename(id, name) }
        null
    }

    fun delete(id: String) = run(null) {
        ensureBuiltIns()
        withContext(io) { store.delete(id) }
        null
    }

    fun duplicate(id: String) = run(null) {
        ensureBuiltIns()
        val copy = withContext(io) { store.duplicate(id, activate = false) }
        "Copied as ${copy.name}"
    }

    fun addFromLibrary(kind: PresetKind, itemId: String) = run(null) {
        val item = ProfileLibrary.items(kind).firstOrNull { it.id == itemId } ?: error("Not in the library")
        ensureBuiltIns()
        val base = withContext(io) { store.text(store.active(kind).id) }
        val text = ProfileIni.patch(base, item.settings)
        check(kind, text)
        val added = withContext(io) { store.add(kind, item.name, text, origin = LIBRARY) }
        "Added ${added.name}"
    }

    fun saveEdits(id: String, text: String, onDone: () -> Unit = {}) = run(onDone) {
        val p = store.find(id) ?: error("The profile is gone")
        require(!p.builtIn) { "A built-in profile cannot be changed; save it under a new name" }
        check(p.kind, text, replacing = id)
        withContext(io) { store.update(id, text) }
        "Saved ${p.name}"
    }

    fun saveAsNew(kind: PresetKind, name: String, text: String, onDone: () -> Unit = {}) = run(onDone) {
        check(kind, text)
        val added = withContext(io) { store.add(kind, name, text, origin = store.active(kind).name) }
        "Saved as ${added.name}"
    }

    fun saveOverrides(
        changes: Map<String, String>,
        types: Map<String, String>,
        newNames: Map<PresetKind, String>?,
        onDone: () -> Unit = {},
    ) = run(onDone) {
        val groups = PresetEdits.byKind(changes)
        require(groups.isNotEmpty()) { "There are no changes to save" }
        ensureBuiltIns()
        val targets = groups.keys.associateWith { store.active(it) }
        if (newNames == null) require(targets.values.none { it.builtIn }) { "Built-in profiles cannot be changed; save as new" }
        val texts = withContext(io) { groups.mapValues { (kind, c) -> PresetEdits.apply(kind, store.text(targets.getValue(kind).id), c, types) } }
        checkAll(texts)
        val names = withContext(io) {
            texts.map { (kind, text) ->
                if (newNames == null) {
                    store.update(targets.getValue(kind).id, text)
                    targets.getValue(kind).name
                } else {
                    store.add(kind, newNames[kind].orEmpty().ifBlank { store.copyName(targets.getValue(kind).name) }, text, origin = targets.getValue(kind).name).name
                }
            }
        }
        "Saved ${names.joinToString(" · ")}"
    }

    fun reportShown() = _state.update { it.copy(report = null) }

    fun messageShown() = _state.update { it.copy(message = null) }

    private suspend fun ensureBuiltIns() = builtInLock.withLock {
        if (withContext(io) { store.hasBuiltInTexts(builtInVersion) }) return@withLock
        val file = File(work, "builtin.ini")
        withContext(io) { work.mkdirs() }
        try {
            val outcome = importer.importProfile("", file.path)
            if (!outcome.ok) error(outcome.error.ifEmpty { "Could not read the built-in profile" })
            withContext(io) { store.installBuiltIns(file.readText(), builtInVersion) }
        } finally {
            withContext(NonCancellable + io) { file.delete() }
        }
    }

    private suspend fun check(kind: PresetKind, text: String, replacing: String? = null) = checkAll(mapOf(kind to text), replacing)

    private suspend fun checkAll(texts: Map<PresetKind, String>, replacing: String? = null) {
        val parts = withContext(io) {
            PresetKind.entries.associateWith { k -> texts[k] ?: store.text(store.active(k).id) }
        }
        val file = File(work, "check.ini")
        val out = File(work, "check-out.ini")
        try {
            withContext(io) {
                work.mkdirs()
                file.writeText(PresetIni.compose(parts))
            }
            val outcome = importer.importProfile(file.path, out.path)
            if (!outcome.ok) error(outcome.error.ifEmpty { "The engine did not accept the settings" })
        } finally {
            withContext(NonCancellable + io) {
                file.delete()
                out.delete()
            }
        }
    }

    private fun run(onDone: (() -> Unit)?, block: suspend () -> String?) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null) }
        scope.launch {
            val result = try {
                Result.success(block())
            } catch (e: CancellationException) {
                _state.update { it.copy(busy = false) }
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            _state.update { st ->
                snapshot(st).copy(
                    busy = false,
                    message = result.fold({ it }, { e -> ErrorText.clean(e.message ?: e.javaClass.simpleName) }),
                )
            }
            if (result.isSuccess) onDone?.invoke()
        }
    }

    private fun snapshot(st: ProfilesState): ProfilesState {
        val presets = PresetKind.entries.associateWith { store.presets(it) }
        val active = PresetKind.entries.associateWith { store.active(it) }
        val path = runCatching { store.activePath() }.getOrElse { st.profilePath }
        val key = path + "|" + active.values.joinToString(",") { it.id }
        return st.copy(presets = presets, active = active, profileKey = key, profilePath = path)
    }

    companion object {
        const val LIBRARY = "Library"
    }
}
