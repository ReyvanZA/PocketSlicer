package io.github.reyvanza.pocketslicer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.engine.EngineMessage
import java.io.File

/** The main screen: profile, open, slice, save. */
@Composable
fun SliceScreen(
    controller: SliceController,
    onOpen: () -> Unit,
    onOpenLink: (String) -> Unit = {},
    sharedLink: kotlinx.coroutines.flow.MutableStateFlow<String?> = kotlinx.coroutines.flow.MutableStateFlow(null),
    onSlice: () -> Unit,
    onSave: (suggestedName: String) -> Unit,
    onShare: (File) -> Unit,
    profiles: ProfilesController,
    onProfiles: () -> Unit,
    onUseProjectSettings: () -> Unit,
    onAdvanced: () -> Unit = {},
    onAbout: () -> Unit = {},
    onLog: () -> Unit = {},
    printer: PrinterController,
    onPrinterSettings: () -> Unit,
    onOpenUrl: (String) -> Unit,
    tab: MainTab = MainTab.SLICE,
    onTab: (MainTab) -> Unit = {},
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val printerState by printer.state.collectAsStateWithLifecycle()
    val profileState by profiles.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    // The sliced G-code's toolpaths, kept while the tabs switch; dropped with the G-code.
    val toolpathCache = remember { ToolpathCache() }
    val slicedGcode = (state.phase as? Phase.Sliced)?.let { SlicedGcode(it.gcode, it.sliceId) }
    LaunchedEffect(slicedGcode) { toolpathCache.keepOnly(slicedGcode) }
    val focusManager = LocalFocusManager.current
    var linkDialog by rememberSaveable { mutableStateOf(false) }
    var linkText by rememberSaveable { mutableStateOf("") }
    val shared by sharedLink.collectAsStateWithLifecycle()
    LaunchedEffect(shared) {
        shared?.let {
            linkText = io.github.reyvanza.pocketslicer.model.ModelUrl.extract(it) ?: it
            linkDialog = true
            sharedLink.value = null
        }
    }
    if (linkDialog) {
        AlertDialog(
            onDismissRequest = { linkDialog = false },
            title = { Text(stringResource(R.string.open_link_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.open_link_hint), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = linkText,
                        onValueChange = { linkText = it },
                        label = { Text(stringResource(R.string.open_link_field)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { linkDialog = false; onOpenLink(linkText); linkText = "" },
                    enabled = linkText.isNotBlank(),
                ) { Text(stringResource(R.string.open_link_download)) }
            },
            dismissButton = { TextButton(onClick = { linkDialog = false }) { Text(stringResource(R.string.open_link_cancel)) } },
        )
    }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            controller.messageShown()
        }
    }
    // "Use this project's settings" imports from here, so its outcome shows here too.
    LaunchedEffect(profileState.message) {
        profileState.message?.let {
            snackbar.showSnackbar(it)
            profiles.messageShown()
        }
    }
    LaunchedEffect(printerState.message) {
        printerState.message?.let {
            snackbar.showSnackbar(it)
            printer.messageShown()
        }
    }

    run {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                PrimaryTabRow(selectedTabIndex = tab.ordinal, modifier = Modifier.statusBarsPadding()) {
                    Tab(
                        selected = tab == MainTab.SLICE,
                        onClick = { onTab(MainTab.SLICE) },
                        text = { Text(stringResource(R.string.tab_slice)) },
                        modifier = Modifier.testTag("tabSlice"),
                    )
                    Tab(
                        selected = tab == MainTab.PREVIEW,
                        onClick = {
                            // A scale still being typed is applied first (on leaving the field).
                            focusManager.clearFocus()
                            onTab(MainTab.PREVIEW)
                        },
                        text = { Text(stringResource(R.string.tab_preview)) },
                        modifier = Modifier.testTag("tabPreview"),
                    )
                }
            },
        ) { padding ->
            if (tab == MainTab.PREVIEW) {
                PreviewTab(
                    state,
                    Modifier.fillMaxSize().padding(padding),
                    toolpathCache,
                    ModelEditActions(controller::edit, controller::undoEdit, controller::resetEdits, controller::selectCopy),
                )
                return@Scaffold
            }
            Column(
                Modifier.fillMaxSize().padding(padding).imePadding().padding(Spacing.screen).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.section),
            ) {
                val phase = state.phase
                val busy = phase is Phase.Importing || phase is Phase.Slicing
                // A new import or slice would delete the G-code being sent.
                val uploading = printerState.send is SendState.Sending
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.weight(1f),
                    )
                    // Log viewer: what is happening in the app, with export. Left of the menu.
                    val logLabel = stringResource(R.string.log_open)
                    IconButton(onClick = onLog, modifier = Modifier.testTag("log").semantics { contentDescription = logLabel }) {
                        Text("📄", style = MaterialTheme.typography.titleLarge, modifier = Modifier.clearAndSetSemantics {})
                    }
                    var menuOpen by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.testTag("menu")) {
                            Text("☰", style = MaterialTheme.typography.titleLarge)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.printer)) },
                                enabled = !busy,
                                onClick = { menuOpen = false; onPrinterSettings() },
                                modifier = Modifier.testTag("printerSettings"),
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.about)) },
                                onClick = { menuOpen = false; onAbout() },
                                modifier = Modifier.testTag("about"),
                            )
                        }
                    }
                }
                var switchOpen by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.profile_label, profileState.active.name) + if (profileState.profiles.size > 1) " ▾" else "",
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !busy && !uploading && !profileState.busy && profileState.profiles.size > 1) { switchOpen = true }
                                .testTag("activeProfile"),
                        )
                        DropdownMenu(expanded = switchOpen, onDismissRequest = { switchOpen = false }) {
                            for (p in profileState.profiles) {
                                DropdownMenuItem(
                                    text = { Text((if (p.id == profileState.active.id) "✓ " else "") + p.name, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                                    onClick = { switchOpen = false; if (p.id != profileState.active.id) profiles.select(p.id) },
                                    modifier = Modifier.testTag("switchProfile:${p.name}"),
                                )
                            }
                        }
                    }
                    TextButton(onClick = onProfiles, enabled = !busy && !uploading, modifier = Modifier.testTag("profiles")) {
                        Text(stringResource(R.string.change))
                    }
                }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(Spacing.cardPadding)) {
                        val model = state.model
                        if (model == null) {
                            Text(stringResource(R.string.no_model))
                        } else {
                            Text(model.displayName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("modelName"))
                            Text("${model.type.extension.uppercase()} · ${Format.size(model.sizeBytes)}")
                            ModelDetails(
                                state = state,
                                enabled = !busy && !profileState.busy,
                                onSelectPlate = controller::selectPlate,
                                onCenterOnBed = controller::setCenterOnBed,
                                onUseProjectSettings = onUseProjectSettings,
                                onLayFlat = controller::setLayFlat,
                                onScale = controller::setScale,
                                onScaleBy = controller::scaleBy,
                                onScaleToFit = controller::scaleToFit,
                            )
                        }
                    }
                }

                if (state.model != null) {
                    SettingsCard(
                        profile = state.profile,
                        settings = state.settings,
                        enabled = !busy,
                        onChange = controller::changeSettings,
                        onReset = controller::resetSettings,
                        onRetry = controller::loadProfile,
                        thumbnail = state.thumbnail,
                        onThumbnail = controller::setThumbnail,
                    )
                    OutlinedButton(onClick = onAdvanced, enabled = !busy, modifier = Modifier.testTag("advanced")) {
                        Text(
                            if (state.advanced.isEmpty()) stringResource(R.string.advanced_open)
                            else stringResource(R.string.advanced_open) + " · " +
                                pluralStringResource(R.plurals.advanced_changed_count, state.advanced.size, state.advanced.size),
                        )
                    }
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.inner), verticalArrangement = Arrangement.spacedBy(Spacing.inner)) {
                    OutlinedButton(onClick = onOpen, enabled = !busy && !uploading) { Text(stringResource(R.string.open_model)) }
                    OutlinedButton(onClick = { linkDialog = true }, enabled = !busy && !uploading) { Text(stringResource(R.string.open_link)) }
                    Button(
                        onClick = {
                            // A scale still being typed is applied first (on leaving the field).
                            focusManager.clearFocus()
                            onSlice()
                        },
                        enabled = !busy && !uploading && state.model != null,
                        modifier = Modifier.testTag("slice"),
                    ) {
                        Text(stringResource(R.string.slice))
                    }
                }

                when (phase) {
                    Phase.Importing -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    is Phase.Slicing -> {
                        LinearProgressIndicator(
                            progress = { phase.percent.coerceIn(0, 100) / 100f },
                            modifier = Modifier.fillMaxWidth().testTag("progress"),
                        )
                        Text(if (phase.canceling) "Canceling…" else "${phase.percent}%  ${phase.stage}")
                        OutlinedButton(onClick = controller::cancel, enabled = !phase.canceling) {
                            Text(stringResource(R.string.cancel))
                        }
                    }
                    is Phase.Sliced -> {
                        Card(Modifier.fillMaxWidth().testTag("result")) {
                            Column(Modifier.padding(Spacing.cardPadding), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(phase.gcodeName, style = MaterialTheme.typography.titleMedium)
                                phase.settingsSummary?.let { Text(it, modifier = Modifier.testTag("resultSettings")) }
                                phase.stats?.let { s ->
                                    Text("Print time: ${Format.duration(s.printTimeS)}")
                                    Text("Filament: ${Format.filament(s.filamentMm, s.filamentG)}")
                                    Text("Layers: ${s.layerCount}")
                                    if (s.cost.isFinite() && s.cost > 0) Text(stringResource(R.string.result_cost, Format.cost(s.cost)))
                                }
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.inner)) {
                            Button(onClick = { onSave(phase.gcodeName) }, modifier = Modifier.testTag("save")) {
                                Text(stringResource(R.string.save_gcode))
                            }
                            OutlinedButton(onClick = { onShare(phase.gcode) }) { Text(stringResource(R.string.share_gcode)) }
                            OutlinedButton(onClick = { onTab(MainTab.PREVIEW) }, modifier = Modifier.testTag("previewGcode")) {
                                Text(stringResource(R.string.preview_gcode))
                            }
                        }
                        SendToPrinter(
                            gcode = phase.gcode,
                            state = printerState,
                            onSend = printer::send,
                            onCancel = printer::cancelSend,
                            onSetUp = onPrinterSettings,
                            onOpenUrl = onOpenUrl,
                            onStartMonitor = printer::startMonitoring,
                            onStopMonitor = printer::stopMonitoring,
                        )
                        Messages(phase.warnings)
                    }
                    is Phase.Failed -> Text(
                        phase.error,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("error"),
                    )
                    Phase.NoModel, Phase.Ready -> Unit
                }
                Messages(state.notices)

                Text(
                    stringResource(R.string.credit),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = Spacing.footerTop),
                )
            }
        }
    }
}

/** The main screen's tabs. */
enum class MainTab { SLICE, PREVIEW }

@Composable
private fun Messages(messages: List<EngineMessage>) {
    for (m in messages) {
        val color = when (m.severity) {
            EngineMessage.Severity.ERROR -> MaterialTheme.colorScheme.error
            EngineMessage.Severity.WARNING -> MaterialTheme.colorScheme.tertiary
            EngineMessage.Severity.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        Text(m.text, color = color, style = MaterialTheme.typography.bodySmall)
    }
}
