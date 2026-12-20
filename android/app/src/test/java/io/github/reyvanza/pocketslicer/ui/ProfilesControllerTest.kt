package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.ProfileInfo
import io.github.reyvanza.pocketslicer.engine.ProfileOutcome
import io.github.reyvanza.pocketslicer.profile.PresetIni
import io.github.reyvanza.pocketslicer.profile.PresetKind
import io.github.reyvanza.pocketslicer.profile.PresetStore
import io.github.reyvanza.pocketslicer.service.ProfileImporter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class ProfilesControllerTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeImporter : ProfileImporter {
        val calls = mutableListOf<String>()
        var refuseChecks = false
        var gate: CompletableDeferred<Unit>? = null
        var checked: String? = null

        override suspend fun importProfile(sourcePath: String, targetPath: String): ProfileOutcome {
            calls += sourcePath
            gate?.await()
            return when {
                sourcePath.isEmpty() -> {
                    File(targetPath).writeText(BUILT_IN_INI)
                    ProfileOutcome(true, "", info = ProfileInfo("Ender-3 Pro 0.6 nozzle", "PLA", "PLA 0.20mm 0.6"))
                }
                sourcePath.endsWith(".ini") -> {
                    checked = File(sourcePath).readText()
                    if (refuseChecks) ProfileOutcome(false, "nozzle_temperature out of range")
                    else ProfileOutcome(true, "").also { File(targetPath).writeText(checked!!) }
                }
                else -> {
                    File(targetPath).writeText(IMPORTED_INI)
                    ProfileOutcome(
                        true, "",
                        unknownKeys = listOf("future_key"),
                        info = ProfileInfo("Voron 0.4", "ABS fast", "0.25 Draft"),
                        problems = listOf(
                            EngineMessage(EngineMessage.Severity.ERROR, "nozzle too small", "nozzle_diameter"),
                            EngineMessage(EngineMessage.Severity.WARNING, "only a warning"),
                        ),
                    )
                }
            }
        }
    }

    private val importer = FakeImporter()
    private val root get() = File(tmp.root, "profiles")

    private fun TestScope.controller(store: PresetStore = PresetStore(root)) =
        ProfilesController(this, store, importer, StandardTestDispatcher(testScheduler), File(tmp.root, "work"))

    private fun picked(name: String = "bracket.3mf"): PickedProfileFile {
        val f = File(tmp.root, "cache/source.3mf").apply { parentFile.mkdirs(); writeText("zip") }
        return PickedProfileFile(name, f)
    }

    @Test
    fun theBuiltInTextsAreFetchedOnceAtStart() = runTest {
        val c = controller()
        advanceUntilIdle()
        assertEquals(listOf(""), importer.calls)
        assertFalse(c.state.value.busy)
        controller()
        advanceUntilIdle()
        assertEquals(listOf(""), importer.calls)
        assertEquals("", c.activeProfilePath())
    }

    @Test
    fun importAddsAPrinterMaterialAndProcessAndReports() = runTest {
        val c = controller()
        advanceUntilIdle()
        val pick = picked()
        c.import { pick }
        advanceUntilIdle()

        val s = c.state.value
        assertFalse(s.busy)
        assertEquals("Voron 0.4", s.active(PresetKind.PRINTER).name)
        assertEquals("ABS fast", s.active(PresetKind.MATERIAL).name)
        assertEquals("0.25 Draft", s.active(PresetKind.PROCESS).name)
        assertEquals(2, s.presets(PresetKind.MATERIAL).size)
        val report = s.report!!
        assertEquals(listOf("Voron 0.4", "ABS fast", "0.25 Draft"), report.names)
        assertEquals(listOf("future_key"), report.unknownKeys)
        assertEquals(listOf("nozzle too small"), report.problems)
        assertEquals("Imported Voron 0.4 · ABS fast · 0.25 Draft", s.message)
        assertFalse(pick.file.exists())
        val composed = File(c.activeProfilePath()).readText()
        assertTrue(composed.contains("nozzle_temperature = 250"))
        assertTrue(composed.contains("layer_height = 0.25"))
        c.reportShown()
        assertNull(c.state.value.report)
    }

    @Test
    fun choosingAMaterialChangesOnlyTheMaterialAndTheProfileKey() = runTest {
        val c = controller()
        advanceUntilIdle()
        c.import { picked() }
        advanceUntilIdle()
        val key = c.state.value.profileKey
        c.select(PresetKind.MATERIAL, PresetStore.builtInId(PresetKind.MATERIAL))
        advanceUntilIdle()
        val s = c.state.value
        assertEquals("PLA", s.active(PresetKind.MATERIAL).name)
        assertEquals("Voron 0.4", s.active(PresetKind.PRINTER).name)
        assertNotEquals(key, s.profileKey)
        val composed = File(c.activeProfilePath()).readText()
        assertTrue(composed.contains("nozzle_temperature = 215"))
        assertTrue(composed.contains("printable_area = 0x0,300x0,300x300,0x300"))
    }

    @Test
    fun aLibraryMaterialStartsFromTheActiveMaterial() = runTest {
        val c = controller()
        advanceUntilIdle()
        c.addFromLibrary(PresetKind.MATERIAL, "petg")
        advanceUntilIdle()
        val s = c.state.value
        assertEquals("Generic PETG", s.active(PresetKind.MATERIAL).name)
        assertEquals(PresetStore.builtInId(PresetKind.PRINTER), s.active(PresetKind.PRINTER).id)
        val composed = File(c.activeProfilePath()).readText()
        assertTrue(composed, composed.contains("nozzle_temperature = 240"))
        assertTrue(composed.contains("filament_settings_id = \"Generic PETG\""))
        assertTrue(composed.contains("filament_start_gcode = \"; PLA start\""))
        assertEquals("Added Generic PETG", s.message)
    }

    @Test
    fun aRefusedCheckSavesNothing() = runTest {
        val c = controller()
        advanceUntilIdle()
        importer.refuseChecks = true
        c.addFromLibrary(PresetKind.MATERIAL, "petg")
        advanceUntilIdle()
        assertEquals(1, c.state.value.presets(PresetKind.MATERIAL).size)
        assertEquals("nozzle_temperature out of range", c.state.value.message)
    }

    @Test
    fun editsSaveIntoACustomProfileAndRefuseTheBuiltInOne() = runTest {
        val c = controller()
        advanceUntilIdle()
        val builtIn = PresetStore.builtInId(PresetKind.MATERIAL)
        var done = 0
        c.saveEdits(builtIn, "nozzle_temperature = 230\n") { done++ }
        advanceUntilIdle()
        assertEquals(0, done)
        assertTrue(c.state.value.message!!.contains("built-in"))

        c.saveAsNew(PresetKind.MATERIAL, "My PLA", c.textOrFail(builtIn).replace("nozzle_temperature = 215", "nozzle_temperature = 230")) { done++ }
        advanceUntilIdle()
        assertEquals(1, done)
        val mine = c.state.value.active(PresetKind.MATERIAL)
        assertEquals("My PLA", mine.name)
        assertTrue(File(c.activeProfilePath()).readText().contains("nozzle_temperature = 230"))

        val key = c.state.value.profileKey
        c.saveEdits(mine.id, c.textOrFail(mine.id).replace("nozzle_temperature = 230", "nozzle_temperature = 225")) { done++ }
        advanceUntilIdle()
        assertEquals(2, done)
        assertNotEquals(key, c.state.value.profileKey)
        assertTrue(File(c.activeProfilePath()).readText().contains("nozzle_temperature = 225"))
        assertEquals("Saved My PLA", c.state.value.message)
    }

    @Test
    fun sliceSettingsSaveSplitByKindAsNewProfiles() = runTest {
        val c = controller()
        advanceUntilIdle()
        val changes = mapOf("layer_height" to "0.28", "wall_loops" to "4", "nozzle_temperature" to "220")
        c.saveOverrides(changes, mapOf("nozzle_temperature" to "int"), newNames = null)
        advanceUntilIdle()
        assertTrue(c.state.value.message!!.contains("Built-in"))
        assertEquals(1, c.state.value.presets(PresetKind.PROCESS).size)

        var done = false
        c.saveOverrides(
            changes,
            mapOf("nozzle_temperature" to "int"),
            newNames = mapOf(PresetKind.PROCESS to "Fine 0.28", PresetKind.MATERIAL to "Warm PLA"),
        ) { done = true }
        advanceUntilIdle()
        assertTrue(done)
        val s = c.state.value
        assertEquals("Fine 0.28", s.active(PresetKind.PROCESS).name)
        assertEquals("Warm PLA", s.active(PresetKind.MATERIAL).name)
        assertTrue(s.active(PresetKind.PRINTER).builtIn)
        val text = File(c.activeProfilePath()).readText()
        assertTrue(text.contains("layer_height = 0.28"))
        assertTrue(text.contains("wall_loops = 4"))
        assertTrue(text.contains("nozzle_temperature = 220"))

        c.saveOverrides(mapOf("wall_loops" to "5"), emptyMap(), newNames = null)
        advanceUntilIdle()
        assertEquals("Saved Fine 0.28", c.state.value.message)
        assertTrue(File(c.activeProfilePath()).readText().contains("wall_loops = 5"))
    }

    @Test
    fun duplicateRenameAndDeleteWorkPerKind() = runTest {
        val c = controller()
        advanceUntilIdle()
        c.duplicate(PresetStore.builtInId(PresetKind.PROCESS))
        advanceUntilIdle()
        val copy = c.state.value.presets(PresetKind.PROCESS).last()
        assertEquals("PLA 0.20mm 0.6 (copy)", copy.name)
        assertTrue(c.state.value.active(PresetKind.PROCESS).builtIn)
        c.rename(copy.id, "Strong")
        advanceUntilIdle()
        assertEquals("Strong", c.state.value.presets(PresetKind.PROCESS).last().name)
        assertEquals("Strong", PresetIni.name(PresetKind.PROCESS, c.textOrFail(copy.id)))
        c.select(PresetKind.PROCESS, copy.id)
        advanceUntilIdle()
        c.delete(copy.id)
        advanceUntilIdle()
        assertEquals(1, c.state.value.presets(PresetKind.PROCESS).size)
        assertTrue(c.state.value.active(PresetKind.PROCESS).builtIn)
        assertEquals("", c.activeProfilePath())
    }

    @Test
    fun aSecondActionWhileBusyIsIgnored() = runTest {
        val c = controller()
        advanceUntilIdle()
        importer.gate = CompletableDeferred()
        c.import { picked() }
        advanceUntilIdle()
        assertTrue(c.state.value.busy)
        c.addFromLibrary(PresetKind.MATERIAL, "petg")
        importer.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, c.state.value.presets(PresetKind.MATERIAL).size)
        assertEquals("ABS fast", c.state.value.active(PresetKind.MATERIAL).name)
    }

    @Test
    fun aFailedImportLeavesNoProfilesBehind() = runTest {
        val c = controller()
        advanceUntilIdle()
        c.import { throw java.io.IOException("Could not open the file") }
        advanceUntilIdle()
        assertEquals("Could not open the file", c.state.value.message)
        assertEquals(1, c.state.value.presets(PresetKind.PRINTER).size)
    }

    private suspend fun ProfilesController.textOrFail(id: String) = textOf(id)

    companion object {
        val BUILT_IN_INI = """
            # generated
            printer_settings_id = Ender-3 Pro 0.6 nozzle
            printable_area = 0x0,220x0,220x220,0x220
            nozzle_diameter = 0.6
            filament_settings_id = "PLA"
            nozzle_temperature = 215
            filament_start_gcode = "; PLA start"
            print_settings_id = PLA 0.20mm 0.6
            layer_height = 0.2
            wall_loops = 2
        """.trimIndent() + "\n"

        val IMPORTED_INI = """
            printer_settings_id = Voron 0.4
            printable_area = 0x0,300x0,300x300,0x300
            nozzle_diameter = 0.4
            filament_settings_id = "ABS fast"
            nozzle_temperature = 250
            print_settings_id = 0.25 Draft
            layer_height = 0.25
            wall_loops = 3
        """.trimIndent() + "\n"
    }
}
