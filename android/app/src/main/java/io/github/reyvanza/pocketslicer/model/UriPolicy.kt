package io.github.reyvanza.pocketslicer.model

/**
 * Which addresses another app may hand to "Open with" or the share sheet. Only
 * content:// (a file the sender is allowed to share). A file:// address from another
 * app could name the app's own private files, such as the saved printer settings.
 */
object UriPolicy {
    fun isOpenableScheme(scheme: String?): Boolean = scheme.equals("content", ignoreCase = true)
}
