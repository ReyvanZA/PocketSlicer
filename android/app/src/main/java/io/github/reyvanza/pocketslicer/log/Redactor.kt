package io.github.reyvanza.pocketslicer.log

/**
 * Hides what must not leave the phone from log text: the printer's Mainsail
 * address, its API key, and anything shaped like one. Used for everything the
 * log viewer shows, shares or saves.
 *
 * [secrets] are the known values (the saved API key, the address, its host);
 * the patterns catch the same things when the saved values changed since, and
 * other keys, tokens and hosts that a library may print.
 */
class Redactor(secrets: List<String> = emptyList()) {
    // Longest first, so "http://192.168.1.50:7125" goes before "192.168.1.50".
    private val known = secrets.map { it.trim() }.filter { it.length >= MIN_SECRET }.distinct().sortedByDescending { it.length }

    fun redact(text: String): String {
        var out = text
        for (secret in known) out = out.replace(secret, HIDDEN, ignoreCase = true)
        out = CREDENTIAL.replace(out) { m -> m.groupValues[1] + m.groupValues[2] + HIDDEN }
        out = URL_HOST.replace(out) { m -> m.groupValues[1] + "://" + HIDDEN_ADDRESS }
        out = IPV6.replace(out, HIDDEN_ADDRESS)
        out = IPV4.replace(out, HIDDEN_ADDRESS)
        out = LOCAL_NAME.replace(out, HIDDEN_ADDRESS)
        return out
    }

    companion object {
        const val HIDDEN = "[hidden]"
        const val HIDDEN_ADDRESS = "[address hidden]"
        private const val MIN_SECRET = 3

        /** `X-Api-Key: abc`, `apikey=abc`, `"token":"abc"`, `Authorization: Bearer abc`. */
        private val CREDENTIAL = Regex(
            """(?i)\b(x-api-key|api[_-]?key|apikey|authorization|access[_-]?token|token|password|passwd|secret)(["']?\s*[:=]\s*["']?)(?:(?:bearer|basic|token|digest)\s+)?[^\s"',;&}]+""",
        )

        /** The host (with any user:password@ and port) of an http, https, ws or wss URL. */
        private val URL_HOST = Regex("""(?i)\b(https?|wss?)://[^\s/"'<>?#]+""")

        private val IPV4 = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}(?::\d{1,5})?\b""")

        /**
         * IPv6 addresses. Only forms with "::" or all eight groups, so clock times such as
         * 12:00:00 in a log line are left alone. An optional zone (%wlan0) goes with it.
         */
        private val IPV6 = Regex(
            """(?i)(?<![\w:])(?:(?:[0-9a-f]{1,4}:){7}[0-9a-f]{1,4}|(?:[0-9a-f]{1,4}:){1,7}:(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4}){0,5})?|::(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4}){0,6})?)(?:%[a-z0-9_.-]+)?(?![\w:])""",
        )

        /** mDNS names such as ender3.local, as printers are usually found by them. */
        private val LOCAL_NAME = Regex("""(?i)\b[a-z0-9_-]+(?:\.[a-z0-9_-]+)*\.local\b(?::\d{1,5})?""")
    }
}
