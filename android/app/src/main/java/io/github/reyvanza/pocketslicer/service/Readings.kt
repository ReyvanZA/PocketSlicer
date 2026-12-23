package io.github.reyvanza.pocketslicer.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What the engine's client knows about the models it asked the engine to describe: which of them
 * were told to stop, and for which the engine has said that it is reading (a STEP file, which can
 * take minutes).
 *
 * The engine does one thing at a time. While it reads a model, every other question waits its
 * turn, so a late answer then is no sign of a lost engine. And a reading that was told to stop
 * can end with the engine's process (the CAD kernel does not always stop in time), which would
 * take with it whatever was asked behind it: nothing new is asked until the stop has been answered.
 *
 * Used from one thread, the client's.
 */
internal class Readings {
    private val asked = mutableSetOf<Long>()
    private val stopped = mutableSetOf<Long>()
    private val atWork = mutableSetOf<Long>()
    private val waiting = mutableSetOf<Long>()
    private var allStopped: CompletableDeferred<Unit>? = null

    /**
     * Waits until what was told to stop has stopped, but no longer than `timeoutMs`, before model
     * `id` is asked for. False when that model was itself told to stop while it waited (another
     * one was opened in its place): the engine is then not asked for it at all, or it would read
     * a model nobody wants, with the wanted one behind it.
     */
    suspend fun awaitTurn(id: Long, timeoutMs: Long): Boolean {
        waiting += id
        try {
            awaitStopped(timeoutMs)
            return id !in stopped
        } finally {
            waiting -= id
            stopped -= id
        }
    }

    /** The engine is about to be asked to describe a model. */
    fun asked(id: Long) {
        asked += id
    }

    /** The engine said how far it is with this model. False when nobody wants to know any more. */
    fun progress(id: Long): Boolean {
        if (id !in asked || id in stopped) return false
        atWork += id
        return true
    }

    fun isStopped(id: Long) = id in stopped

    /**
     * Tells every model to stop. Returns those that the engine was asked for, for the engine to be
     * told; one that still waits its turn is never asked for.
     */
    fun stopAll(): List<Long> {
        stopped += waiting
        val ids = asked.toList()
        if (ids.isEmpty()) return ids
        stopped += ids
        if (allStopped == null) allStopped = CompletableDeferred()
        return ids
    }

    /** The answer for this model is in, whatever it was. */
    fun ended(id: Long) {
        asked -= id
        stopped -= id
        atWork -= id
        if (asked.none { it in stopped }) {
            allStopped?.complete(Unit)
            allStopped = null
        }
    }

    /** True while the engine reads a model, other than the one of `besides`. */
    fun atWork(besides: Long? = null) = atWork.any { it != besides }

    /** Waits until what was told to stop has stopped, but no longer than `timeoutMs`. */
    suspend fun awaitStopped(timeoutMs: Long) {
        val stop = allStopped ?: return
        withTimeoutOrNull(timeoutMs) { stop.await() }
    }
}
