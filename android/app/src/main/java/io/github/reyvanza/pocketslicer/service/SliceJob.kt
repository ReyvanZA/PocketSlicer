package io.github.reyvanza.pocketslicer.service

import io.github.reyvanza.pocketslicer.engine.EngineJson
import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.ModelInfo
import io.github.reyvanza.pocketslicer.engine.ModelEdit
import io.github.reyvanza.pocketslicer.engine.Placement
import io.github.reyvanza.pocketslicer.engine.SettingDef
import io.github.reyvanza.pocketslicer.engine.ProfileOutcome
import io.github.reyvanza.pocketslicer.engine.SliceStats
import org.json.JSONArray
import org.json.JSONObject

/**
 * One slice request. Meshes never cross between the app and the engine
 * process: both paths are files in the app's own cache folder, which the two
 * processes share.
 */
data class SliceJob(
    val id: Long,
    val modelPath: String,
    val gcodePath: String,
    /** Shown in the notification. */
    val displayName: String,
    /** Setting changes on top of the profile: OrcaSlicer keys and text values. */
    val overrides: Map<String, String> = emptyMap(),
    /** Profile to slice with: an imported .ini, or "" for the built-in profile. */
    val profilePath: String = "",
    /** The project plate to slice, 0-based. */
    val plateIndex: Int = 0,
    /** Move the plate's objects to the middle of the bed first. */
    val centerOnBed: Boolean = false,
    /** Turn each object onto its largest flat face. */
    val layFlat: Boolean = false,
    /** Uniform scale factor, 1 = as in the file. */
    val scale: Double = 1.0,
    /** Changes made in the 3D view, applied after the other model tools. */
    val edits: List<ModelEdit> = emptyList(),
) {
    val placement get() = Placement(plateIndex, layFlat, scale, centerOnBed, edits)
}

/**
 * Describe the model in [modelPath], with [profilePath] ("" = built-in) for the
 * fit, on plate [plateIndex], centred first if [centerOnBed], as a job would slice it.
 */
data class InspectRequest(
    val id: Long,
    val modelPath: String,
    val profilePath: String,
    val plateIndex: Int = 0,
    val centerOnBed: Boolean = false,
    val layFlat: Boolean = false,
    val scale: Double = 1.0,
    /** Where to write the plate for the 3D viewer; "" = no preview. */
    val previewPath: String = "",
    val edits: List<ModelEdit> = emptyList(),
) {
    val placement get() = Placement(plateIndex, layFlat, scale, centerOnBed, edits)
}

/** What the screen shows about a model before slicing. */
data class ModelInspection(
    val ok: Boolean,
    val error: String = "",
    /** What the engine dropped or repaired while loading (v1 scope). */
    val notices: List<EngineMessage> = emptyList(),
    /** An OrcaSlicer project that carries its own settings. */
    val hasEmbeddedProfile: Boolean = false,
    val info: ModelInfo = ModelInfo(),
    /** The request's preview file, once written; "" when none was asked for or it failed. */
    val previewPath: String = "",
    /** Why the preview could not be written; "" otherwise. The inspection still counts. */
    val previewError: String = "",
)

data class JobResult(
    val jobId: Long,
    val status: Status,
    val error: String = "",
    val notices: List<EngineMessage> = emptyList(),
    val warnings: List<EngineMessage> = emptyList(),
    val stats: SliceStats? = null,
) {
    enum class Status {
        OK,
        CANCELED,
        FAILED,
        /** The engine process died (a native crash, or Android killed it). */
        ENGINE_CRASHED,
    }
}

/** Import the profile in [sourcePath] ("" = built-in) and store it as [targetPath]. */
data class ProfileRequest(val id: Long, val sourcePath: String, val targetPath: String)

/** Jobs and results as JSON strings, the only payload the IPC messages carry. */
object JobJson {
    fun encode(job: SliceJob): String = JSONObject()
        .put("id", job.id)
        .put("modelPath", job.modelPath)
        .put("gcodePath", job.gcodePath)
        .put("displayName", job.displayName)
        .put("overrides", JSONObject().apply { job.overrides.forEach { (k, v) -> put(k, v) } })
        .put("profilePath", job.profilePath)
        .put("plateIndex", job.plateIndex)
        .put("centerOnBed", job.centerOnBed)
        .put("layFlat", job.layFlat)
        .put("scale", job.scale)
        .put("edits", ModelEdit.encode(job.edits))
        .toString()

