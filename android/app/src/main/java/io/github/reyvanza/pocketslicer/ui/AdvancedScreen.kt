package io.github.reyvanza.pocketslicer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.profile.PresetEdits
import io.github.reyvanza.pocketslicer.engine.SettingDef
import io.github.reyvanza.pocketslicer.text.EngineTexts

@Composable
fun AdvancedScreen(advanced: AdvancedSettingsController, controller: SliceController, onBack: () -> Unit) {
    val list by advanced.state.collectAsStateWithLifecycle()
    val ui by controller.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { advanced.load() }
    BackHandler(onBack = onBack)
    val busy = ui.phase is Phase.Importing || ui.phase is Phase.Slicing
    val changes = ui.advanced

    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("‹ " + stringResource(R.string.back)) }
                Text(stringResource(R.string.advanced_title), style = MaterialTheme.typography.headlineSmall)
            }
            OutlinedTextField(
                value = list.query,
                onValueChange = { advanced.search(InputRules.search(it, list.query)) },
                singleLine = true,
                label = { Text(stringResource(R.string.advanced_search)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().testTag("settingsSearch"),
            )
            SwitchRow(stringResource(R.string.advanced_show_all), list.showAll, advanced::showAll)
            if (changes.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        pluralStringResource(R.plurals.advanced_changed_count, changes.size, changes.size),
                        modifier = Modifier.weight(1f),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    OutlinedButton(onClick = controller::resetAdvanced, enabled = !busy) { Text(stringResource(R.string.advanced_reset_all)) }
                }
            }
            if (list.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            list.error?.let {
                Text(ErrorText.clean(it), color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = advanced::load) { Text(stringResource(R.string.retry)) }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((category, defs) in list.visible(changes.keys)) {
                    item(key = "category:$category") {
                        Text(EngineTexts.of(category), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                    }
                    items(defs, key = { "${it.part}:${it.key}" }) { def ->
                        val imported = list.values[def.key].orEmpty()
                        SettingRow(
                            def = def,
                            value = changes[def.key] ?: imported,
                            changed = def.key in changes,
                            enabled = !busy,
                            onChange = { controller.setAdvanced(def.key, it, imported) },
                            onReset = { controller.setAdvanced(def.key, null) },
                        )
                    }
                }
            }
            Text(stringResource(R.string.credit), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 8.dp))
        }
    }
}

@Composable
internal fun SettingRow(
    def: SettingDef,
    value: String,
    changed: Boolean,
    enabled: Boolean,
    onChange: (String) -> Unit,
    onReset: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val tint = if (changed) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
    Column(Modifier.fillMaxWidth().background(tint).padding(8.dp).testTag("setting:${def.key}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable { expanded = !expanded }) {
                Text(EngineTexts.of(def.label) + if (def.unit.isNotEmpty()) " (${EngineTexts.of(def.unit)})" else "", style = MaterialTheme.typography.bodyMedium)
                if (def.tooltip.isNotEmpty()) {
                    Text(
                        EngineTexts.of(def.tooltip),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (expanded) Int.MAX_VALUE else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (def.type != PresetEdits.GCODE) Box(Modifier.padding(start = 8.dp)) { SettingEditor(def, value, enabled, onChange) }
        }
        if (def.type == PresetEdits.GCODE) GcodeEditor(def, value, enabled, onChange)
        if (changed) {
            TextButton(onClick = onReset, enabled = enabled, modifier = Modifier.testTag("reset:${def.key}")) {
                Text(stringResource(R.string.advanced_reset))
            }
        }
    }
}

@Composable
private fun GcodeEditor(def: SettingDef, value: String, enabled: Boolean, onChange: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    var editing by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it.take(GCODE_MAX_CHARS) },
        enabled = enabled,
        minLines = 3,
        maxLines = 12,
        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).testTag("gcode:${def.key}").onFocusChanged { f ->
            if (f.isFocused) {
                editing = true
            } else if (editing) {
                editing = false
                if (text != value) onChange(text)
            }
        },
    )
}

private const val GCODE_MAX_CHARS = 20_000

@Composable
private fun SettingEditor(def: SettingDef, value: String, enabled: Boolean, onChange: (String) -> Unit) {
    val shown = SettingValues.first(def, value)
    when (def.type) {
        "bool" -> Switch(checked = shown == "1", onCheckedChange = { onChange(if (it) "1" else "0") }, enabled = enabled)
        "enum" -> {
            var open by remember { mutableStateOf(false) }
            val index = def.enumValues.indexOf(shown)
            Box {
                OutlinedButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.width(160.dp)) {
                    Text(def.enumLabels.getOrNull(index)?.let(EngineTexts::of) ?: shown, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    def.enumValues.forEachIndexed { i, v ->
                        DropdownMenuItem(text = { Text(def.enumLabels.getOrNull(i)?.let(EngineTexts::of) ?: v) }, onClick = {
                            open = false
                            onChange(v)
                        })
                    }
                }
            }
        }
        else -> {
            var text by remember(shown) { mutableStateOf(shown) }
            var editing by remember { mutableStateOf(false) }
            val focus = LocalFocusManager.current
            val error = SettingValues.check(def, text)
            OutlinedTextField(
                value = text,
                onValueChange = { text = InputRules.setting(def, it, text) },
                enabled = enabled,
                singleLine = true,
                isError = error != null,
                supportingText = error?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(
                    keyboardType = InputRules.keyboard(def),
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                modifier = Modifier.width(160.dp).onFocusChanged { f ->
                    if (f.isFocused) {
                        editing = true
                    } else if (editing) {
                        editing = false
                        if (SettingValues.check(def, text) == null && text != shown) onChange(SettingValues.normalized(def, text)) else text = shown
                    }
                },
            )
        }
    }
}
