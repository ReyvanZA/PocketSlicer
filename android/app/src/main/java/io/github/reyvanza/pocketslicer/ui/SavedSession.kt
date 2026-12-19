package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.ModelEdit
import io.github.reyvanza.pocketslicer.model.ImportedModel
import io.github.reyvanza.pocketslicer.model.ModelType
import org.json.JSONObject
import java.io.File

/**
 * What the user had set up: the loaded model (the app's own copy of it) and
 * the choices made for it. Kept in the saved instance state, so that Android
 * ending the app in the background does not lose it. A G-code result is not
 * kept: slicing again is quick. No Android types: unit-tested on the JVM.
 */
data class SavedSession(
    val modelName: String,
    val modelType: ModelType,
    val modelPath: String,
    val modelSize: Long,
    val plate: Int = 0,
    val centerOnBed: Boolean = false,
    val layFlat: Boolean = false,
    val scale: Double = 1.0,
    val settings: QuickSettings = QuickSettings(),
    val advanced: Map<String, String> = emptyMap(),
    val edits: List<ModelEdit> = emptyList(),
    val thumbnail: Boolean = true,
) {
    fun model() = ImportedModel(modelName, modelType, File(modelPath), modelSize)

    fun toJson(): String = JSONObject()
        .put("name", modelName)
        .put("type", modelType.extension)
        .put("path", modelPath)
        .put("size", modelSize)
        .put("plate", plate)
        .put("center", centerOnBed)
        .put("flat", layFlat)
        .put("scale", scale)
        .apply {
            settings.layerHeight?.let { put("layerHeight", it) }
            settings.walls?.let { put("walls", it) }
            settings.support?.let { put("support", it.name) }
            settings.buildPlateOnly?.let { put("plateOnly", it) }
        }
        .put("advanced", JSONObject(advanced))
        .put("edits", ModelEdit.encode(edits))
        .put("thumb", thumbnail)
        .toString()

    companion object {
        /** Reads what [toJson] wrote; null for anything damaged or from an unknown version. */
        fun fromJson(text: String?): SavedSession? = runCatching {
            val o = JSONObject(text ?: return null)
            val type = ModelType.entries.first { it.extension == o.getString("type") }
            val scale = o.optDouble("scale", 1.0)
            val advanced = o.optJSONObject("advanced")?.let { a -> a.keys().asSequence().associateWith { a.getString(it) } }.orEmpty()
            SavedSession(
                modelName = o.getString("name"),
                modelType = type,
                modelPath = o.getString("path"),
                modelSize = o.getLong("size"),
                plate = o.optInt("plate", 0).coerceAtLeast(0),
                centerOnBed = o.optBoolean("center", false),
                layFlat = o.optBoolean("flat", false),
                scale = if (scale.isFinite() && scale in SliceController.MIN_SCALE..SliceController.MAX_SCALE) scale else 1.0,
                settings = QuickSettings(
                    layerHeight = if (o.has("layerHeight")) o.getDouble("layerHeight").takeIf { it.isFinite() && it > 0 } else null,
                    walls = if (o.has("walls")) o.getInt("walls").coerceIn(QuickSettings.MIN_WALLS, QuickSettings.MAX_WALLS) else null,
                    support = o.optString("support").let { s -> SupportChoice.entries.firstOrNull { it.name == s } },
                    buildPlateOnly = if (o.has("plateOnly")) o.getBoolean("plateOnly") else null,
                ),
                advanced = advanced,
                edits = ModelEdit.decode(o.optString("edits")),
                thumbnail = o.optBoolean("thumb", true),
            )
        }.getOrNull()
    }
}
