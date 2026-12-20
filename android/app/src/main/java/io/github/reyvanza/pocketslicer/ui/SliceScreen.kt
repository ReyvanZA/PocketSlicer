package io.github.reyvanza.pocketslicer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.profile.PresetKind
import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.printer.WebcamClient
import io.github.reyvanza.pocketslicer.printer.WebcamSource
import java.io.File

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
    onEditProfile: (String) -> Unit = {},
    onSaveToProfile: (Map<PresetKind, String>?) -> Unit = {},
    onAdvanced: () -> Unit = {},
    onAbout: () -> Unit = {},
    onLog: () -> Unit = {},
    printer: PrinterController,
    webcam: WebcamSource = remember { WebcamClient() },
    onPrinterSettings: () -> Unit,
    onOpenUrl: (String) -> Unit,
    destination: Destination = Destination.PREPARE,
    onDestination: (Destination) -> Unit = {},
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val printerState by printer.state.collectAsStateWithLifecycle()
    val profileState by profiles.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val toolpathCache = remember { ToolpathCache() }
    val slicedGcode = (state.phase as? Phase.Sliced)?.let { SlicedGcode(it.gcode, it.sliceId) }
    LaunchedEffect(slicedGcode) { toolpathCache.keepOnly(slicedGcode) }
    val focusManager = LocalFocusManager.current
    val sliceScroll = rememberScrollState()
    val statusKey = PhoneLayout.statusKey(state.phase)
    LaunchedEffect(statusKey, destination == Destination.SLICE) {
        if (statusKey != null && destination == Destination.SLICE) sliceScroll.animateScrollTo(0)
    }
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
                        onValueChange = { linkText = InputRules.url(it, linkText) },
                        label = { Text(stringResource(R.string.open_link_field)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { if (linkText.isNotBlank()) { linkDialog = false; onOpenLink(linkText); linkText = "" } }),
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

    val phase = state.phase
    val busy = phase is Phase.Importing || phase is Phase.Slicing
    val uploading = printerState.send is SendState.Sending
    val pinned = PhoneLayout.pinnedAction(destination, phase, state.model != null, uploading)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(start = Spacing.screen, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                var menuOpen by remember { mutableStateOf(false) }
                val moreLabel = stringResource(R.string.more_options)
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.testTag("menu").semantics { contentDescription = moreLabel }) {
                        Text("⋮", style = MaterialTheme.typography.titleLarge, modifier = Modifier.clearAndSetSemantics {})
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.log_open)) },
                            onClick = { menuOpen = false; onLog() },
                            modifier = Modifier.testTag("log"),
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.about)) },
                            onClick = { menuOpen = false; onAbout() },
                            modifier = Modifier.testTag("about"),
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.printer_setup)) },
                            enabled = !busy,
                            onClick = { menuOpen = false; onPrinterSettings() },
                            modifier = Modifier.testTag("printerSettings"),
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.manage_profiles)) },
                            enabled = !busy && !uploading,
                            onClick = { menuOpen = false; profiles.showKind(PresetKind.PRINTER); onProfiles() },
                            modifier = Modifier.testTag("manageProfiles"),
                        )
                    }
                }
            }
        },
        bottomBar = {
          Column {
            if (pinned != null) {
                Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.inner), horizontalArrangement = Arrangement.spacedBy(Spacing.inner)) {
                    when (pinned.kind) {
                        PhoneLayout.Pinned.OPEN_MODEL -> {
                            Button(onClick = onOpen, enabled = pinned.enabled, modifier = Modifier.weight(1f).testTag("openModel")) {
                                Text(stringResource(R.string.open_model))
                            }
                            OutlinedButton(onClick = { linkDialog = true }, enabled = pinned.enabled, modifier = Modifier.testTag("openLink")) {
                                Text(stringResource(R.string.open_link))
                            }
                        }
                        PhoneLayout.Pinned.SLICE -> Button(
                            onClick = {
                                focusManager.clearFocus()
                                onSlice()
                            },
                            enabled = pinned.enabled,
                            modifier = Modifier.weight(1f).testTag("slice"),
                        ) { Text(stringResource(R.string.slice)) }
                        PhoneLayout.Pinned.SEND_TO_PRINTER -> Button(
                            onClick = { onDestination(Destination.PRINT) },
                            enabled = pinned.enabled,
                            modifier = Modifier.weight(1f).testTag("pinnedSend"),
                        ) { Text(stringResource(R.string.send_to_printer_pinned)) }
                    }
                }
            }
            NavigationBar {
                for ((dest, glyph, label, tag) in listOf(
                    NavItem(Destination.PREPARE, "✎", R.string.nav_prepare, "navPrepare"),
                    NavItem(Destination.SLICE, "▶", R.string.nav_slice, "navSlice"),
                    NavItem(Destination.PRINT, "⎙", R.string.nav_print, "navPrint"),
                )) {
                    NavigationBarItem(
                        selected = destination == dest,
                        onClick = {
                            focusManager.clearFocus()
                            onDestination(dest)
                        },
                        icon = { Text(glyph, style = MaterialTheme.typography.titleLarge, modifier = Modifier.clearAndSetSemantics {}) },
                        label = { Text(stringResource(label)) },
                        modifier = Modifier.testTag(tag),
                    )
                }
            }
          }
        },
    ) { padding ->
        when (destination) {
            Destination.PREPARE -> Column(Modifier.fillMaxSize().padding(padding)) {
                PreviewTab(
                    state,
                    Modifier.fillMaxWidth().weight(1f),
                    toolpathCache,
                    ModelEditActions(controller::edit, controller::undoEdit, controller::resetEdits, controller::selectCopy),
                )
                when (val ph = state.phase) {
                    Phase.Importing -> LinearProgressIndicator(Modifier.fillMaxWidth().testTag("importProgress"))
                    is Phase.Failed -> Text(
                        ph.error,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.inner).testTag("importError"),
                    )
                    else -> Unit
                }
                if (state.model != null) {
                    ModelPanel(state, profileState, controller, busy, onUseProjectSettings)
                }
            }
            Destination.SLICE -> Column(
                Modifier.fillMaxSize().padding(padding).imePadding().padding(Spacing.screen).verticalScroll(sliceScroll),
                verticalArrangement = Arrangement.spacedBy(Spacing.section),
            ) {
                SliceContent(
                    state, profileState, profiles, controller, busy, uploading, onProfiles, onAdvanced,
                    onSave, onShare, onPreviewGcode = { onDestination(Destination.PREPARE) },
                    onEditProfile = onEditProfile, onSaveToProfile = onSaveToProfile,
                )
            }
            Destination.PRINT -> Column(
                Modifier.fillMaxSize().padding(padding).padding(Spacing.screen).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.section),
            ) {
                val sliced = state.phase as? Phase.Sliced
                if (sliced == null) {
                    Text(stringResource(R.string.print_nothing), modifier = Modifier.testTag("printNothing"))
                } else {
                    Text(sliced.gcodeName, style = MaterialTheme.typography.titleMedium)
                    SendToPrinter(
                        gcode = sliced.gcode,
                        state = printerState,
                        onSend = printer::send,
                        onCancel = printer::cancelSend,
                        onSetUp = onPrinterSettings,
                        onOpenUrl = onOpenUrl,
                        onStartMonitor = printer::startMonitoring,
                        onStopMonitor = printer::stopMonitoring,
                        onControl = printer::control,
                    )
                }
                printerState.config?.let { WebcamView(it, webcam) }
            }
        }
    }
}

