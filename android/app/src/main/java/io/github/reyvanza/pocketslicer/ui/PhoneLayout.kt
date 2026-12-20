package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.profile.StoredProfile

enum class ChipKind { PRINTER, MATERIAL, PROCESS }

data class ProfileChip(val kind: ChipKind, val label: String)

data class SheetOption(val profileId: String, val title: String, val subtitle: String?, val selected: Boolean)

object PhoneLayout {
    const val UNNAMED = "-"

    private fun part(kind: ChipKind, p: StoredProfile): String = when (kind) {
        ChipKind.PRINTER -> p.info.printerName
        ChipKind.MATERIAL -> p.info.filamentName
        ChipKind.PROCESS -> p.info.processName
    }.trim()

    fun chips(active: StoredProfile): List<ProfileChip> =
        ChipKind.entries.map { ProfileChip(it, part(it, active).ifEmpty { UNNAMED }) }

    fun sheetOptions(kind: ChipKind, profiles: List<StoredProfile>, activeId: String): List<SheetOption> =
        profiles.map { p ->
            val title = part(kind, p).ifEmpty { p.name }
            SheetOption(p.id, title, p.name.takeIf { it != title }, selected = p.id == activeId)
        }

    enum class Pinned { OPEN_MODEL, SLICE, SEND_TO_PRINTER }

    data class PinnedAction(val kind: Pinned, val enabled: Boolean)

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

    fun chipsEnabled(phase: Phase, uploading: Boolean, profilesBusy: Boolean): Boolean =
        !(phase is Phase.Importing || phase is Phase.Slicing) && !uploading && !profilesBusy
}
