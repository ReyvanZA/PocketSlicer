package io.github.reyvanza.pocketslicer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowLayoutTest {
    private val phone = WindowLayout(wide = false, previewBesideResult = false)
    private val low = WindowLayout(wide = true, previewBesideResult = false)
    private val tablet = WindowLayout(wide = true, previewBesideResult = true)

    @Test fun aPhoneHeldUprightKeepsTodaysLayout() {
        assertEquals(phone, WindowLayout.of(360f, 780f)) // Galaxy S24
        assertEquals(phone, WindowLayout.of(412f, 915f))
        assertEquals(phone, WindowLayout.of(320f, 480f))
        assertEquals(phone, WindowLayout.PHONE)
    }

    @Test fun aPhoneOnItsSideGetsTheRailAndTwoPanesButNoPreviewBesideTheResult() {
        assertEquals(low, WindowLayout.of(780f, 360f)) // Galaxy S24
        assertEquals(low, WindowLayout.of(915f, 412f))
        assertEquals(low, WindowLayout.of(640f, 360f))
    }

    @Test fun tabletsAndUnfoldedFoldablesGetEverything() {
        assertEquals(tablet, WindowLayout.of(600f, 960f)) // small tablet, upright
        assertEquals(tablet, WindowLayout.of(960f, 600f))
        assertEquals(tablet, WindowLayout.of(1280f, 800f)) // large tablet
        assertEquals(tablet, WindowLayout.of(673f, 841f)) // unfolded foldable
    }

    @Test fun aNarrowSplitScreenOnATabletIsLaidOutLikeAPhone() {
        assertEquals(phone, WindowLayout.of(400f, 1280f))
        assertEquals(phone, WindowLayout.of(599.9f, 800f))
    }

    @Test fun theLimitsAreInclusive() {
        assertFalse(WindowLayout.of(599f, 900f).wide)
        assertTrue(WindowLayout.of(600f, 900f).wide)
        assertFalse(WindowLayout.of(700f, 479f).previewBesideResult)
        assertTrue(WindowLayout.of(700f, 480f).previewBesideResult)
    }

    @Test fun theRightPaneOfPrepareTakesAShareOfTheWidthWithinLimits() {
        assertEquals(280f, WindowLayout.sidePaneDp(600f), 0f) // small tablet upright: the least the tools need
        assertEquals(294f, WindowLayout.sidePaneDp(780f), 0.01f) // Galaxy S24 on its side
        assertEquals(369.6f, WindowLayout.sidePaneDp(960f), 0.01f)
        assertEquals(440f, WindowLayout.sidePaneDp(1280f), 0f) // large tablet: the 3D view gets the rest
        assertEquals(440f, WindowLayout.sidePaneDp(4000f), 0f)
    }

    @Test fun theThreeDViewKeepsMostOfEveryWideWindow() {
        for (width in listOf(600f, 640f, 780f, 960f, 1280f, 1920f)) {
            val view = width - WindowLayout.RAIL_DP - WindowLayout.sidePaneDp(width)
            assertTrue("$width leaves $view", view >= 240f)
        }
    }

    @Test fun aWidthThatIsNotAWidthGetsTheNarrowestRightPane() {
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -1f, 0f)) {
            assertEquals(bad.toString(), WindowLayout.SIDE_PANE_MIN_DP, WindowLayout.sidePaneDp(bad), 0f)
        }
    }

    @Test fun sizesThatAreNotSizesFallBackToThePhoneLayout() {
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -1f, 0f)) {
            assertEquals(bad.toString(), phone, WindowLayout.of(bad, 800f))
            assertFalse(bad.toString(), WindowLayout.of(800f, bad).previewBesideResult)
            assertTrue(bad.toString(), WindowLayout.of(800f, bad).wide)
        }
    }
}