private data class NavItem(val destination: Destination, val glyph: String, val label: Int, val tag: String)

@Composable
private fun ModelPanel(
    state: UiState,
    profileState: ProfilesState,
    controller: SliceController,
    busy: Boolean,
    onUseProjectSettings: () -> Unit,
) {
    val model = state.model ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.inner)) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable { open = !open }.testTag("modelName").padding(Spacing.cardPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(model.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text("${model.type.extension.uppercase()} · ${Format.size(model.sizeBytes)}" + if (state.notices.isNotEmpty()) " · ⚠" else "",
                        style = MaterialTheme.typography.bodySmall)
                }
                Text(if (open) "▴" else "▾", style = MaterialTheme.typography.titleLarge)
            }
            if (open) {
                Column(
                    Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())
                        .padding(start = Spacing.cardPadding, end = Spacing.cardPadding, bottom = Spacing.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(Spacing.inner),
                ) {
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
                    Messages(state.notices)
                }
            }
        }
    }
}

@Composable
private fun SliceContent(
    state: UiState,
    profileState: ProfilesState,
    profiles: ProfilesController,
    controller: SliceController,
    busy: Boolean,
    uploading: Boolean,
    onProfiles: () -> Unit,
    onAdvanced: () -> Unit,
    onSave: (suggestedName: String) -> Unit,
    onShare: (File) -> Unit,
    onPreviewGcode: () -> Unit,
    onEditProfile: (String) -> Unit,
    onSaveToProfile: (Map<PresetKind, String>?) -> Unit,
) {
    val phase = state.phase
    ProfileChipRow(
        profileState = profileState,
        enabled = PhoneLayout.chipsEnabled(phase, uploading, profileState.busy),
        onSelect = profiles::select,
        onManage = { kind -> profiles.showKind(kind); onProfiles() },
        onEdit = onEditProfile,
        onAddFromLibrary = profiles::addFromLibrary,
    )
    SliceStatus(state, controller, onSave, onShare, onPreviewGcode)
    var saveOpen by rememberSaveable { mutableStateOf(false) }
    val pending = controller.pendingChanges(state)
    if (state.model == null) {
        Text(stringResource(R.string.slice_needs_model), style = MaterialTheme.typography.bodySmall)
    } else {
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
        if (pending.isNotEmpty()) {
            OutlinedButton(
                onClick = { saveOpen = true },
                enabled = !busy && !profileState.busy,
                modifier = Modifier.testTag("saveToProfile"),
            ) { Text(stringResource(R.string.save_to_profile)) }
        }
    }
    if (saveOpen && pending.isNotEmpty()) {
        SaveSettingsDialog(
            changes = pending,
            active = profileState.active,
            onSave = { names -> saveOpen = false; onSaveToProfile(names) },
            onDismiss = { saveOpen = false },
        )
    }

    Text(
        stringResource(R.string.credit),
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = Spacing.footerTop),
    )
}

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

@Composable
private fun SliceStatus(
    state: UiState,
    controller: SliceController,
    onSave: (suggestedName: String) -> Unit,
    onShare: (File) -> Unit,
    onPreviewGcode: () -> Unit,
) {
    val phase = state.phase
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
                OutlinedButton(onClick = onPreviewGcode, modifier = Modifier.testTag("previewGcode")) {
                    Text(stringResource(R.string.preview_gcode))
                }
            }
            Messages(phase.warnings)
        }
        is Phase.Failed -> Text(
            phase.error,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag("error"),
        )
        Phase.NoModel, Phase.Ready -> Unit
    }
}
