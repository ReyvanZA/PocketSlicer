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
import androidx.compose.material3.Button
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
import io.github.reyvanza.pocketslicer.profile.StoredProfile

@Composable
fun ProfilesScreen(controller: ProfilesController, onImport: () -> Unit, onBack: () -> Unit) {
    val state by controller.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            controller.messageShown()
        }
    }
    BackHandler(onBack = onBack)

    var details by remember { mutableStateOf<StoredProfile?>(null) }
    var renaming by remember { mutableStateOf<StoredProfile?>(null) }
    var deleting by remember { mutableStateOf<StoredProfile?>(null) }
    LaunchedEffect(state.justImported) {
        state.justImported?.let {
            details = it
            controller.importReportShown()
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("‹ " + stringResource(R.string.back)) }
                Text(stringResource(R.string.profiles_title), style = MaterialTheme.typography.headlineSmall)
            }
            Text(stringResource(R.string.profiles_import_hint), style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onImport, enabled = !state.busy, modifier = Modifier.testTag("importProfile")) {
                Text(stringResource(R.string.profiles_import))
            }
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())

            for (p in state.profiles) {
                ProfileRow(
                    profile = p,
                    selected = p.id == state.active.id,
                    enabled = !state.busy,
                    onSelect = { controller.select(p.id) },
                    onDetails = { details = p },
                    onRename = { renaming = p },
                    onDuplicate = { controller.duplicate(p.id) },
                    onDelete = { deleting = p },
                )
            }
        }
    }

    details?.let { ProfileDetailsDialog(it) { details = null } }
    renaming?.let { p ->
        RenameDialog(p.name, onDismiss = { renaming = null }) { name ->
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
                TextButton(onClick = { controller.delete(p.id); deleting = null }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun ProfileRow(
    profile: StoredProfile,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    onDetails: () -> Unit,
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
                Text(partsLine(profile), style = MaterialTheme.typography.bodySmall)
                if (profile.unknownKeys.isNotEmpty()) {
                    Text(
                        pluralStringResource(R.plurals.profiles_skipped, profile.unknownKeys.size, profile.unknownKeys.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                if (profile.problems.isNotEmpty()) {
                    Text(
                        pluralStringResource(R.plurals.profiles_problems, profile.problems.size, profile.problems.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            Box {
                TextButton(onClick = { menu = true }, enabled = enabled, modifier = Modifier.testTag("profileMenu:${profile.name}")) {
                    Text("⋮")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.profiles_details)) }, onClick = { menu = false; onDetails() })
                    if (!profile.builtIn) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = { menu = false; onRename() })
                    }
                    DropdownMenuItem(text = { Text(stringResource(R.string.duplicate)) }, onClick = { menu = false; onDuplicate() })
                    if (!profile.builtIn) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = { menu = false; onDelete() })
                    }
                }
            }
        }
    }
}

private fun partsLine(p: StoredProfile) =
    listOf(p.info.printerName, p.info.filamentName, p.info.processName).filter { it.isNotBlank() }.joinToString(" · ")

@Composable
private fun ProfileDetailsDialog(p: StoredProfile, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(p.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(pluralStringResource(R.plurals.profiles_printer, p.info.printerKeys, p.info.printerName.ifBlank { "–" }, p.info.printerKeys))
                Text(pluralStringResource(R.plurals.profiles_filament, p.info.filamentKeys, p.info.filamentName.ifBlank { "–" }, p.info.filamentKeys))
                Text(pluralStringResource(R.plurals.profiles_process, p.info.processKeys, p.info.processName.ifBlank { "–" }, p.info.processKeys))
                if (p.importedFrom.isNotBlank()) Text(stringResource(R.string.profiles_from, p.importedFrom, p.info.source.ifBlank { "?" }))
                if (p.unknownKeys.isNotEmpty()) {
                    Text(stringResource(R.string.profiles_skipped_long), color = MaterialTheme.colorScheme.tertiary)
                    Text(p.unknownKeys.joinToString(", "), style = MaterialTheme.typography.bodySmall)
                }
                if (p.problems.isNotEmpty()) {
                    Text(stringResource(R.string.profiles_problems_long), color = MaterialTheme.colorScheme.error)
                    for (problem in p.problems) Text("• $problem", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rename)) },
        text = { OutlinedTextField(
            value = name,
            onValueChange = { name = InputRules.name(it, name) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        ) },
        confirmButton = { TextButton(onClick = { onRename(name.trim()) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
