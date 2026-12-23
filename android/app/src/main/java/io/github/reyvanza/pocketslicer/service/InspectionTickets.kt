package io.github.reyvanza.pocketslicer.service

/**
 * The model inspections a service has taken on and not answered yet, each under a number of its
 * own (a ticket).
 *
 * A client numbers its requests from 1, and a second client (the app's screen made anew while the
 * engine's process lived on) uses the same numbers again. A stop is therefore kept by ticket, and
 * only for an inspection that still waits or runs: a stop that comes after the answer, or names
 * another client's request, stops nothing later.
 *
 * Used from one thread, the service's main thread.
 */
internal class InspectionTickets {
    private val waiting = LinkedHashMap<Pair<Any?, Long>, Long>()
    private var next = 1L

    /** Takes on request `id` of `client` and returns its ticket. */
    fun take(client: Any?, id: Long): Long {
        val ticket = next++
        waiting[client to id] = ticket
        return ticket
    }

    /** The answer for this ticket was sent. */
    fun answered(ticket: Long) {
        waiting.values.remove(ticket)
    }

    /** The tickets of those requests of `client` that are not answered yet. */
    fun of(client: Any?, ids: Collection<Long>): List<Long> = ids.mapNotNull { waiting[client to it] }

    /** Every ticket that is not answered yet. */
    fun all(): List<Long> = waiting.values.toList()
}
