package io.github.reyvanza.pocketslicer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.model.CalibrationPrint
import io.github.reyvanza.pocketslicer.model.CalibrationResult
import io.github.reyvanza.pocketslicer.model.CalibrationTest

/** The words of the calibration dialogs that are not sentences of their own. */
object CalibrationText {
    fun title(test: CalibrationTest): Int = when (test) {
        CalibrationTest.TEMPERATURE -> R.string.calibration_temperature
        CalibrationTest.FLOW_RATE_1 -> R.string.calibration_flow_1
        CalibrationTest.FLOW_RATE_2 -> R.string.calibration_flow_2
        CalibrationTest.PRESSURE_ADVANCE -> R.string.calibration_pressure_advance
        CalibrationTest.RETRACTION -> R.string.calibration_retraction
    }

    fun about(test: CalibrationTest): Int = when (test) {
        CalibrationTest.TEMPERATURE -> R.string.calibration_temperature_about
        CalibrationTest.FLOW_RATE_1 -> R.string.calibration_flow_1_about
        CalibrationTest.FLOW_RATE_2 -> R.string.calibration_flow_2_about
        CalibrationTest.PRESSURE_ADVANCE -> R.string.calibration_pressure_advance_about
        CalibrationTest.RETRACTION -> R.string.calibration_retraction_about
    }

    /** How the result is read off the print. */
    fun reading(test: CalibrationTest): Int = when (test) {
        CalibrationTest.TEMPERATURE -> R.string.calibration_result_temperature
        CalibrationTest.FLOW_RATE_1, CalibrationTest.FLOW_RATE_2 -> R.string.calibration_result_flow
        CalibrationTest.PRESSURE_ADVANCE -> R.string.calibration_result_pressure_advance
        CalibrationTest.RETRACTION -> R.string.calibration_result_retraction
    }

    /** A number as typed, with a comma or a point. */
    fun parse(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
}

/**
 * Chooses a calibration print and its range. The range starts with the values OrcaSlicer's dialog
 * has for the active material and printer, which [profileValues] reads.
 */
@Composable
fun CalibrationDialog(
    profileValues: suspend () -> Map<String, String>?,
    onCreate: (CalibrationPrint) -> Unit,
    onDismiss: () -> Unit,
) {
    // What the first ranges are chosen by. Read once and kept over a rotation, so that a range
    // that was typed is not replaced by the first one when the screen is made again.
    var loaded by rememberSaveable { mutableStateOf(false) }
    var filamentType by rememberSaveable { mutableStateOf("") }
    var extruderType by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) {
        if (loaded) return@LaunchedEffect
        val values = profileValues()
        filamentType = values?.get("filament_type")?.substringBefore(',')?.trim('"', ' ').orEmpty()
        extruderType = values?.get("extruder_type")?.substringBefore(',')?.trim('"', ' ').orEmpty()
        loaded = true
    }

    var testName by rememberSaveable { mutableStateOf(CalibrationTest.TEMPERATURE.name) }
    val test = CalibrationTest.valueOf(testName)
    val first = CalibrationPrint.defaults(test, filamentType, extruderType)
    // Another test starts from its own range. The fields take no typing before the profile is read,
    // which is when the range for this material and printer comes.
    var start by rememberSaveable(testName, filamentType, extruderType) { mutableStateOf(CalibrationPrint.number(first.start)) }
    var end by rememberSaveable(testName, filamentType, extruderType) { mutableStateOf(CalibrationPrint.number(first.end)) }
    var step by rememberSaveable(testName, filamentType, extruderType) { mutableStateOf(CalibrationPrint.number(first.step)) }

