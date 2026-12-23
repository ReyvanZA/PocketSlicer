package io.github.reyvanza.pocketslicer.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import io.github.reyvanza.pocketslicer.BuildConfig
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.crash.PocketSlicerApp
import io.github.reyvanza.pocketslicer.log.LogClearMark
import io.github.reyvanza.pocketslicer.log.LogReport
import io.github.reyvanza.pocketslicer.log.Logcat
import io.github.reyvanza.pocketslicer.log.Redactor
import io.github.reyvanza.pocketslicer.model.ModelFiles
import io.github.reyvanza.pocketslicer.model.UriPolicy
import io.github.reyvanza.pocketslicer.profile.ProfileFiles
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import java.io.File

class MainActivity : ComponentActivity() {

    private val viewModel: SliceViewModel by viewModels()

    private val pickModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.open(uri)
    }

    private val createGcode = registerForActivityResult(ActivityResultContracts.CreateDocument(GCODE_MIME)) { uri ->
        if (uri != null) viewModel.save(uri, displayName(uri) ?: "G-code")
    }

    private val createLog = registerForActivityResult(ActivityResultContracts.CreateDocument(LOG_MIME)) { uri ->
        if (uri != null) saveLog(uri)
    }

    private val pickProfile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importProfile(uri)
    }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            MaterialTheme {
                var navState by rememberSaveable { mutableStateOf(BackStack.START.encode()) }
                val nav = BackStack.decode(navState)
                BackHandler(enabled = nav.canGoBack) { nav.back()?.let { navState = it.encode() } }
                val goBack = { nav.back()?.let { navState = it.encode() }; Unit }
                fun open(route: Route) { navState = nav.open(route).encode() }
                when (nav.current) {
                    Route.PREPARE, Route.SLICE, Route.PRINT -> SliceScreen(
                        controller = viewModel.controller,
                        profiles = viewModel.profiles,
                        onOpen = { pickModel.launch(ModelFiles.PICKER_MIME_TYPES) },
                        onOpenLink = viewModel::openLink,
                        sharedLink = viewModel.sharedLink,
                        onSlice = {
                            askForNotificationsOnce()
                            viewModel.controller.slice()
                        },
                        onSave = { name -> createGcode.launch(name) },
                        onShare = ::share,
                        onProfiles = { open(Route.PROFILES) },
                        onUseProjectSettings = viewModel::useProjectSettings,
                        onEditProfile = { id -> viewModel.editor.open(id); open(Route.PRESET_EDIT) },
                        onSaveToProfile = viewModel::saveToProfile,
                        onAdvanced = { open(Route.ADVANCED) },
                        onCalibrate = viewModel::calibrate,
                        onSaveCalibration = viewModel::saveCalibration,
                        onAbout = { open(Route.ABOUT) },
                        onLog = { open(Route.LOG) },
                        printer = viewModel.printer,
                        onPrinterSettings = { open(Route.PRINTER) },
                        onOpenUrl = ::openUrl,
                        destination = nav.destination,
                        onDestination = { navState = nav.goTo(it).encode() },
                    )
                    Route.PRINTER -> PrinterScreen(
                        controller = viewModel.printer,
                        onBack = goBack,
                    )
                    Route.PROFILES -> ProfilesScreen(
                        controller = viewModel.profiles,
                        onImport = { pickProfile.launch(ProfileFiles.PICKER_MIME_TYPES) },
                        onEdit = { id -> viewModel.editor.open(id); open(Route.PRESET_EDIT) },
                        onBack = goBack,
                    )
                    Route.PRESET_EDIT -> PresetEditScreen(
                        editor = viewModel.editor,
                        profiles = viewModel.profiles,
                        onBack = goBack,
                    )
                    Route.ADVANCED -> AdvancedScreen(
                        advanced = viewModel.advanced,
                        controller = viewModel.controller,
                        onBack = goBack,
                    )
                    Route.LOG -> LogScreen(
                        load = ::buildLog,
                        onShare = ::shareLog,
                        onSave = { text -> if (stageLog(text) != null) createLog.launch(logFileName()) else logFailed() },
                        onClear = { LogClearMark.clear() },
                        onBack = goBack,
                    )
                    Route.ABOUT -> AboutScreen(
                        reports = PocketSlicerApp.reports(application),
                        readLegal = { path -> runCatching { assets.open(path).use { it.reader().readText() } }.getOrDefault("") },
                        onOpenSource = ::openSource,
                        onShareReports = ::shareText,
                        onBack = goBack,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        // Extras are read only for a share, and a bundle that cannot be read counts as empty:
        // reading any extra unpacks them all, which throws on a class of the sending app.
        val sharing = intent.action == Intent.ACTION_SEND
        val text = if (sharing) runCatching { intent.getStringExtra(Intent.EXTRA_TEXT) }.getOrNull() else null
        val shared = if (sharing) runCatching { IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) }.getOrNull() else null
        val uri = when (UriPolicy.incoming(intent.action, intent.type, text, shared != null)) {
            UriPolicy.Incoming.NOTHING -> return
            UriPolicy.Incoming.LINK -> return viewModel.shareLink(text)
            UriPolicy.Incoming.VIEWED_FILE -> intent.data
            UriPolicy.Incoming.SHARED_FILE -> shared
        } ?: return
        if (!UriPolicy.isOpenableScheme(uri.scheme)) return
        viewModel.open(uri)
    }

    private fun openSource() = openUrl(BuildConfig.SOURCE_URL)

    private fun openUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
    }

    private fun shareText(text: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.crash_reports_subject))
            .putExtra(Intent.EXTRA_TEXT, redactor().redact(text))
        startActivity(Intent.createChooser(send, null))
    }

    private fun buildLog(): String {
        val cleared = LogClearMark.clearedAt
        val crashes = if (cleared != null) "(cleared)" else runCatching { PocketSlicerApp.reports(application).shareText() }
            .getOrElse { "(could not read the crash reports: ${it.message ?: it.javaClass.simpleName})" }
        return LogReport.build(PocketSlicerApp.about(), Logcat(Logcat.commandFor(cleared)).read(), crashes, redactor())
    }

    private fun redactor(): Redactor {
        val config = viewModel.printer.state.value.config
        return Redactor(listOfNotNull(config?.apiKey, config?.address?.toString(), config?.address?.host))
    }

    private fun logFile() = File(cacheDir, "log/$LOG_FILE")

    private fun logFileName(): String {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.ROOT).format(java.util.Date())
        return "pocketslicer-log-$stamp.txt"
    }

    private fun stageLog(text: String): File? = runCatching {
        logFile().also { it.parentFile?.mkdirs(); it.writeText(text) }
    }.getOrNull()

    private fun shareLog(text: String) {
        val file = stageLog(text) ?: return logFailed()
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(LOG_MIME)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.log_subject))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, getString(R.string.log_subject)))
    }

    private fun logFailed() =
        android.widget.Toast.makeText(this, R.string.log_save_failed, android.widget.Toast.LENGTH_SHORT).show()

    private fun saveLog(uri: Uri) {
        val ok = runCatching {
            contentResolver.openOutputStream(uri)?.use { out -> logFile().inputStream().use { it.copyTo(out) } } != null
        }.getOrDefault(false)
        android.widget.Toast.makeText(this, if (ok) R.string.log_saved else R.string.log_save_failed, android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun share(gcode: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", gcode)
        val send = Intent(Intent.ACTION_SEND)
            .setType(GCODE_MIME)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, gcode.name))
    }

    private fun askForNotificationsOnce() {
        if (Build.VERSION.SDK_INT < 33) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        if (prefs.getBoolean("asked_notifications", false)) return
        prefs.edit { putBoolean("asked_notifications", true) }
        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun displayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
        }

    companion object {
        const val GCODE_MIME = "text/x-gcode"
        const val LOG_MIME = "text/plain"
        private const val LOG_FILE = "pocketslicer-log.txt"
    }
}
