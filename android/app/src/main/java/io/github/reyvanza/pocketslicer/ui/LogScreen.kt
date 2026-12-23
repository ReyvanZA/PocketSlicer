package io.github.reyvanza.pocketslicer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.reyvanza.pocketslicer.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun LogScreen(
    load: () -> String,
    onShare: (String) -> Unit,
    onSave: (String) -> Unit,
    onClear: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var text by remember { mutableStateOf<String?>(null) }
    var reload by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(reload) {
        text = withContext(Dispatchers.IO) { runCatching(load).getOrElse { "(could not build the log: ${it.message ?: it.javaClass.simpleName})" } }
    }
    val shown = text

    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onBack) { Text("‹ " + stringResource(R.string.back)) }
            Text(stringResource(R.string.log_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.log_explained), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { reload++ }, modifier = Modifier.testTag("logRefresh")) { Text(stringResource(R.string.log_refresh)) }
                OutlinedButton(onClick = { onClear(); reload++ }, modifier = Modifier.testTag("logClear")) { Text(stringResource(R.string.log_clear)) }
                OutlinedButton(onClick = { shown?.let(onShare) }, enabled = shown != null, modifier = Modifier.testTag("logShare")) {
                    Text(stringResource(R.string.crash_reports_share))
                }
                OutlinedButton(onClick = { shown?.let(onSave) }, enabled = shown != null, modifier = Modifier.testTag("logSave")) {
                    Text(stringResource(R.string.log_save))
                }
            }
            val lines = remember(shown) { shown?.lines().orEmpty() }
            val listState = rememberLazyListState()
            LaunchedEffect(lines) { if (lines.isNotEmpty()) listState.scrollToItem(lines.size - 1) }
            SelectionContainer(Modifier.weight(1f)) {
                LazyColumn(Modifier.fillMaxSize().testTag("logText"), state = listState) {
                    if (shown == null) item { Text(stringResource(R.string.log_loading)) }
                    items(lines.size) { i ->
                        Text(lines[i], fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp)
                    }
                }
            }
        }
    }
}