    fun decodeJob(json: String): SliceJob {
        val o = JSONObject(json)
        val overrides = o.optJSONObject("overrides")
        return SliceJob(
            o.getLong("id"),
            o.getString("modelPath"),
            o.getString("gcodePath"),
            o.optString("displayName"),
            overrides?.let { m -> m.keys().asSequence().associateWith { m.getString(it) } }.orEmpty(),
            o.optString("profilePath"),
            o.optInt("plateIndex", 0),
            o.optBoolean("centerOnBed", false),
            o.optBoolean("layFlat", false),
            o.optDouble("scale", 1.0),
            ModelEdit.decode(o.optString("edits")),
        )
    }

    fun encode(request: InspectRequest): String = JSONObject()
        .put("id", request.id)
        .put("modelPath", request.modelPath)
        .put("profilePath", request.profilePath)
        .put("plateIndex", request.plateIndex)
        .put("centerOnBed", request.centerOnBed)
        .put("layFlat", request.layFlat)
        .put("scale", request.scale)
        .put("previewPath", request.previewPath)
        .put("edits", ModelEdit.encode(request.edits))
        .toString()

    fun decodeInspectRequest(json: String): InspectRequest {
        val o = JSONObject(json)
        return InspectRequest(
            o.getLong("id"),
            o.getString("modelPath"),
            o.optString("profilePath"),
            o.optInt("plateIndex", 0),
            o.optBoolean("centerOnBed", false),
            o.optBoolean("layFlat", false),
            o.optDouble("scale", 1.0),
            o.optString("previewPath"),
            ModelEdit.decode(o.optString("edits")),
        )
    }

    /** An inspection with its request id; the model info in the bridge's JSON shape (EngineJson.modelInfo reads it). */
    fun encodeInspection(requestId: Long, m: ModelInspection): String = JSONObject()
        .put("requestId", requestId)
        .put("ok", m.ok)
        .put("error", m.error)
        .put("notices", messages(m.notices))
        .put("hasEmbeddedProfile", m.hasEmbeddedProfile)
        .put("previewPath", m.previewPath)
        .put("previewError", m.previewError)
        .put(
            "info",
            JSONObject()
                .put("ok", true)
                .put("selected", m.info.selected)
                .put("fitScale", finite(m.info.fitScale))
                .put(
                    "plates",
                    JSONArray().apply {
                        m.info.plates.forEach { put(JSONObject().put("index", it.index).put("name", it.name).put("objectCount", it.objectCount)) }
                    },
                )
                .put(
                    "objects",
                    JSONArray().apply {
                        m.info.objects.forEach {
                            put(
                                JSONObject()
                                    .put("name", it.name)
                                    .put("sizeX", finite(it.sizeX))
                                    .put("sizeY", finite(it.sizeY))
                                    .put("sizeZ", finite(it.sizeZ))
                                    .put("instances", it.instances)
                                    .put("parts", it.parts)
                                    .put("negativeVolumes", it.negativeVolumes)
                                    .put("triangles", it.triangles)
                                    .put("fits", it.fits),
                            )
                        }
                    },
                ),
        )
        .toString()

    fun decodeInspection(json: String): Pair<Long, ModelInspection> {
        val o = JSONObject(json)
        val info = o.optJSONObject("info")
        return o.getLong("requestId") to ModelInspection(
            ok = o.optBoolean("ok", false),
            error = o.optString("error"),
            notices = messages(o.optJSONArray("notices")),
            hasEmbeddedProfile = o.optBoolean("hasEmbeddedProfile", false),
            info = if (info != null) EngineJson.modelInfo(info.toString()) else ModelInfo(),
            previewPath = o.optString("previewPath"),
            previewError = o.optString("previewError"),
        )
    }

    fun encodeSettingDefs(defs: List<SettingDef>): String = JSONObject()
        .put("ok", true)
        .put(
            "settings",
            JSONArray().apply {
                defs.forEach { d ->
                    put(
                        JSONObject()
                            .put("key", d.key).put("label", d.label).put("category", d.category).put("tooltip", d.tooltip)
                            .put("type", d.type).put("unit", d.unit).put("part", d.part).put("mode", d.mode)
                            .put("enumValues", JSONArray(d.enumValues)).put("enumLabels", JSONArray(d.enumLabels))
                            .apply {
                                d.min?.let { put("min", finite(it)) }
                                d.max?.let { put("max", finite(it)) }
                            },
                    )
                }
            },
        )
        .toString()

