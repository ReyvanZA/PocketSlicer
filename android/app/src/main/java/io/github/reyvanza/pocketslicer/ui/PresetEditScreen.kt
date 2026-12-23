package io.github.reyvanza.pocketslicer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalFocusManager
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
import io.github.reyvanza.pocketslicer.profile.PresetStore
import io.github.reyvanza.pocketslicer.text.EngineTexts
import io.github.reyvanza.pocketslicer.text.Texts

@Composable
fun PresetEditScreen(editor: PresetEditController, profiles: ProfilesController, onBack: () -> Unit) {
    val s by editor.state.collectAsStateWithLifecycle()
    val profileState by profiles.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var confirmLeave by remember { mutableStateOf(false) }
    var saveAsOpen by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val leave = {
        editor.close()
        onBack()
    }
    val back = {
        focus.clearFocus()
        if (!profileState.busy) {
            if (editor.state.value.draft.isNotEmpty()) confirmLeave = true else leave()
        }
    }
    BackHandler(onBack = back)
    LaunchedEffect(profileState.message) {
        profileState.message?.let {
            snackbar.showSnackbar(it)
            profiles.messageShown()
        }
    }
    val preset = s.preset
    if (preset == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val busy = s.loading || profileState.busy

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = back) { Text("‹ " + stringResource(R.string.back)) }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(chipTitle(preset.kind)), style = MaterialTheme.typography.labelMedium)
                    Text(
                        preset.name,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("editName"),
                    )
                }
            }
            if (preset.builtIn) {
                Text(stringResource(R.string.edit_builtin_hint), style = MaterialTheme.typography.bodySmall)
            }
            SwitchRow(stringResource(R.string.edit_advanced), s.advanced, editor::showAdvanced, tag = "editAdvanced")
            OutlinedTextField(
                value = s.query,
                onValueChange = { editor.search(InputRules.search(it, s.query)) },
                singleLine = true,
                label = { Text(stringResource(R.string.advanced_search)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().testTag("editSearch"),
            )
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            s.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = editor::retry) { Text(stringResource(R.string.retry)) }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((category, defs) in s.visible()) {
                    item(key = "category:$category") {
                        Text(EngineTexts.of(category), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                    }
                    items(defs, key = { it.key }) { def ->
                        SettingRow(
                            def = def,
                            value = s.value(def),
                            changed = def.key in s.draft,
                            enabled = !busy,
                            onChange = { editor.set(def.key, it) },
                            onReset = { editor.reset(def.key) },
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (s.draft.isNotEmpty()) {
                    Text(
                        pluralStringResource(R.plurals.advanced_changed_count, s.draft.size, s.draft.size),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Text("", Modifier.weight(1f))
                }
                OutlinedButton(
                    onClick = { focus.clearFocus(); saveAsOpen = true },
                    enabled = !busy && s.ready,
                    modifier = Modifier.testTag("editSaveAs"),
                ) {
                    Text(stringResource(R.string.save_as_new))
                }
                Button(
                    onClick = { focus.clearFocus(); editor.save(onBack) },
                    enabled = !busy && s.ready && !preset.builtIn && s.draft.isNotEmpty(),
                    modifier = Modifier.testTag("editSave"),
                ) { Text(stringResource(R.string.save)) }
            }
        }
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.edit_discard_title)) },
            confirmButton = {
                TextButton(
                    onClick = { confirmLeave = false; leave() },
                    enabled = !profileState.busy,
                    modifier = Modifier.testTag("editDiscard"),
                ) {
                    Text(stringResource(R.string.edit_discard))
                }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (saveAsOpen) {
        NameDialog(
            title = stringResource(R.string.save_as_new),
            initial = PresetStore.copyName(preset.name),
            tag = "saveAsName",
            onDismiss = { saveAsOpen = false },
        ) { name ->
            saveAsOpen = false
            editor.saveAs(name, onBack)
        }
    }
}

@Composable
fun NameDialog(title: String, initial: String, tag: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = InputRules.name(it, name) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Text,
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.testTag(tag),
            )
        },
        confirmButton = {
            TextButton(onClick = { onDone(name.trim()) }, enabled = name.isNotBlank(), modifier = Modifier.testTag("$tag:ok")) {
                Text(stringResource(R.string.ok))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
