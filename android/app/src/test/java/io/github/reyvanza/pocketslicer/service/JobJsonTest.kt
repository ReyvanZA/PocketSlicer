package io.github.reyvanza.pocketslicer.service

import io.github.reyvanza.pocketslicer.engine.EngineJson
import io.github.reyvanza.pocketslicer.engine.SettingDef
import io.github.reyvanza.pocketslicer.engine.PlateInfo
import io.github.reyvanza.pocketslicer.engine.ObjectSummary
import io.github.reyvanza.pocketslicer.engine.ModelInfo
import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.ModelEdit
import io.github.reyvanza.pocketslicer.engine.ObjectSetting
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

    @Test
    fun plateAndPlacementSurviveTheTrip() {
        val job = SliceJob(3, "/m.3mf", "/o.gcode", "m.3mf", plateIndex = 2, centerOnBed = true, layFlat = true, scale = 25.4)
        assertEquals(job, JobJson.decodeJob(JobJson.encode(job)))
        val old = JobJson.decodeJob("""{"id":1,"modelPath":"/m","gcodePath":"/g","displayName":"m"}""")
        assertEquals(0, old.plateIndex)
        assertEquals(false, old.centerOnBed)
        assertEquals(false, old.layFlat)
        assertEquals(1.0, old.scale, 0.0)
    }

    @Test
    fun editsFromTheViewSurviveTheTrip() {
        val edits = listOf(ModelEdit.LayOnFace(0, 0, 0.0, -0.6, 0.8), ModelEdit.Rotate(1, 0, -30.0), ModelEdit.Move(0, 1, 4.5, 2.0))
        val job = SliceJob(3, "/m.3mf", "/o.gcode", "m.3mf", edits = edits)
        assertEquals(job, JobJson.decodeJob(JobJson.encode(job)))
        assertEquals(edits, JobJson.decodeJob(JobJson.encode(job)).placement.edits)
        val request = InspectRequest(9, "/m.3mf", "/p.ini", edits = edits)
        assertEquals(request, JobJson.decodeInspectRequest(JobJson.encode(request)))
        assertEquals(emptyList<ModelEdit>(), JobJson.decodeJob("""{"id":1,"modelPath":"/m","gcodePath":"/g","displayName":"m"}""").edits)
        assertEquals(emptyList<ModelEdit>(), JobJson.decodeInspectRequest("""{"id":1,"modelPath":"/m.stl"}""").edits)
    }

    @Test
    fun theSwitchForObjectSettingsAndTheirListSurviveTheTrip() {
        val job = SliceJob(3, "/m.3mf", "/o.gcode", "m.3mf", useObjectSettings = false)
        assertEquals(job, JobJson.decodeJob(JobJson.encode(job)))
        assertEquals(false, JobJson.decodeJob(JobJson.encode(job)).placement.useObjectSettings)
        val request = InspectRequest(9, "/m.3mf", "/p.ini", useObjectSettings = false)
        assertEquals(request, JobJson.decodeInspectRequest(JobJson.encode(request)))
        assertEquals(false, request.placement.useObjectSettings)
        // On unless it is said otherwise, also for a job written before the switch existed.
        assertTrue(SliceJob(1, "/m", "/g", "m").placement.useObjectSettings)
        assertTrue(JobJson.decodeJob("""{"id":1,"modelPath":"/m","gcodePath":"/g","displayName":"m"}""").useObjectSettings)
        assertTrue(JobJson.decodeInspectRequest("""{"id":1,"modelPath":"/m.stl"}""").useObjectSettings)

        val inspection = ModelInspection(
            ok = true,
            objectSettings = listOf(
                ObjectSetting("cube \"A\"", ObjectSetting.HEIGHT_RANGE, "2 to 10 mm", "layer_height", "0.16"),
                ObjectSetting("tower \u00e9", ObjectSetting.OBJECT, "", "sparse_infill_density", "40%", 7),
            ),
        )
        assertEquals(5L to inspection, JobJson.decodeInspection(JobJson.encodeInspection(5, inspection)))
    }

    @Test
    fun inspectRequestsAndResultsSurviveTheTrip() {
        val request = InspectRequest(9, "/m.3mf", "/p.ini", 1, true, true, 0.713, "/cache/preview/plate-3.preview")
        assertEquals(request, JobJson.decodeInspectRequest(JobJson.encode(request)))
        assertEquals("", JobJson.decodeInspectRequest("""{"id":1,"modelPath":"/m.stl"}""").previewPath)

        val inspection = ModelInspection(
            ok = true,
            notices = listOf(EngineMessage(EngineMessage.Severity.WARNING, "1 modifier ignored")),
            hasEmbeddedProfile = true,
            info = ModelInfo(
                plates = listOf(PlateInfo(0, "Cubes", 2), PlateInfo(1, "Cylinder \u00e9", 1)),
                selected = 1,
                objects = listOf(ObjectSummary("cylinder", 30.0, 30.0, 30.5, 2, 3, 1, false, triangles = 256, index = 2)),
                fitScale = 2.5,
            ),
        )
        assertEquals(9L to inspection, JobJson.decodeInspection(JobJson.encodeInspection(9, inspection)))
        val withPreview = inspection.copy(previewPath = "/cache/preview/plate-3.preview")
        assertEquals(9L to withPreview, JobJson.decodeInspection(JobJson.encodeInspection(9, withPreview)))
        val previewFailed = inspection.copy(previewError = "Not enough memory")
        assertEquals(9L to previewFailed, JobJson.decodeInspection(JobJson.encodeInspection(9, previewFailed)))
        val failed = ModelInspection(false, "The slicing engine stopped")
        assertEquals(4L to failed, JobJson.decodeInspection(JobJson.encodeInspection(4, failed)))
    }

    @Test
    fun newStatsAndSettingDefsSurviveTheTrip() {
        val r = JobResult(1L, JobResult.Status.OK, stats = SliceStats(60.0, 1.0, 2.0, 3, 0.25, "PLA", 0.2))
        assertEquals(r, JobJson.decodeResult(JobJson.encode(r)))
        val defs = listOf(
            SettingDef("wall_loops", "Wall loops", "Strength", "help", "int", "", "process", "simple", min = 0.0),
            SettingDef("support_type", "Type", "Support", "", "enum", enumValues = listOf("a"), enumLabels = listOf("A")),
        )
        assertEquals(defs, EngineJson.settingDefs(JobJson.encodeSettingDefs(defs)))
    }
}
