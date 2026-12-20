package io.github.reyvanza.pocketslicer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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

/**
 * Printer, material and process chips for the active profile. A chip opens a bottom sheet with a
 * radio list of the saved profiles and a link to the Profiles screen. A profile is one printer,
 * material and process together, so choosing in any sheet switches the whole profile.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileChipRow(
    profileState: ProfilesState,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    onManage: () -> Unit,
    onAddFromLibrary: (printerId: String?, materialId: String?) -> Unit,
) {
    // Saved as a name so it survives rotation; null is closed.
    var openKind by rememberSaveable { mutableStateOf<String?>(null) }
    var libraryOpen by rememberSaveable { mutableStateOf(false) }
    val kind = openKind?.let { name -> ChipKind.entries.firstOrNull { it.name == name } }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
    if (kind != null && enabled) {
        ModalBottomSheet(onDismissRequest = { openKind = null }) {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(chipTitle(kind)), style = MaterialTheme.typography.titleLarge)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    for (o in PhoneLayout.sheetOptions(kind, profileState.profiles, profileState.active.id)) {
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(role = Role.RadioButton) {
                                    openKind = null
                                    if (!o.selected) onSelect(o.profileId)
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
                TextButton(onClick = { openKind = null; libraryOpen = true }, modifier = Modifier.testTag("sheetLibrary")) {
                    Text(stringResource(R.string.sheet_library))
                }
                TextButton(onClick = { openKind = null; onManage() }, modifier = Modifier.testTag("sheetManage")) {
                    Text(stringResource(R.string.sheet_manage))
                }
            }
        }
    }
    // A slice or upload that starts closes the dialog for good; it does not come back when that ends.
    LaunchedEffect(enabled) { if (!enabled) libraryOpen = false }
    if (libraryOpen && enabled) {
        LibraryDialog(
            activeName = profileState.active.name,
            onAdd = { printer, material -> libraryOpen = false; onAddFromLibrary(printer, material) },
            onDismiss = { libraryOpen = false },
        )
    }
}

private fun chipTitle(kind: ChipKind): Int = when (kind) {
    ChipKind.PRINTER -> R.string.chip_printer
    ChipKind.MATERIAL -> R.string.chip_material
    ChipKind.PROCESS -> R.string.chip_process
}
