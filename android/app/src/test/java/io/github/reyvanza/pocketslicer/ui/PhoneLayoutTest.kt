package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.engine.ProfileInfo
import io.github.reyvanza.pocketslicer.profile.StoredProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PhoneLayoutTest {
    private fun profile(id: String, name: String, printer: String = "", filament: String = "", process: String = "") =
        StoredProfile(id, name, ProfileInfo(printerName = printer, filamentName = filament, processName = process))

    private val a = profile("a", "Ender PLA", "Ender 3", "PLA", "0.20 Standard")
    private val b = profile("b", "Ender PETG", "Ender 3", "PETG", "0.20 Standard")
    private val sliced = Phase.Sliced(File("x.gcode"), "x.gcode", null, emptyList())

    @Test
    fun chipsShowPrinterMaterialAndProcessOfTheActiveProfile() {
        val chips = PhoneLayout.chips(a)
        assertEquals(listOf(ChipKind.PRINTER, ChipKind.MATERIAL, ChipKind.PROCESS), chips.map { it.kind })
        assertEquals(listOf("Ender 3", "PLA", "0.20 Standard"), chips.map { it.label })
    }

    @Test
    fun aMissingPartShowsADash() {
        val chips = PhoneLayout.chips(profile("c", "Bare", printer = "  "))
        assertEquals(listOf(PhoneLayout.UNNAMED, PhoneLayout.UNNAMED, PhoneLayout.UNNAMED), chips.map { it.label })
    }

    @Test
    fun sheetListsEverySavedProfileWithTheActiveOneSelected() {
        val options = PhoneLayout.sheetOptions(ChipKind.MATERIAL, listOf(a, b), "b")
        assertEquals(listOf("a", "b"), options.map { it.profileId })
        assertEquals(listOf("PLA", "PETG"), options.map { it.title })
        assertEquals(listOf(false, true), options.map { it.selected })
        // The profile's own name is shown beneath, since the material alone does not say which it is.
        assertEquals(listOf("Ender PLA", "Ender PETG"), options.map { it.subtitle })
    }

    @Test
    fun sheetFallsBackToTheProfileNameAndSkipsADuplicateSubtitle() {
        val bare = profile("c", "Bare")
        val same = profile("d", "PLA", filament = "PLA")
        val options = PhoneLayout.sheetOptions(ChipKind.MATERIAL, listOf(bare, same), "c")
        assertEquals("Bare", options[0].title)
        assertNull(options[0].subtitle)
        assertEquals("PLA", options[1].title)
        assertNull(options[1].subtitle)
    }

    @Test
    fun prepareAlwaysPinsOpenModelUnlessBusy() {
        for (phase in listOf(Phase.NoModel, Phase.Ready, sliced, Phase.Failed("x"))) {
            val p = PhoneLayout.pinnedAction(Destination.PREPARE, phase, hasModel = phase != Phase.NoModel, uploading = false)!!
            assertEquals(PhoneLayout.Pinned.OPEN_MODEL, p.kind)
            assertTrue(p.enabled)
        }
        assertFalse(PhoneLayout.pinnedAction(Destination.PREPARE, Phase.Importing, true, false)!!.enabled)
        assertFalse(PhoneLayout.pinnedAction(Destination.PREPARE, Phase.Ready, true, uploading = true)!!.enabled)
    }

    @Test
    fun sliceNeedsAModelAndIdleEngine() {
        fun slice(phase: Phase, hasModel: Boolean, uploading: Boolean = false) =
            PhoneLayout.pinnedAction(Destination.SLICE, phase, hasModel, uploading)!!
        assertEquals(PhoneLayout.PinnedAction(PhoneLayout.Pinned.SLICE, true), slice(Phase.Ready, true))
        assertFalse(slice(Phase.NoModel, false).enabled)
        assertFalse(slice(Phase.Slicing(10, "x"), true).enabled)
        assertFalse(slice(Phase.Importing, true).enabled)
        assertFalse(slice(Phase.Ready, true, uploading = true).enabled)
        assertTrue(slice(Phase.Failed("x"), true).enabled)
    }

    @Test
    fun afterSlicingTheSliceButtonBecomesSendToPrinter() {
        val p = PhoneLayout.pinnedAction(Destination.SLICE, sliced, true, false)!!
        assertEquals(PhoneLayout.PinnedAction(PhoneLayout.Pinned.SEND_TO_PRINTER, true), p)
    }

    @Test
    fun printHasNoPinnedButton() {
        assertNull(PhoneLayout.pinnedAction(Destination.PRINT, sliced, true, false))
    }

    @Test
    fun chipsAreLockedWhileBusyUploadingOrChangingProfiles() {
        assertTrue(PhoneLayout.chipsEnabled(Phase.Ready, uploading = false, profilesBusy = false))
        assertTrue(PhoneLayout.chipsEnabled(sliced, false, false))
        assertFalse(PhoneLayout.chipsEnabled(Phase.Slicing(1, ""), false, false))
        assertFalse(PhoneLayout.chipsEnabled(Phase.Importing, false, false))
        assertFalse(PhoneLayout.chipsEnabled(Phase.Ready, true, false))
        assertFalse(PhoneLayout.chipsEnabled(Phase.Ready, false, true))
    }
}
