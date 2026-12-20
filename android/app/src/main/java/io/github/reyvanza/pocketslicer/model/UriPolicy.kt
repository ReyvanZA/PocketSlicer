package io.github.reyvanza.pocketslicer.model

object UriPolicy {
    fun isOpenableScheme(scheme: String?): Boolean = scheme.equals("content", ignoreCase = true)
}
