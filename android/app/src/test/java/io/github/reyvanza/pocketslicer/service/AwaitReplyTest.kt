package io.github.reyvanza.pocketslicer.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AwaitReplyTest {
    @Test
    fun anAnswerThatArrivesInTimeIsReturned() = runTest {
        val answer = CompletableDeferred<String>()
        answer.complete("ok")
        assertEquals("ok", awaitReply(answer, 1000) { error("not expected") })
    }

    @Test
    fun noAnswerEndsInATimeoutAndRunsTheHandlerOnce() = runTest {
        var timedOut = 0
        val answer = CompletableDeferred<String>()
        assertThrows(EngineTimeoutException::class.java) {
            kotlinx.coroutines.runBlocking { awaitReply(answer, 50) { timedOut++ } }
        }
        assertEquals(1, timedOut)
    }

    @Test
    fun aStepFileMayTakeFarLongerToDescribeThanAnyOtherModel() {
        assertEquals(InspectTimeout.STEP_MS, InspectTimeout.forModel("/cache/import/model.step"))
        assertEquals(InspectTimeout.STEP_MS, InspectTimeout.forModel("/cache/import/Model.STP"))
        for (other in listOf("/cache/import/model.stl", "/cache/import/model.3mf", "/cache/import/model.obj", "/cache/step/model", "/cache/import/model.pscal")) {
            assertEquals(other, InspectTimeout.USUAL_MS, InspectTimeout.forModel(other))
        }
        assertTrue(InspectTimeout.STEP_MS > InspectTimeout.USUAL_MS)
    }
}
