package io.github.reyvanza.pocketslicer.ui

import android.app.ActivityManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.engine.ModelEdit
import io.github.reyvanza.pocketslicer.engine.ObjectSetting
import io.github.reyvanza.pocketslicer.engine.ObjectSummary
import io.github.reyvanza.pocketslicer.engine.PlateInfo
import io.github.reyvanza.pocketslicer.model.ModelFiles
import io.github.reyvanza.pocketslicer.model.ModelType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun ModelDetails(
    state: UiState,
    enabled: Boolean,
    onSelectPlate: (Int) -> Unit,
    onCenterOnBed: (Boolean) -> Unit,
    onUseProjectSettings: () -> Unit,
    onLayFlat: (Boolean) -> Unit = {},
    onScale: (Double) -> Unit = {},
    onScaleBy: (Double) -> Unit = {},
    onScaleToFit: () -> Unit = {},
    onUseObjectSettings: (Boolean) -> Unit = {},
    onCalibrationResult: () -> Unit = {},
    onObjectEdits: (List<ModelEdit>) -> Unit = {},
) {
    val model = state.model ?: return
    val inspection = state.inspection
    if (inspection == null) {
        if (state.inspecting) Text(stringResource(R.string.inspecting), style = MaterialTheme.typography.bodySmall)
        return
    }
    val plates = inspection.info.plates
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.inner)) {
        if (plates.size > 1) {
            Text(stringResource(R.string.plates_title), style = MaterialTheme.typography.titleSmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (plate in plates) {
                    PlateChoice(
                        plate = plate,
                        thumbnail = if (model.type == ModelType.THREE_MF) thumbnail(model.file, plate.index) else null,
                        selected = plate.index == state.plate,
                        enabled = enabled,
                        onClick = { onSelectPlate(plate.index) },
                    )
                }
            }
        }
        val basics = (state.profile as? ProfileState.Loaded)?.basics
        var editing by rememberSaveable { mutableStateOf<Int?>(null) }
        val editedObjects = remember(state.edits) { ObjectEdits.edited(state.edits) }
        inspection.info.objects.forEachIndexed { place, o ->
            ObjectLine(
                o,
                edited = place in editedObjects,
                onEdit = if (basics != null && model.calibration == null && enabled) ({ editing = place }) else null,
            )
        }
        val target = editing?.let { place -> inspection.info.objects.getOrNull(place)?.let { place to it } }
        if (target != null && basics != null) {
            val (place, o) = target
            val start = remember(place) {
                ObjectEdits.current(
                    basics, state.settings, if (state.useObjectSettings) state.objectSettings else emptyList(),
                    inspection.info.objects, place, state.edits,
                )
            }
            ObjectEditDialog(
                name = o.name,
                basics = basics,
                start = start,
                onApply = { chosen ->
                    editing = null
                    onObjectEdits(ObjectEdits.changes(place, start, chosen))
                },
                onDismiss = { editing = null },
            )
        }
        val totalRam = totalMemory()
        if (LargeModel.isLarge(inspection.info.objects, totalRam)) {
            Text(
                stringResource(R.string.large_model, LargeModel.count(LargeModel.triangles(inspection.info.objects))),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.testTag("largeModel"),
            )
        }
        val calibration = model.calibration
        if (calibration != null) {
            // A calibration print is as large as its range and stands as it must: no scale, no lay flat.
            Text(
                calibration.range?.let { stringResource(R.string.calibration_range, it) } ?: stringResource(R.string.calibration_tiles),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("calibrationRange"),
            )
            OutlinedButton(onClick = onCalibrationResult, enabled = enabled, modifier = Modifier.testTag("calibrationResult")) {
                Text(stringResource(R.string.calibration_result_open))
            }
        } else {
            SizeHint(inspection.info.objects)
            SizeTools(state, enabled, onScale, onScaleBy, onScaleToFit)
            SwitchRow(stringResource(R.string.lay_flat), state.layFlat, onLayFlat, enabled, tag = "layFlat")
        }
        SwitchRow(stringResource(R.string.center_on_bed), state.centerOnBed, onCenterOnBed, enabled, tag = "centerOnBed")
        if (inspection.hasEmbeddedProfile) {
            OutlinedButton(onClick = onUseProjectSettings, enabled = enabled, modifier = Modifier.testTag("useProjectSettings")) {
                Text(stringResource(R.string.use_project_settings))
            }
        }
        if (inspection.objectSettings.isNotEmpty()) {
            OwnSettings(state.objectSettings, state.useObjectSettings, enabled, onUseObjectSettings)
        }
    }
}

