package io.github.reyvanza.pocketslicer.service

internal class JobOwner<T : Any>(private val alive: (T) -> Boolean) {
    private var owner: T? = null

    fun started(by: T?) {
        owner = by
    }

    fun left(client: T) {
        if (client == owner) owner = null
    }

    fun ended() {
        owner = null
    }

    fun claim(asker: T): Boolean {
        val current = owner
        if (current != null && current != asker && alive(current)) return false
        owner = asker
        return true
    }
}
