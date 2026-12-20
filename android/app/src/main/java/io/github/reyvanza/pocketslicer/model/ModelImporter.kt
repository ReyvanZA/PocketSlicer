package io.github.reyvanza.pocketslicer.model

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException

data class ImportedModel(
    val displayName: String,
    val type: ModelType,
    /** The app's own copy, which the engine process reads. */
    val file: File,
    val sizeBytes: Long,
)

/**
 * Copies a model the user picked or shared into the app's cache. The engine
 * process cannot read another app's content URI, and a copy also stays
 * readable if the other app revokes access while slicing.
 */
class ModelImporter(private val resolver: ContentResolver, private val importDir: File) {

    fun import(uri: Uri): ImportedModel {
        if (!UriPolicy.isOpenableScheme(uri.scheme)) throw IOException("Only files shared by another app can be opened")
        var name: String? = null
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val s = c.getColumnIndex(OpenableColumns.SIZE)
                if (n >= 0 && !c.isNull(n)) name = c.getString(n)
                if (s >= 0 && !c.isNull(s)) size = c.getLong(s)
            }
        }
        if (name == null) name = uri.lastPathSegment

        val header = open(uri).use { ModelFiles.readHeader(it) }
        val type = ModelFiles.detect(name, header, size)
            ?: throw IOException("This is not an STL or 3MF file")

        val target = File(importDir, "model." + type.extension) // the engine needs a lower-case extension
        // copyAtomically replaces an older copy only once the new one is complete,
        // so a failed import leaves the loaded model in place.
        val copied = open(uri).use { ModelFiles.copyAtomically(it, target) }
        // One model at a time: a model of the other type goes now.
        importDir.listFiles()?.forEach { if (it != target) it.delete() }
        return ImportedModel(name ?: target.name, type, target, copied)
    }

    /**
     * Takes a finished download. Same checks and result as [import]; [file]
     * is moved into place, so it must be on the same disk (the cache).
     */
    fun importFile(displayName: String?, file: File): ImportedModel {
        val size = file.length()
        val header = file.inputStream().use { ModelFiles.readHeader(it) }
        val type = ModelFiles.detect(displayName, header, size)
        if (type == null) {
            file.delete()
            throw IOException("This is not an STL or 3MF file")
        }
        val target = File(importDir, "model." + type.extension)
        importDir.mkdirs()
        if (!file.renameTo(target)) throw IOException("Could not store the downloaded file")
        importDir.listFiles()?.forEach { if (it != target) it.delete() }
        return ImportedModel(displayName ?: target.name, type, target, size)
    }

    /** Where a download is written before [importFile] checks it. */
    fun downloadTarget(): File = File(importDir, "download.tmp")

    private fun open(uri: Uri) = resolver.openInputStream(uri) ?: throw IOException("Could not open the file")
}
