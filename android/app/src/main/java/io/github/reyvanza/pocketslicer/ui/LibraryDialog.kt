package io.github.reyvanza.pocketslicer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.profile.PresetKind
import io.github.reyvanza.pocketslicer.profile.ProfileLibrary

@Composable
fun LibraryDialog(kind: PresetKind, baseName: String, onAdd: (itemId: String) -> Unit, onDismiss: () -> Unit) {
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val tag = kind.name.lowercase()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (kind == PresetKind.PRINTER) R.string.library_title_printer else R.string.library_title_material)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.library_hint, baseName), style = MaterialTheme.typography.bodySmall)
                for (item in ProfileLibrary.items(kind)) {
                    Choice("library:$tag:${item.id}", item.name, item.summary, chosen == item.id) { chosen = item.id }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { chosen?.let(onAdd) },
                enabled = chosen != null,
                modifier = Modifier.testTag("libraryAdd"),
            ) { Text(stringResource(R.string.library_add)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Choice(tag: String, title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.RadioButton, onClick = onClick).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp)) {
            Text(title)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}
