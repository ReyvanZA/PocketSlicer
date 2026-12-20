package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.profile.ProfileIni
import io.github.reyvanza.pocketslicer.profile.ProfileLibrary
import io.github.reyvanza.pocketslicer.profile.ProfileStore
import io.github.reyvanza.pocketslicer.profile.StoredProfile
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
import kotlinx.coroutines.withContext
import java.io.File

data class ProfilesState(
    val profiles: List<StoredProfile> = emptyList(),
    val active: StoredProfile = ProfileStore.BUILT_IN,
    /** An import or copy is running. */
    val busy: Boolean = false,
    /** The profile just imported, to show what was skipped and what OrcaSlicer flagged. */
    val justImported: StoredProfile? = null,
    /** A one-off message; cleared with [ProfilesController.messageShown]. */
    val message: String? = null,
)

/** A profile source the user picked, already copied into the app's cache. */
data class PickedProfileFile(val displayName: String, val file: File)

/**
 * The profile list: import from OrcaSlicer files, choose, rename, duplicate,
 * delete. No Android types, so it is unit-tested on the JVM. Main thread; [io]
 * runs file work.
 */
class ProfilesController(
    private val scope: CoroutineScope,
    private val store: ProfileStore,
    private val importer: ProfileImporter,
    private val io: CoroutineDispatcher,
) {
    private val _state = MutableStateFlow(ProfilesState(store.profiles(), store.active()))
    val state: StateFlow<ProfilesState> = _state.asStateFlow()

    /** The settings file a slice uses now ("" = built-in). */
    fun activeProfilePath(): String = store.pathOf(store.active())

    /** Imports a picked OrcaSlicer project 3MF or G-code ([pick] copies it into the cache). */
    fun import(pick: () -> PickedProfileFile) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null, justImported = null) }
        scope.launch {
            var target: File? = null
            val result = runCatching {
                val picked = withContext(io) { pick() }
                val (id, file) = withContext(io) { store.newFile() }
                target = file
                val outcome = try {
                    importer.importProfile(picked.file.path, file.path)
                } finally {
                    withContext(io) { picked.file.delete() }
                }
                if (!outcome.ok) error(outcome.error.ifEmpty { "No OrcaSlicer settings found in this file" })
                withContext(io) {
                    store.add(
                        StoredProfile(
                            id = id,
                            name = ProfileStore.defaultName(outcome.info, picked.displayName),
                            info = outcome.info,
                            unknownKeys = outcome.unknownKeys,
                            problems = outcome.problems.filter { it.severity == EngineMessage.Severity.ERROR }.map { it.text },
                            importedFrom = picked.displayName,
                        ),
                    )
                }
            }
            if (result.isFailure) withContext(io) { target?.delete() }
            result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            refresh(
                busy = false,
                justImported = result.getOrNull(),
                message = result.fold(
                    { "Imported ${it.name}" },
                    { e -> "Could not import the profile: ${ErrorText.clean(e.message ?: e.javaClass.simpleName)}" },
                ),
            )
        }
    }

    fun select(id: String) = mutate { store.setActive(id) }

    fun rename(id: String, name: String) = mutate { store.rename(id, name) }

    fun delete(id: String) = mutate { store.delete(id) }

    /** Copies a profile. The built-in one is not a file the app can copy, so the engine writes it out. */
    fun duplicate(id: String) {
        if (_state.value.busy) return
        val profile = store.find(id) ?: return
        if (!profile.builtIn) {
            mutate { store.duplicate(id) }
            return
        }
        _state.update { it.copy(busy = true, message = null) }
        scope.launch {
            val (newId, file) = withContext(io) { store.newFile() }
            val result = runCatching {
                val outcome = importer.importProfile("", file.path)
                if (!outcome.ok) error(outcome.error)
                withContext(io) {
                    store.add(profile.copy(id = newId, name = store.copyName(profile.name.removeSuffix(" (built in)")), builtIn = false))
                }
            }
            if (result.isFailure) withContext(io) { file.delete() }
            result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
            refresh(busy = false, message = result.fold({ "Copied as ${it.name}" }, { e -> "Could not copy the profile: ${e.message}" }))
        }
    }

    /**
     * Adds a profile made from the active one with a library printer and/or material put on top
     * (see [ProfileLibrary]) and makes it active. The settings file is patched, then read back by
     * the engine, so what is stored is what OrcaSlicer checked.
     */
    fun addFromLibrary(printerId: String?, materialId: String?) {
        if (_state.value.busy) return
        val printer = printerId?.let { ProfileLibrary.find(it, ProfileLibrary.Kind.PRINTER) }
        val material = materialId?.let { ProfileLibrary.find(it, ProfileLibrary.Kind.MATERIAL) }
        if (printer == null && material == null) return
        val base = store.active()
        _state.update { it.copy(busy = true, message = null, justImported = null) }
        scope.launch {
            var target: File? = null
            val result = runCatching {
                val (id, file) = withContext(io) { store.newFile() }
                target = file
                if (base.builtIn) {
                    val copied = importer.importProfile("", file.path)
                    if (!copied.ok) error(copied.error.ifEmpty { "Could not copy the built-in profile" })
                } else {
                    withContext(io) { File(store.pathOf(base)).copyTo(file, overwrite = true) }
                }
                withContext(io) { patchFile(file, ProfileLibrary.settings(printer, material)) }
                // Read back in place: nothing is left at the file unless the engine accepts it.
                val outcome = importer.importProfile(file.path, file.path)
                if (!outcome.ok) error(outcome.error.ifEmpty { "The engine did not accept the settings" })
                withContext(io) {
                    store.add(
                        StoredProfile(
                            id = id,
                            name = ProfileLibrary.profileName(printer, material, base),
                            info = outcome.info,
                            unknownKeys = outcome.unknownKeys,
                            problems = outcome.problems.filter { it.severity == EngineMessage.Severity.ERROR }.map { it.text },
                            importedFrom = "Library",
                        ),
                    )
                }
            }
            if (result.isFailure) withContext(NonCancellable + io) { target?.delete() }
            result.exceptionOrNull()?.let { if (it is CancellationException) { _state.update { st -> st.copy(busy = false) }; throw it } }
            refresh(
                busy = false,
                message = result.fold(
                    { "Added ${it.name}" },
                    { e -> "Could not add from the library: ${ErrorText.clean(e.message ?: e.javaClass.simpleName)}" },
                ),
            )
        }
    }

    private fun patchFile(file: File, settings: List<ProfileLibrary.Setting>) {
        val patched = ProfileIni.patch(file.readText(), settings)
        val tmp = File(file.path + ".patch")
        tmp.writeText(patched)
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw java.io.IOException("Could not write the profile")
        }
    }

    fun importReportShown() = _state.update { it.copy(justImported = null) }

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun mutate(change: () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null) }
        scope.launch {
            val error = withContext(io) { runCatching(change).exceptionOrNull() }
            if (error is CancellationException) throw error
            refresh(busy = false, message = error?.let { it.message ?: it.javaClass.simpleName })
        }
    }

    private fun refresh(busy: Boolean = _state.value.busy, justImported: StoredProfile? = _state.value.justImported, message: String? = null) {
        _state.update {
            it.copy(
                profiles = store.profiles(),
                active = store.active(),
                busy = busy,
                justImported = justImported,
                message = message,
            )
        }
    }
}
