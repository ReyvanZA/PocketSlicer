package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.profile.StoredProfile

/** The three profile chips on Slice. A saved profile is one printer, filament and process together. */
enum class ChipKind { PRINTER, MATERIAL, PROCESS }

/** One chip: what it is and the name it shows for the active profile. */
data class ProfileChip(val kind: ChipKind, val label: String)

/** One row of a chip's bottom sheet: a saved profile, named by this chip's part of it. */
data class SheetOption(val profileId: String, val title: String, val subtitle: String?, val selected: Boolean)

object PhoneLayout {
    /** Shown when a profile does not name that part. */
    const val UNNAMED = "-"

    private fun part(kind: ChipKind, p: StoredProfile): String = when (kind) {
        ChipKind.PRINTER -> p.info.printerName
        ChipKind.MATERIAL -> p.info.filamentName
        ChipKind.PROCESS -> p.info.processName
    }.trim()

    fun chips(active: StoredProfile): List<ProfileChip> =
        ChipKind.entries.map { ProfileChip(it, part(it, active).ifEmpty { UNNAMED }) }

    /**
     * The sheet for [kind]: every saved profile, in list order, titled by that part and with the
     * profile's own name beneath when the two differ. Picking a row makes that whole profile active.
     */
    fun sheetOptions(kind: ChipKind, profiles: List<StoredProfile>, activeId: String): List<SheetOption> =
        profiles.map { p ->
            val title = part(kind, p).ifEmpty { p.name }
            SheetOption(p.id, title, p.name.takeIf { it != title }, selected = p.id == activeId)
        }

    /** What the pinned button above the bottom bar does. */
    enum class Pinned { OPEN_MODEL, SLICE, SEND_TO_PRINTER }

    data class PinnedAction(val kind: Pinned, val enabled: Boolean)

    /**
     * Prepare pins Open model. Slice pins Slice, which becomes Send to printer once there is
     * G-code. Print has no pinned button (its own controls are the action).
     */
    fun pinnedAction(destination: Destination, phase: Phase, hasModel: Boolean, uploading: Boolean): PinnedAction? {
        val busy = phase is Phase.Importing || phase is Phase.Slicing
        return when (destination) {
            Destination.PREPARE -> PinnedAction(Pinned.OPEN_MODEL, !busy && !uploading)
            Destination.SLICE ->
                if (phase is Phase.Sliced) PinnedAction(Pinned.SEND_TO_PRINTER, true)
                else PinnedAction(Pinned.SLICE, !busy && !uploading && hasModel)
            Destination.PRINT -> null
        }
    }

    /** Chips and the library link are locked while a slice, import or upload would be disturbed. */
    fun chipsEnabled(phase: Phase, uploading: Boolean, profilesBusy: Boolean): Boolean =
        !(phase is Phase.Importing || phase is Phase.Slicing) && !uploading && !profilesBusy
}
