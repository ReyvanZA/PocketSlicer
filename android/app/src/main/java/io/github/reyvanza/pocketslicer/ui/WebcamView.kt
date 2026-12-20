package io.github.reyvanza.pocketslicer.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.printer.PrinterConfig
import io.github.reyvanza.pocketslicer.printer.WebcamSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The printer's live camera. Shows nothing at all when the camera is off in the
 * printer settings. Reads only while on screen, and reconnects on "Try again".
 */
@Composable
fun WebcamView(config: PrinterConfig, source: WebcamSource) {
    val url = config.webcam.resolve(config.address) ?: return
    var frame by remember(url) { mutableStateOf<Bitmap?>(null) }
    var error by remember(url) { mutableStateOf<String?>(null) }
    var attempt by remember(url) { mutableIntStateOf(0) }
    LaunchedEffect(url, attempt) {
        error = null
        try {
            source.frames(url, config).collect { bytes ->
                // Decoding a picture is work for a background thread.
                val bmp = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
                if (bmp != null) frame = bmp
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().testTag("webcam")) {
        Text(stringResource(R.string.webcam_title), style = MaterialTheme.typography.titleSmall)
        val f = frame
        if (f != null) {
            Image(
                bitmap = f.asImageBitmap(),
                contentDescription = stringResource(R.string.webcam_title),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().aspectRatio(f.width.toFloat() / f.height.coerceAtLeast(1)).testTag("webcamFrame"),
            )
        } else if (error == null) {
            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).testTag("webcamLoading"))
        }
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("webcamError"))
            TextButton(onClick = { attempt++ }, modifier = Modifier.testTag("webcamRetry")) { Text(stringResource(R.string.webcam_retry)) }
        }
    }
}
