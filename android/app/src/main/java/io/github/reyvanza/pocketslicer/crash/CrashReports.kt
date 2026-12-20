package io.github.reyvanza.pocketslicer.crash

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class CrashReports(private val dir: File, private val about: String = "") {
    private val flag get() = File(dir, ENABLED_FILE)
    private val seen get() = File(dir, LAST_EXIT_FILE)

    val enabled: Boolean get() = flag.isFile

    fun setEnabled(on: Boolean, nowMs: Long = System.currentTimeMillis()) {
        if (on) {
            if (enabled) return
            dir.mkdirs()
            seen.writeText(nowMs.toString())
            flag.writeText("1")
        } else {
            flag.delete()
            deleteAll()
        }
    }

    fun list(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.startsWith(PREFIX) && f.name.endsWith(SUFFIX) }
            ?.sortedByDescending { it.name }
            .orEmpty()

    fun deleteAll() {
        list().forEach { it.delete() }
    }

    fun recordCrash(process: String, thread: String, error: Throwable, nowMs: Long = System.currentTimeMillis()) {
        if (!enabled) return
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        write(nowMs, "Crash in $process (thread $thread)", trace)
    }

    fun recordExit(process: String, reason: String, description: String, timestampMs: Long) {
        if (!enabled) return
        val last = seen.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: 0L
        if (timestampMs <= last) return
        write(timestampMs, "$process ended: $reason", description.ifBlank { "(no details)" })
        seen.writeText(timestampMs.toString())
    }

    fun shareText(maxChars: Int = 100_000): String {
        val text = list().joinToString("\n\n----------\n\n") { it.readText() }
        return if (text.length > maxChars) text.take(maxChars) + "\n[cut]" else text
    }

    private fun write(timeMs: Long, title: String, body: String) {
        dir.mkdirs()
        val stamp = format(timeMs)
        var file = File(dir, "$PREFIX$stamp$SUFFIX")
        var n = 1
        while (file.exists()) file = File(dir, "$PREFIX$stamp-${n++}$SUFFIX")
        file.writeText(buildString {
            appendLine(title)
            appendLine("Time (UTC): $stamp")
            if (about.isNotEmpty()) appendLine(about)
            appendLine()
            append(body)
        })
        list().drop(MAX_REPORTS).forEach { it.delete() }
    }

    private fun format(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH-mm-ss.SSS", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    companion object {
        const val MAX_REPORTS = 10
        private const val PREFIX = "crash-"
        private const val SUFFIX = ".txt"
        private const val ENABLED_FILE = "enabled"
        private const val LAST_EXIT_FILE = "last-exit"
    }
}
