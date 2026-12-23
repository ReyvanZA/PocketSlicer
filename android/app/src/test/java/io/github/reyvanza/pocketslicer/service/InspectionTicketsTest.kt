package io.github.reyvanza.pocketslicer.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class InspectionTicketsTest {
    private val tickets = InspectionTickets()
    private val screen = Any()
    private val screenMadeAnew = Any()

    @Test
    fun everyRequestGetsATicketOfItsOwn() {
        val first = tickets.take(screen, 1)
        val second = tickets.take(screen, 2)
        assertNotEquals(first, second)
        assertEquals(listOf(first, second), tickets.all())
        assertEquals(listOf(second), tickets.of(screen, listOf(2L)))
        assertEquals(listOf(first, second), tickets.of(screen, listOf(1L, 2L, 3L)))
    }

    @Test
    fun aStopNamesOnlyTheRequestsOfTheClientThatSentIt() {
        // Two clients number their requests alike.
        val old = tickets.take(screen, 1)
        val new = tickets.take(screenMadeAnew, 1)
        assertNotEquals(old, new)
        assertEquals(listOf(old), tickets.of(screen, listOf(1L)))
        assertEquals(listOf(new), tickets.of(screenMadeAnew, listOf(1L)))
        assertEquals(emptyList<Long>(), tickets.of(Any(), listOf(1L)))
    }

    @Test
    fun aStopThatComesAfterTheAnswerStopsNothing() {
        val ticket = tickets.take(screen, 1)
        tickets.answered(ticket)
        assertEquals(emptyList<Long>(), tickets.of(screen, listOf(1L)))
        assertEquals(emptyList<Long>(), tickets.all())
        // The same number, asked again, is a request of its own.
        val again = tickets.take(screen, 1)
        assertNotEquals(ticket, again)
        assertEquals(listOf(again), tickets.of(screen, listOf(1L)))
    }

    @Test
    fun aClientWithoutAReplyAddressIsAClientToo() {
        val ticket = tickets.take(null, 4)
        assertEquals(listOf(ticket), tickets.of(null, listOf(4L)))
        assertEquals(emptyList<Long>(), tickets.of(screen, listOf(4L)))
    }
}
