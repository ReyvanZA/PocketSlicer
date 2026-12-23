package io.github.reyvanza.pocketslicer.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.model.CalibrationPrint
import io.github.reyvanza.pocketslicer.model.ModelFiles
import io.github.reyvanza.pocketslicer.model.ModelDownloader
import io.github.reyvanza.pocketslicer.model.ModelImporter
import io.github.reyvanza.pocketslicer.model.ModelLink
import io.github.reyvanza.pocketslicer.model.ModelUrl
import io.github.reyvanza.pocketslicer.printer.PrinterLinks
import io.github.reyvanza.pocketslicer.printer.KeystoreSecretBox
import io.github.reyvanza.pocketslicer.printer.PrinterStore
import io.github.reyvanza.pocketslicer.profile.ProfileFiles
import io.github.reyvanza.pocketslicer.profile.PresetKind
import io.github.reyvanza.pocketslicer.profile.PresetStore
import io.github.reyvanza.pocketslicer.service.EngineClient
import io.github.reyvanza.pocketslicer.text.Texts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

class SliceViewModel(app: Application, private val saved: androidx.lifecycle.SavedStateHandle) : AndroidViewModel(app) {
    private val client = EngineClient(app)
    private val importer = ModelImporter(app.contentResolver, File(app.cacheDir, "import"))
    private val downloader = ModelDownloader()
    val profiles = ProfilesController(
        viewModelScope,
        PresetStore(File(app.filesDir, "profiles")),
        client,
        Dispatchers.IO,
        File(app.cacheDir, "profile-work"),
        "${io.github.reyvanza.pocketslicer.BuildConfig.VERSION_CODE}-${io.github.reyvanza.pocketslicer.BuildConfig.SOURCE_REVISION}",
    )
    val editor = PresetEditController(viewModelScope, client, profiles)
    val printer = PrinterController(viewModelScope, PrinterStore(File(app.filesDir, "printer.json"), KeystoreSecretBox()), PrinterLinks(), Dispatchers.IO)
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
        val restored = SavedSession.fromJson(saved.get<String>(SESSION_KEY))?.let(controller::restore) ?: false
        if (!restored) controller.stopStraySlice()
        viewModelScope.launch {
            // No model is saved as well: a model whose reading was stopped must not come back with the app.
            controller.state.map { it.session() }.distinctUntilChanged().collect { saved[SESSION_KEY] = it?.toJson() }
        }
        viewModelScope.launch {
            profiles.state.map { it.profileKey }.distinctUntilChanged().drop(1).collect { controller.profileChanged() }
        }
        viewModelScope.launch {
            controller.state.map { it.phase }.distinctUntilChanged().collect { if (it !is Phase.Sliced) printer.resultChanged() }
        }
    }

    fun open(uri: Uri) = controller.import { importer.import(uri) }

    /** Loads a calibration print in place of a model. */
    fun calibrate(print: CalibrationPrint) = controller.import { importer.calibration(print) }

    /** Saves what a calibration print's result changes into the active profiles, or into new ones. */
    fun saveCalibration(changes: Map<String, String>, newNames: Map<PresetKind, String>?) {
        if (changes.isEmpty()) return
        val types = advanced.state.value.defs.associate { it.key to it.type }
        profiles.saveOverrides(changes, types, newNames)
    }

    val sharedLink = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    fun shareLink(text: String?) { sharedLink.value = text?.takeIf { it.isNotBlank() } }

    fun openLink(text: String?) = controller.import {
        when (val link = ModelUrl.resolve(text)) {
            is ModelLink.Unsupported -> throw IOException(link.reason)
            is ModelLink.Download -> {
                val target = importer.downloadTarget()
                try {
                    val got = downloader.download(link.url, link.nameHint, target)
                    importer.importFile(got.displayName, target)
                } finally {
                    target.delete()
                }
            }
        }
    }

    fun save(uri: Uri, name: String) =
        controller.save({ getApplication<Application>().contentResolver.openOutputStream(uri, "wt") }, name)

    fun importProfile(uri: Uri) = profiles.import {
        val resolver = getApplication<Application>().contentResolver
        var size: Long? = null
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(1)) size = c.getLong(1)
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        } ?: uri.lastPathSegment ?: "profile"
        ProfileFiles.sizeProblem(size)?.let { throw IOException(it) }
        val header = (resolver.openInputStream(uri) ?: throw IOException(Texts.of(R.string.file_not_opened))).use {
            ProfileFiles.readHeader(it)
        }
        val kind = ProfileFiles.detect(name, header)
            ?: throw IOException(Texts.of(R.string.profile_wrong_file))
        val dir = File(getApplication<Application>().cacheDir, "profile-import")
        dir.deleteRecursively()
        val target = File(dir, "source." + kind.extension)
        (resolver.openInputStream(uri) ?: throw IOException(Texts.of(R.string.file_not_opened))).use {
            ModelFiles.copyAtomically(it, target, ProfileFiles.MAX_BYTES)
        }
        PickedProfileFile(name, target)
    }

    fun saveToProfile(newNames: Map<PresetKind, String>?) {
        val changes = controller.pendingChanges()
        if (changes.isEmpty()) return
        val types = advanced.state.value.defs.associate { it.key to it.type }
        profiles.saveOverrides(changes, types, newNames)
    }

    fun useProjectSettings() {
        val model = controller.state.value.model ?: return
        profiles.import {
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
