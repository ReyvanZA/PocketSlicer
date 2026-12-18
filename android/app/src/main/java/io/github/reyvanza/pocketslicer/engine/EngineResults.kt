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
)

data class ProfileOutcome(
    val ok: Boolean,
    val error: String,
    val substitutedKeys: List<String> = emptyList(),
)

data class SliceStats(
    val printTimeS: Double,
    val filamentMm: Double,
    val filamentG: Double,
    val layerCount: Int,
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
        )
    }

    fun profileOutcome(json: String): ProfileOutcome {
        val o = JSONObject(json)
        val keys = o.optJSONArray("substitutedKeys")
        return ProfileOutcome(
            ok = o.optBoolean("ok", false),
            error = o.optString("error", ""),
            substitutedKeys = if (keys == null) emptyList() else List(keys.length()) { keys.optString(it) },
        )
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
            ),
        )
    }

    fun progress(json: String): Progress {
        val o = JSONObject(json)
        return Progress(o.optInt("percent", -1), o.optString("stage", ""))
    }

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
