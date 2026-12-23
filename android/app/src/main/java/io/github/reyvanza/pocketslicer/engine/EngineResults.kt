package io.github.reyvanza.pocketslicer.engine

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.text.Texts
import org.json.JSONArray
import org.json.JSONObject

data class EngineMessage(
    val severity: Severity,
    val text: String,
    val optionKey: String = "",
) {
    enum class Severity { INFO, WARNING, ERROR }
}

// One setting that an object of a project carries itself, instead of taking it from the profile.
data class ObjectSetting(
    val objectName: String,
    val scope: String,
    val name: String,
    val key: String,
    val value: String,
    // ObjectSummary.index of the object: two objects can have one name.
    val objectIndex: Int = 0,
) {
    companion object {
        const val OBJECT = "object"
        const val PART = "part"
        const val MODIFIER = "modifier"
        const val HEIGHT_RANGE = "height range"
    }
}

data class LoadOutcome(
    val ok: Boolean,
    val error: String,
    val notices: List<EngineMessage> = emptyList(),
    val hasEmbeddedProfile: Boolean = false,
    val objectSettings: List<ObjectSetting> = emptyList(),
    // What is left out of a slice that does not use the objects' own settings.
    val noticesWithoutObjectSettings: List<EngineMessage> = notices,
    // The reading of a STEP file was stopped by cancel().
    val canceled: Boolean = false,
) {
    fun notices(useObjectSettings: Boolean) = if (useObjectSettings) notices else noticesWithoutObjectSettings
}

data class PlateInfo(val index: Int, val name: String, val objectCount: Int)

data class ObjectSummary(
    val name: String,
    val sizeX: Double,
    val sizeY: Double,
    val sizeZ: Double,
    val instances: Int = 1,
    val parts: Int = 1,
    val negativeVolumes: Int = 0,
    val fits: Boolean = true,
    val triangles: Long = 0,
    // The object's place in the model, from 0, whatever plate is chosen.
    val index: Int = 0,
)

data class ModelInfo(
    val plates: List<PlateInfo> = emptyList(),
    val selected: Int = 0,
    val objects: List<ObjectSummary> = emptyList(),
    val fitScale: Double = 0.0,
)

data class Placement(
    val plate: Int = 0,
    val layFlat: Boolean = false,
    val scale: Double = 1.0,
    val centerOnBed: Boolean = false,
    val edits: List<ModelEdit> = emptyList(),
    val useObjectSettings: Boolean = true,
)

data class PlaceOutcome(val ok: Boolean, val error: String)

data class PreviewOutcome(val ok: Boolean, val error: String)

data class ProfileInfo(
    val printerName: String = "",
    val filamentName: String = "",
    val processName: String = "",
    val source: String = "",
    val printerKeys: Int = 0,
    val filamentKeys: Int = 0,
    val processKeys: Int = 0,
)

data class ProfileOutcome(
    val ok: Boolean,
    val error: String,
    val substitutedKeys: List<String> = emptyList(),
    val unknownKeys: List<String> = emptyList(),
    val info: ProfileInfo = ProfileInfo(),
    val problems: List<EngineMessage> = emptyList(),
)

data class SaveOutcome(val ok: Boolean, val error: String)
data class OptionsOutcome(
    val ok: Boolean,
    val error: String = "",
    val optionKey: String = "",
)

data class SliceStats(
    val printTimeS: Double,
    val filamentMm: Double,
    val filamentG: Double,
    val layerCount: Int,
    val cost: Double = Double.NaN,
    val filamentType: String = "",
    val layerHeight: Double = Double.NaN,
)

data class SettingDef(
    val key: String,
    val label: String,
    val category: String,
    val tooltip: String = "",
    val type: String,
    val unit: String = "",
    val part: String = "process",
    val mode: String = "simple",
    val enumValues: List<String> = emptyList(),
    val enumLabels: List<String> = emptyList(),
    val min: Double? = null,
    val max: Double? = null,
    // The English label and group, where label and category are already in the app's language.
    val english: String = "",
)

data class SliceOutcome(
    val ok: Boolean,
    val canceled: Boolean,
    val error: String,
    val warnings: List<EngineMessage> = emptyList(),
    val stats: SliceStats? = null,
)

data class Progress(val percent: Int, val stage: String)

object EngineJson {
    fun loadOutcome(json: String): LoadOutcome {
        val o = JSONObject(json)
        val notices = messages(o.optJSONArray("notices"))
        return LoadOutcome(
            ok = o.optBoolean("ok", false),
            error = o.optString("error", ""),
            notices = notices,
            hasEmbeddedProfile = o.optBoolean("hasEmbeddedProfile", false),
            objectSettings = objectSettings(o.optJSONArray("objectSettings")),
            noticesWithoutObjectSettings = o.optJSONArray("noticesWithoutObjectSettings")?.let(::messages) ?: notices,
            canceled = o.optBoolean("canceled", false),
        )
    }

    fun objectSettings(array: JSONArray?): List<ObjectSetting> {
        if (array == null) return emptyList()
        return List(array.length()) { i ->
            val s = array.getJSONObject(i)
            ObjectSetting(
                s.optString("object", ""), s.optString("scope", ""), s.optString("name", ""), s.optString("key", ""), s.optString("value", ""),
                s.optInt("objectIndex", 0),
            )
        }
    }

    fun encodeObjectSettings(settings: List<ObjectSetting>) = JSONArray().apply {
        settings.forEach {
            put(
                JSONObject().put("object", it.objectName).put("scope", it.scope).put("name", it.name).put("key", it.key).put("value", it.value)
                    .put("objectIndex", it.objectIndex),
            )
        }
    }

    fun modelInfo(json: String): ModelInfo {
        val o = JSONObject(json)
        if (!o.optBoolean("ok", false)) throw IllegalStateException(o.optString("error", Texts.of(R.string.model_not_described)))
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
                    index = m.optInt("index", i),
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

    fun validation(json: String): List<EngineMessage> {
        val o = JSONObject(json)
        if (!o.optBoolean("ok", false)) {
            return listOf(EngineMessage(EngineMessage.Severity.ERROR, o.optString("error", Texts.of(R.string.settings_check_failed))))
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

    fun settingDefs(json: String): List<SettingDef> {
        val o = JSONObject(json)
        if (!o.optBoolean("ok", false)) throw IllegalStateException(o.optString("error", Texts.of(R.string.settings_list_not_read)))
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

    fun optionValues(json: String): Map<String, String> {
        val o = JSONObject(json)
        if (!o.optBoolean("ok", false)) throw IllegalStateException(o.optString("error", Texts.of(R.string.settings_not_read)))
        val values = o.optJSONObject("values") ?: return emptyMap()
        return values.keys().asSequence().associateWith { values.optString(it, "") }
    }

    fun encodeOptions(overrides: Map<String, String>): String = buildString {
        for ((key, value) in overrides) {
            require(key.isNotEmpty() && key.none { it == '=' || it == '\n' || it == '\r' }) { "Bad setting name: $key" }
            require(value.none { it == '\n' || it == '\r' }) { "Line break in the value of $key" }
            append(key).append('=').append(value).append('\n')
        }
    }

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
