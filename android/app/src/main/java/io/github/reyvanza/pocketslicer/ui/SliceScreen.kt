package io.github.reyvanza.pocketslicer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.ScaffoldDefaults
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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
import io.github.reyvanza.pocketslicer.model.CalibrationPrint
import io.github.reyvanza.pocketslicer.model.CalibrationResult
import io.github.reyvanza.pocketslicer.profile.PresetKind
import io.github.reyvanza.pocketslicer.engine.EngineMessage
import io.github.reyvanza.pocketslicer.engine.Progress
import io.github.reyvanza.pocketslicer.printer.WebcamClient
import io.github.reyvanza.pocketslicer.printer.WebcamSource
import io.github.reyvanza.pocketslicer.text.EngineTexts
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
    onCalibrate: (CalibrationPrint) -> Unit = {},
    onSaveCalibration: (changes: Map<String, String>, newNames: Map<PresetKind, String>?) -> Unit = { _, _ -> },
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
    val pinned = PhoneLayout.pinnedAction(destination, phase, state.model != null, uploading, reading = state.reading != null)
    // Held here and not in the panes: a rotation rebuilds the screen and can move a part to another pane.
    val previewView = rememberPreviewViewState()
    val chipSheets = rememberChipSheets()
    val printConfirms = rememberPrintConfirms()
    var modelOpen by rememberSaveable { mutableStateOf<Boolean?>(null) }
    // The card of a model that cannot be read is open until it is closed, whatever was chosen for others.
    val unreadable = ModelNotices.unreadable(wasRead = state.inspection != null, state.notices)
    var unreadableOpen by rememberSaveable(state.model) { mutableStateOf(true) }
    val cardOpen = { byDefault: Boolean -> if (unreadable) unreadableOpen else modelOpen ?: byDefault }
    val onCardOpen = { open: Boolean -> if (unreadable) unreadableOpen = open else modelOpen = open }
    var saveOpen by rememberSaveable { mutableStateOf(false) }
    var calibrationOpen by rememberSaveable { mutableStateOf(false) }
    var calibrationResultOpen by rememberSaveable { mutableStateOf(false) }
    // The settings a calibration result changes, while the question where to save them is open.
    var calibrationChanges by rememberSaveable { mutableStateOf<Map<String, String>>(emptyMap()) }
    val profileValues: suspend () -> Map<String, String>? = { controller.profileValues(CalibrationResult.KEYS) }
    val calibration = state.model?.calibration
    if (calibrationOpen) {
        CalibrationDialog(
            profileValues = profileValues,
            onCreate = { print ->
                calibrationOpen = false
                onCalibrate(print)
                onDestination(Destination.PREPARE)
            },
            onDismiss = { calibrationOpen = false },
        )
    }
    if (calibrationResultOpen && calibration != null) {
        CalibrationResultDialog(
            print = calibration,
            profileValues = profileValues,
            onSave = { changes ->
                calibrationResultOpen = false
                calibrationChanges = changes
            },
            onDismiss = { calibrationResultOpen = false },
        )
    }
    // Without its print the question is gone too, and must not come back with the next print.
    LaunchedEffect(calibration == null) { if (calibration == null) calibrationResultOpen = false }
    if (calibrationChanges.isNotEmpty()) {
        SaveSettingsDialog(
            changes = calibrationChanges,
            active = profileState.active,
            onSave = { names ->
                onSaveCalibration(calibrationChanges, names)
                calibrationChanges = emptyMap()
            },
            onDismiss = { calibrationChanges = emptyMap() },
        )
    }
    val editActions = remember(controller) { ModelEditActions(controller::edit, controller::undoEdit, controller::resetEdits, controller::selectCopy) }

    val menu: @Composable () -> Unit = {
        OverflowMenu(
            busy = busy,
            uploading = uploading,
            onLog = onLog,
            onAbout = onAbout,
            onPrinterSettings = onPrinterSettings,
            onManageProfiles = { profiles.showKind(PresetKind.PRINTER); onProfiles() },
            onCalibration = { calibrationOpen = true },
        )
    }
    val pinnedRow: @Composable () -> Unit = {
        if (pinned != null) {
            PinnedRow(
                pinned = pinned,
                onOpen = onOpen,
                onOpenLink = { linkDialog = true },
                onSlice = {
                    focusManager.clearFocus()
                    onSlice()
                },
                onSend = { onDestination(Destination.PRINT) },
            )
        }
    }
    val goTo: (Destination) -> Unit = {
        focusManager.clearFocus()
        onDestination(it)
    }
    val importStatus: @Composable () -> Unit = {
        state.reading?.let { ReadingStatus(it, controller::cancelReading, Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.inner)) }
        when (phase) {
            Phase.Importing -> LinearProgressIndicator(Modifier.fillMaxWidth().testTag("importProgress"))
            is Phase.Failed -> Text(
                phase.error,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.inner).testTag("importError"),
            )
            else -> Unit
        }
    }
    val chips: @Composable (Boolean) -> Unit = { wrap ->
        ProfileChipRow(
            profileState = profileState,
            enabled = PhoneLayout.chipsEnabled(phase, uploading, profileState.busy),
            onSelect = profiles::select,
            onManage = { kind -> profiles.showKind(kind); onProfiles() },
            onEdit = onEditProfile,
            onAddFromLibrary = profiles::addFromLibrary,
            sheets = chipSheets,
            wrap = wrap,
        )
    }
    val settings: @Composable () -> Unit = {
        SliceSettings(state, profileState, controller, busy, onAdvanced, onSaveToProfile, saveOpen, onSaveOpen = { saveOpen = it })
    }
    val printJob: @Composable () -> Unit = {
        val sliced = phase as? Phase.Sliced
        if (sliced == null) {
            if (printConfirms.print.value) printConfirms.print.value = false
            if (printConfirms.cancel.value) printConfirms.cancel.value = false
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
                confirms = printConfirms,
            )
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val layout = WindowLayout.of(maxWidth.value, maxHeight.value)
        val sidePane = WindowLayout.sidePaneDp(maxWidth.value).dp
        val density = LocalDensity.current
        var pinnedHeight by remember { mutableStateOf(0.dp) }
        LaunchedEffect(statusKey, destination == Destination.SLICE, layout.wide) {
            // In one column the progress and the result sit above the settings: bring them into view.
            if (statusKey != null && destination == Destination.SLICE && !layout.wide) sliceScroll.animateScrollTo(0)
        }
        val measuredPinnedRow: @Composable () -> Unit = {
            Box(Modifier.onSizeChanged { pinnedHeight = with(density) { it.height.toDp() } }) { pinnedRow() }
        }
        Scaffold(
            snackbarHost = {
                SnackbarHost(snackbar, Modifier.padding(bottom = layout.messageLiftDp(pinned != null, pinnedHeight.value).dp).testTag("message"))
            },
            // Without bars of its own the wide layout keeps clear of the system's bars and the camera cut-out
            // itself. The keyboard is left to the panes that have fields.
            contentWindowInsets = if (layout.wide) WindowInsets.systemBars.union(WindowInsets.displayCutout) else ScaffoldDefaults.contentWindowInsets,
            topBar = {
                if (!layout.wide) {
                    Row(
                        Modifier.fillMaxWidth().statusBarsPadding().padding(start = Spacing.screen, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        menu()
                    }
                }
            },
            bottomBar = {
                if (!layout.wide) {
                    Column {
                        pinnedRow()
                        NavigationBar {
                            for (item in NAV_ITEMS) {
                                NavigationBarItem(
                                    selected = destination == item.destination,
                                    onClick = { goTo(item.destination) },
                                    icon = { Text(item.glyph, style = MaterialTheme.typography.titleLarge, modifier = Modifier.clearAndSetSemantics {}) },
                                    label = { Text(stringResource(item.label)) },
                                    modifier = Modifier.testTag(item.tag),
                                )
                            }
                        }
                    }
                }
            },
        ) { padding ->
            if (!layout.wide) {
                when (destination) {
                    Destination.PREPARE -> PreviewTab(
                        state, toolpathCache = toolpathCache, actions = editActions, view = previewView,
                        arrange = { scene, controls ->
                            PreparePane(
                                Modifier.fillMaxSize().padding(padding).testTag("onePane"),
                                scene = { scene(Modifier) },
                                controls = controls,
                                status = importStatus,
                                card = {
                                    if (state.model != null) {
                                        ModelPanel(
                                            state, profileState, controller, busy, onUseProjectSettings,
                                            open = cardOpen(false), onOpen = onCardOpen, scrollsInside = true,
                                            onCalibrationResult = { calibrationResultOpen = true },
                                        )
                                    }
                                },
                            )
                        },
                    )
                    Destination.SLICE -> Column(
                        Modifier.fillMaxSize().padding(padding).imePadding().padding(Spacing.screen).verticalScroll(sliceScroll).testTag("onePane"),
                        verticalArrangement = Arrangement.spacedBy(Spacing.section),
                    ) {
                        chips(false)
                        SliceStatus(state, controller, onSave, onShare, onPreviewGcode = { onDestination(Destination.PREPARE) })
                        settings()
                    }
                    Destination.PRINT -> Column(
                        Modifier.fillMaxSize().padding(padding).padding(Spacing.screen).verticalScroll(rememberScrollState()).testTag("onePane"),
                        verticalArrangement = Arrangement.spacedBy(Spacing.section),
                    ) {
                        printJob()
                        printerState.config?.let { WebcamView(it, webcam) }
                    }
                }
            } else {
                Row(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                    NavigationRail(header = { menu() }, windowInsets = WindowInsets(0, 0, 0, 0), modifier = Modifier.testTag("navRail")) {
                        // A low window or large text can leave less height than the three need: they scroll.
                        Column(
                            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            for (item in NAV_ITEMS) {
                                NavigationRailItem(
                                    selected = destination == item.destination,
                                    onClick = { goTo(item.destination) },
                                    icon = { Text(item.glyph, style = MaterialTheme.typography.titleLarge, modifier = Modifier.clearAndSetSemantics {}) },
                                    label = { Text(stringResource(item.label)) },
                                    modifier = Modifier.testTag(item.tag),
                                )
                            }
                        }
                    }
                    when (destination) {
                        Destination.PREPARE -> PreviewTab(
                            state, toolpathCache = toolpathCache, actions = editActions, view = previewView,
                            arrange = { scene, controls ->
                                scene(Modifier.weight(1f).fillMaxHeight().testTag("leftPane"))
                                Column(Modifier.width(sidePane).fillMaxHeight().testTag("rightPane")) {
                                    // The details have a field (the scale). The keyboard may cover the button under
                                    // them, so only what it covers beyond the button is kept clear.
                                    Column(
                                        Modifier.fillMaxWidth().weight(1f)
                                            .consumeWindowInsets(PaddingValues(bottom = pinnedHeight)).imePadding()
                                            .verticalScroll(rememberScrollState()),
                                    ) {
                                        controls()
                                        importStatus()
                                        if (state.model != null) {
                                            ModelPanel(
                                                state, profileState, controller, busy, onUseProjectSettings,
                                                open = cardOpen(true), onOpen = onCardOpen, scrollsInside = false,
                                                onCalibrationResult = { calibrationResultOpen = true },
                                            )
                                        }
                                    }
                                    measuredPinnedRow()
                                }
                            },
                        )
                        Destination.SLICE -> {
                            Column(
                                Modifier.weight(1f).fillMaxHeight().imePadding().verticalScroll(sliceScroll).padding(Spacing.screen).testTag("leftPane"),
                                verticalArrangement = Arrangement.spacedBy(Spacing.section),
                            ) {
                                chips(true)
                                settings()
                            }
                            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().testTag("rightPane")) {
                                val paneHeight = maxHeight
                                Column(Modifier.fillMaxSize()) {
                                    if (layout.previewBesideResult) {
                                        // The result takes what it needs up to its share and scrolls beyond it: the rest is the preview's.
                                        Column(
                                            Modifier.heightIn(max = paneHeight * WindowLayout.RESULT_SHARE).verticalScroll(rememberScrollState()).padding(Spacing.screen),
                                            verticalArrangement = Arrangement.spacedBy(Spacing.section),
                                        ) {
                                            SliceStatus(state, controller, onSave, onShare, onPreviewGcode = null)
                                        }
                                        PreviewTab(state, Modifier.fillMaxWidth().weight(1f), toolpathCache, view = previewView, watchOnly = true)
                                    } else {
                                        Column(
                                            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(Spacing.screen),
                                            verticalArrangement = Arrangement.spacedBy(Spacing.section),
                                        ) {
                                            SliceStatus(state, controller, onSave, onShare, onPreviewGcode = { onDestination(Destination.PREPARE) })
                                        }
                                    }
                                    measuredPinnedRow()
                                }
                            }
                        }
                        Destination.PRINT -> {
                            val camera = printerState.config?.takeIf { it.webcam.resolve(it.address) != null }
                            if (camera != null) {
                                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(Spacing.screen).testTag("leftPane")) {
                                    WebcamView(camera, webcam)
                                }
                            }
                            Column(
                                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(Spacing.screen).testTag("rightPane"),
                                verticalArrangement = Arrangement.spacedBy(Spacing.section),
                            ) {
                                printJob()
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class NavItem(val destination: Destination, val glyph: String, val label: Int, val tag: String)

private val NAV_ITEMS = listOf(
    NavItem(Destination.PREPARE, "✎", R.string.nav_prepare, "navPrepare"),
    NavItem(Destination.SLICE, "▶", R.string.nav_slice, "navSlice"),
    NavItem(Destination.PRINT, "⎙", R.string.nav_print, "navPrint"),
)

@Composable
private fun OverflowMenu(
    busy: Boolean,
    uploading: Boolean,
    onLog: () -> Unit,
    onAbout: () -> Unit,
    onPrinterSettings: () -> Unit,
    onManageProfiles: () -> Unit,
    onCalibration: () -> Unit,
) {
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
                onClick = { menuOpen = false; onManageProfiles() },
                modifier = Modifier.testTag("manageProfiles"),
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.calibration_menu)) },
                enabled = !busy && !uploading,
                onClick = { menuOpen = false; onCalibration() },
                modifier = Modifier.testTag("calibration"),
            )
        }
    }
}

