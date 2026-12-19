package io.github.reyvanza.pocketslicer.log

import java.util.concurrent.TimeUnit

/**
 * Reads this app's own log lines (both processes) from Android's log buffer.
 * An app can read its own lines without any permission; nothing else is in it.
 * [command] is replaceable so the reading is tested on the JVM.
 */
class Logcat(private val command: List<String> = listOf("logcat", "-d", "-t", LINES.toString(), "-v", "threadtime")) {

    /** The log text, or one line saying why it could not be read. Never throws. */
    fun read(): String = try {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        // Read first, wait after: a full pipe would otherwise stall the process.
        val text = process.inputStream.bufferedReader().use { it.readText() }
        if (!process.waitFor(WAIT_SECONDS, TimeUnit.SECONDS)) process.destroy()
        text
    } catch (e: Exception) {
        "(could not read the log: ${e.message ?: e.javaClass.simpleName})"
    }

    companion object {
        const val LINES = 4000
        private const val WAIT_SECONDS = 5L
    }
}
