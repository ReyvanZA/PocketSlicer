package io.github.reyvanza.pocketslicer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.profile.PresetKind
import io.github.reyvanza.pocketslicer.profile.ProfileLibrary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileChipRow(
    profileState: ProfilesState,
    enabled: Boolean,
    onSelect: (PresetKind, String) -> Unit,
    onManage: (PresetKind) -> Unit,
    onEdit: (String) -> Unit,
    onAddFromLibrary: (PresetKind, String) -> Unit,
    sheets: ChipSheets = rememberChipSheets(),
    // On more lines where they do not fit on one, instead of one line that scrolls sideways.
    wrap: Boolean = false,
) {
    var openKind by sheets.open
    var libraryKind by sheets.library
    val kind = openKind?.let { name -> PresetKind.entries.firstOrNull { it.name == name } }
    val chips: @Composable () -> Unit = {
        for (chip in PhoneLayout.chips(profileState.active)) {
            val kindName = stringResource(chipTitle(chip.kind))
            AssistChip(
                onClick = { openKind = chip.kind.name },
                enabled = enabled,
                label = { Text("${chip.label} ▾", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 8.dp)) },
                modifier = Modifier.testTag("chip:${chip.kind.name}").semantics { contentDescription = "$kindName: ${chip.label}" },
            )
        }
    }
    if (wrap) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
    } else {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
    }
    if (kind != null && enabled) {
        val active = profileState.active(kind)
        ModalBottomSheet(onDismissRequest = { openKind = null }) {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(chipTitle(kind)), style = MaterialTheme.typography.titleLarge)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    for (o in PhoneLayout.sheetOptions(profileState.presets(kind), active.id)) {
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(role = Role.RadioButton) {
                                    openKind = null
                                    if (!o.selected) onSelect(kind, o.profileId)
                                }
                                .testTag("sheetOption:${o.profileId}")
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = o.selected, onClick = null)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(o.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                o.subtitle?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                TextButton(onClick = { openKind = null; onEdit(active.id) }, modifier = Modifier.testTag("sheetEdit")) {
                    Text(stringResource(R.string.sheet_edit, active.name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (ProfileLibrary.items(kind).isNotEmpty()) {
                    TextButton(onClick = { openKind = null; libraryKind = kind.name }, modifier = Modifier.testTag("sheetLibrary")) {
                        Text(stringResource(R.string.sheet_library))
                    }
                }
                TextButton(onClick = { openKind = null; onManage(kind) }, modifier = Modifier.testTag("sheetManage")) {
                    Text(stringResource(manageTitle(kind)))
                }
            }
        }
    }
    LaunchedEffect(enabled) { if (!enabled) libraryKind = null }
    val library = libraryKind?.let { name -> PresetKind.entries.firstOrNull { it.name == name } }
    if (library != null && enabled) {
        LibraryDialog(
            kind = library,
            baseName = profileState.active(library).name,
            onAdd = { item -> libraryKind = null; onAddFromLibrary(library, item) },
            onDismiss = { libraryKind = null },
        )
    }
}

fun chipTitle(kind: PresetKind): Int = when (kind) {
    PresetKind.PRINTER -> R.string.chip_printer
    PresetKind.MATERIAL -> R.string.chip_material
    PresetKind.PROCESS -> R.string.chip_process
}

fun manageTitle(kind: PresetKind): Int = when (kind) {
    PresetKind.PRINTER -> R.string.manage_printers
    PresetKind.MATERIAL -> R.string.manage_materials
    PresetKind.PROCESS -> R.string.manage_processes
}

/**
 * Which chip sheet and which library list are open, by the name of their kind. Held by the screen
 * and not by the chip row, so that an open sheet stays open when a rotation moves the row to another pane.
 */
class ChipSheets(val open: androidx.compose.runtime.MutableState<String?>, val library: androidx.compose.runtime.MutableState<String?>)

@Composable
fun rememberChipSheets(): ChipSheets {
    val open = rememberSaveable { mutableStateOf<String?>(null) }
    val library = rememberSaveable { mutableStateOf<String?>(null) }
    return androidx.compose.runtime.remember(open, library) { ChipSheets(open, library) }
}
