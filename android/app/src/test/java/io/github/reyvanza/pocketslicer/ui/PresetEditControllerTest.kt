package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.ProfileOutcome
import io.github.reyvanza.pocketslicer.engine.Progress
import io.github.reyvanza.pocketslicer.engine.SettingDef
import io.github.reyvanza.pocketslicer.profile.PresetKind
import io.github.reyvanza.pocketslicer.profile.PresetStore
import io.github.reyvanza.pocketslicer.service.JobResult
import io.github.reyvanza.pocketslicer.service.ProfileImporter
import io.github.reyvanza.pocketslicer.service.SliceClient
import io.github.reyvanza.pocketslicer.service.SliceJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class PresetEditControllerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val defs = listOf(
        SettingDef("layer_height", "Layer height", "Quality", type = "float", part = "process"),
        SettingDef("nozzle_temperature", "Nozzle", "Temperature", type = "int", part = "filament"),
        SettingDef("filament_type", "Type", "Filament", type = "string", part = "filament", mode = "advanced"),
    )

    private val client = object : SliceClient {
        var defsCalls = 0
        override suspend fun slice(job: SliceJob, onProgress: (Progress) -> Unit) = JobResult(job.id, JobResult.Status.OK)
        override fun cancel(jobId: Long) {}
        override suspend fun profileValues(keys: List<String>, profilePath: String) = emptyMap<String, String>()
        override suspend fun settingDefs(): List<SettingDef> {
            defsCalls++
            return defs
        }
    }

    private val importer = object : ProfileImporter {
        override suspend fun importProfile(sourcePath: String, targetPath: String): ProfileOutcome {
            File(targetPath).writeText(
                if (sourcePath.isEmpty()) "printer_settings_id = E\nprintable_area = 0x0,220x0,220x220,0x220\n" +
                    "filament_settings_id = \"PLA\"\nnozzle_temperature = 215\nfilament_type = PLA\n" +
                    "print_settings_id = P\nlayer_height = 0.2\n"
                else File(sourcePath).readText(),
            )
            return ProfileOutcome(true, "")
        }
    }

    private fun TestScope.setup(): Pair<ProfilesController, PresetEditController> {
        val profiles = ProfilesController(this, PresetStore(File(tmp.root, "p")), importer, StandardTestDispatcher(testScheduler), File(tmp.root, "w"))
        advanceUntilIdle()
        return profiles to PresetEditController(this, client, profiles)
    }

    @Test
    fun aMaterialShowsOnlyMaterialFieldsAndHidesAdvancedOnesUntilAsked() = runTest {
        val (_, editor) = setup()
        editor.open(PresetStore.builtInId(PresetKind.MATERIAL))
        advanceUntilIdle()
        val s = editor.state.value
        assertFalse(s.loading)
        assertEquals(listOf("nozzle_temperature", "filament_type"), s.defs.map { it.key })
        assertEquals(listOf("nozzle_temperature"), s.visible().flatMap { it.second }.map { it.key })
        assertEquals("215", s.value(s.defs[0]))
        editor.showAdvanced(true)
        assertEquals(listOf("nozzle_temperature", "filament_type"), editor.state.value.visible().flatMap { it.second }.map { it.key })
        assertEquals("PLA", editor.state.value.value(s.defs[1]))
    }

    @Test
    fun aBuiltInIsSavedAsNewAndTheDraftIsCleared() = runTest {
        val (profiles, editor) = setup()
        editor.open(PresetStore.builtInId(PresetKind.MATERIAL))
        advanceUntilIdle()
        editor.set("nozzle_temperature", "230")
        editor.set("filament_type", "PLA")
        assertEquals(mapOf("nozzle_temperature" to "230"), editor.state.value.draft)
        editor.save {}
        advanceUntilIdle()
        assertTrue(profiles.state.value.active(PresetKind.MATERIAL).builtIn)
        var closed = false
        editor.saveAs("Hot PLA") { closed = true }
        advanceUntilIdle()
        assertTrue(closed)
        assertNull(editor.state.value.preset)
        val active = profiles.state.value.active(PresetKind.MATERIAL)
        assertEquals("Hot PLA", active.name)
        assertTrue(File(profiles.activeProfilePath()).readText().contains("nozzle_temperature = 230"))
        editor.open(active.id)
        advanceUntilIdle()
        assertEquals("230", editor.state.value.value(defs[1]))
        editor.set("nozzle_temperature", "225")
        editor.save {}
        advanceUntilIdle()
        assertTrue(File(profiles.activeProfilePath()).readText().contains("nozzle_temperature = 225"))
        assertEquals(1, client.defsCalls)
    }

    @Test
    fun aPrinterUsesTheAppsOwnFields() = runTest {
        val (profiles, editor) = setup()
        editor.open(PresetStore.builtInId(PresetKind.PRINTER))
        advanceUntilIdle()
        val s = editor.state.value
        assertEquals(0, client.defsCalls)
        assertEquals("220", s.value(s.defs.first { it.key == "@bed_width" }))
        editor.set("@bed_width", "250")
        editor.saveAs("Big Ender") {}
        advanceUntilIdle()
        assertEquals("Big Ender", profiles.state.value.active(PresetKind.PRINTER).name)
        assertTrue(File(profiles.activeProfilePath()).readText().contains("printable_area = 0x0,250x0,250x220,0x220"))
    }

    @Test
    fun nothingIsSavedWhenTheProfileCouldNotBeRead() = runTest {
        setup()
        val store = PresetStore(File(tmp.root, "p"))
        val ghost = store.add(PresetKind.MATERIAL, "Ghost", "nozzle_temperature = 1\n")
        val again = ProfilesController(this, PresetStore(File(tmp.root, "p")), importer, StandardTestDispatcher(testScheduler), File(tmp.root, "w"))
        advanceUntilIdle()
        File(tmp.root, "p/presets/${ghost.id}.ini").delete()
        val e2 = PresetEditController(this, client, again)
        e2.open(ghost.id)
        advanceUntilIdle()
        assertTrue(e2.state.value.error != null)
        assertFalse(e2.state.value.ready)
        e2.saveAs("Copy") {}
        advanceUntilIdle()
        assertEquals(listOf("PLA", "Ghost"), again.state.value.presets(PresetKind.MATERIAL).map { it.name })
    }
}