@Composable
private fun PinnedRow(
    pinned: PhoneLayout.PinnedAction,
    onOpen: () -> Unit,
    onOpenLink: () -> Unit,
    onSlice: () -> Unit,
    onSend: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.inner), horizontalArrangement = Arrangement.spacedBy(Spacing.inner)) {
        when (pinned.kind) {
            PhoneLayout.Pinned.OPEN_MODEL -> {
                Button(onClick = onOpen, enabled = pinned.enabled, modifier = Modifier.weight(1f).testTag("openModel")) {
                    Text(stringResource(R.string.open_model))
                }
                OutlinedButton(onClick = onOpenLink, enabled = pinned.enabled, modifier = Modifier.testTag("openLink")) {
                    Text(stringResource(R.string.open_link))
                }
            }
            PhoneLayout.Pinned.SLICE -> Button(onClick = onSlice, enabled = pinned.enabled, modifier = Modifier.weight(1f).testTag("slice")) {
                Text(stringResource(R.string.slice))
            }
            PhoneLayout.Pinned.SEND_TO_PRINTER -> Button(onClick = onSend, enabled = pinned.enabled, modifier = Modifier.weight(1f).testTag("pinnedSend")) {
                Text(stringResource(R.string.send_to_printer_pinned))
            }
        }
    }
}

