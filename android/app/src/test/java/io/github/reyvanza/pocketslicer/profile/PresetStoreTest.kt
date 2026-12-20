package io.github.reyvanza.pocketslicer.profile

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class PresetStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val root get() = File(tmp.root, "profiles")

    private val builtIn = """
        printer_settings_id = Ender-3 Pro 0.6 nozzle
        printable_area = 0x0,220x0,220x220,0x220
        filament_settings_id = "PLA"
        nozzle_temperature = 215
        print_settings_id = PLA 0.20mm 0.6
        layer_height = 0.2
    """.trimIndent() + "\n"

    private fun full(printer: String, material: String, process: String, temp: Int = 215) = """
        printer_settings_id = $printer
        printable_area = 0x0,250x0,250x210,0x210
        filament_settings_id = "$material"
        nozzle_temperature = $temp
        print_settings_id = $process
        layer_height = 0.15
    """.trimIndent() + "\n"

    @Test
    fun aNewStoreHasOnlyTheBuiltInsAndUsesTheEngineDefault() {
        val s = PresetStore(root)
        for (kind in PresetKind.entries) {
            assertEquals(listOf(PresetStore.BUILT_IN.getValue(kind)), s.presets(kind))
            assertTrue(s.active(kind).builtIn)
        }
        assertEquals("", s.activePath())
        assertFalse(s.hasBuiltInTexts())
    }

    @Test
    fun aMixNeedsTheBuiltInTextsFirst() {
        val s = PresetStore(root)
        s.add(PresetKind.MATERIAL, "PETG", "nozzle_temperature = 240\n")
        try {
            s.activePath()
            error("expected a failure")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("not ready"))
        }
        s.installBuiltIns(builtIn)
        val text = File(s.activePath()).readText()
        assertTrue(text.contains("nozzle_temperature = 240"))
        assertTrue(text.contains("printable_area = 0x0,220x0,220x220,0x220"))
        assertTrue(text.contains("filament_settings_id = \"PETG\""))
    }

    @Test
    fun theComposedPathChangesWithTheContentAndSurvivesARestart() {
        val s = PresetStore(root)
        s.installBuiltIns(builtIn)
        val p = s.add(PresetKind.PROCESS, "Fine", "layer_height = 0.1\n")
        val first = s.activePath()
        s.update(p.id, "layer_height = 0.12\n")
        val second = s.activePath()
        assertNotEquals(first, second)
        assertTrue(File(second).readText().contains("layer_height = 0.12"))
        val again = PresetStore(root)
        assertEquals(second, again.activePath())
        assertFalse(File(first).exists())
        assertEquals(p.id, again.active(PresetKind.PROCESS).id)
    }

    @Test
    fun namesAreUniquePerKindOnlyAndCapped() {
        val s = PresetStore(root)
        assertEquals("PLA (2)", s.add(PresetKind.MATERIAL, "PLA", "").name)
        assertEquals("PLA", s.add(PresetKind.PROCESS, "PLA", "").name)
        assertEquals(PresetStore.MAX_NAME, s.add(PresetKind.PRINTER, "x".repeat(200), "").name.length)
    }

    @Test
    fun keysOfOtherKindsAreDroppedWhenAdding() {
        val s = PresetStore(root)
        val p = s.add(PresetKind.MATERIAL, "PETG", full("A", "B", "C"))
        assertEquals(setOf("filament_settings_id", "nozzle_temperature"), PresetIni.entries(s.text(p.id)).keys)
    }

    @Test
    fun builtInsCannotBeChangedOrDeleted() {
        val s = PresetStore(root)
        val id = PresetStore.builtInId(PresetKind.PRINTER)
        for (action in listOf<() -> Unit>({ s.update(id, "") }, { s.delete(id) })) {
            try {
                action()
                error("expected a refusal")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message!!.contains("built-in"))
            }
        }
    }

    @Test
    fun deletingTheActiveProfileFallsBackToTheBuiltIn() {
        val s = PresetStore(root)
        val p = s.add(PresetKind.PRINTER, "Voron", "")
        s.delete(p.id)
        assertTrue(s.active(PresetKind.PRINTER).builtIn)
        assertEquals(1, s.presets(PresetKind.PRINTER).size)
    }

    @Test
    fun setActiveRefusesAProfileOfAnotherKind() {
        val s = PresetStore(root)
        val p = s.add(PresetKind.PRINTER, "Voron", "")
        try {
            s.setActive(PresetKind.MATERIAL, p.id)
            error("expected a refusal")
        } catch (e: IllegalArgumentException) {
            assertTrue(s.active(PresetKind.MATERIAL).builtIn)
        }
    }

    @Test
    fun oldCombinedProfilesAreSplitOnceKeepingTheActiveOne() {
        root.mkdirs()
        File(root, "a.ini").writeText(full("Prusa MK3S", "PETG", "0.15 Quality", 240))
        File(root, "b.ini").writeText(full("Prusa MK3S", "PLA", "0.15 Quality", 210))
        val list = JSONArray()
        for ((id, filament) in listOf("a" to "PETG", "b" to "PLA")) {
            list.put(
                JSONObject().put("id", id).put("name", "Prusa $filament").put("printerName", "Prusa MK3S")
                    .put("filamentName", filament).put("processName", "0.15 Quality").put("importedFrom", "prusa.3mf"),
            )
        }
        list.put(JSONObject().put("id", "missing").put("name", "Gone"))
        File(root, "profiles.json").writeText(JSONObject().put("active", "a").put("profiles", list).toString())

        val s = PresetStore(root)
        assertEquals(listOf("Ender-3 Pro 0.6 nozzle", "Prusa MK3S"), s.presets(PresetKind.PRINTER).map { it.name })
        assertEquals(listOf("PLA", "PETG", "PLA (2)"), s.presets(PresetKind.MATERIAL).map { it.name })
        assertEquals(listOf("PLA 0.20mm 0.6", "0.15 Quality"), s.presets(PresetKind.PROCESS).map { it.name })
        assertEquals("PETG", s.active(PresetKind.MATERIAL).name)
        assertEquals("prusa.3mf", s.active(PresetKind.PRINTER).origin)
        assertTrue(File(s.activePath()).readText().contains("nozzle_temperature = 240"))
        assertFalse(File(root, "a.ini").exists())
        assertFalse(File(root, "profiles.json").exists())
        assertTrue(File(root, "profiles.json.migrated").exists())

        val again = PresetStore(root)
        assertEquals(3, again.presets(PresetKind.MATERIAL).size)
    }

    @Test
    fun aDamagedIndexFallsBackToTheBackup() {
        val s = PresetStore(root)
        s.add(PresetKind.PRINTER, "Voron", "")
        s.add(PresetKind.PRINTER, "Bambu", "")
        File(root, "presets/presets.json").writeText("{ not json")
        val again = PresetStore(root)
        assertEquals(listOf("Ender-3 Pro 0.6 nozzle", "Voron"), again.presets(PresetKind.PRINTER).map { it.name })
    }

    @Test
    fun renameKeepsTheNameInsideTheFileInStep() {
        val s = PresetStore(root)
        val p = s.add(PresetKind.MATERIAL, "PETG", "nozzle_temperature = 240\n")
        assertEquals("Mine", s.rename(p.id, "  Mine  "))
        assertEquals("Mine", PresetIni.name(PresetKind.MATERIAL, s.text(p.id)))
        val copy = s.duplicate(p.id)
        assertEquals("Mine (copy)", copy.name)
        assertEquals("Mine (copy)", PresetIni.name(PresetKind.MATERIAL, s.text(copy.id)))
        assertEquals(p.id, s.active(PresetKind.MATERIAL).id)
    }

    @Test
    fun aMigrationThatFailsLeavesTheOldFilesAndStartsWithBuiltIns() {
        root.mkdirs()
        File(root, "a.ini").writeText(full("P", "M", "Q"))
        File(root, "presets").writeText("a file where the folder should be")
        val list = JSONArray().put(JSONObject().put("id", "a").put("name", "Broken"))
        File(root, "profiles.json").writeText(JSONObject().put("active", "a").put("profiles", list).toString())
        val s = PresetStore(root)
        for (kind in PresetKind.entries) assertEquals(1, s.presets(kind).size)
        assertTrue(File(root, "profiles.json").exists())
        assertTrue(File(root, "a.ini").exists())
    }

    @Test
    fun anUnreadableIndexAndBackupAreMovedAsideAndTheProfilesRebuilt() {
        val s = PresetStore(root)
        s.add(PresetKind.MATERIAL, "PETG", "nozzle_temperature = 240\n")
        s.add(PresetKind.PROCESS, "Fine", "layer_height = 0.1\n")
        File(root, "presets/presets.json").writeText("{ not json")
        File(root, "presets/presets.json.bak").writeText("{ not json either")
        val again = PresetStore(root)
        assertEquals(listOf("PLA", "PETG"), again.presets(PresetKind.MATERIAL).map { it.name })
        assertEquals(listOf("PLA 0.20mm 0.6", "Fine"), again.presets(PresetKind.PROCESS).map { it.name })
        assertEquals(PresetStore.RECOVERED, again.presets(PresetKind.PROCESS).last().origin)
        assertTrue(File(root, "presets").listFiles()!!.any { it.name.startsWith("presets.json.corrupt-") })
    }

    @Test
    fun builtInTextsAreRefreshedWhenTheVersionChanges() {
        val s = PresetStore(root)
        s.installBuiltIns(builtIn, "1")
        assertTrue(s.hasBuiltInTexts("1"))
        assertFalse(s.hasBuiltInTexts("2"))
        assertTrue(s.hasBuiltInTexts())
    }

    @Test
    fun renamingTheActiveProfileKeepsTheComposedPathButUpdatesItsName() {
        val s = PresetStore(root)
        s.installBuiltIns(builtIn)
        val p = s.add(PresetKind.PROCESS, "Fine", "layer_height = 0.1\n")
        val path = s.activePath()
        s.rename(p.id, "Finer")
        assertEquals(path, s.activePath())
        assertTrue(File(path).readText().contains("print_settings_id = Finer"))
    }

    @Test
    fun aBuiltInCanBeRenamedAndKeepsItsNameAfterARestart() {
        val s = PresetStore(root)
        s.installBuiltIns(builtIn)
        val id = PresetStore.builtInId(PresetKind.MATERIAL)
        assertEquals("My PLA", s.rename(id, " My PLA "))
        val p = s.find(id)!!
        assertTrue(p.builtIn)
        assertEquals("My PLA", p.name)
        assertEquals("My PLA", s.active(PresetKind.MATERIAL).name)
        assertEquals("", s.activePath())
        val again = PresetStore(root)
        assertEquals("My PLA", again.presets(PresetKind.MATERIAL).first().name)
        assertEquals(PresetStore.BUILT_IN.getValue(PresetKind.PRINTER).name, again.active(PresetKind.PRINTER).name)
    }

    @Test
    fun aRenamedBuiltInGoesIntoTheComposedFileUnderItsNewName() {
        val s = PresetStore(root)
        s.installBuiltIns(builtIn)
        s.add(PresetKind.PROCESS, "Fine", "layer_height = 0.1\n")
        val path = s.activePath()
        s.rename(PresetStore.builtInId(PresetKind.MATERIAL), "My PLA")
        assertEquals(path, s.activePath())
        val text = File(path).readText()
        assertTrue(text.contains("filament_settings_id = \"My PLA\""))
        assertTrue(text.contains("nozzle_temperature = 215"))
        assertTrue(s.text(PresetStore.builtInId(PresetKind.MATERIAL)).contains("filament_settings_id = \"PLA\""))
    }

    @Test
    fun aBuiltInNameStaysUniqueAndCanGoBackToTheOriginal() {
        val s = PresetStore(root)
        s.add(PresetKind.MATERIAL, "PETG", "nozzle_temperature = 240\n")
        val id = PresetStore.builtInId(PresetKind.MATERIAL)
        assertEquals("PETG (2)", s.rename(id, "PETG"))
        assertEquals("PLA", s.rename(id, "PLA"))
        assertEquals("PLA", PresetStore(root).find(id)!!.name)
        assertEquals("PLA", s.rename(id, "PLA"))
    }
}
