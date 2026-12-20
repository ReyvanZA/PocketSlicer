package io.github.reyvanza.pocketslicer.profile

import io.github.reyvanza.pocketslicer.engine.ProfileInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProfileStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dir get() = File(tmp.root, "profiles")

    private fun ProfileStore.import(name: String, info: ProfileInfo = ProfileInfo(processName = name)): StoredProfile {
        val (id, file) = newFile()
        file.writeText("layer_height = 0.2\n")
        return add(StoredProfile(id, name, info, unknownKeys = listOf("k"), problems = listOf("p"), importedFrom = "$name.3mf"))
    }

    @Test
    fun aVeryLongNameIsCutAndKeepsItsStart() {
        val store = ProfileStore(dir)
        val long = "A".repeat(500)
        val p = store.import(long)
        assertEquals(ProfileStore.MAX_NAME, p.name.length)
        assertTrue(p.name.endsWith("…"))
        assertEquals(ProfileStore.MAX_NAME, store.rename(p.id, "B".repeat(300)).length)
        assertTrue(store.copyName(long).length <= ProfileStore.MAX_NAME)
        assertTrue(store.copyName(long).endsWith("(copy)"))
        assertEquals("short", ProfileStore.capName("  short "))
        // two of the same long name stay within the limit, and a cut never splits an emoji
        val second = store.import("B".repeat(300)) // the first one was renamed to this
        assertTrue(second.name.length <= ProfileStore.MAX_NAME)
        assertTrue(second.name.endsWith("(2)"))
        val emoji = ProfileStore.capName("x".repeat(58) + "😀😀😀")
        assertTrue(emoji, !Character.isHighSurrogate(emoji[emoji.length - 2]))
    }

    @Test
    fun startsWithOnlyTheBuiltInProfileActive() {
        val store = ProfileStore(dir)
        assertEquals(listOf(ProfileStore.BUILT_IN), store.profiles())
        assertEquals(ProfileStore.BUILT_IN, store.active())
        assertEquals("", store.pathOf(store.active()))
    }

    @Test
    fun addedProfilesBecomeActiveAndSurviveARestart() {
        val store = ProfileStore(dir)
        val a = store.import("PLA fine")
        val b = store.import("PETG")
        assertEquals(b, store.active())
        assertEquals(File(dir, "${b.id}.ini").path, store.pathOf(b))
        store.setActive(a.id)

        val reopened = ProfileStore(dir)
        assertEquals(listOf(ProfileStore.BUILT_IN, a, b), reopened.profiles())
        assertEquals(a, reopened.active())
        assertEquals(listOf("k"), reopened.find(a.id)!!.unknownKeys)
        assertEquals(listOf("p"), reopened.find(a.id)!!.problems)
    }

    @Test
    fun namesAreKeptUnique() {
        val store = ProfileStore(dir)
        assertEquals("PLA", store.import("PLA").name)
        assertEquals("PLA (2)", store.import("PLA").name)
        assertEquals("PLA (3)", store.import(" PLA ").name)
        val built = store.import(ProfileStore.BUILT_IN.name)
        assertEquals(ProfileStore.BUILT_IN.name + " (2)", built.name)
    }

    @Test
    fun rename() {
        val store = ProfileStore(dir)
        val a = store.import("A")
        val b = store.import("B")
        assertEquals("Fine", store.rename(a.id, "  Fine "))
        assertEquals("Fine (2)", store.rename(b.id, "Fine"))
        assertEquals("Fine", store.rename(a.id, "Fine")) // its own name is not a clash
        assertThrows(IllegalArgumentException::class.java) { store.rename(a.id, " ") }
        assertThrows(IllegalArgumentException::class.java) { store.rename(ProfileStore.BUILT_IN_ID, "Mine") }
        assertEquals("Fine", ProfileStore(dir).find(a.id)!!.name)
    }

    @Test
    fun duplicateCopiesTheSettingsFile() {
        val store = ProfileStore(dir)
        val a = store.import("A")
        File(store.pathOf(a)).writeText("special = 1\n")
        val copy = store.duplicate(a.id)
        assertEquals("A (copy)", copy.name)
        assertEquals(copy, store.active())
        assertEquals("special = 1\n", File(store.pathOf(copy)).readText())
        assertEquals(a.info, copy.info)
        assertEquals("A (copy) (2)", store.duplicate(a.id).name)
    }

    @Test
    fun deleteRemovesTheFileAndFallsBackToBuiltIn() {
        val store = ProfileStore(dir)
        val a = store.import("A")
        val file = File(store.pathOf(a))
        store.delete(a.id)
        assertFalse(file.exists())
        assertNull(store.find(a.id))
        assertEquals(ProfileStore.BUILT_IN, store.active())
        assertThrows(IllegalArgumentException::class.java) { store.delete(ProfileStore.BUILT_IN_ID) }
    }

    @Test
    fun addNeedsTheSettingsFile() {
        val store = ProfileStore(dir)
        assertThrows(IllegalArgumentException::class.java) {
            store.add(StoredProfile("missing", "X", ProfileInfo()))
        }
        assertThrows(IllegalArgumentException::class.java) { store.setActive("nope") }
    }

    @Test
    fun aDamagedListOrMissingFileIsSurvived() {
        val store = ProfileStore(dir)
        val a = store.import("A")
        val b = store.import("B")
        File(store.pathOf(b)).delete()
        // b's file is gone, and b was active: the reopened list drops it and falls back.
        val reopened = ProfileStore(dir)
        assertEquals(listOf(ProfileStore.BUILT_IN, a), reopened.profiles())
        assertEquals(ProfileStore.BUILT_IN, reopened.active())

        File(dir, "profiles.json").writeText("{not json")
        assertEquals(ProfileStore.BUILT_IN, ProfileStore(dir).profiles().first())

        // Bad entries are dropped one by one; good ones stay.
        File(dir, "profiles.json").writeText(
            """{"active":"${a.id}","profiles":[{"name":"no id"},42,{"id":"${a.id}","name":"A"},{"id":"${a.id}","name":"dup"}]}""",
        )
        val partial = ProfileStore(dir)
        assertEquals(listOf("A"), partial.profiles().filterNot { it.builtIn }.map { it.name })
        assertEquals(a.id, partial.active().id)
    }

    @Test
    fun defaultNames() {
        assertEquals("Ender · PLA 0.2", ProfileStore.defaultName(ProfileInfo(printerName = "Ender", processName = "PLA 0.2"), "x.3mf"))
        assertEquals("PLA 0.2", ProfileStore.defaultName(ProfileInfo(processName = "PLA 0.2"), "x.3mf"))
        assertEquals("bracket", ProfileStore.defaultName(ProfileInfo(), "bracket.gcode"))
        assertEquals("Profile", ProfileStore.defaultName(ProfileInfo(), ".gcode"))
        assertTrue(ProfileStore.BUILT_IN.builtIn)
    }

    @Test
    fun aFailedSaveLeavesTheListAsItWas() {
        val store = ProfileStore(dir)
        val a = store.import("A")
        val b = store.import("B")
        // A directory where the index file goes makes the write fail.
        File(dir, "profiles.json").delete()
        File(dir, "profiles.json").mkdirs()
        assertThrows(java.io.IOException::class.java) { store.setActive(a.id) }
        assertEquals(b.id, store.active().id)
        assertThrows(java.io.IOException::class.java) { store.rename(a.id, "Z") }
        assertEquals("A", store.find(a.id)?.name)
        assertThrows(java.io.IOException::class.java) { store.delete(b.id) }
        assertEquals(listOf("builtin", a.id, b.id), store.profiles().map { it.id })
    }

    @Test
    fun aDamagedListIsKeptAsideAndTheLastGoodCopyIsUsed() {
        val store = ProfileStore(dir)
        store.import("One")
        store.import("Two")
        File(dir, "profiles.json").writeText("{ not json")
        val reopened = ProfileStore(dir)
        // The backup is the list before the last save: it has the first profile.
        assertEquals(listOf(ProfileStore.BUILT_IN_ID, "One"), reopened.profiles().map { if (it.id == ProfileStore.BUILT_IN_ID) it.id else it.name })
        val aside = dir.listFiles { f -> f.name.startsWith("profiles.json.corrupt-") }!!
        assertEquals(1, aside.size)
        assertEquals("{ not json", aside.single().readText())
    }

    @Test
    fun aDamagedListWithoutABackupStartsWithTheBuiltInProfileAndKeepsTheDamagedFile() {
        dir.mkdirs()
        File(dir, "profiles.json").writeText("{ not json")
        val store = ProfileStore(dir)
        assertEquals(listOf(ProfileStore.BUILT_IN_ID), store.profiles().map { it.id })
        store.import("Three")
        assertEquals(1, dir.listFiles { f -> f.name.startsWith("profiles.json.corrupt-") }!!.size)
    }
}
