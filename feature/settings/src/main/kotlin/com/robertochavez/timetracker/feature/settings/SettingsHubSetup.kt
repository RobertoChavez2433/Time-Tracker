package com.robertochavez.timetracker.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.robertochavez.timetracker.core.designsystem.TimeTrackerPrimaryButton
import com.robertochavez.timetracker.core.designsystem.TimeTrackerTestTags
import com.robertochavez.timetracker.core.sync.HubProviderGateState

@Composable
internal fun HubSetup(state: SettingsUiState, viewModel: SettingsViewModel) {
    var endpoint by rememberSaveable(state.hubReceiverEndpoint) { mutableStateOf(state.hubReceiverEndpoint) }
    SettingsGroup("Receiver connection") {
        OutlinedTextField(
            endpoint,
            { endpoint = it },
            label = { Text("HTTPS receiver address") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("settings_receiver_endpoint"),
        )
        OutlinedTextField(
            viewModel.receiverToken,
            { viewModel.receiverToken = it },
            label = { Text("Receiver credential") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().testTag("settings_receiver_credential"),
        )
        TimeTrackerPrimaryButton(
            if (state.runningAction == "receiver") "Saving…" else "Save connection",
            { viewModel.saveHubReceiver(endpoint) },
            enabled = endpoint.isNotBlank() && viewModel.receiverToken.isNotBlank() && state.runningAction == null,
            modifier = Modifier.testTag("settings_receiver_save"),
        )
    }
    SettingsNote("The credential is encrypted on this phone. Only date and project summaries are delivered.")
    SettingsNote("All available history is included. Delivery is requested every 30 minutes while connected; Android may delay it.")
    SettingsNote("Received means the receiver stored the records safely. Notion filing may still be pending.")
}

internal fun LazyListScope.hubChecks(state: SettingsUiState, viewModel: SettingsViewModel) {
    item {
        SettingsGroup("Connection check status") {
            Column(Modifier.padding(12.dp).testTag(TimeTrackerTestTags.SETTINGS_HUB_PROVIDER_STATUS)) {
                SettingsNote(providerGateSummary(state.hubProviderGateState))
            }
        }
    }
    item {
        TimeTrackerPrimaryButton(
            if (state.runningAction == "provider") "Checking…" else "Check folder access",
            viewModel::verifyHubProvider,
            Modifier.testTag(TimeTrackerTestTags.SETTINGS_HUB_VERIFY_PROVIDER_BUTTON),
            enabled = state.hubOutboxConfigured && state.runningAction == null,
        )
    }
    if (!state.hubOutboxConfigured) item { SettingsNote("Choose an outbox folder in connection setup first.") }
    if (state.hubProviderGateState == HubProviderGateState.BASIC_PASSED || state.hubProviderGateState == HubProviderGateState.FULL_FAILED) {
        item {
            SettingsNote(
                "On the work phone, verify access after app restart and reboot, a background WorkManager write, receipt reading, " +
                    "and unattended OneDrive sync to the work laptop. Record the result only after completing those checks.",
            )
        }
        item { RecordProviderGateButton(viewModel::recordFullHubProviderGate) }
    }
}

internal fun providerGateSummary(state: HubProviderGateState): String = when (state) {
    HubProviderGateState.NOT_RUN -> "Folder access has not been checked"
    HubProviderGateState.BASIC_PASSED -> "Folder check passed · work-phone verification still required"
    HubProviderGateState.BASIC_FAILED -> "Folder check failed · Notion fallback available"
    HubProviderGateState.FULL_PASSED -> "Work-phone verification passed"
    HubProviderGateState.FULL_FAILED -> "Work-phone verification failed · Notion fallback available"
}

@Composable
private fun RecordProviderGateButton(onResult: (Boolean) -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    TimeTrackerPrimaryButton("Record verification result", { confirming = true })
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Work-phone verification") },
            text = { Text("Have all restart, reboot, background-write, receipt and laptop-sync checks passed on the work phone?") },
            confirmButton = {
                TextButton({
                    confirming = false
                    onResult(true)
                }) { Text("All checks passed") }
            },
            dismissButton = {
                Column {
                    TextButton({
                        confirming = false
                        onResult(false)
                    }) { Text("A check failed") }
                    TextButton({ confirming = false }) { Text("Cancel") }
                }
            },
        )
    }
}

@Composable
internal fun DiscardFailedRecordsButton(state: SettingsUiState, discard: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    TextButton({ confirming = true }, enabled = state.runningAction == null) { Text("Discard failed sync records") }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Discard failed sync records?") },
            text = { Text("This discards ${state.hubFailedCount} failed queue records. Local tracking history is unchanged.") },
            confirmButton = {
                TextButton({
                    confirming = false
                    discard()
                }) { Text("Discard") }
            },
            dismissButton = { TextButton({ confirming = false }) { Text("Cancel") } },
        )
    }
}
