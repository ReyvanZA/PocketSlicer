package io.github.reyvanza.pocketslicer.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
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
import io.github.reyvanza.pocketslicer.log.LogReport
import io.github.reyvanza.pocketslicer.log.Logcat
import io.github.reyvanza.pocketslicer.log.Redactor
import io.github.reyvanza.pocketslicer.model.ModelFiles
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

    /** The exported log is written to the cache first, so a rotation between the dialog and its result loses nothing. */
    private val createLog = registerForActivityResult(ActivityResultContracts.CreateDocument(LOG_MIME)) { uri ->
        if (uri != null) saveLog(uri)
    }

    private val pickProfile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importProfile(uri)
    }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Slicing works either way; without the permission the progress notification is hidden.
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            MaterialTheme {
                var screen by rememberSaveable { mutableStateOf(Screen.MAIN) }
                var tab by rememberSaveable { mutableStateOf(MainTab.SLICE) }
                when (screen) {
                    Screen.MAIN -> SliceScreen(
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
                        onProfiles = { screen = Screen.PROFILES },
                        onUseProjectSettings = viewModel::useProjectSettings,
                        onAdvanced = { screen = Screen.ADVANCED },
                        onAbout = { screen = Screen.ABOUT },
                        onLog = { screen = Screen.LOG },
                        printer = viewModel.printer,
                        onPrinterSettings = { screen = Screen.PRINTER },
                        onOpenUrl = ::openUrl,
                        tab = tab,
                        onTab = { tab = it },
                    )
                    Screen.PRINTER -> PrinterScreen(
                        controller = viewModel.printer,
                        onBack = { screen = Screen.MAIN },
                    )
                    Screen.PROFILES -> ProfilesScreen(
                        controller = viewModel.profiles,
                        onImport = { pickProfile.launch(ProfileFiles.PICKER_MIME_TYPES) },
                        onBack = { screen = Screen.MAIN },
                    )
                    Screen.ADVANCED -> AdvancedScreen(
                        advanced = viewModel.advanced,
                        controller = viewModel.controller,
                        onBack = { screen = Screen.MAIN },
                    )
                    Screen.LOG -> LogScreen(
                        load = ::buildLog,
                        onShare = ::shareLog,
                        onSave = { text -> if (stageLog(text) != null) createLog.launch(logFileName()) else logFailed() },
                        onBack = { screen = Screen.MAIN },
                    )
                    Screen.ABOUT -> AboutScreen(
                        reports = PocketSlicerApp.reports(application),
                        readLegal = { path -> runCatching { assets.open(path).use { it.reader().readText() } }.getOrDefault("") },
                        onOpenSource = ::openSource,
                        onShareReports = ::shareText,
                        onBack = { screen = Screen.MAIN },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** "Open with" (ACTION_VIEW) and the share sheet (ACTION_SEND). */
    private fun handleIntent(intent: Intent?) {
        // A browser shares a page's address as text; a file manager shares the file itself.
        if (intent?.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            viewModel.shareLink(intent.getStringExtra(Intent.EXTRA_TEXT))
            return
        }
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        } ?: return
        viewModel.open(uri)
    }

    private fun openSource() = openUrl(BuildConfig.SOURCE_URL)

    /** Opens a web page in the browser, e.g. the printer's Mainsail. */
    private fun openUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
    }

    /** Crash reports go out only when the user shares them (AboutScreen). */
    private fun shareText(text: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, getString(R.string.crash_reports_subject))
            .putExtra(Intent.EXTRA_TEXT, redactor().redact(text))
        startActivity(Intent.createChooser(send, null))
    }

    /** The app log and crash reports, with the printer address and API key hidden. */
    private fun buildLog(): String {
        val crashes = runCatching { PocketSlicerApp.reports(application).shareText() }
            .getOrElse { "(could not read the crash reports: ${it.message ?: it.javaClass.simpleName})" }
        return LogReport.build(PocketSlicerApp.about(), Logcat().read(), crashes, redactor())
    }

    /** Hides the saved printer address and API key (and anything shaped like them) from text that leaves the viewer. */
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

    private enum class Screen { MAIN, PROFILES, ADVANCED, ABOUT, PRINTER, LOG }

    companion object {
        /** No registered type exists; this one keeps the .gcode name in the save dialog. */
        const val GCODE_MIME = "text/x-gcode"
        const val LOG_MIME = "text/plain"
        private const val LOG_FILE = "pocketslicer-log.txt"
    }
}
