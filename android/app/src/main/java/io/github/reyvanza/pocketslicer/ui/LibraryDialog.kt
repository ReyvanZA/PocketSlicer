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
import io.github.reyvanza.pocketslicer.profile.ProfileLibrary

/**
 * The ready-made printers and materials. Choosing one (or both) and tapping Add makes a new
 * saved profile from the active one with those put on top; "Keep" leaves that part as it is.
 */
@Composable
fun LibraryDialog(activeName: String, onAdd: (printerId: String?, materialId: String?) -> Unit, onDismiss: () -> Unit) {
    var printer by rememberSaveable { mutableStateOf<String?>(null) }
    var material by rememberSaveable { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.library_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.library_hint, activeName), style = MaterialTheme.typography.bodySmall)
                Section(R.string.chip_printer, "printer", ProfileLibrary.printers, printer) { printer = it }
                Section(R.string.chip_material, "material", ProfileLibrary.materials, material) { material = it }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onAdd(printer, material) },
                enabled = printer != null || material != null,
                modifier = Modifier.testTag("libraryAdd"),
            ) { Text(stringResource(R.string.library_add)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Section(title: Int, tag: String, items: List<ProfileLibrary.Item>, chosen: String?, onChoose: (String?) -> Unit) {
    Text(stringResource(title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
    Choice("library:$tag:keep", stringResource(R.string.library_keep), null, chosen == null) { onChoose(null) }
    for (item in items) Choice("library:$tag:${item.id}", item.name, item.summary, chosen == item.id) { onChoose(item.id) }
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
