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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.reyvanza.pocketslicer.R

/** Printer settings: the Mainsail address, an optional API key, a connection test. */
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
    var address by rememberSaveable { mutableStateOf(state.config?.address?.toString().orEmpty()) }
    var apiKey by rememberSaveable { mutableStateOf(state.config?.apiKey.orEmpty()) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    // A test result left from a visit before belongs to other values.
    LaunchedEffect(Unit) { controller.clearCheck() }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(onClick = onBack) { Text("‹ " + stringResource(R.string.back)) }
            Text(stringResource(R.string.printer_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.printer_explained), style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = address,
                onValueChange = {
                    address = it
                    error = null
                    controller.clearCheck()
                },
                label = { Text(stringResource(R.string.printer_address)) },
                placeholder = { Text("192.168.1.50") },
                singleLine = true,
                isError = error != null,
                supportingText = { Text(error ?: stringResource(R.string.printer_address_help)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth().testTag("printerAddress"),
            )
            OutlinedTextField(
                value = apiKey,
                onValueChange = {
                    apiKey = it
                    controller.clearCheck()
                },
                label = { Text(stringResource(R.string.printer_api_key)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                supportingText = { Text(stringResource(R.string.printer_api_key_help)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth().testTag("printerApiKey"),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { controller.test(address, apiKey) },
                    enabled = state.check != CheckState.Checking,
                    modifier = Modifier.testTag("printerTest"),
                ) { Text(stringResource(R.string.printer_test)) }
                Button(
                    onClick = {
                        error = controller.save(address, apiKey)
                        if (error == null) onBack()
                    },
                    modifier = Modifier.testTag("printerSave"),
                ) { Text(stringResource(R.string.printer_save)) }
            }
            when (val c = state.check) {
                CheckState.Idle -> Unit
                CheckState.Checking -> LinearProgressIndicator(Modifier.fillMaxWidth())
                is CheckState.Ok -> Text(
                    if (c.status.ready) {
                        stringResource(R.string.printer_test_ready, c.status.moonrakerVersion)
                    } else {
                        stringResource(R.string.printer_test_not_ready, c.status.klippyState)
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
                    },
                    enabled = state.send !is SendState.Sending,
                ) { Text(stringResource(R.string.printer_forget)) }
            }
        }
    }
}
