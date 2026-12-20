package io.github.reyvanza.pocketslicer.profile

enum class PresetKind(val idKey: String, val enginePart: String) {
    PRINTER("printer_settings_id", "printer"),
    MATERIAL("filament_settings_id", "filament"),
    PROCESS("print_settings_id", "process");

    companion object {
        fun of(key: String): PresetKind = when {
            key == MATERIAL.idKey || key in PresetKeys.MATERIAL -> MATERIAL
            key == PROCESS.idKey || key in PresetKeys.PROCESS -> PROCESS
            else -> PRINTER
        }
    }
}

data class Preset(
    val id: String,
    val kind: PresetKind,
    val name: String,
    val builtIn: Boolean = false,
    val origin: String = "",
)

object PresetIni {
    private const val HEADER = "# PocketSlicer profile"

    fun entries(text: String): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        for (line in text.split('\n')) {
            val l = line.trimEnd('\r')
            if (l.isEmpty() || l[0] == '#' || l[0] == ';') continue
            val eq = l.indexOf('=')
            if (eq <= 0) continue
            val key = l.substring(0, eq).trim()
            if (key.isNotEmpty()) out[key] = l.substring(eq + 1).trim()
        }
        return out
    }

    fun render(entries: Map<String, String>): String =
        buildString {
            append(HEADER).append('\n')
            for ((k, v) in entries) append(k).append(" = ").append(v).append('\n')
        }

    fun split(text: String): Map<PresetKind, String> {
        val parts = PresetKind.entries.associateWith { LinkedHashMap<String, String>() }
        for ((k, v) in entries(text)) parts.getValue(PresetKind.of(k))[k] = v
        return parts.mapValues { render(it.value) }
    }

    fun only(kind: PresetKind, text: String): String = render(entries(text).filterKeys { PresetKind.of(it) == kind })

    fun compose(parts: Map<PresetKind, String>): String {
        val all = LinkedHashMap<String, String>()
        for (kind in PresetKind.entries) {
            val text = parts[kind] ?: continue
            for ((k, v) in entries(text)) if (PresetKind.of(k) == kind) all[k] = v
        }
        return render(all)
    }

    fun name(kind: PresetKind, text: String): String = entries(text)[kind.idKey]?.let(::firstString).orEmpty()

    fun withName(kind: PresetKind, text: String, name: String): String =
        set(text, kind.idKey, name, if (kind == PresetKind.MATERIAL) ProfileLibrary.Shape.STRINGS else ProfileLibrary.Shape.TEXT)

    fun set(text: String, key: String, value: String, shape: ProfileLibrary.Shape): String {
        val all = entries(text)
        all[key] = encode(value, shape, all[key].orEmpty())
        return render(all)
    }

    fun encode(value: String, shape: ProfileLibrary.Shape, old: String): String = when (shape) {
        ProfileLibrary.Shape.SCALAR -> value
        ProfileLibrary.Shape.TEXT -> escape(value)
        ProfileLibrary.Shape.NUMBERS -> List(count(old, ',')) { value }.joinToString(",")
        ProfileLibrary.Shape.STRINGS -> List(count(old, ';')) { "\"${escape(value)}\"" }.joinToString(";")
    }

    fun firstNumber(raw: String): String = raw.substringBefore(',').trim()

    fun firstString(raw: String): String {
        if (raw.startsWith('"')) {
            val sb = StringBuilder()
            var i = 1
            while (i < raw.length) {
                val c = raw[i]
                if (c == '\\' && i + 1 < raw.length) {
                    sb.append(unescapeChar(raw[i + 1]))
                    i += 2
                    continue
                }
                if (c == '"') break
                sb.append(c)
                i++
            }
            return sb.toString()
        }
        return raw.substringBefore(';')
    }

    fun unescape(raw: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c == '\\' && i + 1 < raw.length) {
                sb.append(unescapeChar(raw[i + 1]))
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    fun escape(value: String): String = buildString {
        for (c in value) when (c) {
            '\r' -> append("\\r")
            '\n' -> append("\\n")
            '\\', '"' -> append('\\').append(c)
            else -> append(c)
        }
    }

    private fun unescapeChar(c: Char): Char = when (c) {
        'n' -> '\n'
        'r' -> '\r'
        't' -> '\t'
        else -> c
    }

    fun count(old: String, separator: Char): Int {
        if (old.isEmpty()) return 1
        if (separator == ';') {
            var n = 1
            var quoted = false
            var i = 0
            while (i < old.length) {
                val c = old[i]
                if (c == '\\' && quoted) {
                    i += 2
                    continue
                }
                if (c == '"') quoted = !quoted else if (c == separator && !quoted) n++
                i++
            }
            return n
        }
        return old.count { it == separator } + 1
    }
}
