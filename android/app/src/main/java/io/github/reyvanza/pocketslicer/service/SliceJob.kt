package io.github.reyvanza.pocketslicer.service

import io.github.reyvanza.pocketslicer.engine.EngineJson
import io.github.reyvanza.pocketslicer.engine.EngineMessage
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
        )
    }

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
                    .put("layerCount", s.layerCount),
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
