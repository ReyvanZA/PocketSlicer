package io.github.reyvanza.pocketslicer.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class EngineAssetsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val tree = mapOf(
        "engine" to listOf("builtin_profile.3mf", "resources"),
        "engine/resources" to listOf("info", "flush"),
        "engine/resources/info" to listOf("filament_info.json"),
        "engine/resources/flush" to listOf("flush_data.txt"),
    )
    private val files = mutableMapOf(
        "engine/builtin_profile.3mf" to "PK",
        "engine/resources/info/filament_info.json" to "{}",
        "engine/resources/flush/flush_data.txt" to "1",
    )
    private var opens = 0

    private fun assets(stamp: String) = EngineAssets(
        baseDir = tmp.root,
        stamp = stamp,
        list = { tree[it]?.toTypedArray() ?: emptyArray() },
        open = { path -> opens++; (files[path] ?: throw IOException("no $path")).byteInputStream() },
    )

    @Test
    fun aFreshScratchFolderIsEmptyAndThere() {
        val scratch = File(tmp.root, "cache/engine-tmp")
        assertTrue(assets("1-100").freshScratch(scratch).isDirectory)
        File(scratch, "pocketslicer_obj/4010_0").mkdirs()
        File(scratch, "pocketslicer_obj/4010_0/model.obj").writeText("v 0 0 0")
        File(scratch, "left.tmp").writeText("x")
        val other = File(tmp.root, "cache/import/model.obj").apply { parentFile!!.mkdirs(); writeText("v 0 0 0") }
        assertEquals(scratch, assets("1-100").freshScratch(scratch))
        assertTrue(scratch.isDirectory)
        assertEquals(emptyList<String>(), scratch.list()!!.toList())
        assertTrue(other.isFile)
    }

    @Test
    fun copiesOnceAndReuses() {
        val a = assets("1-100")
        val dir = a.ensure()
        assertEquals("PK", a.profile.readText())
        assertEquals("{}", File(a.resourcesDir, "info/filament_info.json").readText())
        val first = opens
        assertEquals(dir, a.ensure())
        assertEquals(first, opens)
    }

    @Test
    fun newBuildReplacesOldFiles() {
        val old = assets("1-100").ensure()
        files["engine/builtin_profile.3mf"] = "PK2"
        val a = assets("2-200")
        a.ensure()
        assertEquals("PK2", a.profile.readText())
        assertFalse(old.exists())
    }

    @Test
    fun interruptedCopyIsRedone() {
        val a = assets("1-100")
        File(tmp.root, "engine-1-100.partial/resources").mkdirs()
        a.ensure()
        assertTrue(a.profile.isFile)
        assertFalse(File(tmp.root, "engine-1-100.partial").exists())
    }

    @Test
    fun missingEngineFilesFail() {
        files.remove("engine/builtin_profile.3mf")
        assertThrows(IOException::class.java) { assets("1-100").ensure() }
        assertFalse(assets("1-100").dir.exists())
    }
}