    fun encodeValues(values: Map<String, String>): String =
        JSONObject().apply { values.forEach { (k, v) -> put(k, v) } }.toString()

    fun decodeValues(json: String): Map<String, String> {
        val o = JSONObject(json)
        return o.keys().asSequence().associateWith { o.getString(it) }
    }

    fun encode(result: JobResult): String {
        val o = JSONObject()
            .put("jobId", result.jobId)
            .put("status", result.status.name)
            .put("error", result.error)
            .put("notices", messages(result.notices))
            .put("warnings", messages(result.warnings))
        result.stats?.let { s ->
            o.put(
                "stats",
                JSONObject()
                    .put("printTimeS", finite(s.printTimeS))
                    .put("filamentMm", finite(s.filamentMm))
                    .put("filamentG", finite(s.filamentG))
                    .put("layerCount", s.layerCount)
                    .put("cost", finite(s.cost))
                    .put("filamentType", s.filamentType)
                    .put("layerHeight", finite(s.layerHeight)),
            )
        }
        return o.toString()
    }

    fun decodeResult(json: String): JobResult {
        val o = JSONObject(json)
        val s = o.optJSONObject("stats")
        return JobResult(
            jobId = o.getLong("jobId"),
            status = JobResult.Status.valueOf(o.getString("status")),
            error = o.optString("error"),
            notices = messages(o.optJSONArray("notices")),
            warnings = messages(o.optJSONArray("warnings")),
            stats = s?.let {
                SliceStats(
                    printTimeS = number(it, "printTimeS"),
                    filamentMm = number(it, "filamentMm"),
                    filamentG = number(it, "filamentG"),
                    layerCount = it.optInt("layerCount"),
                    cost = number(it, "cost"),
                    filamentType = it.optString("filamentType"),
                    layerHeight = number(it, "layerHeight"),
                )
            },
        )
    }

    fun encode(request: ProfileRequest): String = JSONObject()
        .put("id", request.id)
        .put("sourcePath", request.sourcePath)
        .put("targetPath", request.targetPath)
        .toString()

    fun decodeProfileRequest(json: String): ProfileRequest {
        val o = JSONObject(json)
        return ProfileRequest(o.getLong("id"), o.getString("sourcePath"), o.getString("targetPath"))
    }

    /** A profile import's outcome, in the bridge's JSON shape (EngineJson reads it) plus the request id. */
    fun encodeProfileResult(requestId: Long, p: ProfileOutcome): String = JSONObject()
        .put("requestId", requestId)
        .put("ok", p.ok)
        .put("error", p.error)
        .put("substitutedKeys", JSONArray(p.substitutedKeys))
        .put("unknownKeys", JSONArray(p.unknownKeys))
        .put(
            "info",
            JSONObject()
                .put("printerName", p.info.printerName)
                .put("filamentName", p.info.filamentName)
                .put("processName", p.info.processName)
                .put("source", p.info.source)
                .put("printerKeys", p.info.printerKeys)
                .put("filamentKeys", p.info.filamentKeys)
                .put("processKeys", p.info.processKeys),
        )
        .put(
            "problems",
            JSONArray().apply {
                p.problems.forEach {
                    put(JSONObject().put("severity", it.severity.name.lowercase()).put("text", it.text).put("optionKey", it.optionKey))
                }
            },
        )
        .toString()

    fun decodeProfileResult(json: String): Pair<Long, ProfileOutcome> =
        JSONObject(json).getLong("requestId") to EngineJson.profileOutcome(json)

    // org.json refuses NaN and infinities.
    private fun finite(v: Double): Any = if (v.isFinite()) v else JSONObject.NULL

    private fun number(o: JSONObject, key: String) = if (o.isNull(key)) Double.NaN else o.optDouble(key, Double.NaN)

    private fun messages(list: List<EngineMessage>) = JSONArray().apply {
        list.forEach { put(JSONObject().put("severity", it.severity.name).put("text", it.text).put("optionKey", it.optionKey)) }
    }

    private fun messages(array: JSONArray?): List<EngineMessage> {
        if (array == null) return emptyList()
        return List(array.length()) { i ->
            val m = array.getJSONObject(i)
            EngineMessage(
                severity = runCatching { EngineMessage.Severity.valueOf(m.optString("severity")) }
                    .getOrDefault(EngineMessage.Severity.INFO),
                text = m.optString("text"),
                optionKey = m.optString("optionKey"),
            )
        }
    }
}
