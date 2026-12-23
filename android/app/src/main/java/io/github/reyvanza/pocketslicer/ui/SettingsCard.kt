package io.github.reyvanza.pocketslicer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.reyvanza.pocketslicer.R
import java.util.Locale

@Composable
fun SettingsCard(
    profile: ProfileState,
    settings: QuickSettings,
    enabled: Boolean,
    onChange: ((QuickSettings) -> QuickSettings) -> Unit,
    onReset: () -> Unit,
    onRetry: () -> Unit,
    thumbnail: Boolean,
    onThumbnail: (Boolean) -> Unit,
    ownValues: List<Pair<String, List<ObjectSettings.Quick>>> = emptyList(),
) {
    Card(Modifier.fillMaxWidth().testTag("settings")) {
        Column(Modifier.padding(Spacing.cardPadding), verticalArrangement = Arrangement.spacedBy(Spacing.inner)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Settings", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                val p = (profile as? ProfileState.Loaded)?.basics
                if (p != null && settings.isChanged(p)) {
                    TextButton(onClick = onReset, enabled = enabled, modifier = Modifier.testTag("resetSettings")) {
                        Text("Reset to profile")
                    }
                }
            }
            when (profile) {
                ProfileState.NotLoaded, ProfileState.Loading -> Text("Reading the profile…")
                is ProfileState.Failed -> {
                    Text(
                        "Could not read the profile's settings: ${ErrorText.clean(profile.error)}. Slicing uses the profile as it is.",
                        color = MaterialTheme.colorScheme.error,
                    )
                    OutlinedButton(onClick = onRetry) { Text("Try again") }
                }
                is ProfileState.Loaded -> Controls(profile.basics, settings, enabled, onChange)
            }
            if (ownValues.isNotEmpty()) OwnValues(ownValues)
            SwitchRow("Thumbnail in the G-code", thumbnail, onThumbnail, enabled, tag = "thumbnail")
            Text("A small picture of the part that Mainsail and printer screens show. Marlin printers ignore it.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

// Says which objects of the project do not follow the settings above.
@Composable
private fun OwnValues(ownValues: List<Pair<String, List<ObjectSettings.Quick>>>) {
    Column(Modifier.testTag("ownValues")) {
        for ((name, quick) in ownValues) {
            val what = quick.map {
                stringResource(
                    when (it) {
                        ObjectSettings.Quick.LAYER_HEIGHT -> R.string.own_layer_height
                        ObjectSettings.Quick.WALLS -> R.string.own_walls
                        ObjectSettings.Quick.SUPPORTS -> R.string.own_supports
                    },
                )
            }
            Text(stringResource(R.string.own_value_kept, name, what.joinToString(", ")), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Controls(
    p: ProfileBasics,
    settings: QuickSettings,
    enabled: Boolean,
    onChange: ((QuickSettings) -> QuickSettings) -> Unit,
) {
    Label("Layer height", changed = settings.layerHeight != null)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val current = settings.layerHeight(p)
        for (h in QuickSettings.layerChoices(p)) {
            val isProfile = QuickSettings.same(h, p.layerHeight)
            FilterChip(
                selected = QuickSettings.same(h, current),
                onClick = { onChange { it.copy(layerHeight = h) } },
                enabled = enabled,
                label = { Text(QuickSettings.mm(h) + if (isProfile) " (profile)" else "") },
                modifier = Modifier.testTag("layer_${QuickSettings.mm(h)}"),
            )
        }
    }

    Label("Walls", changed = settings.walls != null)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val walls = settings.walls(p)
        OutlinedButton(
            onClick = { onChange { it.copy(walls = walls - 1) } },
            enabled = enabled && walls > QuickSettings.MIN_WALLS,
            modifier = Modifier.semantics { contentDescription = "Fewer walls" }.testTag("wallsDown"),
        ) { Text("−") }
        Text(
            "$walls wall${if (walls == 1) "" else "s"}",
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(min = 64.dp).testTag("walls"),
        )
        OutlinedButton(
            onClick = { onChange { it.copy(walls = walls + 1) } },
            enabled = enabled && walls < QuickSettings.MAX_WALLS,
            modifier = Modifier.semantics { contentDescription = "More walls" }.testTag("wallsUp"),
        ) { Text("+") }
    }
    Text(
        String.format(Locale.ROOT, "Wall thickness about %.2f mm", settings.wallThickness(p)) +
            if (settings.walls(p) == p.walls) " (profile)" else "",
        style = MaterialTheme.typography.bodySmall,
    )

    Label("Supports", changed = settings.support != null || settings.buildPlateOnly != null)
    val support = settings.support(p)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        val choices = SupportChoice.entries
        choices.forEachIndexed { i, choice ->
            SegmentedButton(
                selected = support == choice,
                onClick = { onChange { it.copy(support = choice) } },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(i, choices.size),
                modifier = Modifier.testTag("support_${choice.name.lowercase(Locale.ROOT)}"),
            ) { Text(choice.label) }
        }
    }
    Text(
        "Profile: " + when (p.support) {
            SupportChoice.OFF -> "no supports"
            SupportChoice.NORMAL -> "normal supports"
            SupportChoice.TREE -> "tree supports"
        } + if (p.support != SupportChoice.OFF && p.buildPlateOnly) ", from the build plate only" else "",
        style = MaterialTheme.typography.bodySmall,
    )
    if (support != SupportChoice.OFF) {
        SwitchRow(
            "Only from the build plate",
            settings.buildPlateOnly(p),
            { on -> onChange { it.copy(buildPlateOnly = on) } },
            enabled,
            tag = "buildPlateOnly",
        )
    }
}

@Composable
private fun Label(text: String, changed: Boolean) {
    Text(
        if (changed) "$text · changed" else text,
        style = MaterialTheme.typography.labelLarge,
        color = if (changed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 4.dp),
    )
}
