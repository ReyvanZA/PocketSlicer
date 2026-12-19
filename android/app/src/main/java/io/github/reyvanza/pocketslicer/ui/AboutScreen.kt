package io.github.reyvanza.pocketslicer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.reyvanza.pocketslicer.BuildConfig
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.crash.CrashReports

/** Version, credit, licence and source (AGPL-3.0), third-party notices and the opt-in crash reports. */
@Composable
fun AboutScreen(
    reports: CrashReports,
    readLegal: (String) -> String,
    onOpenSource: () -> Unit,
    onShareReports: (String) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var shown by remember { mutableStateOf<String?>(null) } // legal file being read
    var keep by remember { mutableStateOf(reports.enabled) }
    var count by remember { mutableIntStateOf(reports.list().size) }

    val legal = shown
    if (legal != null) {
        BackHandler { shown = null }
        Scaffold { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                TextButton(onClick = { shown = null }) { Text("‹ " + stringResource(R.string.back)) }
                val source = remember(legal) { readLegal(legal) }
                if (!legal.endsWith(".md")) {
                    // The licence is plain text: shown as it is.
                    Text(
                        source,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.verticalScroll(rememberScrollState()).testTag("legalText"),
                    )
                    return@Column
                }
                val lines = LegalMarkdown.toLines(source)
                LazyColumn(Modifier.testTag("legalText")) {
                    items(lines.size) { i ->
                        val line = lines[i]
                        Text(
                            line.text,
                            style = if (line.heading) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
                            modifier = if (line.heading) Modifier.padding(top = 8.dp) else Modifier,
                        )
                    }
                }
            }
        }
        return
    }

    Scaffold { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("‹ " + stringResource(R.string.back)) }
                Text(stringResource(R.string.about_title), style = MaterialTheme.typography.headlineSmall)
            }
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.SOURCE_REVISION.take(7).ifEmpty { "–" }),
                modifier = Modifier.testTag("version"),
            )
            Text(stringResource(R.string.about_credit, BuildConfig.ENGINE_VERSION), modifier = Modifier.testTag("credit"))
            Text(stringResource(R.string.about_not_endorsed), style = MaterialTheme.typography.bodySmall)

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.about_licence_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.about_licence))
                    OutlinedButton(onClick = onOpenSource, modifier = Modifier.testTag("source")) {
                        Text(stringResource(R.string.about_source))
                    }
                    OutlinedButton(onClick = { shown = LICENSE }, modifier = Modifier.testTag("licence")) {
                        Text(stringResource(R.string.about_show_licence))
                    }
                    OutlinedButton(onClick = { shown = NOTICES }, modifier = Modifier.testTag("notices")) {
                        Text(stringResource(R.string.about_show_notices))
                    }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.crash_reports_keep), modifier = Modifier.weight(1f))
                        Switch(
                            checked = keep,
                            onCheckedChange = {
                                reports.setEnabled(it)
                                keep = reports.enabled
                                count = reports.list().size
                            },
                            modifier = Modifier.testTag("crashReports"),
                        )
                    }
                    Text(stringResource(R.string.crash_reports_explained), style = MaterialTheme.typography.bodySmall)
                    if (keep) {
                        Text(pluralStringResource(R.plurals.crash_reports_count, count, count))
                        if (count > 0) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onShareReports(reports.shareText()) }) {
                                    Text(stringResource(R.string.crash_reports_share))
                                }
                                OutlinedButton(onClick = {
                                    reports.deleteAll()
                                    count = reports.list().size
                                }) {
                                    Text(stringResource(R.string.crash_reports_delete))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

const val LICENSE = "legal/LICENSE"
const val NOTICES = "legal/THIRD_PARTY_NOTICES.md"
