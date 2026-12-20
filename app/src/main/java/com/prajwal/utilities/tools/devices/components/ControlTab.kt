package com.prajwal.utilities.tools.devices.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.prajwal.utilities.tools.devices.PlugDetailUiState
import com.prajwal.utilities.tools.devices.PlugDetailViewModel
import com.prajwal.utilities.tools.devices.data.BridgeError
import com.prajwal.utilities.tools.devices.model.DeviceFormat
import kotlinx.coroutines.delay

private val COUNTDOWN_PRESETS = listOf(30 * 60, 60 * 60, 2 * 60 * 60)

@Composable
fun ControlTab(
    state: PlugDetailUiState,
    viewModel: PlugDetailViewModel,
    onOpenBridgeSettings: () -> Unit
) {
    val plug = state.plug
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        state.stateError?.let { error ->
            // With a plug already on screen, an offline answer is shown by the offline card below.
            if (!(error is BridgeError.PlugOffline && plug != null)) {
                BridgeErrorCard(error, onRetry = viewModel::refreshState, onOpenSettings = onOpenBridgeSettings)
            }
        }

        if (plug == null) {
            if (state.stateError == null) LoadingBox(height = 240.dp)
            return@Column
        }

        if (plug.faults.isNotEmpty()) {
            FaultBanner(plug.faults)
        }

        if (!plug.online) {
            OfflineCard(lastSeen = plug.lastSeen)
        }

        PowerButton(
            isOn = state.displayOn,
            online = plug.online,
            // A failed poll (bridge unreachable, token) leaves only last-known state: don't switch on it.
            canSwitch = state.stateError == null,
            isSwitching = state.isSwitching,
            onClick = viewModel::toggle
        )

        Readings(
            powerW = plug.powerW,
            voltageV = plug.voltageV,
            currentMa = plug.currentMa,
            dimmed = !plug.online || state.displayOn == false
        )

        CountdownCard(state, viewModel, enabled = plug.online)

        Text(
            "Readings refresh every 5 s and can lag a few seconds behind a switch.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun PowerButton(isOn: Boolean?, online: Boolean, canSwitch: Boolean, isSwitching: Boolean, onClick: () -> Unit) {
    val on = isOn == true && online
    val bg by animateColorAsState(
        if (on) OnGreen else MaterialTheme.colorScheme.surfaceVariant, label = "powerBg"
    )
    val fg = if (on) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = onClick,
            enabled = online && canSwitch && isOn != null && !isSwitching,
            shape = CircleShape,
            color = bg,
            shadowElevation = if (on) 8.dp else 2.dp,
            modifier = Modifier.size(160.dp).semantics {
                contentDescription = if (on) "Turn off" else "Turn on"
            }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Default.PowerSettingsNew, contentDescription = null, tint = fg, modifier = Modifier.size(72.dp))
                if (isSwitching) CircularProgressIndicator(Modifier.size(150.dp), color = fg, strokeWidth = 3.dp)
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            when {
                !online -> "Offline"
                isOn == null -> "Unknown"
                isOn -> "On"
                else -> "Off"
            },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun Readings(powerW: Double?, voltageV: Double?, currentMa: Int?, dimmed: Boolean) {
    Card(Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(1.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            Reading("Power", DeviceFormat.formatWatts(powerW), dimmed)
            Reading("Voltage", DeviceFormat.formatVolts(voltageV), dimmed)
            Reading("Current", DeviceFormat.formatAmps(currentMa), dimmed)
        }
    }
}

@Composable
private fun Reading(label: String, value: String, dimmed: Boolean) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = if (dimmed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
        )
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun CountdownCard(state: PlugDetailUiState, viewModel: PlugDetailViewModel, enabled: Boolean) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val remaining = viewModel.countdownRemaining(state, now)
    val running = remaining > 0
    LaunchedEffect(state.countdownEndsAtMs) {
        now = System.currentTimeMillis()
        while (viewModel.countdownRemaining(state, now) > 0) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    var showCustom by remember { mutableStateOf(false) }
    // The plug *flips* its state when the countdown ends.
    val flipVerb = if (state.displayOn == true) "Turns off" else "Turns on"

    Card(Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(1.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Timer, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Timer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                if (state.isCountdownBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            }
            Spacer(Modifier.height(12.dp))
            if (running) {
                Text("$flipVerb in", style = MaterialTheme.typography.bodyMedium)
                Text(
                    DeviceFormat.formatCountdown(remaining),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))
                FilledTonalButton(onClick = { viewModel.setCountdown(0) }, enabled = enabled && !state.isCountdownBusy) {
                    Text("Cancel timer")
                }
            } else {
                Text(
                    "$flipVerb after:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    COUNTDOWN_PRESETS.forEach { secs ->
                        AssistChip(
                            onClick = { viewModel.setCountdown(secs) },
                            enabled = enabled && !state.isCountdownBusy,
                            label = { Text(DeviceFormat.formatDurationShort(secs)) }
                        )
                    }
                    AssistChip(
                        onClick = { showCustom = true },
                        enabled = enabled && !state.isCountdownBusy,
                        label = { Text("Custom") }
                    )
                }
            }
        }
    }

    if (showCustom) {
        CustomCountdownDialog(
            onConfirm = { secs ->
                showCustom = false
                viewModel.setCountdown(secs)
            },
            onDismiss = { showCustom = false }
        )
    }
}

@Composable
private fun CustomCountdownDialog(onConfirm: (Int) -> Unit, onDismiss: () -> Unit) {
    var hours by remember { mutableStateOf("0") }
    var minutes by remember { mutableStateOf("45") }
    val total = (hours.toIntOrNull() ?: 0) * 3600 + (minutes.toIntOrNull() ?: 0) * 60
    val valid = total in 60..86_400
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom timer") },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = hours,
                        onValueChange = { v -> hours = v.filter { it.isDigit() }.take(2) },
                        label = { Text("Hours") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = minutes,
                        onValueChange = { v -> minutes = v.filter { it.isDigit() }.take(4) },
                        label = { Text("Minutes") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (valid) "Flips after ${DeviceFormat.formatDurationShort(total)}" else "Between 1 minute and 24 hours",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (valid) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(total) }, enabled = valid) { Text("Start") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun FaultBanner(faults: List<String>) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = WarnAmber.copy(alpha = 0.18f))
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Warning, contentDescription = null, tint = WarnAmber)
            Spacer(Modifier.width(12.dp))
            Column {
                Text("Plug reports a fault", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    faults.joinToString(", ") { DeviceFormat.faultLabel(it) },
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@Composable
private fun OfflineCard(lastSeen: String?) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(online = false, size = 10.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    "Plug offline",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                if (lastSeen != null) {
                    "Last seen ${DeviceFormat.formatAgo(lastSeen)} (${DeviceFormat.formatDateTime(lastSeen)} IST). " +
                        "Check its power and Wi-Fi."
                } else {
                    "Not seen yet. Check its power and Wi-Fi."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}
