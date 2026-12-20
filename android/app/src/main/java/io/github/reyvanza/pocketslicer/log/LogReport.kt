package io.github.reyvanza.pocketslicer.log

object LogReport {
    const val DEFAULT_MAX_CHARS = 300_000

    fun build(
        about: String,
        appLog: String,
        crashReports: String,
        redactor: Redactor,
        maxChars: Int = DEFAULT_MAX_CHARS,
    ): String {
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
