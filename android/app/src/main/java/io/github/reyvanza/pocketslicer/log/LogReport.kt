package io.github.reyvanza.pocketslicer.log

/**
 * The text the log viewer shows and exports: the app log and the local crash
 * reports, with the printer address and API key hidden. Local only; the
 * viewer's Share and Save are the only ways it leaves the app.
 */
object LogReport {
    const val DEFAULT_MAX_CHARS = 300_000

    /**
     * @param about  version and device line
     * @param appLog the app's log lines, oldest first; the newest are kept when it is cut
     * @param crashReports the kept crash reports text, empty when there are none
     */
    fun build(
        about: String,
        appLog: String,
        crashReports: String,
        redactor: Redactor,
        maxChars: Int = DEFAULT_MAX_CHARS,
    ): String {
        // The newest log lines matter most; the crash reports are already limited in number.
        val crashes = crashReports.trim().ifEmpty { "(none; crash reports are off or nothing crashed)" }
        val budget = (maxChars - crashes.length - about.length - OVERHEAD).coerceAtLeast(MIN_LOG)
        val log = appLog.trim().ifEmpty { "(empty)" }
        val shownLog = if (log.length > budget) "[older lines cut]\n" + log.takeLast(budget).substringAfter('\n') else log
        val text = buildString {
            appendLine(about)
            appendLine("Printer address and API key are hidden.")
            appendLine()
            appendLine("== Crash reports ==")
            appendLine(crashes)
            appendLine()
            appendLine("== App log ==")
            append(shownLog)
        }
        return redactor.redact(text)
    }

    private const val OVERHEAD = 200
    private const val MIN_LOG = 2_000
}
