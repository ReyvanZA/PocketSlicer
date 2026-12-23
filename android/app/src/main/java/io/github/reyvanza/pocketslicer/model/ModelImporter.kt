package io.github.reyvanza.pocketslicer.model

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.text.Texts
import java.io.File
import java.io.IOException

data class ImportedModel(
    val displayName: String,
    val type: ModelType,
    val file: File,
    val sizeBytes: Long,
    /** The calibration print this is, when it is one. */
    val calibration: CalibrationPrint? = null,
) {
    /** What the screens call it. [displayName] also names the G-code file. */
    val title: String get() = calibration?.test?.modelName ?: displayName
}

class ModelImporter(private val resolver: ContentResolver, private val importDir: File) {

    fun import(uri: Uri): ImportedModel {
        if (!UriPolicy.isOpenableScheme(uri.scheme)) throw IOException(Texts.of(R.string.model_only_shared))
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
            ?: throw IOException(ModelFiles.NOT_A_MODEL)

        val target = File(importDir, "model." + type.extension)
        val copied = open(uri).use { ModelFiles.copyAtomically(it, target) }
        ModelFiles.clearOldModels(importDir, target)
        return ImportedModel(name ?: target.name, type, target, copied)
    }

    fun importFile(displayName: String?, file: File): ImportedModel {
        val size = file.length()
        val header = file.inputStream().use { ModelFiles.readHeader(it) }
        val type = ModelFiles.detect(displayName, header, size)
        if (type == null) {
            file.delete()
            throw IOException(ModelFiles.NOT_A_MODEL)
        }
        val target = File(importDir, "model." + type.extension)
        importDir.mkdirs()
        if (!file.renameTo(target)) throw IOException(Texts.of(R.string.model_not_stored))
        ModelFiles.clearOldModels(importDir, target)
        return ImportedModel(displayName ?: target.name, type, target, size)
    }

    /** A calibration print in place of a model: the file tells the engine which test to make. */
    fun calibration(print: CalibrationPrint): ImportedModel {
        print.problem()?.let { throw IOException(it) }
        val target = File(importDir, "model." + ModelType.CALIBRATION.extension)
        val copied = ModelFiles.copyAtomically(print.toJson().byteInputStream(), target)
        ModelFiles.clearOldModels(importDir, target)
        return ImportedModel(print.test.fileName, ModelType.CALIBRATION, target, copied, print)
    }

    fun downloadTarget(): File = File(importDir, "download.tmp")

    private fun open(uri: Uri) = resolver.openInputStream(uri) ?: throw IOException(Texts.of(R.string.file_not_opened))
}
