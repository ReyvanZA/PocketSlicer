package io.github.reyvanza.pocketslicer.service

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.ProfileInfo
import io.github.reyvanza.pocketslicer.engine.ProfileOutcome
import io.github.reyvanza.pocketslicer.engine.SliceStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JobJsonTest {
    @Test
    fun jobRoundTrip() {
        val job = SliceJob(42L, "/data/cache/import/model.stl", "/data/cache/gcode/cube \"1\".gcode", "cube \"1\".stl")
        assertEquals(job, JobJson.decodeJob(JobJson.encode(job)))
        val withProfile = job.copy(profilePath = "/data/files/profiles/abc.ini")
        assertEquals(withProfile, JobJson.decodeJob(JobJson.encode(withProfile)))
    }

    @Test
    fun jobFromAnOlderAppUsesTheBuiltInProfile() {
        val json = """{"id":1,"modelPath":"/m.stl","gcodePath":"/o.gcode","displayName":"m.stl"}"""
        assertEquals("", JobJson.decodeJob(json).profilePath)
    }

    @Test
    fun profileRequestAndResultRoundTrip() {
        val request = ProfileRequest(3L, "/cache/profile-import/source.3mf", "/files/profiles/x.ini")
        assertEquals(request, JobJson.decodeProfileRequest(JobJson.encode(request)))

        val outcome = ProfileOutcome(
            ok = true,
            error = "",
            substitutedKeys = listOf("a"),
            unknownKeys = listOf("future \"key\""),
            info = ProfileInfo("Ender", "PLA", "0.2mm", "OrcaSlicer 2.5.3", 10, 20, 30),
            problems = listOf(EngineMessage(EngineMessage.Severity.ERROR, "bad", "nozzle_diameter")),
        )
        assertEquals(3L to outcome, JobJson.decodeProfileResult(JobJson.encodeProfileResult(3L, outcome)))
    }

    @Test
    fun jobOverridesRoundTrip() {
        val job = SliceJob(1L, "/m.stl", "/m.gcode", "m.stl", linkedMapOf("layer_height" to "0.28", "support_type" to "tree(auto)"))
        assertEquals(job, JobJson.decodeJob(JobJson.encode(job)))
        // A job from before overrides existed has none.
        assertEquals(emptyMap<String, String>(), JobJson.decodeJob("""{"id":1,"modelPath":"a","gcodePath":"b"}""").overrides)
    }

    @Test
    fun valuesRoundTrip() {
        val values = mapOf("layer_height" to "0.2", "filename_format" to "{a}\"b\"", "empty" to "")
        assertEquals(values, JobJson.decodeValues(JobJson.encodeValues(values)))
    }

    @Test
    fun resultRoundTrip() {
        val r = JobResult(
            7L,
            JobResult.Status.OK,
            "",
            notices = listOf(EngineMessage(EngineMessage.Severity.WARNING, "w", "k")),
            warnings = listOf(EngineMessage(EngineMessage.Severity.INFO, "i")),
            stats = SliceStats(60.0, 1234.5, 3.5, 100),
        )
        assertEquals(r, JobJson.decodeResult(JobJson.encode(r)))
    }

    @Test
    fun nonFiniteStatsSurvive() {
        val r = JobResult(1L, JobResult.Status.OK, stats = SliceStats(Double.NaN, Double.POSITIVE_INFINITY, 1.0, 1))
        val back = JobJson.decodeResult(JobJson.encode(r))
        assertTrue(back.stats!!.printTimeS.isNaN())
        assertTrue(back.stats!!.filamentMm.isNaN())
        assertEquals(1.0, back.stats!!.filamentG, 0.0)
    }

    @Test
    fun everyStatusRoundTrips() {
        for (s in JobResult.Status.entries) {
            val r = JobResult(3L, s, "error text")
            assertEquals(r, JobJson.decodeResult(JobJson.encode(r)))
        }
    }
}
