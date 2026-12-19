package io.github.reyvanza.pocketslicer.printer

import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder

/**
 * The printer's Mainsail address, e.g. `http://192.168.1.50` or
 * `http://ender3.local`. Mainsail's web server passes Moonraker's API through
 * on the same address, so one address serves both the upload and the
 * "View in printer" link. Holds only scheme, host and port.
 */
@ConsistentCopyVisibility
data class PrinterAddress private constructor(val base: String) {

    val host: String get() = URI(base).host

    /** Moonraker endpoint, e.g. `/server/info`. */
    fun api(path: String): String = base + path

    /** Mainsail's G-code viewer with the uploaded file loaded. */
    fun viewerUrl(remoteName: String): String = "$base/viewer?filename=" + encode("gcodes/$remoteName")

    /** Mainsail's dashboard. */
    val dashboardUrl: String get() = "$base/"

    override fun toString() = base

    companion object {
        /**
         * Reads what the user typed: a host or IP, with or without `http://`, a
         * port, or a pasted Mainsail page URL. Returns null when it is not one.
         */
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
            // A host with characters URI does not accept (e.g. "_") leaves host null.
            val host = uri.host?.takeIf { it.isNotEmpty() } ?: return null
            if (uri.userInfo != null) return null
            if (uri.port != -1 && uri.port !in MIN_PORT..MAX_PORT) return null
            val port = if (uri.port == -1) "" else ":${uri.port}"
            return PrinterAddress("$scheme://${host.lowercase()}$port")
        }

        private const val MIN_PORT = 1
        private const val MAX_PORT = 65535
        private val AUTHORITY = Regex("""^(?:[^@]*@)?(\[[^\]]*]|[^:\[\]]*)(?::(.*))?$""")

        /**
         * Why [text] is not an address when the only thing wrong is its port
         * (not a number, or outside 1 to 65535); null for anything else, so
         * the generic message covers an address that is wrong in other ways.
         */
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

        /** Query value encoding with %20 for spaces: Mainsail's router does not read "+" as a space. */
        fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}
