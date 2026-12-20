package io.github.reyvanza.pocketslicer.log

class Redactor(secrets: List<String> = emptyList()) {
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

        private val CREDENTIAL = Regex(
            """(?i)\b(x-api-key|api[_-]?key|apikey|authorization|access[_-]?token|token|password|passwd|secret)(["']?\s*[:=]\s*["']?)(?:(?:bearer|basic|token|digest)\s+)?[^\s"',;&}]+""",
        )

        private val URL_HOST = Regex("""(?i)\b(https?|wss?)://[^\s/"'<>?#]+""")

        private val IPV4 = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}(?::\d{1,5})?\b""")

        private val IPV6 = Regex(
            """(?i)(?<![\w:])(?:(?:[0-9a-f]{1,4}:){7}[0-9a-f]{1,4}|(?:[0-9a-f]{1,4}:){1,7}:(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4}){0,5})?|::(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4}){0,6})?)(?:%[a-z0-9_.-]+)?(?![\w:])""",
        )

        private val LOCAL_NAME = Regex("""(?i)\b[a-z0-9_-]+(?:\.[a-z0-9_-]+)*\.local\b(?::\d{1,5})?""")
    }
}
