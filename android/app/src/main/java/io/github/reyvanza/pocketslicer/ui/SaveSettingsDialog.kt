package io.github.reyvanza.pocketslicer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.profile.Preset
import io.github.reyvanza.pocketslicer.profile.PresetEdits
import io.github.reyvanza.pocketslicer.profile.PresetKind
import io.github.reyvanza.pocketslicer.profile.PresetStore

@Composable
fun SaveSettingsDialog(
    changes: Map<String, String>,
    active: Map<PresetKind, Preset>,
    onSave: (newNames: Map<PresetKind, String>?) -> Unit,
    onDismiss: () -> Unit,
) {
    val groups = PresetEdits.byKind(changes)
    val kinds = PresetKind.entries.filter { it in groups }
    val canOverwrite = kinds.none { active.getValue(it).builtIn }
    var asNew by rememberSaveable { mutableStateOf(!canOverwrite) }
    var names by rememberSaveable {
        mutableStateOf(kinds.associate { it.name to PresetStore.capName(active.getValue(it).name, PresetStore.MAX_NAME - 7) + " (copy)" })
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (asNew) R.string.save_as_title else R.string.save_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (kind in kinds) {
                    val n = groups.getValue(kind).size
                    val what = stringResource(chipTitle(kind))
                    if (asNew) {
                        OutlinedTextField(
                            value = names[kind.name].orEmpty(),
                            onValueChange = { v -> names = names + (kind.name to InputRules.name(v, names[kind.name].orEmpty())) },
                            singleLine = true,
                            label = { Text(pluralStringResource(R.plurals.save_new_name, n, what, n)) },
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                            modifier = Modifier.fillMaxWidth().testTag("saveName:${kind.name}"),
                        )
                    } else {
                        Text(pluralStringResource(R.plurals.save_into, n, n, what, active.getValue(kind).name))
                    }
                }
                if (!canOverwrite) {
                    Text(stringResource(R.string.save_builtin_hint), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(if (asNew) kinds.associateWith { names[it.name].orEmpty().trim() } else null) },
                enabled = !asNew || kinds.all { names[it.name].orEmpty().isNotBlank() },
                modifier = Modifier.testTag("saveConfirm"),
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            if (!asNew) {
                TextButton(onClick = { asNew = true }, modifier = Modifier.testTag("saveAsNew")) { Text(stringResource(R.string.save_as_new)) }
            } else if (canOverwrite) {
                TextButton(onClick = { asNew = false }) { Text(stringResource(R.string.save_overwrite)) }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}
