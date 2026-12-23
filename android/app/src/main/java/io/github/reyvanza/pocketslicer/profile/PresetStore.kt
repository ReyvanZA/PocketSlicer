package io.github.reyvanza.pocketslicer.profile

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.text.Texts
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

class PresetStore(private val root: File) {

    private val dir = File(root, "presets")
    private val index = File(dir, INDEX)
    private var presets: List<Preset> = emptyList()
    private val active = PresetKind.entries.associateWith { builtInId(it) }.toMutableMap()
    private val builtInNames = HashMap<PresetKind, String>()

    private var composedFile: File? = null

    init {
        if (!load()) {
            if (!migrate()) rebuild()
        }
        runCatching { recompose() }
        dir.listFiles()?.filter { it.name.startsWith(COMPOSED_PREFIX) && it != composedFile }?.forEach { it.delete() }
    }

    @Synchronized fun presets(kind: PresetKind): List<Preset> = listOf(builtIn(kind)) + presets.filter { it.kind == kind }

    @Synchronized fun active(kind: PresetKind): Preset = find(active.getValue(kind)) ?: builtIn(kind)

    @Synchronized fun activeIds(): Map<PresetKind, String> = PresetKind.entries.associateWith { active(it).id }

    @Synchronized fun find(id: String): Preset? =
        PresetKind.entries.firstOrNull { builtInId(it) == id }?.let(::builtIn) ?: presets.firstOrNull { it.id == id }

    private fun builtIn(kind: PresetKind): Preset {
        val p = BUILT_IN.getValue(kind)
        return builtInNames[kind]?.let { p.copy(name = it) } ?: p
    }

    @Synchronized fun hasBuiltInTexts(version: String = ""): Boolean =
        PresetKind.entries.all { fileOf(builtInId(it)).isFile } && (version.isEmpty() || builtInVersion.takeIf { it.isFile }?.readText() == version)

    @Synchronized fun text(id: String): String {
        val f = fileOf(id)
        if (!f.isFile) throw IOException(if (isBuiltIn(id)) Texts.of(R.string.profile_not_ready) else Texts.of(R.string.profile_file_missing))
        return f.readText()
    }

    @Synchronized fun installBuiltIns(fullText: String, version: String = "") {
        val parts = PresetIni.split(fullText)
        dir.mkdirs()
        for (kind in PresetKind.entries) write(fileOf(builtInId(kind)), parts.getValue(kind))
        write(builtInVersion, version)
        recompose()
    }

    private val builtInVersion get() = File(dir, BUILT_IN_VERSION)

    @Synchronized fun activePath(): String {
        if (PresetKind.entries.all { isBuiltIn(active.getValue(it)) }) return ""
        if (composedFile?.isFile != true) recompose()
        return composedFile?.takeIf { it.isFile }?.path ?: throw IOException(Texts.of(R.string.profile_not_ready))
    }

    @Synchronized fun setActive(kind: PresetKind, id: String) {
        val p = find(id)
        require(p != null && p.kind == kind) { "No ${kind.name.lowercase()} profile $id" }
        changing { active[kind] = id }
    }

    @Synchronized fun add(kind: PresetKind, name: String, text: String, origin: String = "", activate: Boolean = true): Preset {
        val id = UUID.randomUUID().toString()
        val unique = uniqueName(kind, capName(name).ifEmpty { DEFAULT_NAME.getValue(kind) })
        val p = Preset(id, kind, unique, origin = origin)
        dir.mkdirs()
        write(fileOf(id), PresetIni.withName(kind, PresetIni.only(kind, text), unique))
        try {
            changing {
                presets = presets + p
                if (activate) active[kind] = id
            }
        } catch (e: Exception) {
            fileOf(id).delete()
            throw e
        }
        return p
    }

    @Synchronized fun update(id: String, text: String) {
        val p = presets.firstOrNull { it.id == id } ?: throw IllegalArgumentException(Texts.of(R.string.profile_built_in_fixed))
        write(fileOf(id), PresetIni.withName(p.kind, PresetIni.only(p.kind, text), p.name))
        recompose()
    }

