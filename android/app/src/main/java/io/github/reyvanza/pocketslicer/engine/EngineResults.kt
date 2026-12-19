package io.github.reyvanza.pocketslicer.engine

import org.json.JSONArray
import org.json.JSONObject

/** One message from the engine: a notice, a validation result or a slicing warning. */
data class EngineMessage(
    val severity: Severity,
    val text: String,
    val optionKey: String = "",
) {
    enum class Severity { INFO, WARNING, ERROR }
}

data class LoadOutcome(
    val ok: Boolean,
    val error: String,
    val notices: List<EngineMessage> = emptyList(),
    /** The file is an OrcaSlicer project with its own settings. */
    val hasEmbeddedProfile: Boolean = false,
)

/** One plate of a project (an STL is one unnamed plate). */
data class PlateInfo(val index: Int, val name: String, val objectCount: Int)

/** One object of the selected plate, as placed: size in mm and whether it fits the bed. */
data class ObjectSummary(
    val name: String,
    val sizeX: Double,
    val sizeY: Double,
    val sizeZ: Double,
    val instances: Int = 1,
    val parts: Int = 1,
    val negativeVolumes: Int = 0,
    val fits: Boolean = true,
    /** Mesh triangles of one copy, for the large-model warning. */
    val triangles: Long = 0,
)

data class ModelInfo(
    val plates: List<PlateInfo> = emptyList(),
    val selected: Int = 0,
    val objects: List<ObjectSummary> = emptyList(),
    /** Scale factor at which the plate's objects would fit the bed (relative to now); 0 = unknown. */
    val fitScale: Double = 0.0,
)

/**
 * Where and how the model is printed: the plate, then the model tools in this
 * order: lay flat, uniform scale (1 = unchanged), centre on the bed, then the 3D view's [edits].
 */
data class Placement(
    val plate: Int = 0,
    val layFlat: Boolean = false,
    val scale: Double = 1.0,
    val centerOnBed: Boolean = false,
    /** Changes made in the 3D view, applied last, in order. */
    val edits: List<ModelEdit> = emptyList(),
)

data class PlaceOutcome(val ok: Boolean, val error: String)

/** Whether the 3D viewer's file of the plate was written (SlicingEngine.writePreview). */
data class PreviewOutcome(val ok: Boolean, val error: String)

/** What a profile file holds, split into OrcaSlicer's printer, filament and process parts. */
data class ProfileInfo(
    val printerName: String = "",
    val filamentName: String = "",
    val processName: String = "",
    /** Program that wrote the file, e.g. "OrcaSlicer 2.5.3"; may be empty. */
    val source: String = "",
    val printerKeys: Int = 0,
    val filamentKeys: Int = 0,
    val processKeys: Int = 0,
)

data class ProfileOutcome(
    val ok: Boolean,
    val error: String,
    val substitutedKeys: List<String> = emptyList(),
    /** Settings this engine version does not have; skipped. */
    val unknownKeys: List<String> = emptyList(),
    val info: ProfileInfo = ProfileInfo(),
    /** OrcaSlicer's config validation of the settings. */
    val problems: List<EngineMessage> = emptyList(),
)

data class SaveOutcome(val ok: Boolean, val error: String)
data class OptionsOutcome(
    val ok: Boolean,
    val error: String = "",
    /** The setting that was refused, if any. */
    val optionKey: String = "",
)

data class SliceStats(
    val printTimeS: Double,
    val filamentMm: Double,
    val filamentG: Double,
    val layerCount: Int,
    /** Filament cost (not the printer's hourly cost) in the profile's currency; 0 without a price, NaN when unknown. */
    val cost: Double = Double.NaN,
    /** E.g. "PLA"; "" when unknown. */
    val filamentType: String = "",
    /** Layer height sliced with, in mm; NaN when unknown. */
    val layerHeight: Double = Double.NaN,
)

/** One setting of the advanced list (Engine::setting_defs). */
data class SettingDef(
    val key: String,
    val label: String,
    val category: String,
    val tooltip: String = "",
    /** bool, int, float, percent, float_or_percent, string or enum. */
    val type: String,
    val unit: String = "",
    /** process or filament. */
    val part: String = "process",
    /** simple, advanced or expert. */
    val mode: String = "simple",
    val enumValues: List<String> = emptyList(),
    val enumLabels: List<String> = emptyList(),
    val min: Double? = null,
    val max: Double? = null,
)