/**
 * The model's name, and under it its details. In one column the details open on a tap and scroll
 * in a low box under the 3D view; in the right pane they start open and the pane scrolls.
 */
@Composable
private fun ModelPanel(
    state: UiState,
    profileState: ProfilesState,
    controller: SliceController,
    busy: Boolean,
    onUseProjectSettings: () -> Unit,
    open: Boolean,
    onOpen: (Boolean) -> Unit,
    scrollsInside: Boolean,
    onCalibrationResult: () -> Unit,
) {
    val model = state.model ?: return
    Card(Modifier.fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.inner)) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable { onOpen(!open) }.testTag("modelName").padding(Spacing.cardPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(model.title, style = MaterialTheme.typography.titleMedium, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    val kind = if (model.calibration != null) stringResource(R.string.calibration_model) else "${model.type.extension.uppercase()} · ${Format.size(model.sizeBytes)}"
                    Text(kind + if (ModelNotices.needAttention(state.notices)) " · ⚠" else "",
                        style = MaterialTheme.typography.bodySmall)
                }
                Text(if (open) "▴" else "▾", style = MaterialTheme.typography.titleLarge)
            }
            if (open) {
                Column(
                    (if (scrollsInside) Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()) else Modifier)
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
                        onUseObjectSettings = controller::setUseObjectSettings,
                        onCalibrationResult = onCalibrationResult,
                        onObjectEdits = { controller.editAll(it) },
                    )
                    Messages(state.notices)
                }
            }
        }
    }
}

