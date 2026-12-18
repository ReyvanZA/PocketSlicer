package io.github.reyvanza.pocketslicer.ui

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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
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
) {
    val model = state.model ?: return
    val inspection = state.inspection
    if (inspection == null) {
        if (state.inspecting) Text(stringResource(R.string.inspecting), style = MaterialTheme.typography.bodySmall)
        return
    }
    val plates = inspection.info.plates
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
