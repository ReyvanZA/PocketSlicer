package io.github.reyvanza.pocketslicer.profile

import io.github.reyvanza.pocketslicer.engine.ProfileInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/** One profile in the list: the built-in one, or one imported from an OrcaSlicer file. */
data class StoredProfile(
    val id: String,
    val name: String,
    val info: ProfileInfo,
    /** Settings in the source file this engine version does not have; they were skipped. */
    val unknownKeys: List<String> = emptyList(),
    /** OrcaSlicer's validation messages for the settings, from the import. */
    val problems: List<String> = emptyList(),
    /** Name of the file it was imported from. */
    val importedFrom: String = "",
    val builtIn: Boolean = false,
)

/**
 * The profile list, kept in [dir]: each imported profile is an OrcaSlicer .ini
 * written by the engine (`<id>.ini`), described in `profiles.json`. The
 * built-in profile lives in the APK and is always first. No Android types, so
 * it is unit-tested on the JVM. Thread-safe.
 */
class ProfileStore(private val dir: File) {

    private val index = File(dir, INDEX)
    private var profiles: List<StoredProfile> = emptyList()
    private var activeId: String = BUILT_IN_ID

    init {
        load()
    }

    @Synchronized fun profiles(): List<StoredProfile> = listOf(BUILT_IN) + profiles

    @Synchronized fun active(): StoredProfile = find(activeId) ?: BUILT_IN

    @Synchronized fun find(id: String): StoredProfile? = if (id == BUILT_IN_ID) BUILT_IN else profiles.firstOrNull { it.id == id }

    /** The settings file a slice job names: "" for the built-in profile. */
    @Synchronized fun pathOf(profile: StoredProfile): String = if (profile.builtIn) "" else fileOf(profile.id).path

    @Synchronized fun setActive(id: String) {
        require(find(id) != null) { "No profile $id" }
        changing { activeId = id }
    }

    /** A new id and the file its settings go in, for an import or a copy. */
    fun newFile(): Pair<String, File> {
        dir.mkdirs()
        val id = UUID.randomUUID().toString()
        return id to fileOf(id)
    }

    /**
     * Adds a profile whose settings are already in the file [newFile] gave for
     * [id], makes it active, and returns it. The name is made unique.
     */
    @Synchronized fun add(profile: StoredProfile): StoredProfile {
        require(!profile.builtIn && profile.id != BUILT_IN_ID) { "The built-in profile cannot be added" }
        require(fileOf(profile.id).isFile) { "The profile's settings file is missing" }
        val added = profile.copy(name = uniqueName(capName(profile.name).ifEmpty { "Profile" }))
        changing {
            profiles = profiles + added
            activeId = added.id
        }
        return added
    }

    /** Renames a profile; the built-in one keeps its name. Returns the new name, made unique. */
    @Synchronized fun rename(id: String, name: String): String {
        val p = profiles.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Only imported profiles can be renamed")
        val wanted = capName(name)
        require(wanted.isNotEmpty()) { "A profile needs a name" }
        val unique = if (wanted == p.name) wanted else uniqueName(wanted, except = id)
        changing { profiles = profiles.map { if (it.id == id) it.copy(name = unique) else it } }
        return unique
    }

    /** Copies an imported profile under a new name. The built-in one is copied through the engine (see ProfilesController). */
    @Synchronized fun duplicate(id: String): StoredProfile {
        val p = profiles.firstOrNull { it.id == id } ?: throw IllegalArgumentException("No imported profile $id")
        val (newId, file) = newFile()
        fileOf(id).copyTo(file, overwrite = true)
        return add(p.copy(id = newId, name = copyName(p.name)))
    }

    /** Deletes an imported profile. If it was active, the built-in one becomes active. */
    @Synchronized fun delete(id: String) {
        require(id != BUILT_IN_ID) { "The built-in profile cannot be deleted" }
        changing {
            profiles = profiles.filterNot { it.id == id }
            if (activeId == id) activeId = BUILT_IN_ID
        }
        fileOf(id).delete()
    }

    /** Applies [change] and writes the list; if the write fails the list is put back as it was. */
    private fun changing(change: () -> Unit) {
        val (oldProfiles, oldActive) = profiles to activeId
        change()
        try {
            save()
        } catch (e: Exception) {
            profiles = oldProfiles
            activeId = oldActive
            throw e
        }
    }

    fun copyName(name: String) = "${capName(name, MAX_NAME - COPY_SUFFIX.length)}$COPY_SUFFIX"

    private fun fileOf(id: String) = File(dir, "$id.ini")

    private fun uniqueName(name: String, except: String? = null): String {
        val taken = profiles().filter { it.id != except }.map { it.name }.toSet()
        if (name !in taken) return name
        var n = 2
        while (capName(name, MAX_NAME - " ($n)".length) + " ($n)" in taken) n++
        return capName(name, MAX_NAME - " ($n)".length) + " ($n)"
    }

