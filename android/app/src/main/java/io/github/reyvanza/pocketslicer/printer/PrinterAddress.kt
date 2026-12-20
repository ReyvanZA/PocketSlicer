package io.github.reyvanza.pocketslicer.printer

import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder

@ConsistentCopyVisibility
data class PrinterAddress private constructor(val base: String) {

    val host: String get() = URI(base).host

    fun api(path: String): String = base + path

    fun viewerUrl(remoteName: String): String = "$base/viewer?filename=" + encode("gcodes/$remoteName")

    val dashboardUrl: String get() = "$base/"

    override fun toString() = base

    companion object {
        fun parse(text: String): PrinterAddress? {
            val trimmed = text.trim()
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
            val withScheme = if ("://" in trimmed) trimmed else "http://$trimmed"
            val uri = try {
                URI(withScheme)
            } catch (_: URISyntaxException) {
                return null
            }
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host?.takeIf { it.isNotEmpty() } ?: return null
            if (uri.userInfo != null) return null
            if (uri.port != -1 && uri.port !in MIN_PORT..MAX_PORT) return null
            val port = if (uri.port == -1) "" else ":${uri.port}"
            return PrinterAddress("$scheme://${host.lowercase()}$port")
        }

        private const val MIN_PORT = 1
        private const val MAX_PORT = 65535
        private val AUTHORITY = Regex("""^(?:[^@]*@)?(\[[^\]]*]|[^:\[\]]*)(?::(.*))?$""")

        fun portProblem(text: String): String? {
            val trimmed = text.trim()
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
            val withScheme = if ("://" in trimmed) trimmed else "http://$trimmed"
            val scheme = withScheme.substringBefore("://").lowercase()
            if (scheme != "http" && scheme != "https") return null
            val authority = withScheme.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' }
            val m = AUTHORITY.matchEntire(authority) ?: return null
            if ('@' in authority || m.groupValues[1].isEmpty()) return null
            val port = m.groups[2]?.value?.takeIf { it.isNotEmpty() } ?: return null
            val n = port.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }?.toIntOrNull()
            return if (n == null || n !in MIN_PORT..MAX_PORT) "The port must be a number from $MIN_PORT to $MAX_PORT" else null
        }

        fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}
