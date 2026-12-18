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
    fun anythingElseIsACrash() {
        assertEquals(EngineExit.CRASHED, EngineExit.message(null))
        assertEquals(EngineExit.CRASHED, EngineExit.message(ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertEquals(EngineExit.CRASHED, EngineExit.message(ApplicationExitInfo.REASON_SIGNALED))
    }
}