    @Synchronized fun rename(id: String, name: String): String {
        val wanted = capName(name)
        require(wanted.isNotEmpty()) { Texts.of(R.string.profile_needs_name) }
        PresetKind.entries.firstOrNull { builtInId(it) == id }?.let { kind ->
            val unique = if (wanted == builtIn(kind).name) wanted else uniqueName(kind, wanted, except = id)
            changing { if (unique == BUILT_IN.getValue(kind).name) builtInNames.remove(kind) else builtInNames[kind] = unique }
            return unique
        }
        val p = presets.firstOrNull { it.id == id } ?: throw IllegalArgumentException("No profile $id")
        val unique = if (wanted == p.name) wanted else uniqueName(p.kind, wanted, except = id)
        val old = text(id)
        write(fileOf(id), PresetIni.withName(p.kind, old, unique))
        try {
            changing { presets = presets.map { if (it.id == id) it.copy(name = unique) else it } }
        } catch (e: Exception) {
            write(fileOf(id), old)
            throw e
        }
        return unique
    }

    @Synchronized fun duplicate(id: String, activate: Boolean = false): Preset {
        val p = find(id) ?: throw IllegalArgumentException("No profile $id")
        return add(p.kind, copyName(p.name), text(id), origin = p.name, activate = activate)
    }

    @Synchronized fun delete(id: String) {
        require(!isBuiltIn(id)) { Texts.of(R.string.profile_built_in_kept) }
        val p = presets.firstOrNull { it.id == id } ?: return
        changing {
            presets = presets.filterNot { it.id == id }
            if (active[p.kind] == id) active[p.kind] = builtInId(p.kind)
        }
        fileOf(id).delete()
    }

    private fun recompose() {
        val ids = PresetKind.entries.associateWith { active(it).id }
        if (ids.values.all(::isBuiltIn) || ids.values.any { !fileOf(it).isFile }) {
            composedFile = null
            return
        }
        val text = PresetIni.compose(ids.mapValues { (kind, id) ->
            val t = fileOf(id).readText()
            if (isBuiltIn(id) && kind in builtInNames) PresetIni.withName(kind, t, builtIn(kind).name) else t
        })
        val settings = PresetIni.render(PresetIni.entries(text).filterKeys { k -> PresetKind.entries.none { it.idKey == k } })
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(settings.toByteArray())
        val file = File(dir, COMPOSED_PREFIX + digest.take(8).joinToString("") { "%02x".format(it) } + ".ini")
        if (!file.isFile || file.readText() != text) write(file, text)
        composedFile = file
    }

    private fun changing(change: () -> Unit) {
        val old = Triple(presets, active.toMap(), builtInNames.toMap())
        change()
        try {
            save()
        } catch (e: Exception) {
            presets = old.first
            active.putAll(old.second)
            builtInNames.clear()
            builtInNames.putAll(old.third)
            throw e
        }
        recompose()
    }

    private fun fileOf(id: String) = File(dir, "$id.ini")

