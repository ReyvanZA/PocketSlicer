package io.github.reyvanza.pocketslicer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.reyvanza.pocketslicer.R
import java.io.File

/**
 * Under a sliced result: "Send to printer" (upload only) and "Print" (upload
 * and start, after a confirmation), the upload's progress, and afterwards
 * "View in printer", which opens the file in Mainsail's G-code viewer.
 */
@Composable
fun SendToPrinter(
    gcode: File,
    state: PrinterUiState,
    onSend: (File, Boolean) -> Unit,
    onCancel: () -> Unit,
    onSetUp: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onStartMonitor: () -> Unit = {},
    onStopMonitor: () -> Unit = {},
) {
    val config = state.config
    if (config == null) {
        TextButton(onClick = onSetUp, modifier = Modifier.testTag("printerSetUp")) {
            Text(stringResource(R.string.printer_set_up))
        }
        return
    }
    var confirmPrint by rememberSaveable { mutableStateOf(false) }
    // A send for an earlier result does not belong under this one.
    val send = state.send
    val mine = when (send) {
        SendState.Idle -> false
        is SendState.Sending -> send.gcode == gcode
        is SendState.Sent -> send.gcode == gcode
        is SendState.Failed -> send.gcode == gcode
    }
    val sending = send is SendState.Sending

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { onSend(gcode, false) },
                enabled = !sending,
                modifier = Modifier.testTag("sendToPrinter"),
            ) { Text(stringResource(R.string.printer_send)) }
            Button(
                onClick = { confirmPrint = true },
                enabled = !sending,
                modifier = Modifier.testTag("printNow"),
            ) { Text(stringResource(R.string.printer_print)) }
        }
        if (mine) {
            when (send) {
                is SendState.Sending -> {
                    LinearProgressIndicator(
                        progress = { send.percent.coerceIn(0, 100) / 100f },
                        modifier = Modifier.fillMaxWidth().testTag("sendProgress"),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            if (send.percent < 100) stringResource(R.string.printer_sending, send.percent, config.address.host)
                            else stringResource(R.string.printer_waiting, config.address.host),
                            modifier = Modifier.weight(1f),
                        )
                        // Once all of it is sent the printer may already be printing it: no taking it back.
                        if (send.percent < 100) TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
                    }
                }
                is SendState.Sent -> {
                    Text(
                        when {
                            !send.print -> stringResource(R.string.printer_sent, send.remoteName)
                            send.printStarted -> stringResource(R.string.printer_printing, send.remoteName)
                            send.printQueued -> stringResource(R.string.printer_queued, send.remoteName)
                            else -> stringResource(R.string.printer_not_started, send.remoteName)
                        },
                        color = if (send.print && !send.printStarted && !send.printQueued) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.testTag("sendResult"),
                    )
                    if (send.print && send.printStarted) {
                        PrintMonitor(state.monitor, onStartMonitor, onStopMonitor)
                    }
                    if (send.print) {
                        OutlinedButton(onClick = { onOpenUrl(send.address.dashboardUrl) }, modifier = Modifier.testTag("openPrinter")) {
                            Text(stringResource(R.string.printer_open))
                        }
                    } else {
                        OutlinedButton(onClick = { onOpenUrl(send.address.viewerUrl(send.remoteName)) }, modifier = Modifier.testTag("viewInPrinter")) {
                            Text(stringResource(R.string.printer_view))
                        }
                    }
                }
                is SendState.Failed -> Text(
                    send.error,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("sendResult"),
                )
                SendState.Idle -> Unit
            }
        }
    }

    if (confirmPrint) {
        AlertDialog(
            onDismissRequest = { confirmPrint = false },
            title = { Text(stringResource(R.string.printer_confirm_title)) },
            text = { Text(stringResource(R.string.printer_confirm_text, gcode.name, config.address.host)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmPrint = false
                        onSend(gcode, true)
                    },
                    modifier = Modifier.testTag("confirmPrint"),
                ) { Text(stringResource(R.string.printer_print)) }
            },
            dismissButton = { TextButton(onClick = { confirmPrint = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Live progress and temperatures of the print just started; polls only while on screen. */
@Composable
fun PrintMonitor(monitor: MonitorState, onStart: () -> Unit, onStop: () -> Unit) {
    DisposableEffect(Unit) {
        onStart()
        onDispose(onStop)
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.testTag("printMonitor")) {
        when (monitor) {
            MonitorState.Idle, MonitorState.Connecting -> Text(stringResource(R.string.monitor_connecting))
            is MonitorState.Live -> MonitorBody(monitor.snapshot)
            is MonitorState.Lost -> {
                Text(
                    stringResource(R.string.monitor_lost, monitor.error),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("monitorLost"),
                )
                monitor.last?.let { MonitorBody(it) }
            }
        }
    }
}

@Composable
private fun MonitorBody(s: io.github.reyvanza.pocketslicer.printer.PrintSnapshot) {
    val pct = (s.progress * 100).toInt()
    val state = when (s.state) {
        "printing" -> stringResource(R.string.monitor_printing, pct)
        "paused" -> stringResource(R.string.monitor_paused, pct)
        "complete" -> stringResource(R.string.monitor_complete)
        "cancelled" -> stringResource(R.string.monitor_cancelled)
        "error" -> stringResource(R.string.monitor_error, s.message)
        else -> stringResource(R.string.monitor_standby)
    }
    Text(state, style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("monitorState"))
    LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
    Text(
        stringResource(R.string.monitor_temps, s.hotendTemp.toInt(), s.hotendTarget.toInt(), s.bedTemp.toInt(), s.bedTarget.toInt()),
        modifier = Modifier.testTag("monitorTemps"),
    )
    Text(stringResource(R.string.monitor_elapsed, formatDuration(s.elapsedSeconds)))
}

/** 3725 -> "1 h 02 min"; under an hour "5 min 07 s". */
fun formatDuration(seconds: Int): String {
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    val sec = seconds % 60
    return if (h > 0) String.format(java.util.Locale.ROOT, "%d h %02d min", h, m) else String.format(java.util.Locale.ROOT, "%d min %02d s", m, sec)
}
