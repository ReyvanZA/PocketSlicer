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
import io.github.reyvanza.pocketslicer.model.ModelFiles
import java.io.File

class MainActivity : ComponentActivity() {

    private val viewModel: SliceViewModel by viewModels()

    private val pickModel = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.open(uri)
    }

    private val createGcode = registerForActivityResult(ActivityResultContracts.CreateDocument(GCODE_MIME)) { uri ->
        if (uri != null) viewModel.save(uri, displayName(uri) ?: "G-code")
    }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Slicing works either way; without the permission the progress notification is hidden.
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            SliceScreen(
                controller = viewModel.controller,
                onOpen = { pickModel.launch(ModelFiles.PICKER_MIME_TYPES) },
                onSlice = {
                    askForNotificationsOnce()
                    viewModel.controller.slice()
                },
                onSave = { name -> createGcode.launch(name) },
                onShare = ::share,
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** "Open with" (ACTION_VIEW) and the share sheet (ACTION_SEND). */
    private fun handleIntent(intent: Intent?) {
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        } ?: return
        viewModel.open(uri)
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
        /** No registered type exists; this one keeps the .gcode name in the save dialog. */
        const val GCODE_MIME = "text/x-gcode"
    }
}
