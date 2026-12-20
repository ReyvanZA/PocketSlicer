package io.github.reyvanza.pocketslicer.crash

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Opt-in crash reports, kept on the phone only. Nothing is sent anywhere: the
 * user can share the reports (About screen) or delete them. Off by default.
 *
 * Plain files, so the app and the engine process both see the same switch
 * without a shared preferences file across processes.
 */
class CrashReports(private val dir: File, private val about: String = "") {
    private val flag get() = File(dir, ENABLED_FILE)
    private val seen get() = File(dir, LAST_EXIT_FILE)
    private val lockFile get() = File(dir, LOCK_FILE)

    /**
     * One writer at a time across the app and engine processes (a file lock) and
     * across threads (the monitor): two reports cannot pick the same name or prune
     * each other's file.
     */
    private fun <T> locked(block: () -> T): T = synchronized(PROCESS_LOCK) {
        dir.mkdirs()
        java.io.RandomAccessFile(lockFile, "rw").use { raf ->
            raf.channel.lock().use { block() }
        }
    }

    /** Writes [text] to [target] through a temporary file, so a kill never leaves half a file. */
    private fun writeWhole(target: File, text: String) {
        val tmp = File(dir, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw java.io.IOException("Could not write ${target.name}")
        }
    }

    val enabled: Boolean get() = flag.isFile

    /**
     * Turning it off deletes the reports kept so far. Turning it on keeps only
     * what happens from [nowMs]: earlier process ends were not agreed to.
     */
    fun setEnabled(on: Boolean, nowMs: Long = System.currentTimeMillis()) {
        if (on) {
            if (enabled) return
            dir.mkdirs()
            writeWhole(seen, nowMs.toString())
            writeWhole(flag, "1")
        } else {
            flag.delete()
            locked { deleteAll() }
            File(dir, ENABLED_FILE + ".tmp").delete()
            File(dir, LAST_EXIT_FILE + ".tmp").delete()
        }
    }

    /** Newest first. */
    fun list(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.startsWith(PREFIX) && f.name.endsWith(SUFFIX) }
            ?.sortedByDescending { it.name }
            .orEmpty()

    fun deleteAll() {
        // Also a half-written report (.tmp) that a kill left behind.
        dir.listFiles { f -> f.isFile && f.name.startsWith(PREFIX) }?.forEach { it.delete() }
    }

    /** A Java/Kotlin crash in [process]; kept only when reports are on. */
    fun recordCrash(process: String, thread: String, error: Throwable, nowMs: Long = System.currentTimeMillis()) {
        if (!enabled) return
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        locked { if (enabled) write(nowMs, "Crash in $process (thread $thread)", trace) }
    }

    /**
     * A process end that Android recorded (native engine crash, out of memory,
     * not responding), read at the next start. Each one is kept once.
     */
    fun recordExit(process: String, reason: String, description: String, timestampMs: Long) {
        if (!enabled) return
        locked {
            if (!enabled) return@locked
            val last = seen.takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: 0L
            if (timestampMs <= last) return@locked
            write(timestampMs, "$process ended: $reason", description.ifBlank { "(no details)" })
            writeWhole(seen, maxOf(last, timestampMs).toString())
        }
    }

    /** Every report as one text, for the share sheet; cut at [maxChars]. */
    fun shareText(maxChars: Int = 100_000): String {
        val text = list().joinToString("\n\n----------\n\n") { it.readText() }
        return if (text.length > maxChars) text.take(maxChars) + "\n[cut]" else text
    }

    private fun write(timeMs: Long, title: String, body: String) {
        dir.mkdirs()
        val stamp = format(timeMs)
        // The lock makes the name ours. The counter is zero-padded so that, sorted by
        // name, a later report of the same millisecond sorts after the earlier one.
        // Past the highest one in use, not the first free one: a pruned name must not be reused.
        val used = dir.listFiles { f -> f.name.startsWith("$PREFIX$stamp-") }.orEmpty()
            .mapNotNull { it.name.removePrefix("$PREFIX$stamp-").substringBefore('.').toIntOrNull() }
        var n = (used.maxOrNull() ?: -1) + 1
        var file = File(dir, "$PREFIX$stamp-%03d$SUFFIX".format(n))
        while (file.exists()) file = File(dir, "$PREFIX$stamp-%03d$SUFFIX".format(++n))
        val text = buildString {
            appendLine(title)
            appendLine("Time (UTC): $stamp")
            if (about.isNotEmpty()) appendLine(about)
            appendLine()
            append(body)
        }
        val tmp = File(dir, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw java.io.IOException("Could not write the report")
        }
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
        private const val LOCK_FILE = "lock"
        private val PROCESS_LOCK = Any()
    }
}
