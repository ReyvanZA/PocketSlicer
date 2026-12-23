package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.ModelEdit
import io.github.reyvanza.pocketslicer.model.CalibrationPrint
import io.github.reyvanza.pocketslicer.model.ImportedModel
import io.github.reyvanza.pocketslicer.model.ModelType
import org.json.JSONObject
import java.io.File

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
    val useObjectSettings: Boolean = true,
    val calibration: CalibrationPrint? = null,
) {
    fun model() = ImportedModel(modelName, modelType, File(modelPath), modelSize, calibration)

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
            settings.printByObject?.let { put("byObject", it) }
        }
        .put("advanced", JSONObject(advanced))
        .put("edits", ModelEdit.encode(edits))
        .put("thumb", thumbnail)
        .put("objectSettings", useObjectSettings)
        .apply { calibration?.let { put("calibration", it.toJson()) } }
        .toString()

    companion object {
        fun fromJson(text: String?): SavedSession? = runCatching {
            val o = JSONObject(text ?: return null)
            val type = ModelType.entries.first { it.extension == o.getString("type") }
            // A calibration print is only one with the range it was made for.
            val calibration = if (type == ModelType.CALIBRATION) {
                CalibrationPrint.fromJson(o.getString("calibration"))!!.also { require(it.problem() == null) }
            } else {
                null
            }
            val scale = o.optDouble("scale", 1.0)
            val advanced = o.optJSONObject("advanced")?.let { a -> a.keys().asSequence().associateWith { a.getString(it) } }.orEmpty()
            SavedSession(
                modelName = o.getString("name"),
                modelType = type,
                modelPath = o.getString("path"),
                modelSize = o.getLong("size"),
                plate = o.optInt("plate", 0).coerceAtLeast(0),
                centerOnBed = o.optBoolean("center", false),
                // A calibration print keeps its size and stands upright.
                layFlat = calibration == null && o.optBoolean("flat", false),
                scale = if (calibration == null && scale.isFinite() && scale in SliceController.MIN_SCALE..SliceController.MAX_SCALE) scale else 1.0,
                settings = QuickSettings(
                    layerHeight = if (o.has("layerHeight")) o.getDouble("layerHeight").takeIf { it.isFinite() && it > 0 } else null,
                    walls = if (o.has("walls")) o.getInt("walls").coerceIn(QuickSettings.MIN_WALLS, QuickSettings.MAX_WALLS) else null,
                    support = o.optString("support").let { s -> SupportChoice.entries.firstOrNull { it.name == s } },
                    buildPlateOnly = if (o.has("plateOnly")) o.getBoolean("plateOnly") else null,
                    printByObject = if (o.has("byObject")) o.getBoolean("byObject") else null,
                ),
                advanced = advanced,
                edits = ModelEdit.decode(o.optString("edits")).filter { calibration == null || it !is ModelEdit.LayOnFace },
                thumbnail = o.optBoolean("thumb", true),
                useObjectSettings = o.optBoolean("objectSettings", true),
                calibration = calibration,
            )
        }.getOrNull()
    }
}
