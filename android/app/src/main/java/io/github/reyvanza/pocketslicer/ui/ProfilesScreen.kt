package io.github.reyvanza.pocketslicer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.profile.Preset
import io.github.reyvanza.pocketslicer.profile.PresetKind
import io.github.reyvanza.pocketslicer.profile.ProfileLibrary
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab

@Composable
fun ProfilesScreen(controller: ProfilesController, onImport: () -> Unit, onEdit: (String) -> Unit, onBack: () -> Unit) {
    val state by controller.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            controller.messageShown()
        }
    }
    BackHandler(onBack = onBack)

    var renaming by remember { mutableStateOf<Preset?>(null) }
    var deleting by remember { mutableStateOf<Preset?>(null) }
    var library by rememberSaveable { mutableStateOf(false) }
    val kind = state.manageKind

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("‹ " + stringResource(R.string.back)) }
                Text(stringResource(R.string.profiles_title), style = MaterialTheme.typography.headlineSmall)
            }
            PrimaryTabRow(selectedTabIndex = kind.ordinal) {
                for (k in PresetKind.entries) {
                    Tab(
                        selected = k == kind,
                        onClick = { controller.showKind(k) },
                        text = { Text(stringResource(chipTitle(k))) },
                        modifier = Modifier.testTag("profilesTab:${k.name}"),
                    )
                }
            }
            Text(stringResource(kindHint(kind)), style = MaterialTheme.typography.bodySmall)
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())

            for (p in state.presets(kind)) {
                ProfileRow(
                    profile = p,
                    selected = p.id == state.active(kind).id,
                    enabled = !state.busy,
                    onSelect = { controller.select(kind, p.id) },
                    onEdit = { onEdit(p.id) },
                    onRename = { renaming = p },
                    onDuplicate = { controller.duplicate(p.id) },
                    onDelete = { deleting = p },
                )
            }
            if (ProfileLibrary.items(kind).isNotEmpty()) {
                OutlinedButton(onClick = { library = true }, enabled = !state.busy, modifier = Modifier.testTag("profilesLibrary")) {
                    Text(stringResource(R.string.sheet_library))
                }
            }
            Text(stringResource(R.string.profiles_import_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            OutlinedButton(onClick = onImport, enabled = !state.busy, modifier = Modifier.testTag("importProfile")) {
                Text(stringResource(R.string.profiles_import))
            }
        }
    }

    state.report?.let { r -> ImportReportDialog(r, controller::reportShown) }
    if (library) {
        LibraryDialog(
            kind = kind,
            baseName = state.active(kind).name,
            onAdd = { item -> library = false; controller.addFromLibrary(kind, item) },
            onDismiss = { library = false },
        )
    }
    renaming?.let { p ->
        NameDialog(stringResource(R.string.rename), p.name, "renameName", onDismiss = { renaming = null }) { name ->
            controller.rename(p.id, name)
            renaming = null
        }
    }
    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.profiles_delete_title)) },
            text = { Text(p.name, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                TextButton(onClick = { controller.delete(p.id); deleting = null }, modifier = Modifier.testTag("deleteConfirm")) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private fun kindHint(kind: PresetKind): Int = when (kind) {
    PresetKind.PRINTER -> R.string.profiles_hint_printer
    PresetKind.MATERIAL -> R.string.profiles_hint_material
    PresetKind.PROCESS -> R.string.profiles_hint_process
}

@Composable
private fun ProfileRow(
    profile: Preset,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onSelect).testTag("profile:${profile.name}")) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = selected, onClick = onSelect, enabled = enabled)
            Column(Modifier.weight(1f)) {
                Text(profile.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val sub = if (profile.builtIn) PhoneLayout.BUILT_IN else profile.origin
                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = onEdit, enabled = enabled, modifier = Modifier.testTag("profileEdit:${profile.name}")) {
                Text(stringResource(R.string.edit))
            }
            Box {
                TextButton(onClick = { menu = true }, enabled = enabled, modifier = Modifier.testTag("profileMenu:${profile.name}")) {
                    Text("⋮")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.edit)) }, onClick = { menu = false; onEdit() })
                    if (!profile.builtIn) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.rename)) },
                            onClick = { menu = false; onRename() },
                            modifier = Modifier.testTag("menuRename"),
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.duplicate)) },
                        onClick = { menu = false; onDuplicate() },
                        modifier = Modifier.testTag("menuDuplicate"),
                    )
                    if (!profile.builtIn) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.delete)) },
                            onClick = { menu = false; onDelete() },
                            modifier = Modifier.testTag("menuDelete"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportReportDialog(r: ImportReport, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.profiles_imported_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PresetKind.entries.zip(r.names).forEach { (k, name) -> Text("${stringResource(chipTitle(k))}: $name") }
                Text(stringResource(R.string.profiles_from_file, r.source), style = MaterialTheme.typography.bodySmall)
                if (r.unknownKeys.isNotEmpty()) {
                    Text(stringResource(R.string.profiles_skipped_long), color = MaterialTheme.colorScheme.tertiary)
                    Text(r.unknownKeys.joinToString(", "), style = MaterialTheme.typography.bodySmall)
                }
                if (r.problems.isNotEmpty()) {
                    Text(stringResource(R.string.profiles_problems_long), color = MaterialTheme.colorScheme.error)
                    for (problem in r.problems) Text("• $problem", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("reportOk")) { Text(stringResource(R.string.ok)) } },
    )
}
