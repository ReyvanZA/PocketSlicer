package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.Progress
import io.github.reyvanza.pocketslicer.engine.SliceStats
import io.github.reyvanza.pocketslicer.model.ImportedModel
import io.github.reyvanza.pocketslicer.model.ModelType
import io.github.reyvanza.pocketslicer.engine.ModelInfo
import io.github.reyvanza.pocketslicer.engine.ObjectSummary
import io.github.reyvanza.pocketslicer.engine.ModelEdit
import io.github.reyvanza.pocketslicer.engine.Placement
import io.github.reyvanza.pocketslicer.engine.PlateInfo
import io.github.reyvanza.pocketslicer.service.JobResult
import io.github.reyvanza.pocketslicer.service.ModelInspection
import io.github.reyvanza.pocketslicer.service.SliceClient
import io.github.reyvanza.pocketslicer.service.SliceJob
import kotlinx.coroutines.CompletableDeferred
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SliceControllerTest {
    @get:Rule val tmp = TemporaryFolder()

    private class FakeClient : SliceClient {
        val jobs = mutableListOf<SliceJob>()
        val canceled = mutableListOf<Long>()
        var progress: ((Progress) -> Unit)? = null
        var reply = CompletableDeferred<JobResult>()

        override suspend fun slice(job: SliceJob, onProgress: (Progress) -> Unit): JobResult {
            jobs += job
            progress = onProgress
            return reply.await()
        }

        override fun cancel(jobId: Long) {
            canceled += jobId
        }

        var profileRequests = 0
        val profilePathsRead = mutableListOf<String>()
        var values: () -> Map<String, String> = { ENDER }
        override suspend fun profileValues(keys: List<String>, profilePath: String): Map<String, String> {
            profileRequests++
            profilePathsRead += profilePath
            return values()
        }

        /** Every inspect() call: plate and centring. */
        val inspections = mutableListOf<Pair<Int, Boolean>>()
        /** Answers inspect(); the default describes two plates, falling back to the first for others. */
        val placements = mutableListOf<Placement>()
        var fitScale = 0.5
        var inspection: suspend (Int, Boolean) -> ModelInspection = { plate, _ ->
            val plates = listOf(PlateInfo(0, "Cubes", 2), PlateInfo(1, "Cylinder", 1))
            ModelInspection(
                ok = true,
                notices = listOf(EngineMessage(EngineMessage.Severity.WARNING, "1 modifier ignored")),
                hasEmbeddedProfile = true,
                info = ModelInfo(plates, if (plate in plates.indices) plate else 0, listOf(ObjectSummary("cube", 20.0, 20.0, 20.0)), fitScale),
            )
        }
        /** The preview path of each inspect() call. */
        val previewPaths = mutableListOf<String>()
        /** When set, inspect() reports this instead of writing the preview it was asked for. */
        var previewError: String? = null
        /** When set, an inspection with edits fails as the engine does for an edit naming no copy. */
        var failWhenEdited = false
        override suspend fun inspect(modelPath: String, profilePath: String, placement: Placement, previewPath: String): ModelInspection {
            inspections += placement.plate to placement.centerOnBed
            if (failWhenEdited && placement.edits.isNotEmpty()) {
                placements += placement
                return ModelInspection(false, "Could not apply edit 1")
            }
            placements += placement
            previewPaths += previewPath
            val answer = inspection(placement.plate, placement.centerOnBed)
            if (previewPath.isEmpty() || !answer.ok) return answer
            previewError?.let { return answer.copy(previewError = it) }
            File(previewPath).writeText("PSPV")
            return answer.copy(previewPath = previewPath)
        }
    }

    private val client = FakeClient()

    private var profilePath = ""
    private var uploading = false

    private fun TestScope.controller(): SliceController {
        val d = StandardTestDispatcher(testScheduler)
        return SliceController(this, client, File(tmp.root, "gcode"), d, profilePath = { profilePath }, uploading = { uploading })
    }

    private val tower = "; HEADER_BLOCK_END\nG90\nM83\n;LAYER_CHANGE\n;Z:0.2\n;TYPE:Outer wall\nG1 X10 Y10 E1\nG1 X30 Y10 E1\nG1 X30 Y30 E1\n"

    private suspend fun TestScope.sliceTower(c: SliceController, before: (File) -> Unit = {}): Phase.Sliced {
        c.import { model() }
        advanceUntilIdle()
        c.slice()
        advanceUntilIdle()
        val job = client.jobs.last()
        File(job.gcodePath).writeText(tower)
        before(File(job.gcodePath))
        client.reply.complete(JobResult(job.id, JobResult.Status.OK))
        advanceUntilIdle()
        return c.state.value.phase as Phase.Sliced
    }

    @Test
    fun theSlicedGcodeGetsAThumbnail() = runTest {
        val c = controller()
        assertTrue(c.state.value.thumbnail)
        val sliced = sliceTower(c)
        assertTrue(sliced.gcode.readText().contains("; thumbnail begin 300x300 "))
        assertTrue(sliced.warnings.none { it.text.contains("thumbnail") })
    }

    @Test
    fun noThumbnailWhenItIsSwitchedOffAndTheChoiceIsKeptAcrossImports() = runTest {
        val c = controller()
        c.setThumbnail(false)
        val sliced = sliceTower(c)
        assertFalse(sliced.gcode.readText().contains("thumbnail"))
        c.import { model() }
        advanceUntilIdle()
        assertFalse(c.state.value.thumbnail)
        assertFalse(c.state.value.session()!!.thumbnail)
    }

    @Test
    fun changingTheThumbnailChoiceClearsTheOldResult() = runTest {
        val c = controller()
        sliceTower(c)
        c.setThumbnail(false)
        assertEquals(Phase.Ready, c.state.value.phase)
    }

    @Test
    fun aThumbnailThatCannotBeAddedIsAWarningNotAFailure() = runTest {
        val c = controller()
        val sliced = sliceTower(c) { File(it.path + ".thumb").mkdir() }
        assertEquals(tower, sliced.gcode.readText())
        assertTrue(sliced.warnings.any { it.severity == EngineMessage.Severity.WARNING && it.text.startsWith("The G-code has no thumbnail") })
    }

    @Test
    fun noImportOrSliceWhileTheGcodeIsBeingSent() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.slice()
        advanceUntilIdle()
        val first = client.jobs.single()
        File(first.gcodePath).writeText("G28\n")
        client.reply.complete(JobResult(first.id, JobResult.Status.OK))
        advanceUntilIdle()
        val sliced = c.state.value.phase as Phase.Sliced
        uploading = true
        c.slice()
        c.import { model() }
        advanceUntilIdle()
        assertEquals(1, client.jobs.size)
        assertEquals(sliced, c.state.value.phase)
        assertTrue(sliced.gcode.isFile)
        assertEquals("Wait for the upload to the printer to finish", c.state.value.message)
        uploading = false
        c.slice()
        advanceUntilIdle()
        assertEquals(2, client.jobs.size)
    }

    @Test
    fun eachSliceIsTellableApartEvenWithTheSameFileName() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        val ids = mutableListOf<Long>()
        val files = mutableListOf<File>()
        repeat(2) {
            client.reply = CompletableDeferred()
            c.slice()
            advanceUntilIdle()
            val job = client.jobs.last()
            File(job.gcodePath).writeText("G28\n")
            client.reply.complete(JobResult(job.id, JobResult.Status.OK))
            advanceUntilIdle()
            val sliced = c.state.value.phase as Phase.Sliced
            assertEquals(job.id, sliced.sliceId)
            ids += sliced.sliceId
            files += sliced.gcode
        }
        // Same model, no stats: the same file name both times, but not the same slice.
        assertEquals(files[0], files[1])
        assertTrue(ids[0] != ids[1])
    }

    @Test
    fun theJobNamesTheActiveProfile() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        profilePath = "/files/profiles/mine.ini"
        c.slice()
        advanceUntilIdle()
        val job = client.jobs.single()
        assertEquals("/files/profiles/mine.ini", job.profilePath)
        client.reply.complete(JobResult(job.id, JobResult.Status.CANCELED))
        advanceUntilIdle()
    }

    private fun model(name: String = "Cube 20.STL") =
        ImportedModel(name, ModelType.STL, tmp.newFile().apply { writeBytes(ByteArray(684)) }, 684)

    @Test
    fun importThenSliceThenSave() = runTest {
        val c = controller()
        assertEquals(Phase.NoModel, c.state.value.phase)
        c.import { model() }
        assertEquals(Phase.Importing, c.state.value.phase)
        advanceUntilIdle()
        assertEquals(Phase.Ready, c.state.value.phase)

        c.slice()
        advanceUntilIdle()
        val job = client.jobs.single()
        assertEquals("Cube 20.STL", job.displayName)
        assertEquals(File(tmp.root, "gcode/Cube 20.gcode").path, job.gcodePath)
        client.progress!!(Progress(40, "Generating perimeters"))
        assertEquals(Phase.Slicing(40, "Generating perimeters"), c.state.value.phase)

        File(job.gcodePath).writeText("G28\n")
        val notice = EngineMessage(EngineMessage.Severity.WARNING, "repaired")
        client.reply.complete(JobResult(job.id, JobResult.Status.OK, notices = listOf(notice), stats = SliceStats(60.0, 1.0, 1.0, 5)))
        advanceUntilIdle()
        val sliced = c.state.value.phase as Phase.Sliced
        assertEquals("Cube 20_1m.gcode", sliced.gcodeName)
        assertEquals(5, sliced.stats!!.layerCount)
        assertEquals(listOf(notice), c.state.value.notices)

        val out = ByteArrayOutputStream()
        c.save({ out }, "Cube 20.gcode")
        advanceUntilIdle()
        assertEquals("G28\n", out.toString())
        assertEquals("Saved Cube 20.gcode", c.state.value.message)
        c.messageShown()
        assertNull(c.state.value.message)
    }

    @Test
    fun failedImportKeepsThePreviousModel() = runTest {
        val c = controller()
        val first = model("a.stl")
        c.import { first }
        advanceUntilIdle()
        c.import { throw IOException("This is not an STL or 3MF file") }
        advanceUntilIdle()
        assertEquals(first, c.state.value.model)
        assertEquals(Phase.Ready, c.state.value.phase)
        assertTrue(c.state.value.message!!.contains("not an STL"))
    }

    @Test
    fun cancelAsksTheEngineAndWaitsForItsAnswer() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.slice()
        advanceUntilIdle()
        c.cancel()
        c.cancel() // a second tap sends nothing more
        val id = client.jobs.single().id
        assertEquals(listOf(id), client.canceled)
        assertEquals(true, (c.state.value.phase as Phase.Slicing).canceling)
        client.progress!!(Progress(80, "late"))
        assertEquals(true, (c.state.value.phase as Phase.Slicing).canceling)

        client.reply.complete(JobResult(id, JobResult.Status.CANCELED, "Canceled"))
        advanceUntilIdle()
        assertEquals(Phase.Ready, c.state.value.phase)
        assertEquals("Slicing canceled", c.state.value.message)
    }

    @Test
    fun engineCrashShowsAnErrorAndAllowsAnotherSlice() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.slice()
        advanceUntilIdle()
        client.reply.complete(JobResult(client.jobs.last().id, JobResult.Status.ENGINE_CRASHED, "The slicing engine stopped"))
        advanceUntilIdle()
        assertEquals(Phase.Failed("The slicing engine stopped"), c.state.value.phase)

        client.reply = CompletableDeferred()
        c.slice()
        advanceUntilIdle()
        assertEquals(2, client.jobs.size)
        assertTrue(client.jobs[1].id != client.jobs[0].id)
        client.reply.complete(JobResult(client.jobs[1].id, JobResult.Status.CANCELED))
    }

    @Test
    fun busyStatesIgnoreNewWork() = runTest {
        val c = controller()
        c.slice() // no model
        assertEquals(Phase.NoModel, c.state.value.phase)
        c.import { model() }
        advanceUntilIdle()
        c.slice()
        advanceUntilIdle()
        c.slice()
        c.import { model("other.stl") }
        advanceUntilIdle()
        assertEquals(1, client.jobs.size)
        assertEquals("Cube 20.STL", c.state.value.model!!.displayName)
        client.reply.complete(JobResult(client.jobs[0].id, JobResult.Status.CANCELED))
    }

    @Test
    fun unreachableEngineShowsAnErrorInsteadOfHanging() = runTest {
        val failing = object : SliceClient {
            override suspend fun slice(job: SliceJob, onProgress: (Progress) -> Unit): JobResult =
                throw IllegalStateException("Could not start the slicing engine")
            override fun cancel(jobId: Long) {}
            override suspend fun profileValues(keys: List<String>, profilePath: String): Map<String, String> =
                throw IllegalStateException("Could not start the slicing engine")
        }
        val c = SliceController(this, failing, File(tmp.root, "gcode"), StandardTestDispatcher(testScheduler))
        c.import { model() }
        advanceUntilIdle()
        c.slice()
        advanceUntilIdle()
        val phase = c.state.value.phase as Phase.Failed
        assertTrue(phase.error, phase.error.contains("Could not start the slicing engine"))
    }

    @Test
    fun aNewSliceRemovesTheOldGcode() = runTest {
        val c = controller()
        val old = File(tmp.root, "gcode/old.gcode").apply { parentFile!!.mkdirs(); writeText("x") }
        c.import { model() }
        advanceUntilIdle()
        assertTrue(!old.exists())
    }

    @Test
    fun profileIsReadOnceAfterTheFirstImport() = runTest {
        val c = controller()
        assertEquals(ProfileState.NotLoaded, c.state.value.profile)
        c.import { model() }
        advanceUntilIdle()
        val loaded = c.state.value.profile as ProfileState.Loaded
        assertEquals(3, loaded.basics.walls)
        c.import { model("b.stl") }
        advanceUntilIdle()
        assertEquals(1, client.profileRequests)
    }

    @Test
    fun changedSettingsGoWithTheJobAndShowOnTheResult() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.changeSettings { it.copy(layerHeight = 0.28, walls = 2, support = SupportChoice.TREE) }
        c.slice()
        advanceUntilIdle()
        val job = client.jobs.single()
        assertEquals(
            mapOf("layer_height" to "0.28", "wall_loops" to "2", "enable_support" to "1", "support_type" to "tree(auto)"),
            job.overrides,
        )
        client.reply.complete(JobResult(job.id, JobResult.Status.OK, stats = SliceStats(60.0, 1.0, 1.0, 5)))
        advanceUntilIdle()
        assertEquals("0.28 mm layers, 2 walls, tree supports", (c.state.value.phase as Phase.Sliced).settingsSummary)
    }

    @Test
    fun aFailedImportKeepsAProfileThatLoadedMeanwhile() = runTest {
        // The profile read is still running when a second, failing import starts.
        val gate = CompletableDeferred<Unit>()
        val slow = object : SliceClient by client {
            override suspend fun profileValues(keys: List<String>, profilePath: String): Map<String, String> { gate.await(); return ENDER }
        }
        val c2 = SliceController(this, slow, File(tmp.root, "gcode"), StandardTestDispatcher(testScheduler))
        c2.import { model("a.stl") }
        advanceUntilIdle()
        assertEquals(ProfileState.Loading, c2.state.value.profile)
        c2.import { gate.complete(Unit); throw IOException("not a model") }
        advanceUntilIdle()
        assertTrue(c2.state.value.profile is ProfileState.Loaded)
        assertEquals("a.stl", c2.state.value.model!!.displayName)
    }

    @Test
    fun settingsSurviveANewImport() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.changeSettings { it.copy(walls = 5) }
        c.import { model("other.stl") }
        advanceUntilIdle()
        assertEquals(5, c.state.value.settings.walls)
        assertTrue(c.state.value.profile is ProfileState.Loaded)
    }

    @Test
    fun changingSettingsClearsAStaleResult() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.slice()
        advanceUntilIdle()
        client.reply.complete(JobResult(client.jobs.single().id, JobResult.Status.OK))
        advanceUntilIdle()
        assertTrue(c.state.value.phase is Phase.Sliced)
        c.changeSettings { it } // no change keeps the result
        assertTrue(c.state.value.phase is Phase.Sliced)
        c.changeSettings { it.copy(layerHeight = 0.16) }
        assertEquals(Phase.Ready, c.state.value.phase)
    }

    @Test
    fun settingsAreFixedWhileSlicing() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.slice()
        advanceUntilIdle()
        c.changeSettings { it.copy(walls = 6) }
        assertEquals(QuickSettings(), c.state.value.settings)
        client.reply.complete(JobResult(client.jobs.single().id, JobResult.Status.CANCELED))
    }

    @Test
    fun profileValuesAreStoredAsUnchanged() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.changeSettings { it.copy(walls = 2) }
        c.changeSettings { it.copy(walls = 3) } // back to the profile's 3
        assertEquals(QuickSettings(), c.state.value.settings)
        c.changeSettings { it.copy(walls = 99) }
        assertEquals(QuickSettings.MAX_WALLS, c.state.value.settings.walls)
        c.changeSettings { it.copy(walls = 0) }
        assertEquals(QuickSettings.MIN_WALLS, c.state.value.settings.walls)
        c.resetSettings()
        assertEquals(QuickSettings(), c.state.value.settings)
    }

    @Test
    fun unreadableProfileStillSlicesWithItAndCanBeRetried() = runTest {
        val c = controller()
        client.values = { throw IllegalStateException("The engine process stopped") }
        c.import { model() }
        advanceUntilIdle()
        assertEquals(ProfileState.Failed("The engine process stopped"), c.state.value.profile)
        c.changeSettings { it.copy(walls = 5) } // nothing to change against
        assertEquals(QuickSettings(), c.state.value.settings)
        c.slice()
        advanceUntilIdle()
        assertEquals(emptyMap<String, String>(), client.jobs.single().overrides)
        client.reply.complete(JobResult(client.jobs.single().id, JobResult.Status.OK))
        advanceUntilIdle()

        client.values = { ENDER }
        c.loadProfile()
        advanceUntilIdle()
        assertTrue(c.state.value.profile is ProfileState.Loaded)
    }

    @Test
    fun aNonsenseProfileValueIsNamedAndNotSliced() = runTest {
        client.values = { ENDER + mapOf("brim_width" to "1e308", "initial_layer_print_height" to "-5") }
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.slice()
        advanceUntilIdle()
        val failed = c.state.value.phase as Phase.Failed
        assertTrue(failed.error, failed.error.startsWith("First layer height is -5."))
        assertTrue(failed.error.contains("1 more setting to fix"))
        assertTrue(client.jobs.isEmpty())
    }

    @Test
    fun theProfileIsReadForTheCheckWhenTheQuickSettingsHaveNot() = runTest {
        client.values = { ENDER + mapOf("brim_width" to "1e308") }
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        // the active profile changed since the quick settings read it
        profilePath = "/profiles/other.ini"
        c.slice()
        advanceUntilIdle()
        assertTrue((c.state.value.phase as Phase.Failed).error.startsWith("Brim width is 1e308"))
        assertTrue(client.jobs.isEmpty())
    }

    @Test
    fun anAdvancedChangeOutOfRangeIsNamedAndNotSliced() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.setAdvanced("initial_layer_print_height", "1e308")
        c.slice()
        advanceUntilIdle()
        assertTrue((c.state.value.phase as Phase.Failed).error.startsWith("First layer height is 1e308"))
        assertTrue(client.jobs.isEmpty())
    }

    @Test
    fun aSuspiciousValueSlicesWithAWarning() = runTest {
        client.values = { ENDER + mapOf("nozzle_temperature" to "0") }
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.slice()
        advanceUntilIdle()
        File(client.jobs.single().gcodePath).writeText("G28\n")
        client.reply.complete(JobResult(client.jobs.single().id, JobResult.Status.OK))
        advanceUntilIdle()
        val sliced = c.state.value.phase as Phase.Sliced
        assertTrue(sliced.warnings.single().text.startsWith("Nozzle temperature is 0"))
        assertEquals(EngineMessage.Severity.WARNING, sliced.warnings.single().severity)
    }

    @Test
    fun aFailureIsShownOnceNotAlsoAmongTheNotices() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.slice()
        advanceUntilIdle()
        val msg = "No object on this plate fits inside the printable area"
        client.reply.complete(
            JobResult(
                client.jobs.single().id, JobResult.Status.FAILED, msg,
                notices = listOf(EngineMessage(EngineMessage.Severity.ERROR, msg), EngineMessage(EngineMessage.Severity.WARNING, "other")),
            ),
        )
        advanceUntilIdle()
        assertEquals(msg, (c.state.value.phase as Phase.Failed).error)
        assertEquals(listOf("other"), c.state.value.notices.map { it.text })
    }

    @Test
    fun theSessionComesBackAfterTheAppWasEnded() = runTest {
        val c = controller()
        c.import { model("cube.stl") }
        advanceUntilIdle()
        c.setScale(2.0)
        c.setCenterOnBed(true)
        c.changeSettings { it.copy(walls = 5) }
        c.setAdvanced("brim_width", "4")
        val json = c.state.value.session()!!.toJson()

        val c2 = SliceController(this, client, File(tmp.root, "gcode2"), StandardTestDispatcher(testScheduler))
        c2.restore(SavedSession.fromJson(json)!!)
        advanceUntilIdle()
        val s = c2.state.value
        assertEquals("cube.stl", s.model?.displayName)
        assertEquals(Phase.Ready, s.phase)
        assertEquals(2.0, s.scale, 0.0)
        assertTrue(s.centerOnBed)
        assertEquals(5, s.settings.walls)
        assertEquals(mapOf("brim_width" to "4"), s.advanced)
        assertTrue(s.profile is ProfileState.Loaded)
    }

    @Test
    fun nothingIsRestoredWhenTheCopyWasReplaced() = runTest {
        val c = controller()
        val f = tmp.newFile("model.stl").apply { writeText("other model") }
        c.restore(SavedSession("x.stl", ModelType.STL, f.path, f.length() + 1))
        assertNull(c.state.value.model)
    }

    @Test
    fun aFailedSliceKeepsNoStaleNoticesWhenItsOwnNoticesWereJustTheError() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.slice()
        advanceUntilIdle()
        val msg = "No object on this plate fits inside the printable area"
        client.reply.complete(JobResult(client.jobs.single().id, JobResult.Status.FAILED, msg, notices = listOf(EngineMessage(EngineMessage.Severity.ERROR, msg))))
        advanceUntilIdle()
        assertEquals(emptyList<EngineMessage>(), c.state.value.notices)
    }

    @Test
    fun nothingIsRestoredWhenTheModelCopyIsGone() = runTest {
        val c = controller()
        val session = SavedSession("x.stl", ModelType.STL, File(tmp.root, "gone.stl").path, 5)
        c.restore(session)
        assertNull(c.state.value.model)
        assertNull(c.state.value.session())
    }

    private companion object {
        val ENDER = mapOf(
            "layer_height" to "0.2", "min_layer_height" to "0.12", "max_layer_height" to "0.32",
            "nozzle_diameter" to "0.6", "line_width" to "0.65", "outer_wall_line_width" to "0.65",
            "inner_wall_line_width" to "0.65", "wall_loops" to "3", "enable_support" to "1",
            "support_type" to "normal(auto)", "support_style" to "default", "support_on_build_plate_only" to "0",
        )
    }

    @Test
    fun aNewProfileStartsTheQuickSettingsOverAndReadsItsValues() = runTest {
        val c = controller()
        c.loadProfile()
        advanceUntilIdle()
        c.changeSettings { it.copy(walls = 5) }
        assertEquals(5, c.state.value.settings.walls)

        profilePath = "/files/profiles/petg.ini"
        c.profileChanged()
        advanceUntilIdle()
        assertEquals(QuickSettings(), c.state.value.settings)
        assertEquals(listOf("", "/files/profiles/petg.ini"), client.profilePathsRead)
        assertEquals("/files/profiles/petg.ini", (c.state.value.profile as ProfileState.Loaded).profilePath)
    }

    @Test
    fun valuesFromAnOldProfileAreNotSentWithANewOne() = runTest {
        val c = controller()
        c.loadProfile()
        advanceUntilIdle()
        c.changeSettings { it.copy(walls = 5) }
        c.import { model() }
        advanceUntilIdle()
        // The profile changed, but profileChanged() has not run yet.
        profilePath = "/files/profiles/petg.ini"
        c.slice()
        advanceUntilIdle()
        val job = client.jobs.single()
        assertEquals(emptyMap<String, String>(), job.overrides)
        assertEquals("/files/profiles/petg.ini", job.profilePath)
        client.reply.complete(JobResult(job.id, JobResult.Status.CANCELED))
        advanceUntilIdle()
    }

    @Test
    fun aProfileChangeDuringARead() = runTest {
        val gate = CompletableDeferred<Unit>()
        client.values = { ENDER }
        val c = controller()
        val slow = object : SliceClient by client {
            override suspend fun profileValues(keys: List<String>, profilePath: String): Map<String, String> {
                client.profilePathsRead += profilePath
                gate.await()
                return ENDER
            }
        }
        val c2 = SliceController(this, slow, File(tmp.root, "gcode2"), StandardTestDispatcher(testScheduler), profilePath = { profilePath })
        c2.loadProfile()
        advanceUntilIdle()
        profilePath = "/files/profiles/new.ini"
        c2.profileChanged() // the read in flight is for the old profile
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("", "/files/profiles/new.ini"), client.profilePathsRead)
        assertEquals("/files/profiles/new.ini", (c2.state.value.profile as ProfileState.Loaded).profilePath)
        assertTrue(c.state.value.profile is ProfileState.NotLoaded)
    }

    @Test
    fun anImportedModelIsDescribedWithItsNotices() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        val st = c.state.value
        assertEquals(listOf(0 to false), client.inspections)
        assertEquals(2, st.inspection!!.info.plates.size)
        assertFalse(st.inspecting)
        assertEquals("1 modifier ignored", st.notices.single().text)
    }

    @Test
    fun theChosenPlateAndCentringAreSliced() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.selectPlate(1)
        c.setCenterOnBed(true)
        advanceUntilIdle()
        assertEquals(listOf(0 to false, 1 to false, 1 to true), client.inspections)
        assertEquals(1, c.state.value.plate)
        c.slice()
        advanceUntilIdle()
        val job = client.jobs.single()
        assertEquals(1, job.plateIndex)
        assertTrue(job.centerOnBed)
        client.reply.complete(JobResult(job.id, JobResult.Status.CANCELED))
        advanceUntilIdle()
    }

    @Test
    fun aPlateChoiceClearsTheOldResultAndIsIgnoredWhileSlicing() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.slice()
        advanceUntilIdle()
        c.selectPlate(1) // busy: ignored
        c.setCenterOnBed(true)
        assertEquals(0, c.state.value.plate)
        assertFalse(c.state.value.centerOnBed)
        val job = client.jobs.single()
        File(job.gcodePath).writeText("G28\n")
        client.reply.complete(JobResult(job.id, JobResult.Status.OK))
        advanceUntilIdle()
        assertTrue(c.state.value.phase is Phase.Sliced)
        c.selectPlate(1)
        assertEquals(Phase.Ready, c.state.value.phase)
        c.selectPlate(7) // not a plate
        assertEquals(1, c.state.value.plate)
        advanceUntilIdle()
    }

    @Test
    fun onlyTheNewestInspectionCounts() = runTest {
        val first = CompletableDeferred<Unit>()
        val c = controller()
        val default = client.inspection
        client.inspection = { plate, center ->
            if (plate == 0 && !center) first.await()
            default(plate, center)
        }
        c.import { model() }
        advanceUntilIdle()
        // The first answer is held back; a centring choice asks again.
        assertTrue(c.state.value.inspecting)
        c.setCenterOnBed(true)
        advanceUntilIdle()
        assertFalse(c.state.value.inspecting)
        first.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(0 to false, 0 to true), client.inspections)
        assertFalse(c.state.value.inspecting)
        assertTrue(c.state.value.centerOnBed)
    }

    @Test
    fun aFailedInspectionShowsItsErrorAndKeepsTheLastDescription() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        val described = c.state.value.inspection
        client.inspection = { _, _ -> ModelInspection(false, "The slicing engine stopped unexpectedly. Please try again.") }
        c.setCenterOnBed(true)
        advanceUntilIdle()
        // The last description stays on screen, without its stale fit factor.
        assertEquals(described!!.copy(info = described.info.copy(fitScale = 0.0)), c.state.value.inspection)
        val error = c.state.value.notices.single()
        assertEquals(EngineMessage.Severity.ERROR, error.severity)
        assertTrue(error.text.startsWith("The slicing engine stopped"))

        // A later slice that works does not keep showing the old error.
        c.slice()
        advanceUntilIdle()
        val job = client.jobs.single()
        File(job.gcodePath).writeText("G28\n")
        client.reply.complete(JobResult(job.id, JobResult.Status.OK))
        advanceUntilIdle()
        assertTrue(c.state.value.notices.isEmpty())
    }

    @Test
    fun aNewProfileDescribesTheModelAgain() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        profilePath = "/files/profiles/other.ini"
        c.profileChanged()
        advanceUntilIdle()
        assertEquals(2, client.inspections.size)
    }

    @Test
    fun aClientWithoutInspectionStillSlices() = runTest {
        val plain = object : SliceClient by client {
            override suspend fun inspect(modelPath: String, profilePath: String, placement: Placement, previewPath: String) =
                ModelInspection(false, "Not supported")
        }
        val c = SliceController(this, plain, File(tmp.root, "gcode"), StandardTestDispatcher(testScheduler), profilePath = { "" })
        c.import { model() }
        advanceUntilIdle()
        assertNull(c.state.value.inspection)
        c.slice()
        advanceUntilIdle()
        val job = client.jobs.single()
        assertEquals(0, job.plateIndex)
        client.reply.complete(JobResult(job.id, JobResult.Status.CANCELED))
        advanceUntilIdle()
    }

    @Test
    fun anInchModelIsFixedInOneTapAndSlicedScaled() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.scaleBy(25.4)
        advanceUntilIdle()
        assertEquals(25.4, c.state.value.scale, 0.0)
        assertEquals(25.4, client.placements.last().scale, 0.0)
        c.setLayFlat(true)
        advanceUntilIdle()
        assertTrue(client.placements.last().layFlat)
        c.slice()
        advanceUntilIdle()
        val job = client.jobs.single()
        assertEquals(25.4, job.scale, 0.0)
        assertTrue(job.layFlat)
        client.reply.complete(JobResult(job.id, JobResult.Status.CANCELED))
        advanceUntilIdle()
    }

    @Test
    fun editsFromTheViewAreSentToTheEngineAndTheJobAndCanBeUndone() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        val lay = ModelEdit.LayOnFace(0, 0, 0.0, -1.0, 0.0)
        val move = ModelEdit.Move(0, 0, 5.0, -2.0)
        c.edit(lay)
        advanceUntilIdle()
        assertEquals(listOf<ModelEdit>(lay), client.placements.last().edits)
        assertEquals(CopyRef(0, 0), c.state.value.selectedCopy)
        c.edit(move)
        advanceUntilIdle()
        assertEquals(listOf(lay, move), c.state.value.edits)
        c.slice()
        advanceUntilIdle()
        val job = client.jobs.single()
        assertEquals(listOf(lay, move), job.edits)
        client.reply.complete(JobResult(job.id, JobResult.Status.CANCELED))
        advanceUntilIdle()
        c.undoEdit()
        advanceUntilIdle()
        assertEquals(listOf<ModelEdit>(lay), client.placements.last().edits)
        c.resetEdits()
        advanceUntilIdle()
        assertEquals(emptyList<ModelEdit>(), client.placements.last().edits)
        assertNull(c.state.value.selectedCopy)
    }

    @Test
    fun anEditIsRefusedWhileTheViewOfTheLastOneIsStillBeingMade() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.edit(ModelEdit.Rotate(0, 0, 15.0))
        // No advance: the engine has not answered, so the next edit would be measured on a stale view.
        c.edit(ModelEdit.Move(0, 0, 5.0, 0.0))
        c.undoEdit()
        advanceUntilIdle()
        assertEquals(listOf<ModelEdit>(ModelEdit.Rotate(0, 0, 15.0)), c.state.value.edits)
        // Nothing to take back, or an invalid edit: no new inspection.
        val count = client.placements.size
        c.edit(ModelEdit.Move(0, 0, Double.NaN, 0.0))
        c.resetEdits()
        advanceUntilIdle()
        assertEquals(emptyList<ModelEdit>(), c.state.value.edits)
        c.resetEdits()
        c.undoEdit()
        advanceUntilIdle()
        assertEquals(count + 1, client.placements.size)
    }

    @Test
    fun editsTheEngineCannotApplyAreDroppedWithANoticeAndTheViewComesBack() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        client.failWhenEdited = true
        assertTrue(c.edit(ModelEdit.Rotate(0, 0, 15.0)))
        advanceUntilIdle()
        assertEquals(emptyList<ModelEdit>(), c.state.value.edits)
        assertEquals(emptyList<ModelEdit>(), client.placements.last().edits)
        assertEquals(true, c.state.value.message?.contains("dropped"))
        assertEquals(false, c.state.value.inspecting)
        assertTrue(c.state.value.inspection != null)
    }

    @Test
    fun anEditThatIsNotTakenReportsItAndTheCapShowsAMessage() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        assertTrue(c.edit(ModelEdit.LayOnFace(0, 0, 0.0, 0.0, 1.0)))
        assertEquals(false, c.edit(ModelEdit.Move(0, 0, 1.0, 1.0))) // still inspecting
        advanceUntilIdle()
        assertEquals(false, c.edit(ModelEdit.Move(0, 0, Double.NaN, 1.0)))
        assertNull(c.state.value.message)
        // Fill the list with edits that never fold together.
        repeat(ModelEdit.MAX_EDITS) {
            c.edit(ModelEdit.LayOnFace(0, 0, 0.0, 0.0, 1.0 + it))
            advanceUntilIdle()
        }
        assertEquals(ModelEdit.MAX_EDITS, c.state.value.edits.size)
        assertEquals(false, c.edit(ModelEdit.LayOnFace(0, 0, 1.0, 0.0, 0.0)))
        assertEquals(true, c.state.value.message?.contains("Too many"))
    }

    @Test
    fun editsMadeOnOneLayoutAreDroppedWhenLayFlatScaleCentringOrPlateChange() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        val edit = ModelEdit.Rotate(0, 0, 90.0)
        for (change in listOf<() -> Unit>({ c.setLayFlat(true) }, { c.setScale(2.0) }, { c.setCenterOnBed(true) }, { c.selectPlate(1) })) {
            c.edit(edit)
            advanceUntilIdle()
            assertEquals(listOf<ModelEdit>(edit), c.state.value.edits)
            change()
            advanceUntilIdle()
            assertEquals(emptyList<ModelEdit>(), c.state.value.edits)
            assertEquals(emptyList<ModelEdit>(), client.placements.last().edits)
        }
    }

    @Test
    fun scaleToFitMultipliesTheCurrentScaleRoundedDownAndCentres() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.setScale(2.0)
        advanceUntilIdle()
        client.fitScale = 0.33337 // relative to the 200 % now shown
        c.setScale(2.0) // unchanged: no new inspection
        c.setLayFlat(true)
        advanceUntilIdle()
        c.scaleToFit()
        advanceUntilIdle()
        assertEquals(0.666, c.state.value.scale, 1e-12)
        assertTrue(c.state.value.centerOnBed)
    }

    @Test
    fun scalesThatCannotWorkAreIgnored() = runTest {
        val c = controller()
        c.setScale(2.0) // no model yet
        assertEquals(1.0, c.state.value.scale, 0.0)
        c.import { model() }
        advanceUntilIdle()
        for (bad in listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY, 2000.0)) c.setScale(bad)
        assertEquals(1.0, c.state.value.scale, 0.0)
        client.fitScale = 0.0 // the engine could not tell
        c.setLayFlat(true)
        advanceUntilIdle()
        c.scaleToFit()
        assertEquals(1.0, c.state.value.scale, 0.0)
        // Repeated taps do not pile up float noise.
        c.scaleBy(0.1)
        c.scaleBy(10.0)
        assertEquals(1.0, c.state.value.scale, 0.0)
        advanceUntilIdle()
    }

    @Test
    fun aFailedInspectionDisablesScaleToFit() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        val default = client.inspection
        client.inspection = { _, _ -> ModelInspection(false, "engine stopped") }
        c.scaleBy(25.4)
        advanceUntilIdle()
        assertEquals(0.0, c.state.value.inspection!!.info.fitScale, 0.0)
        c.scaleToFit() // the old factor was for 100 %, not 2540 %
        assertEquals(25.4, c.state.value.scale, 0.0)
        client.inspection = default
        advanceUntilIdle()
    }

    @Test
    fun advancedChangesGoIntoTheJobAndCanBeTakenBack() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.setAdvanced("sparse_infill_density", "40%", "15%")
        c.setAdvanced("ironing_type", "top", "no ironing")
        c.setAdvanced("wall_loops", "9", "3") // a quick setting's key: refused
        c.setAdvanced("ironing_type", "no ironing", "no ironing") // back to the profile's value
        assertEquals(mapOf("sparse_infill_density" to "40%"), c.state.value.advanced)
        c.slice()
        advanceUntilIdle()
        val job = client.jobs.single()
        assertEquals("40%", job.overrides["sparse_infill_density"])
        assertFalse("wall_loops" in job.overrides)
        File(job.gcodePath).writeText("G28\n")
        client.reply.complete(JobResult(job.id, JobResult.Status.OK, stats = SliceStats(83 * 60.0, 1.0, 1.0, 5, 0.1, "PLA", 0.2)))
        advanceUntilIdle()
        // The finished G-code is named like the desktop's: model, filament, layers, time.
        val sliced = c.state.value.phase as Phase.Sliced
        assertEquals("Cube 20_PLA_0.2mm_1h23m.gcode", sliced.gcodeName)
        assertEquals("G28\n", sliced.gcode.readText())
        // A change clears the old result; a new profile clears the changes.
        c.setAdvanced("sparse_infill_density", null)
        assertEquals(Phase.Ready, c.state.value.phase)
        c.setAdvanced("sparse_infill_density", "30%")
        profilePath = "/other.ini"
        c.profileChanged()
        assertTrue(c.state.value.advanced.isEmpty())
        advanceUntilIdle()
    }

    @Test
    fun advancedChangesSurviveANewModel() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        c.setAdvanced("sparse_infill_density", "40%")
        c.import { model("other.stl") }
        advanceUntilIdle()
        assertEquals(mapOf("sparse_infill_density" to "40%"), c.state.value.advanced)
        c.resetAdvanced()
        assertTrue(c.state.value.advanced.isEmpty())
    }

    private fun TestScope.previewController(previewDir: File): SliceController =
        SliceController(this, client, File(tmp.root, "gcode"), StandardTestDispatcher(testScheduler), previewDir, profilePath = { profilePath })

    @Test
    fun theViewerShowsEachInspectionsPlateAndDropsOlderOnes() = runTest {
        val dir = File(tmp.root, "preview")
        val c = previewController(dir)
        c.import { model() }
        advanceUntilIdle()
        val first = c.state.value.preview
        assertTrue(first != null && first.isFile)
        assertEquals(first!!.path, client.previewPaths.single())
        assertEquals(dir, first.parentFile)
        assertNull(c.state.value.previewError)

        c.setLayFlat(true)
        advanceUntilIdle()
        val second = c.state.value.preview!!
        assertTrue(second != first && second.isFile)
        assertFalse("the older plate's file is deleted", first.exists())
        assertEquals(listOf(second), dir.listFiles()!!.toList())
    }

    @Test
    fun aPreviewThatCouldNotBeMadeIsReportedAndTheModelStillDescribed() = runTest {
        client.previewError = "Not enough memory for this model."
        val c = previewController(File(tmp.root, "preview"))
        c.import { model() }
        advanceUntilIdle()
        assertNull(c.state.value.preview)
        assertEquals("Not enough memory for this model.", c.state.value.previewError)
        assertTrue(c.state.value.inspection != null)

        client.previewError = null
        c.setLayFlat(true)
        advanceUntilIdle()
        assertTrue(c.state.value.preview != null)
        assertNull(c.state.value.previewError)
    }

    @Test
    fun aFailedInspectionKeepsTheLastViewAndANewModelClearsIt() = runTest {
        val dir = File(tmp.root, "preview")
        val c = previewController(dir)
        c.import { model() }
        advanceUntilIdle()
        val shown = c.state.value.preview!!

        client.inspection = { _, _ -> ModelInspection(false, "engine stopped") }
        c.setLayFlat(true)
        advanceUntilIdle()
        assertEquals(shown, c.state.value.preview)
        assertTrue(shown.isFile)

        client.inspection = { _, _ -> ModelInspection(true, info = ModelInfo(listOf(PlateInfo(0, "", 1)))) }
        c.import { model() }
        // The old model's view goes as soon as the new one is open.
        advanceUntilIdle()
        val next = c.state.value.preview!!
        assertFalse(shown.exists())
        assertTrue(next.isFile)
    }

    @Test
    fun withoutAViewerNoPreviewIsAskedFor() = runTest {
        val c = controller()
        c.import { model() }
        advanceUntilIdle()
        assertEquals(listOf(""), client.previewPaths)
        assertNull(c.state.value.preview)
        assertNull(c.state.value.previewError)
    }
}
