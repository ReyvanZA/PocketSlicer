package io.github.reyvanza.pocketslicer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.reyvanza.pocketslicer.R
import java.util.Locale

// The settings of one object, which go over the profile for that object and all of its copies.
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ObjectEditDialog(
    name: String,
    basics: ProfileBasics,
    start: ObjectEdits.Values,
    onApply: (ObjectEdits.Values) -> Unit,
    onDismiss: () -> Unit,
) {
    var values by remember { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.object_edit_title, name)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()).testTag("objectEditDialog"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.object_edit_help), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.setting_layer_height), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val heights = (QuickSettings.layerChoices(basics) + start.layerHeight).sorted()
                        .fold(mutableListOf<Double>()) { acc, v -> if (acc.isEmpty() || !QuickSettings.same(acc.last(), v)) acc += v; acc }
                    for (h in heights) {
                        FilterChip(
                            selected = QuickSettings.same(h, values.layerHeight),
                            onClick = { values = values.copy(layerHeight = h) },
                            label = { Text(QuickSettings.mm(h)) },
                            modifier = Modifier.testTag("objectLayer_${QuickSettings.mm(h)}"),
                        )
                    }
                }
                Text(stringResource(R.string.settings_walls), style = MaterialTheme.typography.labelLarge)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val fewer = stringResource(R.string.settings_fewer_walls)
                    val more = stringResource(R.string.settings_more_walls)
                    OutlinedButton(
                        onClick = { values = values.copy(walls = values.walls - 1) },
                        enabled = values.walls > QuickSettings.MIN_WALLS,
                        modifier = Modifier.semantics { contentDescription = fewer }.testTag("objectWallsDown"),
                    ) { Text("−") }
                    Text(
                        pluralStringResource(R.plurals.walls, values.walls, values.walls),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(min = 64.dp).testTag("objectWalls"),
                    )
                    OutlinedButton(
                        onClick = { values = values.copy(walls = values.walls + 1) },
                        enabled = values.walls < QuickSettings.MAX_WALLS,
                        modifier = Modifier.semantics { contentDescription = more }.testTag("objectWallsUp"),
                    ) { Text("+") }
                }
                Text(stringResource(R.string.object_edit_infill), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (percent in (ObjectEdits.INFILL_CHOICES + start.infill).sorted().distinctBy { Math.round(it * 100) }) {
                        FilterChip(
                            selected = QuickSettings.same(percent, values.infill),
                            onClick = { values = values.copy(infill = percent) },
                            label = { Text(percentText(percent)) },
                            modifier = Modifier.testTag("objectInfill_${percentText(percent)}"),
                        )
                    }
                }
                Text(stringResource(R.string.settings_supports), style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val choices = SupportChoice.entries
                    choices.forEachIndexed { i, choice ->
                        SegmentedButton(
                            selected = values.supports == choice,
                            onClick = { values = values.copy(supports = choice) },
                            shape = SegmentedButtonDefaults.itemShape(i, choices.size),
                            modifier = Modifier.testTag("objectSupport_${choice.name.lowercase(Locale.ROOT)}"),
                        ) { Text(choice.label) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(values) }, enabled = values != start, modifier = Modifier.testTag("objectEditApply")) {
                Text(stringResource(R.string.object_edit_apply))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private fun percentText(percent: Double): String =
    (if (percent == Math.floor(percent)) percent.toInt().toString() else String.format(Locale.ROOT, "%.1f", percent)) + "%"
