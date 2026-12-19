package io.github.reyvanza.pocketslicer.service

import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class EngineExitTest {
    @Test
    fun lowMemoryReadsAsOutOfMemory() {
        assertEquals(EngineExit.OUT_OF_MEMORY, EngineExit.message(ApplicationExitInfo.REASON_LOW_MEMORY))
    }

    @Test
    fun aDeathWhileReadingAFileSaysOutOfMemoryToo() {
        assertEquals(EngineExit.OUT_OF_MEMORY_LOADING, EngineExit.loadMessage(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertEquals(EngineExit.CRASHED_LOADING, EngineExit.loadMessage(null))
        assertEquals(EngineExit.CRASHED_LOADING, EngineExit.loadMessage(ApplicationExitInfo.REASON_CRASH_NATIVE))
    }

    @Test
    fun anythingElseIsACrash() {
        assertEquals(EngineExit.CRASHED, EngineExit.message(null))
        assertEquals(EngineExit.CRASHED, EngineExit.message(ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertEquals(EngineExit.CRASHED, EngineExit.message(ApplicationExitInfo.REASON_SIGNALED))
    }
}