    private fun load() {
        if (!index.isFile) return
        val bak = File(dir, "$INDEX.bak")
        val o = readIndex(index) ?: run {
            // A damaged list is not worth crashing over. It is kept aside, with a name of its
            // own, so no later save overwrites it, and the last good copy is tried instead;
            // without one the app starts with the built-in profile (the .ini files stay on disk).
            index.renameTo(File(dir, "$INDEX.corrupt-${System.currentTimeMillis()}"))
            readIndex(bak) ?: return
        }
        val list = o.optJSONArray("profiles") ?: JSONArray()
        // An entry that does not read (from a newer app, or damaged) is dropped
        // on its own; its .ini stays on disk.
        profiles = (0 until list.length()).mapNotNull { i -> runCatching { decode(list.getJSONObject(i)) }.getOrNull() }
            .filter { it.id != BUILT_IN_ID && fileOf(it.id).isFile }
            .distinctBy { it.id }
            .map { it.copy(name = capName(it.name).ifEmpty { "Profile" }) }
        activeId = o.optString("active", BUILT_IN_ID).takeIf { id -> id == BUILT_IN_ID || profiles.any { it.id == id } } ?: BUILT_IN_ID
    }

    private fun readIndex(file: File): JSONObject? =
        if (!file.isFile) null else try {
            JSONObject(file.readText())
        } catch (e: Exception) {
            null
        }

    private fun save() {
        dir.mkdirs()
        val o = JSONObject()
            .put("active", activeId)
            .put("profiles", JSONArray().apply { profiles.forEach { put(encode(it)) } })
        val tmp = File(dir, "$INDEX.tmp")
        java.io.FileOutputStream(tmp).use { out ->
            out.write(o.toString(2).toByteArray())
            out.fd.sync()
        }
        // The last good list stays as a backup; a backup that cannot be made does not block the save.
        if (readIndex(index) != null) runCatching { index.copyTo(File(dir, "$INDEX.bak"), overwrite = true) }
        if (!tmp.renameTo(index)) {
            tmp.delete()
            throw IOException("Could not save the profile list")
        }
    }

    companion object {
        const val BUILT_IN_ID = "builtin"

        /** Longest profile name kept: a file's name can be a whole paragraph and would fill the screen. */
        const val MAX_NAME = 60
        private const val COPY_SUFFIX = " (copy)"

        /** [name] trimmed to [max] characters, ending in "…" when cut. */
        fun capName(name: String, max: Int = MAX_NAME): String {
            val t = name.trim()
            if (t.length <= max) return t
            // Cut on a character boundary: an emoji is two UTF-16 units.
            var end = max - 1
            if (Character.isHighSurrogate(t[end - 1])) end--
            return t.take(end).trimEnd() + "…"
        }
        private const val INDEX = "profiles.json"

        /** Rey's Ender 3 Pro desktop project (test-corpus/orca/ender3pro_profile.3mf), packed into the APK. */
        val BUILT_IN = StoredProfile(
            id = BUILT_IN_ID,
            name = "Ender-3 Pro 0.6 · PLA 0.20mm (built in)",
            info = ProfileInfo(
                printerName = "Ender-3 Pro 0.6 nozzle",
                filamentName = "PLA",
                processName = "PLA 0.20mm 0.6",
                source = "OrcaSlicer 2.5.3",
            ),
            importedFrom = "ender3pro_profile.3mf",
            builtIn = true,
        )

        /** The name an import gets: the process preset name, or the file's name. */
        fun defaultName(info: ProfileInfo, fileName: String): String = when {
            info.processName.isNotBlank() && info.printerName.isNotBlank() -> "${info.printerName} · ${info.processName}"
            info.processName.isNotBlank() -> info.processName
            else -> fileName.substringBeforeLast('.').ifBlank { "Profile" }
        }

        private fun encode(p: StoredProfile) = JSONObject()
            .put("id", p.id)
            .put("name", p.name)
            .put("printerName", p.info.printerName)
            .put("filamentName", p.info.filamentName)
            .put("processName", p.info.processName)
            .put("source", p.info.source)
            .put("printerKeys", p.info.printerKeys)
            .put("filamentKeys", p.info.filamentKeys)
            .put("processKeys", p.info.processKeys)
            .put("unknownKeys", JSONArray(p.unknownKeys))
            .put("problems", JSONArray(p.problems))
            .put("importedFrom", p.importedFrom)

        private fun decode(o: JSONObject): StoredProfile {
            fun strings(key: String) = o.optJSONArray(key)?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()
            return StoredProfile(
                id = o.getString("id"),
                name = o.optString("name", "Profile"),
                info = ProfileInfo(
                    printerName = o.optString("printerName"),
                    filamentName = o.optString("filamentName"),
                    processName = o.optString("processName"),
                    source = o.optString("source"),
                    printerKeys = o.optInt("printerKeys"),
                    filamentKeys = o.optInt("filamentKeys"),
                    processKeys = o.optInt("processKeys"),
                ),
                unknownKeys = strings("unknownKeys"),
                problems = strings("problems"),
                importedFrom = o.optString("importedFrom"),
            )
        }
    }
}
