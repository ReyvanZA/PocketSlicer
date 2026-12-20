package io.github.reyvanza.pocketslicer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AppNavTest {
    private val start = BackStack.START

    @Test
    fun startsOnPrepareAndBackLeavesTheApp() {
        assertEquals(Route.PREPARE, start.current)
        assertEquals(Destination.PREPARE, start.destination)
        assertFalse(start.canGoBack)
        assertNull(start.back())
    }

    @Test
    fun switchingDestinationsGoesBackToPrepare() {
        val print = start.goTo(Destination.SLICE).goTo(Destination.PRINT)
        assertEquals(Route.PRINT, print.current)
        assertEquals(listOf(Route.PREPARE, Route.PRINT), print.routes)
        val back = print.back()!!
        assertEquals(Route.PREPARE, back.current)
        assertNull(back.back())
    }

    @Test
    fun tappingTheCurrentDestinationChangesNothing() {
        val slice = start.goTo(Destination.SLICE)
        assertSame(slice, slice.goTo(Destination.SLICE))
        assertSame(start, start.goTo(Destination.PREPARE))
    }

    @Test
    fun aScreenOpenedOnTopReturnsToTheDestinationThatOpenedIt() {
        val log = start.goTo(Destination.PRINT).open(Route.LOG)
        assertEquals(Route.LOG, log.current)
        assertEquals("the bar keeps highlighting Print", Destination.PRINT, log.destination)
        assertEquals(Route.PRINT, log.back()!!.current)
    }

    @Test
    fun openingTheScreenAlreadyOnTopDoesNotStackIt() {
        val about = start.open(Route.ABOUT)
        assertSame(about, about.open(Route.ABOUT))
        assertEquals(listOf(Route.PREPARE, Route.ABOUT, Route.PRINTER), about.open(Route.PRINTER).routes)
    }

    @Test
    fun aDestinationOpenedAsARouteSwitchesInsteadOfStacking() {
        val s = start.open(Route.PROFILES).open(Route.SLICE)
        assertEquals(listOf(Route.PREPARE, Route.SLICE), s.routes)
    }

    @Test
    fun theBarDropsScreensOpenedAboveTheOldDestination() {
        val s = start.goTo(Destination.SLICE).open(Route.ADVANCED).goTo(Destination.PRINT)
        assertEquals(listOf(Route.PREPARE, Route.PRINT), s.routes)
        assertTrue(s.canGoBack)
    }

    @Test
    fun surviveRotationAsText() {
        val s = start.goTo(Destination.SLICE).open(Route.LOG)
        assertEquals(s, BackStack.decode(s.encode()))
    }

    @Test
    fun unreadableTextGivesTheStart() {
        for (bad in listOf(null, "", "SLICE", "PREPARE,NOPE", "PREPARE,,LOG", "LOG,PREPARE", "PREPARE," + "LOG,".repeat(20))) {
            assertEquals("for $bad", start, BackStack.decode(bad))
        }
    }

    @Test
    fun everyScreenHasADestinationOrIsAnOverlay() {
        for (d in Destination.entries) assertEquals(d, Route.of(d).destination)
        assertEquals(setOf(Route.PROFILES, Route.PRESET_EDIT, Route.ADVANCED, Route.ABOUT, Route.PRINTER, Route.LOG), Route.entries.filter { !it.isDestination }.toSet())
    }
}
