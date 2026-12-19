package io.github.reyvanza.pocketslicer.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class LogcatTest {
    @Test
    fun readsWhatTheCommandPrints() {
        assumeTrue(File("/bin/printf").canExecute() || File("/usr/bin/printf").canExecute())
        assertEquals("one\ntwo\n", Logcat(listOf("printf", "one\\ntwo\\n")).read())
    }

    @Test
    fun aMissingCommandGivesAMessageNotACrash() {
        val text = Logcat(listOf("/no/such/logcat-binary")).read()
        assertTrue(text.startsWith("(could not read the log: "))
    }
}
