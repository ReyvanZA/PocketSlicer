package io.github.reyvanza.pocketslicer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.reyvanza.pocketslicer.R
import io.github.reyvanza.pocketslicer.printer.PrinterType
import io.github.reyvanza.pocketslicer.printer.WebcamConfig

@Composable
fun PrinterScreen(controller: PrinterController, onBack: () -> Unit) {
    val state by controller.state.collectAsStateWithLifecycle()
    BackHandler(onBack = onBack)
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            controller.messageShown()
        }
    }
    var address by remember { mutableStateOf(state.config?.address?.toString().orEmpty()) }
    var apiKey by remember { mutableStateOf(state.config?.apiKey.orEmpty()) }
    var type by rememberSaveable { mutableStateOf(state.config?.type ?: PrinterType.KLIPPER) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var keyError by rememberSaveable { mutableStateOf<String?>(null) }
    var camOn by rememberSaveable { mutableStateOf(state.config?.webcam?.enabled ?: false) }
    var camUrl by remember { mutableStateOf(state.config?.webcam?.url.orEmpty()) }
    var camError by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        controller.clearCheck()
        controller.clearCameraLookup()
    }
    // A test that found the other kind of printer at the address sets the type to what it found.
    val found = (state.check as? CheckState.Ok)?.status?.type
    LaunchedEffect(found) {
        if (found != null && found != type) type = found
    }
    val octoPrint = type == PrinterType.OCTOPRINT

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(onClick = onBack) { Text("‹ " + stringResource(R.string.back)) }
            Text(stringResource(R.string.printer_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.printer_explained), style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                for (t in PrinterType.entries) {
                    FilterChip(
                        selected = type == t,
                        onClick = {
                            if (type != t) {
                                type = t
                                error = null
                                keyError = null
                                controller.clearCheck()
                                controller.clearCameraLookup()
                            }
                        },
                        label = { Text(stringResource(if (t == PrinterType.OCTOPRINT) R.string.printer_type_octoprint else R.string.printer_type_klipper)) },
                        modifier = Modifier.testTag("printerType_" + t.id),
                    )
                }
            }
            OutlinedTextField(
                value = address,
                onValueChange = {
                    address = InputRules.address(it, address)
                    error = null
                    controller.clearCheck()
                },
                label = { Text(stringResource(if (octoPrint) R.string.printer_address_octoprint else R.string.printer_address)) },
                placeholder = { Text("192.168.1.50") },
                singleLine = true,
                isError = error != null,
                supportingText = {
                    Text(error ?: stringResource(if (octoPrint) R.string.printer_address_help_octoprint else R.string.printer_address_help))
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth().testTag("printerAddress"),
            )
            OutlinedTextField(
                value = apiKey,
                onValueChange = {
                    apiKey = InputRules.apiKey(it, apiKey)
                    keyError = null
                    controller.clearCheck()
                },
                label = { Text(stringResource(if (octoPrint) R.string.printer_api_key_octoprint else R.string.printer_api_key)) },
                singleLine = true,
                isError = keyError != null,
                visualTransformation = PasswordVisualTransformation(),
                supportingText = {
                    Text(keyError ?: stringResource(if (octoPrint) R.string.printer_api_key_help_octoprint else R.string.printer_api_key_help))
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth().testTag("printerApiKey"),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.webcam_switch), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.webcam_switch_help), style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = camOn, onCheckedChange = { camOn = it; camError = null }, modifier = Modifier.testTag("webcamSwitch"))
            }
            if (camOn) {
                OutlinedTextField(
                    value = camUrl,
                    onValueChange = { camUrl = InputRules.url(it, camUrl); camError = null; controller.clearCameraLookup() },
                    label = { Text(stringResource(R.string.webcam_url)) },
                    placeholder = { Text("/webcam/?action=stream") },
                    singleLine = true,
                    isError = camError != null,
                    supportingText = { Text(camError ?: stringResource(R.string.webcam_url_help)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth().testTag("webcamUrl"),
                )
                OutlinedButton(
                    onClick = { controller.findCameras(address, apiKey, type) },
                    enabled = state.cameraLookup != CameraLookup.Looking,
                    modifier = Modifier.testTag("webcamFind"),
                ) { Text(stringResource(R.string.webcam_find)) }
                when (val l = state.cameraLookup) {
                    CameraLookup.Idle -> Unit
                    CameraLookup.Looking -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    is CameraLookup.Found -> for (c in l.cameras) {
                        TextButton(
                            onClick = { camUrl = c.url; camError = null; controller.clearCameraLookup() },
                            modifier = Modifier.testTag("webcamSuggestion"),
                        ) { Text("${c.name}: ${c.url}") }
                    }
                    is CameraLookup.Failed -> Text(l.error, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("webcamLookupError"))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { controller.test(address, apiKey, type) },
                    enabled = state.check != CheckState.Checking,
                    modifier = Modifier.testTag("printerTest"),
                ) { Text(stringResource(R.string.printer_test)) }
                Button(
                    onClick = {
                        val problem = controller.save(address, apiKey, camOn, camUrl, type)
                        camError = problem?.takeIf { it == WebcamConfig.NEEDS_ADDRESS || it == WebcamConfig.NOT_AN_ADDRESS }
                        keyError = problem?.takeIf { it == PrinterController.NEEDS_KEY }
                        error = problem.takeIf { camError == null && keyError == null }
                        if (problem == null) onBack()
                    },
                    modifier = Modifier.testTag("printerSave"),
                ) { Text(stringResource(R.string.printer_save)) }
            }
            when (val c = state.check) {
                CheckState.Idle -> Unit
                CheckState.Checking -> LinearProgressIndicator(Modifier.fillMaxWidth())
                is CheckState.Ok -> Text(
                    when (c.status.type) {
                        PrinterType.KLIPPER -> if (c.status.ready) {
                            stringResource(R.string.printer_test_ready, c.status.version)
                        } else {
                            stringResource(R.string.printer_test_not_ready, c.status.state)
                        }
                        PrinterType.OCTOPRINT -> if (c.status.ready) {
                            stringResource(R.string.printer_test_ready_octoprint, c.status.version)
                        } else {
                            stringResource(R.string.printer_test_not_ready_octoprint, c.status.state, c.status.version)
                        }
                    },
                    color = if (c.status.ready) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.testTag("printerCheck"),
                )
                is CheckState.Failed -> Text(
                    c.error,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("printerCheck"),
                )
            }
            if (state.config != null) {
                TextButton(
                    onClick = {
                        controller.forget()
                        address = ""
                        apiKey = ""
                        type = PrinterType.KLIPPER
                        camOn = false
                        camUrl = ""
                    },
                    enabled = state.send !is SendState.Sending,
                ) { Text(stringResource(R.string.printer_forget)) }
            }
        }
    }
}
