package io.github.reyvanza.pocketslicer.model

import java.net.URI
import java.net.URISyntaxException

sealed interface ModelLink {
    data class Download(val url: String, val nameHint: String?) : ModelLink

    data class Unsupported(val reason: String) : ModelLink
}

object ModelUrl {
    private val URL_PATTERN = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    private val LOGIN_SITES = listOf(
        "printables.com", "thingiverse.com", "makerworld.com", "cults3d.com",
        "myminifactory.com", "thangs.com", "grabcad.com", "sketchfab.com",
    )

    fun extract(text: String?): String? {
        var link = URL_PATTERN.find(text.orEmpty())?.value ?: return null
        link = link.trimEnd('.', ',', ';', '!', '?')
        for ((open, close) in listOf('(' to ')', '[' to ']', '{' to '}')) {
            while (link.endsWith(close) && link.count { it == close } > link.count { it == open }) link = link.dropLast(1)
        }
        return link
    }

    fun resolve(text: String?): ModelLink {
        val link = extract(text) ?: return ModelLink.Unsupported("There is no web link in this text")
        val uri = try {
            URI(link)
        } catch (e: URISyntaxException) {
            return ModelLink.Unsupported("This is not a valid web link")
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return ModelLink.Unsupported("Only https links can be opened. Open the link in the browser instead.")
        }
        val host = uri.host?.lowercase()?.removePrefix("www.")
            ?: return ModelLink.Unsupported("This is not a valid web link")
        if (uri.userInfo != null) return ModelLink.Unsupported("Links with a user name or password are not supported")

        if (LOGIN_SITES.any { host == it || host.endsWith(".$it") }) {
            return ModelLink.Unsupported(
                "$host needs you to be signed in to download. Download the file in the browser, then use Open model.",
            )
        }
        val path = uri.rawPath.orEmpty()
        return when {
            host == "github.com" -> github(uri, path)
            host == "dropbox.com" -> dropbox(uri, path)
            else -> ModelLink.Download(uri.toString(), lastSegment(path))
        }
    }

    private fun github(uri: URI, path: String): ModelLink {
        val parts = path.split('/').filter { it.isNotEmpty() }
        if (parts.size >= 5 && parts[2] == "blob") {
            val rest = parts.drop(3).joinToString("/")
            return ModelLink.Download("https://raw.githubusercontent.com/${parts[0]}/${parts[1]}/$rest", parts.last())
        }
        if (parts.size >= 5 && (parts[2] == "raw" || (parts[2] == "releases" && parts[3] == "download"))) {
            return ModelLink.Download(uri.toString(), parts.last())
        }
        return ModelLink.Unsupported("This GitHub page is not a file. Open the file on GitHub and share that link.")
    }

    private fun dropbox(uri: URI, path: String): ModelLink {
        val query = uri.rawQuery.orEmpty().split('&')
            .filter { it.isNotEmpty() && !it.startsWith("dl=") && !it.startsWith("raw=") }
        val fixed = "https://${uri.rawAuthority}${uri.rawPath.orEmpty()}?" + (query + "dl=1").joinToString("&")
        return ModelLink.Download(fixed, lastSegment(path))
    }

    private fun lastSegment(path: String): String? =
        path.substringAfterLast('/').takeIf { it.isNotEmpty() }
            ?.let { runCatching { java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrDefault(it) }
}
