package io.github.reyvanza.pocketslicer.model

object UriPolicy {
    fun isOpenableScheme(scheme: String?): Boolean = scheme.equals("content", ignoreCase = true)

    /** What the app does with something another app hands to it. */
    enum class Incoming { NOTHING, LINK, VIEWED_FILE, SHARED_FILE }

    /**
     * A share of the type text is a web link in its text. When it also carries a file, it is a link
     * only if the text holds one: file managers share a text model, such as an OBJ, as text with the
     * file attached, and some put the file's name or a caption in the text.
     */
    fun incoming(action: String?, type: String?, text: String?, hasSharedFile: Boolean): Incoming = when (action) {
        ACTION_VIEW -> Incoming.VIEWED_FILE
        ACTION_SEND -> when {
            type?.startsWith("text/", ignoreCase = true) != true -> Incoming.SHARED_FILE
            hasSharedFile && ModelUrl.extract(text) == null -> Incoming.SHARED_FILE
            else -> Incoming.LINK
        }
        else -> Incoming.NOTHING
    }

    private const val ACTION_VIEW = "android.intent.action.VIEW"
    private const val ACTION_SEND = "android.intent.action.SEND"
}
