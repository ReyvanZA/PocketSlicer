package io.github.reyvanza.pocketslicer.service

import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.LoadOutcome
import io.github.reyvanza.pocketslicer.engine.ProfileOutcome
import io.github.reyvanza.pocketslicer.engine.Progress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class SliceJobRunnerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val engine = FakeEngine()
    private var created = 0
    private val runner = SliceJobRunner({ created++; engine }, { "/profile.3mf" }, pollIntervalMs = 5)

    private fun job(id: Long = 1) = SliceJob(id, "/model.stl", File(tmp.root, "out.gcode").path, "model.stl")

    @Test
    fun slicesAndReportsRisingProgress() {
        val seen = Collections.synchronizedList(mutableListOf<Progress>())
        val r = runner.run(job()) { seen += it }
        assertEquals(JobResult.Status.OK, r.status)
        assertEquals(10, r.stats!!.layerCount)
        assertTrue(File(job().gcodePath).isFile)
        assertTrue("progress was reported", seen.isNotEmpty())
        assertEquals(seen.map { it.percent }.sorted(), seen.map { it.percent })
        assertTrue(seen.none { it.percent < 0 })
    }

    @Test
    fun engineAndProfileAreReusedAcrossJobs() {
        repeat(3) { assertEquals(JobResult.Status.OK, runner.run(job(it.toLong())) {}.status) }
        assertEquals(1, created)
        assertEquals(listOf("/profile.3mf"), engine.profilesLoaded)
        runner.close()
        assertTrue(engine.closed)
    }

    @Test
    fun badProfileFailsTheJobAndFreesTheEngine() {
        engine.profile = ProfileOutcome(false, "broken")
        val r = runner.run(job()) {}
        assertEquals(JobResult.Status.FAILED, r.status)
        assertTrue(r.error, r.error.contains("broken"))
        assertTrue(engine.closed)
    }

    @Test
    fun loadFailureKeepsNotices() {
        val notice = EngineMessage(EngineMessage.Severity.WARNING, "repaired")
        engine.load = LoadOutcome(false, "Not a mesh", listOf(notice))
        val r = runner.run(job()) {}
        assertEquals(JobResult.Status.FAILED, r.status)
        assertEquals("Not a mesh", r.error)
        assertEquals(listOf(notice), r.notices)
    }

    @Test
    fun validationErrorsStopTheSlice() {
        engine.validation = listOf(
            EngineMessage(EngineMessage.Severity.WARNING, "thin walls"),
            EngineMessage(EngineMessage.Severity.ERROR, "Object outside the bed"),
        )
        val r = runner.run(job()) {}
        assertEquals(JobResult.Status.FAILED, r.status)
        assertEquals("Object outside the bed", r.error)
        assertEquals(2, r.notices.size)
        assertEquals(1, engine.sliceStarted.count) // never started
    }

    @Test
    fun cancelDuringSlice() {
        engine.waitForCancel = true
        var result: JobResult? = null
        val t = thread { result = runner.run(job()) {} }
        assertTrue(engine.sliceStarted.await(5, TimeUnit.SECONDS))
        runner.cancel(1)
        t.join(5000)
        assertEquals(JobResult.Status.CANCELED, result!!.status)
    }

    @Test
    fun cancelBeforeTheJobRuns() {
        runner.cancel(1)
        val r = runner.run(job(1)) {}
        assertEquals(JobResult.Status.CANCELED, r.status)
        assertEquals(1, engine.sliceStarted.count) // never started
    }

    @Test
    fun cancelOfAnOldJobDoesNotStopANewOne() {
        runner.cancel(1)
        assertEquals(JobResult.Status.OK, runner.run(job(2)) {}.status)
    }

    @Test
    fun cancelJustBeforeTheEngineStartsIsRepeated() {
        // The engine clears its cancel flag when a slice begins, so a cancel
        // landing just before that is lost; the progress poller repeats it.
        engine.waitForCancel = true
        engine.beforeSlice = { runner.cancel(1) }
        val start = System.nanoTime()
        val r = runner.run(job(1)) {}
        assertEquals(JobResult.Status.CANCELED, r.status)
        assertTrue("the repeated cancel arrived", engine.cancelCalls >= 2)
        assertTrue("well before the fake's 5 s timeout", System.nanoTime() - start < 2_000_000_000L)
    }

    @Test
    fun outputFolderIsCreated() {
        val j = SliceJob(1, "/model.stl", File(tmp.root, "new/folder/out.gcode").path, "m")
        assertEquals(JobResult.Status.OK, runner.run(j) {}.status)
        assertTrue(File(j.gcodePath).isFile)
    }

    @Test
    fun aFailingProgressReadDoesNotStopTheSlice() {
        engine.progressThrows = true
        assertEquals(JobResult.Status.OK, runner.run(job()) {}.status)
    }

    @Test
    fun staleOutputIsRemovedBeforeTheJob() {
        val out = File(job().gcodePath).apply { writeText("old") }
        engine.load = LoadOutcome(false, "bad")
        runner.run(job()) {}
        assertFalse(out.exists())
    }

    @Test
    fun engineExceptionPropagatesAfterThePollerStops() {
        engine.sliceThrows = IllegalStateException("boom")
        assertThrows(IllegalStateException::class.java) { runner.run(job()) {} }
        // The runner is usable again.
        engine.sliceThrows = null
        assertEquals(JobResult.Status.OK, runner.run(job()) {}.status)
    }

    @Test
    fun eachJobSetsExactlyItsOwnOverrides() {
        val changed = job(1).copy(overrides = mapOf("layer_height" to "0.28"))
        assertEquals(JobResult.Status.OK, runner.run(changed) {}.status)
        assertEquals(mapOf("layer_height" to "0.28"), engine.options)
        // The next job without changes slices with the profile, not the last job's settings.
        assertEquals(JobResult.Status.OK, runner.run(job(2)) {}.status)
        assertEquals(emptyMap<String, String>(), engine.options)
        assertEquals(listOf(mapOf("layer_height" to "0.28"), emptyMap()), engine.optionCalls)
    }

    @Test
    fun refusedOverrideFailsTheJobBeforeSlicing() {
        engine.refuseKey = "support_type"
        val r = runner.run(job().copy(overrides = mapOf("support_type" to "sideways"))) {}
        assertEquals(JobResult.Status.FAILED, r.status)
        assertTrue(r.error, r.error.contains("support_type"))
        assertEquals(1L, engine.sliceStarted.count) // never started
        assertFalse(File(job().gcodePath).exists())
    }

    @Test
    fun profileValuesIgnoreTheLastJobsChanges() {
        runner.run(job().copy(overrides = mapOf("layer_height" to "0.28"))) {}
        assertEquals(mapOf("layer_height" to "0.2", "wall_loops" to "3"), runner.profileValues(listOf("layer_height", "wall_loops")))
        assertEquals(1, created)
    }

    @Test
    fun profileValuesStartTheEngineWhenNeeded() {
        assertEquals(mapOf("wall_loops" to "3"), runner.profileValues(listOf("wall_loops")))
        assertEquals(listOf("/profile.3mf"), engine.profilesLoaded)
        // A later job reuses that engine.
        assertEquals(JobResult.Status.OK, runner.run(job()) {}.status)
        assertEquals(1, created)
    }
}
