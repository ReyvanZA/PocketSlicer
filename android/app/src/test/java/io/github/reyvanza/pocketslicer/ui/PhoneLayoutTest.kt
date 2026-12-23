package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.profile.Preset
import io.github.reyvanza.pocketslicer.profile.PresetKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PhoneLayoutTest {
    private fun preset(id: String, kind: PresetKind, name: String, origin: String = "", builtIn: Boolean = false) =
        Preset(id, kind, name, builtIn, origin)

    private val active = mapOf(
        PresetKind.PRINTER to preset("p", PresetKind.PRINTER, "Ender 3"),
        PresetKind.MATERIAL to preset("m", PresetKind.MATERIAL, "PLA"),
        PresetKind.PROCESS to preset("q", PresetKind.PROCESS, "0.20 Standard"),
    )
    private val sliced = Phase.Sliced(File("x.gcode"), "x.gcode", null, emptyList())

    @Test
    fun chipsShowTheActivePrinterMaterialAndProcess() {
        val chips = PhoneLayout.chips(active)
        assertEquals(listOf(PresetKind.PRINTER, PresetKind.MATERIAL, PresetKind.PROCESS), chips.map { it.kind })
        assertEquals(listOf("Ender 3", "PLA", "0.20 Standard"), chips.map { it.label })
    }

    @Test
    fun aMissingOrBlankNameShowsADash() {
        val chips = PhoneLayout.chips(mapOf(PresetKind.PRINTER to preset("p", PresetKind.PRINTER, "  ")))
        assertEquals(listOf(PhoneLayout.UNNAMED, PhoneLayout.UNNAMED, PhoneLayout.UNNAMED), chips.map { it.label })
    }

    @Test
    fun sheetListsOnlyTheGivenProfilesWithTheActiveOneSelected() {
        val pla = preset("builtin-material", PresetKind.MATERIAL, "PLA", builtIn = true)
        val petg = preset("b", PresetKind.MATERIAL, "PETG", origin = "Library")
        val mine = preset("c", PresetKind.MATERIAL, "Mine")
        val options = PhoneLayout.sheetOptions(listOf(pla, petg, mine), "b")
        assertEquals(listOf("builtin-material", "b", "c"), options.map { it.profileId })
        assertEquals(listOf("PLA", "PETG", "Mine"), options.map { it.title })
        assertEquals(listOf(false, true, false), options.map { it.selected })
        assertEquals(listOf(PhoneLayout.BUILT_IN, "Library", null), options.map { it.subtitle })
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
        // A model that the engine still reads (a STEP file being made into a mesh) cannot be sliced yet; another can be opened.
        assertFalse(PhoneLayout.pinnedAction(Destination.SLICE, Phase.Ready, hasModel = true, uploading = false, reading = true)!!.enabled)
        assertTrue(PhoneLayout.pinnedAction(Destination.SLICE, Phase.Ready, hasModel = true, uploading = false, reading = false)!!.enabled)
        assertTrue(PhoneLayout.pinnedAction(Destination.PREPARE, Phase.Ready, hasModel = true, uploading = false, reading = true)!!.enabled)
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

    @Test
    fun statusKeyChangesWhenASliceStartsFinishesOrFails() {
        assertNull(PhoneLayout.statusKey(Phase.Ready))
        assertNull(PhoneLayout.statusKey(Phase.NoModel))
        assertEquals(PhoneLayout.statusKey(Phase.Slicing(5, "a")), PhoneLayout.statusKey(Phase.Slicing(80, "b")))
        assertTrue(PhoneLayout.statusKey(sliced) != PhoneLayout.statusKey(Phase.Slicing(0, "")))
        assertTrue(PhoneLayout.statusKey(Phase.Failed("x")) != null)
        assertTrue(PhoneLayout.statusKey(Phase.Importing) != null)
    }
}
