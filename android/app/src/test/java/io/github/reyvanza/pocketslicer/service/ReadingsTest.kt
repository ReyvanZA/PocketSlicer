package io.github.reyvanza.pocketslicer.service

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReadingsTest {
    private val readings = Readings()

    @Test
    fun theEngineIsAtWorkOnceItSaysHowFarItIs() {
        readings.asked(1)
        assertFalse("asked is not yet reading: an STL is read at once", readings.atWork())
        assertTrue(readings.progress(1))
        assertTrue(readings.atWork())
        readings.ended(1)
        assertFalse(readings.atWork())
    }

    @Test
    fun aRequestDoesNotWaitBehindItsOwnReading() {
        readings.asked(1)
        readings.progress(1)
        assertFalse("the reading's own answer is late only when the engine is lost", readings.atWork(besides = 1))
        assertTrue("every other question waits behind it", readings.atWork(besides = 2))
        readings.asked(3)
        readings.progress(3)
        assertTrue(readings.atWork(besides = 1))
    }

    @Test
    fun progressNobodyAskedForIsNotShown() {
        assertFalse(readings.progress(7))
        assertFalse(readings.atWork())
        readings.asked(7)
        readings.ended(7)
        assertFalse("its answer is in", readings.progress(7))
        assertFalse(readings.atWork())
    }

    @Test
    fun stoppingNamesEveryModelAskedForAndHidesItsProgress() {
        assertEquals("nothing to stop", emptyList<Long>(), readings.stopAll())
        readings.asked(1)
        readings.asked(2)
        readings.progress(1)
        assertEquals(listOf(1L, 2L), readings.stopAll())
        assertTrue(readings.isStopped(1))
        assertTrue(readings.isStopped(2))
        assertFalse(readings.isStopped(3))
        assertFalse(readings.progress(1))
        assertFalse(readings.progress(2))
        readings.ended(1)
        assertFalse("the number can be used again", readings.isStopped(1))
    }

    @Test
    fun nothingWaitsWhenNothingWasStopped() = runTest {
        readings.asked(1)
        readings.progress(1)
        var went = false
        launch { readings.awaitStopped(60_000); went = true }
        advanceTimeBy(1)
        assertTrue(went)
    }

    @Test
    fun whatComesAfterAStopWaitsUntilEveryStoppedModelHasEnded() = runTest {
        readings.asked(1)
        readings.asked(2)
        readings.stopAll()
        var went = false
        launch { readings.awaitStopped(60_000); went = true }
        advanceTimeBy(1_000)
        assertFalse(went)
        readings.ended(1)
        advanceTimeBy(1_000)
        assertFalse("the second one has not stopped yet", went)
        readings.ended(2)
        advanceUntilIdle()
        assertTrue(went)
        assertEquals("not by running out of time", 2_000L, testScheduler.currentTime)
    }

    @Test
    fun aModelAskedForAfterTheStopIsNotWaitedFor() = runTest {
        readings.asked(1)
        readings.stopAll()
        readings.asked(2)
        var went = false
        launch { readings.awaitStopped(60_000); went = true }
        readings.ended(1)
        advanceUntilIdle()
        assertTrue(went)
        assertFalse(readings.isStopped(2))
        assertTrue(readings.progress(2))
    }

    @Test
    fun aStopThatIsNeverAnsweredIsWaitedForOnlySoLong() = runTest {
        readings.asked(1)
        readings.stopAll()
        var went = false
        launch { readings.awaitStopped(10_000); went = true }
        advanceTimeBy(9_999)
        assertFalse(went)
        advanceTimeBy(2)
        assertTrue(went)
    }

    @Test
    fun aModelHasItsTurnAtOnceWhenNothingWasStopped() = runTest {
        readings.asked(1)
        readings.progress(1)
        var turn: Boolean? = null
        launch { turn = readings.awaitTurn(2, 60_000) }
        advanceTimeBy(1)
        assertEquals(true, turn)
    }

    @Test
    fun aModelThatIsReplacedWhileItWaitsItsTurnIsNeverAskedFor() = runTest {
        // Model 1 is read and told to stop. Model 2 waits for that, and model 3 is opened in its place.
        readings.asked(1)
        readings.progress(1)
        assertEquals(listOf(1L), readings.stopAll())
        var second: Boolean? = null
        launch { second = readings.awaitTurn(2, 60_000) }
        advanceTimeBy(1_000)
        assertNull(second)
        assertEquals("the engine was never asked for model 2, so it is not told", listOf(1L), readings.stopAll())
        var third: Boolean? = null
        launch { third = readings.awaitTurn(3, 60_000) }
        advanceTimeBy(1_000)
        assertNull(third)

        readings.ended(1)
        advanceUntilIdle()
        assertEquals("the engine must not read a model nobody wants", false, second)
        assertEquals(true, third)
        assertFalse("its number is forgotten", readings.isStopped(2))
        assertFalse(readings.isStopped(3))
        assertEquals("nothing ran out of time", 2_000L, testScheduler.currentTime)
    }

    @Test
    fun aModelWhoseStopIsNeverAnsweredStillLosesItsTurnWhenReplaced() = runTest {
        readings.asked(1)
        readings.stopAll()
        var second: Boolean? = null
        launch { second = readings.awaitTurn(2, 10_000) }
        advanceTimeBy(1)
        readings.stopAll()
        advanceTimeBy(10_000)
        assertEquals(false, second)
    }

    @Test
    fun aWaitThatIsGivenUpLeavesNothingBehind() = runTest {
        readings.asked(1)
        readings.stopAll()
        val wait = launch { readings.awaitTurn(2, 60_000) }
        advanceTimeBy(1)
        readings.stopAll()
        assertTrue(readings.isStopped(2))
        wait.cancel()
        advanceTimeBy(1)
        assertFalse(readings.isStopped(2))
        // The same number is not held against a later request.
        readings.ended(1)
        var turn: Boolean? = null
        launch { turn = readings.awaitTurn(2, 60_000) }
        advanceUntilIdle()
        assertEquals(true, turn)
    }

    @Test
    fun aSecondStopKeepsTheFirstWaiting() = runTest {
        readings.asked(1)
        readings.stopAll()
        var went = false
        launch { readings.awaitStopped(60_000); went = true }
        advanceTimeBy(1)
        readings.asked(2)
        assertEquals(listOf(1L, 2L), readings.stopAll())
        readings.ended(1)
        advanceTimeBy(1)
        assertFalse(went)
        readings.ended(2)
        advanceUntilIdle()
        assertTrue(went)
    }
}
