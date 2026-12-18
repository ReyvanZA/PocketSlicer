package io.github.reyvanza.pocketslicer.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.reyvanza.pocketslicer.model.ModelImporter
import io.github.reyvanza.pocketslicer.service.EngineClient
import kotlinx.coroutines.Dispatchers
import java.io.File

/** Holds the [SliceController] across screen rotations; owns the engine connection. */
class SliceViewModel(app: Application) : AndroidViewModel(app) {
    private val client = EngineClient(app)
    private val importer = ModelImporter(app.contentResolver, File(app.cacheDir, "import"))
    val controller = SliceController(viewModelScope, client, File(app.cacheDir, "gcode"), Dispatchers.IO)

    fun open(uri: Uri) = controller.import { importer.import(uri) }

    fun save(uri: Uri, name: String) =
        controller.save({ getApplication<Application>().contentResolver.openOutputStream(uri, "wt") }, name)

    override fun onCleared() {
        client.close()
    }
}