data class SliceOutcome(
    val ok: Boolean,
    val canceled: Boolean,
    val error: String,
    val warnings: List<EngineMessage> = emptyList(),
    val stats: SliceStats? = null,
)

data class Progress(val percent: Int, val stage: String)

/**
 * Reads the JSON the native bridge returns (engine/jni/bridge.h documents the
 * shapes). Missing fields get safe defaults, so a result the bridge built from
 * an exception (only "ok" and "error") still parses.
 */
object EngineJson {
    fun loadOutcome(json: String): LoadOutcome {
        val o = JSONObject(json)
        return LoadOutcome(
            ok = o.optBoolean("ok", false),
            error = o.optString("error", ""),
            notices = messages(o.optJSONArray("notices")),
            hasEmbeddedProfile = o.optBoolean("hasEmbeddedProfile", false),
        )
    }

    /** Plates and objects; a failed call (only "ok" and "error") throws, as no model can stand in for one. */
    fun modelInfo(json: String): ModelInfo {
        val o = JSONObject(json)
        if (!o.optBoolean("ok", false)) throw IllegalStateException(o.optString("error", "Could not describe the model"))
        val plates = o.optJSONArray("plates") ?: JSONArray()
        val objects = o.optJSONArray("objects") ?: JSONArray()
        return ModelInfo(
            plates = List(plates.length()) { i ->
                val p = plates.getJSONObject(i)
                PlateInfo(p.optInt("index", i), p.optString("name", ""), p.optInt("objectCount", 0))
            },
            selected = o.optInt("selected", 0),
            fitScale = number(o, "fitScale").takeIf { it.isFinite() } ?: 0.0,
            objects = List(objects.length()) { i ->
                val m = objects.getJSONObject(i)
                ObjectSummary(
                    name = m.optString("name", ""),
                    sizeX = number(m, "sizeX"),
                    sizeY = number(m, "sizeY"),
                    sizeZ = number(m, "sizeZ"),
                    instances = m.optInt("instances", 1),
                    parts = m.optInt("parts", 1),
                    negativeVolumes = m.optInt("negativeVolumes", 0),
                    fits = m.optBoolean("fits", false),
                    triangles = m.optLong("triangles", 0),
                )
            },
        )
    }

    fun placeOutcome(json: String): PlaceOutcome {
        val o = JSONObject(json)
        return PlaceOutcome(o.optBoolean("ok", false), o.optString("error", ""))
    }

    fun previewOutcome(json: String): PreviewOutcome {
        val o = JSONObject(json)
        return PreviewOutcome(o.optBoolean("ok", false), o.optString("error", ""))
    }

    fun profileOutcome(json: String): ProfileOutcome {
        val o = JSONObject(json)
        return ProfileOutcome(
            ok = o.optBoolean("ok", false),
            error = o.optString("error", ""),
            substitutedKeys = strings(o.optJSONArray("substitutedKeys")),
            unknownKeys = strings(o.optJSONArray("unknownKeys")),
            info = profileInfo(o.optJSONObject("info")),
            problems = messages(o.optJSONArray("problems")),
        )
    }

    fun profileInfo(o: JSONObject?): ProfileInfo {
        if (o == null) return ProfileInfo()
        return ProfileInfo(
            printerName = o.optString("printerName", ""),
            filamentName = o.optString("filamentName", ""),
            processName = o.optString("processName", ""),
            source = o.optString("source", ""),
            printerKeys = o.optInt("printerKeys", 0),
            filamentKeys = o.optInt("filamentKeys", 0),
            processKeys = o.optInt("processKeys", 0),
        )
    }

    fun saveOutcome(json: String): SaveOutcome {
        val o = JSONObject(json)
        return SaveOutcome(o.optBoolean("ok", false), o.optString("error", ""))
    }

    /** Validation messages; a failed call becomes one error message. */
    fun validation(json: String): List<EngineMessage> {
        val o = JSONObject(json)
        if (!o.optBoolean("ok", false)) {
            return listOf(EngineMessage(EngineMessage.Severity.ERROR, o.optString("error", "Validation failed")))
        }
        return messages(o.optJSONArray("messages"))
    }

