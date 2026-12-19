package io.github.reyvanza.pocketslicer.log

import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Reads this app's own log lines (both processes) from Android's log buffer.
 * An app can read its own lines without any permission; nothing else is in it.
 * [command] is replaceable so the reading is tested on the JVM.
 */
class Logcat(
    private val command: List<String> = listOf("logcat", "-d", "-t", LINES.toString(), "-v", "threadtime"),
    private val timeoutMs: Long = 5_000,
) {

    /** The log text, or one line saying why it could not be read. Never throws, never waits longer than the timeout. */
    fun read(): String {
        var process: Process? = null
        return try {
            val started = ProcessBuilder(command).redirectErrorStream(true).start()
            process = started
            // Read on a helper thread, so a stalled logcat cannot hold the caller past the timeout.
            val reading = FutureTask { started.inputStream.bufferedReader().use { it.readText() } }
            Thread(reading, "logcat-reader").apply { isDaemon = true }.start()
            reading.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            "(could not read the log: it took too long)"
        } catch (e: Exception) {
            "(could not read the log: ${e.cause?.message ?: e.message ?: e.javaClass.simpleName})"
        } finally {
            process?.destroy()
        }
    }

    companion object {
        const val LINES = 4000
    }
}
