package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.Progress
import io.github.reyvanza.pocketslicer.engine.SliceStats
import io.github.reyvanza.pocketslicer.model.ImportedModel
import io.github.reyvanza.pocketslicer.model.ModelType
import io.github.reyvanza.pocketslicer.service.JobResult
import io.github.reyvanza.pocketslicer.service.SliceClient
import io.github.reyvanza.pocketslicer.service.SliceJob
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
    }

    private val client = FakeClient()

    private var profilePath = ""

    private fun TestScope.controller(): SliceController {
        val d = StandardTestDispatcher(testScheduler)
        return SliceController(this, client, File(tmp.root, "gcode"), d) { profilePath }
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
        ImportedModel(name, ModelType.STL, tmp.newFile(), 684)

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
        assertEquals("Cube 20.gcode", sliced.gcodeName)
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
}
