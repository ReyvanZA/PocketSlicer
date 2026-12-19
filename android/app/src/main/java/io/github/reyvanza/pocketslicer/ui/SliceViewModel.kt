package io.github.reyvanza.pocketslicer.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.reyvanza.pocketslicer.model.ModelFiles
import io.github.reyvanza.pocketslicer.model.ModelDownloader
import io.github.reyvanza.pocketslicer.model.ModelImporter
import io.github.reyvanza.pocketslicer.model.ModelLink
import io.github.reyvanza.pocketslicer.model.ModelUrl
import io.github.reyvanza.pocketslicer.printer.MoonrakerClient
import io.github.reyvanza.pocketslicer.printer.PrinterStore
import io.github.reyvanza.pocketslicer.profile.ProfileFiles
import io.github.reyvanza.pocketslicer.profile.ProfileStore
import io.github.reyvanza.pocketslicer.service.EngineClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

/** Holds the controllers across screen rotations; owns the engine connection. */
class SliceViewModel(app: Application, private val saved: androidx.lifecycle.SavedStateHandle) : AndroidViewModel(app) {
    private val client = EngineClient(app)
    private val importer = ModelImporter(app.contentResolver, File(app.cacheDir, "import"))
    private val downloader = ModelDownloader()
    val profiles = ProfilesController(viewModelScope, ProfileStore(File(app.filesDir, "profiles")), client, Dispatchers.IO)
    val printer = PrinterController(viewModelScope, PrinterStore(File(app.filesDir, "printer.json")), MoonrakerClient(), Dispatchers.IO)
    val controller = SliceController(
        viewModelScope,
        client,
        File(app.cacheDir, "gcode"),
        Dispatchers.IO,
        profilePath = profiles::activeProfilePath,
        uploading = { printer.sendingNow },
        previewDir = File(app.cacheDir, "preview"),
    )

    val advanced = AdvancedSettingsController(viewModelScope, client, profiles::activeProfilePath)

    init {
        // Android may end the app in the background: the model and choices come back from the saved state.
        SavedSession.fromJson(saved.get<String>(SESSION_KEY))?.let(controller::restore)
        viewModelScope.launch {
            controller.state.map { it.session() }.filterNotNull().distinctUntilChanged().collect { saved[SESSION_KEY] = it.toJson() }
        }
        // A different profile means different values behind the quick settings.
        viewModelScope.launch {
            profiles.state.map { it.active.id }.distinctUntilChanged().drop(1).collect { controller.profileChanged() }
        }
        // A send belongs to the result it was made for; results with the same name must not inherit it.
        viewModelScope.launch {
            controller.state.map { it.phase }.distinctUntilChanged().collect { if (it !is Phase.Sliced) printer.resultChanged() }
        }
    }

    fun open(uri: Uri) = controller.import { importer.import(uri) }

    /** A link another app shared with us. It only fills the "Open link" dialog: the user confirms before anything is fetched. */
    val sharedLink = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    fun shareLink(text: String?) { sharedLink.value = text?.takeIf { it.isNotBlank() } }

    /** Downloads the model behind a shared or pasted link (ModelUrl says which links work). */
    fun openLink(text: String?) = controller.import {
        when (val link = ModelUrl.resolve(text)) {
            is ModelLink.Unsupported -> throw IOException(link.reason)
            is ModelLink.Download -> {
                val target = importer.downloadTarget()
                try {
                    val got = downloader.download(link.url, link.nameHint, target)
                    importer.importFile(got.displayName, target)
                } finally {
                    target.delete() // a failed or refused download leaves nothing behind
                }
            }
        }
    }

    fun save(uri: Uri, name: String) =
        controller.save({ getApplication<Application>().contentResolver.openOutputStream(uri, "wt") }, name)

    /** Copies a picked OrcaSlicer file into the cache, named so the engine knows its kind. */
    fun importProfile(uri: Uri) = profiles.import {
        val resolver = getApplication<Application>().contentResolver
        var size: Long? = null
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(1)) size = c.getLong(1)
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        } ?: uri.lastPathSegment ?: "profile"
        ProfileFiles.sizeProblem(size)?.let { throw IOException(it) }
        val header = (resolver.openInputStream(uri) ?: throw IOException("Could not open the file")).use {
            ProfileFiles.readHeader(it)
        }
        val kind = ProfileFiles.detect(name, header)
            ?: throw IOException("This is not an OrcaSlicer project (.3mf) or G-code file")
        val dir = File(getApplication<Application>().cacheDir, "profile-import")
        dir.deleteRecursively()
        val target = File(dir, "source." + kind.extension)
        (resolver.openInputStream(uri) ?: throw IOException("Could not open the file")).use {
            ModelFiles.copyAtomically(it, target, ProfileFiles.MAX_BYTES)
        }
        PickedProfileFile(name, target)
    }

    /** Imports the open project's own settings as a profile, which then becomes the active one. */
    fun useProjectSettings() {
        val model = controller.state.value.model ?: return
        profiles.import {
            // The import deletes its source afterwards, so it gets a copy.
            val dir = File(getApplication<Application>().cacheDir, "profile-import")
            dir.deleteRecursively()
            val target = File(dir, "source.3mf")
            model.file.inputStream().use { ModelFiles.copyAtomically(it, target) }
            PickedProfileFile(model.displayName, target)
        }
    }

    private companion object {
        const val SESSION_KEY = "session"
    }

    override fun onCleared() {
        client.close()
    }
}
