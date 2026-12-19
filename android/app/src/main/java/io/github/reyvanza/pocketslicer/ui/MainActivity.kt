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
            .putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, null))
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

    private enum class Screen { MAIN, PROFILES, ADVANCED, ABOUT, PRINTER }

    companion object {
        /** No registered type exists; this one keeps the .gcode name in the save dialog. */
        const val GCODE_MIME = "text/x-gcode"
    }
}