// The switch for the settings that the project's objects carry themselves, and a list that shows them.
@Composable
private fun OwnSettings(settings: List<ObjectSetting>, use: Boolean, enabled: Boolean, onUse: (Boolean) -> Unit) {
    var shown by rememberSaveable { mutableStateOf(false) }
    val groups = ObjectSettings.groups(settings)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SwitchRow(stringResource(R.string.use_object_settings), use, onUse, enabled, tag = "useObjectSettings")
        Text(
            when {
                settings.isEmpty() -> stringResource(R.string.object_settings_none_on_plate)
                use -> pluralStringResource(R.plurals.object_settings_used, settings.size, settings.size)
                else -> pluralStringResource(R.plurals.object_settings_ignored, settings.size, settings.size)
            },
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("objectSettingsNote"),
        )
        if (settings.isNotEmpty()) {
            TextButton(onClick = { shown = !shown }, modifier = Modifier.testTag("showObjectSettings")) {
                Text(stringResource(if (shown) R.string.object_settings_hide else R.string.object_settings_show))
            }
        }
        if (shown) {
            Column(Modifier.fillMaxWidth().testTag("objectSettings"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (group in groups) {
                    Text(group.objectName, style = MaterialTheme.typography.bodyMedium)
                    for (line in group.lines) {
                        val where = when (line.scope) {
                            ObjectSetting.PART -> stringResource(R.string.object_settings_part, line.name)
                            ObjectSetting.MODIFIER -> stringResource(R.string.object_settings_modifier, line.name)
                            ObjectSetting.HEIGHT_RANGE -> ObjectSettings.rangeEnds(line.name)
                                ?.let { (from, to) -> stringResource(R.string.object_settings_range, from, to) }
                                ?: line.name
                            else -> stringResource(R.string.object_settings_whole)
                        }
                        Text(
                            stringResource(R.string.object_settings_line, where, ObjectSettings.words(line.key), line.value),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlateChoice(plate: PlateInfo, thumbnail: ImageBitmap?, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
    OutlinedCard(
        onClick = onClick,
        enabled = enabled,
        border = border ?: androidx.compose.material3.CardDefaults.outlinedCardBorder(enabled),
        modifier = Modifier.width(112.dp).testTag("plate${plate.index + 1}").semantics {
            this.selected = selected
            role = Role.RadioButton
        },
    ) {
        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(80.dp), contentAlignment = Alignment.Center) {
                if (thumbnail != null) Image(thumbnail, contentDescription = null, modifier = Modifier.size(80.dp))
            }
            Text(
                plate.name.ifEmpty { stringResource(R.string.plate_name, plate.index + 1) },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
            )
            Text(pluralStringResource(R.plurals.plate_objects, plate.objectCount, plate.objectCount), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ObjectLine(o: ObjectSummary, edited: Boolean = false, onEdit: (() -> Unit)? = null) {
    val details = buildList {
        add(Format.dimensions(o.sizeX, o.sizeY, o.sizeZ))
        if (o.parts > 1) add(pluralStringResource(R.plurals.object_parts, o.parts, o.parts))
        if (o.negativeVolumes > 0) add(pluralStringResource(R.plurals.object_negative, o.negativeVolumes, o.negativeVolumes))
        if (o.instances > 1) add(pluralStringResource(R.plurals.object_copies, o.instances, o.instances))
        add(stringResource(if (o.fits) R.string.object_fits else R.string.object_too_big))
    }
    Row(Modifier.fillMaxWidth().testTag("object"), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(o.name, style = MaterialTheme.typography.bodyMedium)
            Text(
                details.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = if (o.fits) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
            if (edited) Text(stringResource(R.string.object_edit_changed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        if (onEdit != null) {
            TextButton(onClick = onEdit, modifier = Modifier.testTag("editObject")) { Text(stringResource(R.string.object_edit_button)) }
        }
    }
}

@Composable
private fun totalMemory(): Long {
    val context = LocalContext.current
    return remember(context) {
        val am = context.getSystemService(ActivityManager::class.java) ?: return@remember 0L
        ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
    }
}

@Composable
private fun thumbnail(file: java.io.File, plateIndex: Int): ImageBitmap? {
    val bitmap by produceState<ImageBitmap?>(null, file, plateIndex) {
        value = withContext(Dispatchers.IO) {
            ModelFiles.plateThumbnail(file, plateIndex)?.let { bytes ->
                SafeBitmap.decode(bytes)?.asImageBitmap()
            }
        }
    }
    return bitmap
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SizeTools(
    state: UiState,
    enabled: Boolean,
    onScale: (Double) -> Unit,
    onScaleBy: (Double) -> Unit,
    onScaleToFit: () -> Unit,
) {
    val fit = state.inspection?.info?.fitScale ?: 0.0
    var text by remember(state.scale) { mutableStateOf(Format.percent(state.scale)) }
    var editing by remember { mutableStateOf(false) }
    var rejected by remember(state.scale) { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.scale), modifier = Modifier.weight(1f))
        OutlinedTextField(
            value = text,
            onValueChange = { text = InputRules.scale(it, text) },
            enabled = enabled,
            singleLine = true,
            suffix = { Text("%") },
            isError = Format.parsePercent(text) == null || rejected != null,
            supportingText = (Format.scaleProblem(text) ?: rejected)?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier.width(140.dp).testTag("scale").onFocusChanged { f ->
                if (f.isFocused) {
                    editing = true
                    rejected = null
                } else if (editing) {
                    editing = false
                    val typed = Format.parsePercent(text)
                    rejected = Format.scaleProblem(text)
                    if (typed != null) onScale(typed)
                    text = Format.percent(typed ?: state.scale)
                }
            },
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AssistChip(onClick = { onScaleBy(25.4) }, enabled = enabled, label = { Text(stringResource(R.string.scale_inches)) },
            modifier = Modifier.testTag("scaleInches"))
        AssistChip(onClick = { onScaleBy(10.0) }, enabled = enabled, label = { Text(stringResource(R.string.scale_cm)) })
        AssistChip(onClick = { onScaleBy(0.1) }, enabled = enabled, label = { Text(stringResource(R.string.scale_tenth)) })
        AssistChip(
            onClick = onScaleToFit,
            enabled = enabled && !state.inspecting && fit > 0 && kotlin.math.abs(fit - 1) > 0.001,
            label = { Text(stringResource(R.string.scale_to_fit)) },
            modifier = Modifier.testTag("scaleToFit"),
        )
        if (state.scale != 1.0) {
            AssistChip(onClick = { onScale(1.0) }, enabled = enabled, label = { Text(stringResource(R.string.scale_reset)) })
        }
    }
}

@Composable
private fun SizeHint(objects: List<ObjectSummary>) {
    val hint = when {
        objects.isEmpty() -> null
        objects.any { !it.fits } -> R.string.hint_too_big
        objects.all { maxOf(it.sizeX, it.sizeY, it.sizeZ) < SMALL_MM } -> R.string.hint_tiny
        else -> null
    } ?: return
    Text(stringResource(hint), color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.testTag("sizeHint"))
}

private const val SMALL_MM = 10.0