    fun sliceOutcome(json: String): SliceOutcome {
        val o = JSONObject(json)
        val ok = o.optBoolean("ok", false)
        return SliceOutcome(
            ok = ok,
            canceled = o.optBoolean("canceled", false),
            error = o.optString("error", ""),
            warnings = messages(o.optJSONArray("warnings")),
            stats = if (!ok) null else SliceStats(
                printTimeS = number(o, "printTimeS"),
                filamentMm = number(o, "filamentMm"),
                filamentG = number(o, "filamentG"),
                layerCount = o.optInt("layerCount", 0),
                cost = number(o, "cost"),
                filamentType = o.optString("filamentType", ""),
                layerHeight = number(o, "layerHeight"),
            ),
        )
    }

    /** The advanced list's settings; a failed call throws. */
    fun settingDefs(json: String): List<SettingDef> {
        val o = JSONObject(json)
        if (!o.optBoolean("ok", false)) throw IllegalStateException(o.optString("error", "Could not read the settings list"))
        val list = o.optJSONArray("settings") ?: return emptyList()
        return List(list.length()) { i ->
            val d = list.getJSONObject(i)
            SettingDef(
                key = d.getString("key"),
                label = d.optString("label", ""),
                category = d.optString("category", ""),
                tooltip = d.optString("tooltip", ""),
                type = d.optString("type", "string"),
                unit = d.optString("unit", ""),
                part = d.optString("part", "process"),
                mode = d.optString("mode", "simple"),
                enumValues = strings(d.optJSONArray("enumValues")),
                enumLabels = strings(d.optJSONArray("enumLabels")),
                min = if (d.has("min") && !d.isNull("min")) d.optDouble("min") else null,
                max = if (d.has("max") && !d.isNull("max")) d.optDouble("max") else null,
            )
        }
    }

    fun optionsOutcome(json: String): OptionsOutcome {
        val o = JSONObject(json)
        return OptionsOutcome(o.optBoolean("ok", false), o.optString("error", ""), o.optString("optionKey", ""))
    }

    /** Setting values; a failed call (only "ok" and "error") throws, as no value can stand in for one. */
    fun optionValues(json: String): Map<String, String> {
        val o = JSONObject(json)
        if (!o.optBoolean("ok", false)) throw IllegalStateException(o.optString("error", "Could not read the settings"))
        val values = o.optJSONObject("values") ?: return emptyMap()
        return values.keys().asSequence().associateWith { values.optString(it, "") }
    }

    /**
     * Setting changes as the bridge reads them: one "key=value" line each
     * (engine/jni/bridge.h). OrcaSlicer's text format never puts a line break in
     * a value, so one there, or a key that could not be split back, is a bug.
     */
    fun encodeOptions(overrides: Map<String, String>): String = buildString {
        for ((key, value) in overrides) {
            require(key.isNotEmpty() && key.none { it == '=' || it == '\n' || it == '\r' }) { "Bad setting name: $key" }
            require(value.none { it == '\n' || it == '\r' }) { "Line break in the value of $key" }
            append(key).append('=').append(value).append('\n')
        }
    }

    /** Setting names for [optionValues], one per line. */
    fun encodeKeys(keys: List<String>): String = buildString {
        for (key in keys) {
            require(key.isNotEmpty() && key.none { it == '\n' || it == '\r' }) { "Bad setting name: $key" }
            append(key).append('\n')
        }
    }

    fun progress(json: String): Progress {
        val o = JSONObject(json)
        return Progress(o.optInt("percent", -1), o.optString("stage", ""))
    }

    private fun strings(array: JSONArray?): List<String> =
        if (array == null) emptyList() else List(array.length()) { array.optString(it) }

    private fun number(o: JSONObject, key: String): Double =
        if (o.isNull(key)) Double.NaN else o.optDouble(key, Double.NaN)

    private fun messages(array: JSONArray?): List<EngineMessage> {
        if (array == null) return emptyList()
        return List(array.length()) { i ->
            val m = array.getJSONObject(i)
            EngineMessage(
                severity = when (m.optString("severity")) {
                    "error" -> EngineMessage.Severity.ERROR
                    "warning" -> EngineMessage.Severity.WARNING
                    else -> EngineMessage.Severity.INFO
                },
                text = m.optString("text", ""),
                optionKey = m.optString("optionKey", ""),
            )
        }
    }
}
