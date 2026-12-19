package io.github.reyvanza.pocketslicer.ui

import android.app.ActivityManager
import android.graphics.BitmapFactory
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import io.github.reyvanza.pocketslicer.engine.ObjectSummary
import io.github.reyvanza.pocketslicer.engine.PlateInfo
import io.github.reyvanza.pocketslicer.model.ModelFiles
import io.github.reyvanza.pocketslicer.model.ModelType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Plates to choose from, the chosen plate's objects with size and fit, and placement. */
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
        for (o in inspection.info.objects) ObjectLine(o)
        val totalRam = totalMemory()
        if (LargeModel.isLarge(inspection.info.objects, totalRam)) {
            Text(
                stringResource(R.string.large_model, LargeModel.count(LargeModel.triangles(inspection.info.objects))),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.testTag("largeModel"),
            )
        }
        SizeHint(inspection.info.objects)
        SizeTools(state, enabled, onScale, onScaleBy, onScaleToFit)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.lay_flat), modifier = Modifier.weight(1f))
            Switch(checked = state.layFlat, onCheckedChange = onLayFlat, enabled = enabled, modifier = Modifier.testTag("layFlat"))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.center_on_bed), modifier = Modifier.weight(1f))
            Switch(
                checked = state.centerOnBed,
                onCheckedChange = onCenterOnBed,
                enabled = enabled,
                modifier = Modifier.testTag("centerOnBed"),
            )
        }
        if (inspection.hasEmbeddedProfile) {
            OutlinedButton(onClick = onUseProjectSettings, enabled = enabled, modifier = Modifier.testTag("useProjectSettings")) {
                Text(stringResource(R.string.use_project_settings))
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
private fun ObjectLine(o: ObjectSummary) {
    val details = buildList {
        add(Format.dimensions(o.sizeX, o.sizeY, o.sizeZ))
        if (o.parts > 1) add(pluralStringResource(R.plurals.object_parts, o.parts, o.parts))
        if (o.negativeVolumes > 0) add(pluralStringResource(R.plurals.object_negative, o.negativeVolumes, o.negativeVolumes))
        if (o.instances > 1) add(pluralStringResource(R.plurals.object_copies, o.instances, o.instances))
        add(stringResource(if (o.fits) R.string.object_fits else R.string.object_too_big))
    }
    Column(Modifier.fillMaxWidth().testTag("object")) {
        Text(o.name, style = MaterialTheme.typography.bodyMedium)
        Text(
            details.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = if (o.fits) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
        )
    }
}

/** The phone's total memory in bytes, 0 when unknown. */
@Composable
private fun totalMemory(): Long {
    val context = LocalContext.current
    return remember(context) {
        val am = context.getSystemService(ActivityManager::class.java) ?: return@remember 0L
        ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
    }
}

/** The plate's picture from the project, read off the main thread; null while loading or when there is none. */
@Composable
private fun thumbnail(file: java.io.File, plateIndex: Int): ImageBitmap? {
    val bitmap by produceState<ImageBitmap?>(null, file, plateIndex) {
        value = withContext(Dispatchers.IO) {
            ModelFiles.plateThumbnail(file, plateIndex)?.let { bytes ->
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }
        }
    }
    return bitmap
}

/** Scale in percent, with one-tap fixes for models drawn in inches or centimetres and for models too big for the bed. */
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
    val focus = LocalFocusManager.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.scale), modifier = Modifier.weight(1f))
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            enabled = enabled,
            singleLine = true,
            suffix = { Text("%") },
            isError = Format.parsePercent(text) == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            // Applied when the field is left (Done, another control, Slice), so
            // what it shows is what is sliced; an invalid entry goes back.
            modifier = Modifier.width(140.dp).testTag("scale").onFocusChanged { f ->
                if (f.isFocused) {
                    editing = true
                } else if (editing) {
                    editing = false
                    val typed = Format.parsePercent(text)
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

/** A hint when the model looks drawn in the wrong unit or is too big for the bed. */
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

/** Smaller than this in every direction: probably drawn in inches or centimetres. */
private const val SMALL_MM = 10.0