@Composable
private fun SliceSettings(
    state: UiState,
    profileState: ProfilesState,
    controller: SliceController,
    busy: Boolean,
    onAdvanced: () -> Unit,
    onSaveToProfile: (Map<PresetKind, String>?) -> Unit,
    saveOpen: Boolean,
    onSaveOpen: (Boolean) -> Unit,
) {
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
            ownValues = if (state.useObjectSettings) ObjectSettings.keptQuick(state.objectSettings) else emptyList(),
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
                onClick = { onSaveOpen(true) },
                enabled = !busy && !profileState.busy,
                modifier = Modifier.testTag("saveToProfile"),
            ) { Text(stringResource(R.string.save_to_profile)) }
        }
    }
    if (saveOpen && pending.isNotEmpty()) {
        SaveSettingsDialog(
            changes = pending,
            active = profileState.active,
            onSave = { names -> onSaveOpen(false); onSaveToProfile(names) },
            onDismiss = { onSaveOpen(false) },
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
    onPreviewGcode: (() -> Unit)?,
) {
    val phase = state.phase
    state.reading?.let { ReadingStatus(it, controller::cancelReading) }
    when (phase) {
        Phase.Importing -> LinearProgressIndicator(Modifier.fillMaxWidth())
        is Phase.Slicing -> {
            LinearProgressIndicator(
                progress = { phase.percent.coerceIn(0, 100) / 100f },
                modifier = Modifier.fillMaxWidth().testTag("progress"),
            )
            Text(if (phase.canceling) stringResource(R.string.slice_canceling) else "${phase.percent}%  ${EngineTexts.of(phase.stage)}")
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
                        Text(stringResource(R.string.result_print_time, Format.duration(s.printTimeS)))
                        Text(stringResource(R.string.result_filament, Format.filament(s.filamentMm, s.filamentG)))
                        Text(stringResource(R.string.result_layers, s.layerCount))
                        if (s.cost.isFinite() && s.cost > 0) Text(stringResource(R.string.result_cost, Format.cost(s.cost)))
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.inner)) {
                Button(onClick = { onSave(phase.gcodeName) }, modifier = Modifier.testTag("save")) {
                    Text(stringResource(R.string.save_gcode))
                }
                OutlinedButton(onClick = { onShare(phase.gcode) }) { Text(stringResource(R.string.share_gcode)) }
                if (onPreviewGcode != null) {
                    OutlinedButton(onClick = onPreviewGcode, modifier = Modifier.testTag("previewGcode")) {
                        Text(stringResource(R.string.preview_gcode))
                    }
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

/**
 * The line that shows while the engine reads a model that takes long: a STEP file is made into a
 * mesh first. Cancel stops it and closes the model.
 */
@Composable
private fun ReadingStatus(reading: Progress, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().testTag("readingStatus"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LinearProgressIndicator(
            progress = { reading.percent.coerceIn(0, 100) / 100f },
            modifier = Modifier.fillMaxWidth().testTag("readingProgress"),
        )
        Text(stringResource(R.string.reading_progress, reading.percent.coerceIn(0, 100), EngineTexts.of(reading.stage)))
        Text(stringResource(R.string.reading_step_hint), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = onCancel, modifier = Modifier.testTag("cancelReading")) {
            Text(stringResource(R.string.cancel))
        }
    }
}
