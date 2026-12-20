package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.Progress
import io.github.reyvanza.pocketslicer.engine.SettingDef
import io.github.reyvanza.pocketslicer.service.JobResult
import io.github.reyvanza.pocketslicer.service.SliceClient
import io.github.reyvanza.pocketslicer.service.SliceJob
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AdvancedSettingsControllerTest {
    private val defs = listOf(
        SettingDef("wall_loops", "Wall loops", "Strength", type = "int"),
        SettingDef("sparse_infill_density", "Sparse infill density", "Strength", "How full the inside is", "percent", mode = "simple"),
        SettingDef("ironing_type", "Ironing type", "Quality", type = "enum", mode = "advanced"),
        SettingDef("nozzle_temperature", "Nozzle", "Filament", "Hot end temperature", "int", part = "filament", mode = "simple"),
    )

    private inner class Client : SliceClient {
        var defsCalls = 0
        val valueReads = mutableListOf<Pair<List<String>, String>>()
        var fail: String? = null
        override suspend fun slice(job: SliceJob, onProgress: (Progress) -> Unit) = JobResult(job.id, JobResult.Status.OK)
        override fun cancel(jobId: Long) {}
        override suspend fun settingDefs(): List<SettingDef> {
            defsCalls++
            fail?.let { throw IllegalStateException(it) }
            return defs
        }
        override suspend fun profileValues(keys: List<String>, profilePath: String): Map<String, String> {
            valueReads += keys to profilePath
            return keys.associateWith { if (it == "sparse_infill_density") "15%" else "x" }
        }
    }

    private val client = Client()
    private var path = ""

    @Test
    fun loadsOnceForTheProfileAndLeavesQuickSettingsOut() = runTest {
        val c = AdvancedSettingsController(this, client) { path }
        c.load()
        advanceUntilIdle()
        val s = c.state.value
        assertEquals(listOf("sparse_infill_density", "ironing_type", "nozzle_temperature"), s.defs.map { it.key })
        assertEquals("15%", s.values["sparse_infill_density"])
        c.load()
        advanceUntilIdle()
        assertEquals(1, client.valueReads.size)
        path = "/p/mine.ini"
        c.load()
        advanceUntilIdle()
        assertEquals("/p/mine.ini", client.valueReads.last().second)
    }

    @Test
    fun aSearchWithOddSpacingStillMatchesEveryWord() = runTest {
        val c = AdvancedSettingsController(this, client) { path }
        c.load()
        advanceUntilIdle()
        c.search("  infill \t  density  ")
        assertEquals(listOf("Strength"), c.state.value.visible().map { it.first })
    }

    @Test
    fun searchAndLevelsChooseWhatIsListed() = runTest {
        val c = AdvancedSettingsController(this, client) { path }
        c.load()
        advanceUntilIdle()
        assertEquals(listOf("Strength", "Filament"), c.state.value.visible().map { it.first })
        assertEquals(listOf("Strength", "Quality", "Filament"), c.state.value.visible(setOf("ironing_type")).map { it.first })
        c.showAll(true)
        assertEquals(3, c.state.value.visible().sumOf { it.second.size })
        c.showAll(false)
        c.search("TEMPERATURE")
        assertEquals(listOf("nozzle_temperature"), c.state.value.visible().flatMap { it.second }.map { it.key })
        c.search("ironing")
        assertEquals(listOf("ironing_type"), c.state.value.visible().flatMap { it.second }.map { it.key })
        c.search("inside full")
        assertEquals(listOf("sparse_infill_density"), c.state.value.visible().flatMap { it.second }.map { it.key })
    }

    @Test
    fun aFailureCanBeRetried() = runTest {
        val c = AdvancedSettingsController(this, client) { path }
        client.fail = "engine stopped"
        c.load()
        advanceUntilIdle()
        assertEquals("engine stopped", c.state.value.error)
        assertFalse(c.state.value.loading)
        client.fail = null
        c.load()
        advanceUntilIdle()
        assertNull(c.state.value.error)
        assertTrue(c.state.value.defs.isNotEmpty())
    }
}
