package io.github.reyvanza.pocketslicer.ui

import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.profile.Preset
import io.github.reyvanza.pocketslicer.profile.PresetKind
import io.github.reyvanza.pocketslicer.text.Texts

data class ProfileChip(val kind: PresetKind, val label: String)

data class SheetOption(val profileId: String, val title: String, val subtitle: String?, val selected: Boolean)

object PhoneLayout {
    const val UNNAMED = "-"

    fun chips(active: Map<PresetKind, Preset>): List<ProfileChip> =
        PresetKind.entries.map { ProfileChip(it, active[it]?.name?.trim().orEmpty().ifEmpty { UNNAMED }) }

    fun sheetOptions(presets: List<Preset>, activeId: String): List<SheetOption> =
        presets.map { p -> SheetOption(p.id, p.name, if (p.builtIn) BUILT_IN else p.origin.ifBlank { null }, selected = p.id == activeId) }

    val BUILT_IN get() = Texts.of(R.string.profile_built_in)

    enum class Pinned { OPEN_MODEL, SLICE, SEND_TO_PRINTER }

    data class PinnedAction(val kind: Pinned, val enabled: Boolean)

    /** `reading`: the engine still reads the model (a STEP file is made into a mesh), so it cannot be sliced yet. */
    fun pinnedAction(destination: Destination, phase: Phase, hasModel: Boolean, uploading: Boolean, reading: Boolean = false): PinnedAction? {
        val busy = phase is Phase.Importing || phase is Phase.Slicing
        return when (destination) {
            Destination.PREPARE -> PinnedAction(Pinned.OPEN_MODEL, !busy && !uploading)
            Destination.SLICE ->
                if (phase is Phase.Sliced) PinnedAction(Pinned.SEND_TO_PRINTER, true)
                else PinnedAction(Pinned.SLICE, !busy && !uploading && hasModel && !reading)
            Destination.PRINT -> null
        }
    }

    /** Slice progress/result sits at the top of the Slice tab; scroll there when it appears. */
    fun statusKey(phase: Phase): String? = when (phase) {
        Phase.NoModel, Phase.Ready -> null
        else -> phase::class.simpleName
    }

    fun chipsEnabled(phase: Phase, uploading: Boolean, profilesBusy: Boolean): Boolean =
        !(phase is Phase.Importing || phase is Phase.Slicing) && !uploading && !profilesBusy
}
