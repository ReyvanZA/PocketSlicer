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
        fun parse(text: String): PrinterAddress? = parse(text, allowPublicHttp = false)

        fun parseStored(text: String): PrinterAddress? = parse(text, allowPublicHttp = true)

        private fun parse(text: String, allowPublicHttp: Boolean): PrinterAddress? {
            val trimmed = text.trim()
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
            val withScheme = if ("://" in trimmed) trimmed else "${defaultScheme(trimmed)}://$trimmed"
            val uri = try {
                URI(withScheme)
            } catch (_: URISyntaxException) {
                return null
            }
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host?.takeIf { it.isNotEmpty() } ?: return null
            if (uri.userInfo != null) return null
            if (scheme == "http" && !allowPublicHttp && !isLocalHost(host)) return null
            if (uri.port != -1 && uri.port !in MIN_PORT..MAX_PORT) return null
            val port = if (uri.port == -1) "" else ":${uri.port}"
            return PrinterAddress("$scheme://${host.lowercase()}$port")
        }

        fun isLocalHost(host: String): Boolean {
            val name = host.removePrefix("[").removeSuffix("]").lowercase().trimEnd('.')
            if (name.isEmpty()) return false
            val literal = name.contains(':') || IPV4.matches(name)
            if (literal) {
                val address = try {
                    java.net.InetAddress.getByName(name)
                } catch (_: java.net.UnknownHostException) {
                    return false
                }
                return address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress ||
                    (address.address.size == 4 && (address.address[0].toInt() and 0xFF) == 100 && (address.address[1].toInt() and 0xC0) == 64) ||
                    (address.address.size == 16 && (address.address[0].toInt() and 0xFE) == 0xFC)
            }
            return '.' !in name || LOCAL_SUFFIXES.any { name.endsWith(it) } || name == "fritz.box"
        }

        internal fun defaultScheme(typed: String): String {
            val host = typed.substringBefore('/').substringBefore('?').substringBefore('#').let { authority ->
                if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
            }
            return if (isLocalHost(host)) "http" else "https"
        }

        private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain", ".localhost", ".intranet")
        private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")
        private const val MIN_PORT = 1
        private const val MAX_PORT = 65535
        private val AUTHORITY = Regex("""^(?:[^@]*@)?(\[[^\]]*]|[^:\[\]]*)(?::(.*))?$""")

        fun portProblem(text: String): String? {
            val trimmed = text.trim()
            if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
            val withScheme = if ("://" in trimmed) trimmed else "${defaultScheme(trimmed)}://$trimmed"
            val scheme = withScheme.substringBefore("://").lowercase()
            if (scheme != "http" && scheme != "https") return null
            val authority = withScheme.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' }
            val m = AUTHORITY.matchEntire(authority) ?: return null
            if ('@' in authority || m.groupValues[1].isEmpty()) return null
            val port = m.groups[2]?.value?.takeIf { it.isNotEmpty() } ?: return null
            val n = port.takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }?.toIntOrNull()
            return if (n == null || n !in MIN_PORT..MAX_PORT) "The port must be a number from $MIN_PORT to $MAX_PORT" else null
        }

        fun cleartextProblem(text: String): String? {
            val trimmed = text.trim()
            if (!trimmed.startsWith("http://", ignoreCase = true)) return null
            val host = try {
                URI(trimmed).host
            } catch (_: URISyntaxException) {
                null
            } ?: return null
            return if (isLocalHost(host)) null else "http is only for printers on your own network (192.168.x.x, 10.x.x.x, .local, .lan). Use https:// for $host"
        }

        fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}
