package io.github.reyvanza.pocketslicer.log

import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class Logcat(
    private val command: List<String> = commandFor(null),
    private val timeoutMs: Long = 5_000,
) {

    fun read(): String {
        var process: Process? = null
        return try {
            val started = ProcessBuilder(command).redirectErrorStream(true).start()
            process = started
            val reading = FutureTask { started.inputStream.bufferedReader().use { it.readText() } }
            Thread(reading, "logcat-reader").apply { isDaemon = true }.start()
            newest(reading.get(timeoutMs, TimeUnit.MILLISECONDS))
        } catch (_: TimeoutException) {
            "(could not read the log: it took too long)"
        } catch (e: Exception) {
            "(could not read the log: ${e.cause?.message ?: e.message ?: e.javaClass.simpleName})"
        } finally {
            process?.destroy()
        }
    }

    private fun newest(text: String): String {
        val lines = text.lines()
        return if (lines.size <= LINES + 1) text else lines.takeLast(LINES + 1).joinToString("\n")
    }

    companion object {
        const val LINES = 4000

        fun commandFor(clearedAtMillis: Long?, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): List<String> {
            if (clearedAtMillis == null) return listOf("logcat", "-d", "-t", LINES.toString(), "-v", "threadtime")
            val format = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.ROOT).apply { timeZone = zone }
            return listOf("logcat", "-d", "-t", format.format(java.util.Date(clearedAtMillis)), "-v", "threadtime")
        }
    }
}