    val print = if (test.ranged) {
        val a = CalibrationText.parse(start)
        val b = CalibrationText.parse(end)
        val c = CalibrationText.parse(step)
        if (a != null && b != null && c != null) CalibrationPrint(test, a, b, c) else null
    } else {
        CalibrationPrint(test)
    }
    val problem = if (print == null) stringResource(R.string.calibration_enter_numbers) else print.problem()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.calibration_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (choice in CalibrationTest.entries) {
                    Row(
                        Modifier.fillMaxWidth()
                            .selectable(selected = choice == test, role = Role.RadioButton, onClick = { testName = choice.name })
                            .testTag("calibrationTest:${choice.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = choice == test, onClick = null)
                        Text(stringResource(CalibrationText.title(choice)), modifier = Modifier.padding(start = 8.dp))
                    }
                }
                Text(stringResource(CalibrationText.about(test)), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("calibrationAbout"))
                if (test.ranged) {
                    val unit = if (test.unit.isEmpty()) "" else " (${test.unit})"
                    val temperature = test == CalibrationTest.TEMPERATURE
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RangeField(stringResource(R.string.calibration_start) + unit, start, { start = it }, "calibrationStart", loaded, Modifier.weight(1f))
                        RangeField(stringResource(R.string.calibration_end) + unit, end, { end = it }, "calibrationEnd", loaded, Modifier.weight(1f))
                    }
                    if (temperature) {
                        // The tower has a block for every 5 °C: there is no other step to choose.
                        Text(stringResource(R.string.calibration_temperature_step), style = MaterialTheme.typography.bodySmall)
                    } else {
                        RangeField(stringResource(R.string.calibration_step) + unit, step, { step = it }, "calibrationStep", loaded, Modifier.fillMaxWidth())
                    }
                }
                if (problem != null) {
                    Text(problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("calibrationProblem"))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { print?.let(onCreate) },
                enabled = loaded && print != null && problem == null,
                modifier = Modifier.testTag("calibrationCreate"),
            ) { Text(stringResource(R.string.calibration_create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun RangeField(label: String, value: String, onChange: (String) -> Unit, tag: String, enabled: Boolean, modifier: Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(InputRules.scale(it, value)) },
        label = { Text(label) },
        enabled = enabled,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
        modifier = modifier.testTag(tag),
    )
}

/**
 * Takes the result that was read off a calibration print and shows what it changes in the active
 * profiles, old value and new. [onSave] gets the settings to save; nothing is saved here.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalibrationResultDialog(
    print: CalibrationPrint,
    profileValues: suspend () -> Map<String, String>?,
    onSave: (Map<String, String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var loaded by remember { mutableStateOf(false) }
    var values by remember { mutableStateOf<Map<String, String>?>(null) }
    LaunchedEffect(Unit) {
        values = profileValues()
        loaded = true
    }
    val test = print.test
    val tiles = CalibrationResult.tiles(test)
    var text by rememberSaveable { mutableStateOf("") }
    val value = CalibrationText.parse(text)
    val problem = if (text.isBlank()) null else CalibrationResult.problem(test, value)
    val changes = if (value != null && problem == null) values?.let { CalibrationResult.changes(test, value, it) }.orEmpty() else emptyList()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.calibration_result_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(CalibrationText.reading(test)), style = MaterialTheme.typography.bodySmall)
                print.range?.let { Text(stringResource(R.string.calibration_printed_range, it), style = MaterialTheme.typography.bodySmall) }
                if (tiles.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (tile in tiles) {
                            FilterChip(
                                selected = value == tile.toDouble(),
                                onClick = { text = tile.toString() },
                                label = { Text(if (tile > 0) "+$tile" else tile.toString()) },
                                modifier = Modifier.testTag("calibrationTile:$tile"),
                            )
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = InputRules.scale(it, text) },
                        label = { Text(stringResource(R.string.calibration_result_value) + if (test.unit.isEmpty()) "" else " (${test.unit})") },
                        singleLine = true,
                        isError = problem != null,
                        supportingText = problem?.let { { Text(it) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth().testTag("calibrationValue"),
                    )
                }
                for (change in changes) {
                    Text(
                        stringResource(R.string.calibration_change, change.label, change.old.ifEmpty { "–" }, change.new),
                        modifier = Modifier.testTag("calibrationChange:${change.key}"),
                    )
                }
                if (loaded && values == null) {
                    Text(stringResource(R.string.calibration_no_profile), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                } else if (changes.isNotEmpty()) {
                    Text(stringResource(R.string.calibration_result_hint), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(CalibrationResult.values(changes)) },
                enabled = changes.isNotEmpty(),
                modifier = Modifier.testTag("calibrationSave"),
            ) { Text(stringResource(R.string.calibration_result_next)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