    private fun write(file: File, text: String) {
        val tmp = File(file.path + ".tmp")
        java.io.FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray())
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException(Texts.of(R.string.profile_not_saved))
        }
    }

    private fun uniqueName(kind: PresetKind, name: String, except: String? = null): String {
        val taken = presets(kind).filter { it.id != except }.map { it.name }.toSet()
        if (name !in taken) return name
        var n = 2
        while (capName(name, MAX_NAME - " ($n)".length) + " ($n)" in taken) n++
        return capName(name, MAX_NAME - " ($n)".length) + " ($n)"
    }

    private fun load(): Boolean {
        if (index.isFile && readJson(index) == null) index.renameTo(File(dir, "$INDEX.corrupt-${System.currentTimeMillis()}"))
        val o = readJson(index) ?: readJson(File(dir, "$INDEX.bak")) ?: return false
        val list = o.optJSONArray("presets") ?: JSONArray()
        presets = (0 until list.length()).mapNotNull { i -> runCatching { decode(list.getJSONObject(i)) }.getOrNull() }
            .filter { !isBuiltIn(it.id) && fileOf(it.id).isFile }
            .distinctBy { it.id }
            .map { it.copy(name = capName(it.name).ifEmpty { DEFAULT_NAME.getValue(it.kind) }) }
        val names = o.optJSONObject("builtInNames") ?: JSONObject()
        for (kind in PresetKind.entries) {
            val n = capName(names.optString(kind.name))
            if (n.isNotEmpty() && n != BUILT_IN.getValue(kind).name && presets.none { it.kind == kind && it.name == n }) builtInNames[kind] = n
        }
        val a = o.optJSONObject("active") ?: JSONObject()
        for (kind in PresetKind.entries) {
            val id = a.optString(kind.name, builtInId(kind))
            active[kind] = if (presets.any { it.id == id && it.kind == kind }) id else builtInId(kind)
        }
        return true
    }

    private fun migrate(): Boolean {
        val old = readJson(File(root, OLD_INDEX)) ?: readJson(File(root, "$OLD_INDEX.bak")) ?: return false
        val written = ArrayList<File>()
        return try {
            migrateFrom(old, written)
            true
        } catch (e: Exception) {
            written.forEach { it.delete() }
            presets = emptyList()
            for (kind in PresetKind.entries) active[kind] = builtInId(kind)
            index.delete()
            false
        }
    }

    private fun migrateFrom(old: JSONObject, written: MutableList<File>) {
        val list = old.optJSONArray("profiles") ?: JSONArray()
        val byOldId = HashMap<String, Map<PresetKind, String>>()
        val texts = HashMap<String, String>()
        val migrated = ArrayList<Preset>()
        dir.mkdirs()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val oldId = o.optString("id")
            val file = File(root, "$oldId.ini")
            if (oldId.isEmpty() || oldId == OLD_BUILT_IN || !file.isFile) continue
            val parts = PresetIni.split(file.readText())
            val names = mapOf(
                PresetKind.PRINTER to o.optString("printerName"),
                PresetKind.MATERIAL to o.optString("filamentName"),
                PresetKind.PROCESS to o.optString("processName"),
            )
            val ids = HashMap<PresetKind, String>()
            for (kind in PresetKind.entries) {
                val name = capName(names.getValue(kind).ifBlank { o.optString("name") }).ifEmpty { DEFAULT_NAME.getValue(kind) }
                val body = parts.getValue(kind)
                val same = migrated.firstOrNull { it.kind == kind && it.name == name && texts[it.id] == body }
                if (same != null) {
                    ids[kind] = same.id
                    continue
                }
                val taken = (migrated.filter { it.kind == kind }.map { it.name } + BUILT_IN.getValue(kind).name).toSet()
                var unique = name
                var n = 2
                while (unique in taken) unique = capName(name, MAX_NAME - " ($n)".length) + " (${n++})"
                val p = Preset(UUID.randomUUID().toString(), kind, unique, origin = o.optString("importedFrom"))
                write(fileOf(p.id), PresetIni.withName(kind, body, unique))
                written += fileOf(p.id)
                texts[p.id] = body
                migrated += p
                ids[kind] = p.id
            }
            byOldId[oldId] = ids
        }
        presets = migrated
        byOldId[old.optString("active")]?.let { active.putAll(it) }
        save()
        for (oldId in byOldId.keys) File(root, "$oldId.ini").delete()
        File(root, OLD_INDEX).renameTo(File(root, "$OLD_INDEX.migrated"))
        File(root, "$OLD_INDEX.bak").delete()
    }

    private fun rebuild() {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".ini") && !f.name.startsWith(COMPOSED_PREFIX) && !f.name.startsWith("builtin-") }
            ?: return
        if (files.isEmpty()) return
        val found = ArrayList<Preset>()
        for (f in files.sortedBy { it.name }) {
            val e = runCatching { PresetIni.entries(f.readText()) }.getOrNull() ?: continue
            val kind = e.keys.groupingBy { PresetKind.of(it) }.eachCount().maxByOrNull { it.value }?.key ?: continue
            val name = capName(e[kind.idKey]?.let(PresetIni::firstString).orEmpty()).ifEmpty { DEFAULT_NAME.getValue(kind) }
            val taken = (found.filter { it.kind == kind }.map { it.name } + BUILT_IN.getValue(kind).name).toSet()
            var unique = name
            var n = 2
            while (unique in taken) unique = capName(name, MAX_NAME - " ($n)".length) + " (${n++})"
            found += Preset(f.name.removeSuffix(".ini"), kind, unique, origin = RECOVERED)
        }
        presets = found
        runCatching { save() }
    }

    private fun readJson(file: File): JSONObject? =
        if (!file.isFile) null else try {
            JSONObject(file.readText())
        } catch (e: Exception) {
            null
        }

    private fun save() {
        dir.mkdirs()
        val o = JSONObject()
            .put("active", JSONObject().apply { for ((k, v) in active) put(k.name, v) })
            .put("presets", JSONArray().apply { presets.forEach { put(encode(it)) } })
            .put("builtInNames", JSONObject().apply { for ((k, v) in builtInNames) put(k.name, v) })
        if (readJson(index) != null) runCatching { index.copyTo(File(dir, "$INDEX.bak"), overwrite = true) }
        write(index, o.toString(2))
    }

    companion object {
        const val MAX_NAME = 60
        private const val INDEX = "presets.json"
        private const val COMPOSED_PREFIX = "active-"
        private const val OLD_INDEX = "profiles.json"
        private const val OLD_BUILT_IN = "builtin"
        private const val BUILT_IN_VERSION = "builtin.version"
        val RECOVERED get() = Texts.of(R.string.profile_recovered)

        fun builtInId(kind: PresetKind) = "builtin-${kind.name.lowercase()}"

        fun isBuiltIn(id: String) = PresetKind.entries.any { builtInId(it) == id }

        val BUILT_IN: Map<PresetKind, Preset> = mapOf(
            PresetKind.PRINTER to Preset(builtInId(PresetKind.PRINTER), PresetKind.PRINTER, "Ender-3 Pro 0.6 nozzle", builtIn = true),
            PresetKind.MATERIAL to Preset(builtInId(PresetKind.MATERIAL), PresetKind.MATERIAL, "PLA", builtIn = true),
            PresetKind.PROCESS to Preset(builtInId(PresetKind.PROCESS), PresetKind.PROCESS, "PLA 0.20mm 0.6", builtIn = true),
        )

        private val DEFAULT_NAME get() = mapOf(
            PresetKind.PRINTER to Texts.of(R.string.profile_kind_printer),
            PresetKind.MATERIAL to Texts.of(R.string.profile_kind_material),
            PresetKind.PROCESS to Texts.of(R.string.profile_kind_process),
        )

        fun capName(name: String, max: Int = MAX_NAME): String {
            val t = name.trim().replace('\n', ' ').replace('\r', ' ')
            if (t.length <= max) return t
            var end = max - 1
            if (Character.isHighSurrogate(t[end - 1])) end--
            return t.take(end).trimEnd() + "…"
        }

        /** "Name (copy)" in the app's language, short enough to be kept whole. */
        fun copyName(name: String): String = Texts.of(R.string.profile_copy_suffix).let { capName(name, MAX_NAME - it.length) + it }

        private fun encode(p: Preset) = JSONObject()
            .put("id", p.id)
            .put("kind", p.kind.name)
            .put("name", p.name)
            .put("origin", p.origin)

        private fun decode(o: JSONObject) = Preset(
            id = o.getString("id"),
            kind = PresetKind.valueOf(o.getString("kind")),
            name = o.optString("name"),
            origin = o.optString("origin"),
        )
    }
}
