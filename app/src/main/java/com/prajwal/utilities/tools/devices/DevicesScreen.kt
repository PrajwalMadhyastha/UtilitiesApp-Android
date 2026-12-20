package com.prajwal.utilities.tools.devices

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeviceUnknown
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.prajwal.utilities.tools.devices.components.BridgeErrorCard
import com.prajwal.utilities.tools.devices.components.BridgeSettingsDialog
import com.prajwal.utilities.tools.devices.components.EmptyBox
import com.prajwal.utilities.tools.devices.components.LoadingBox
import com.prajwal.utilities.tools.devices.components.OnGreen
import com.prajwal.utilities.tools.devices.components.StatusDot
import com.prajwal.utilities.tools.devices.data.network.DeviceSummary
import com.prajwal.utilities.tools.devices.model.DeviceFormat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(
    viewModel: DevicesViewModel,
    onOpenPlug: (plugId: String) -> Unit,
    onNavigateBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    // Refresh each time the screen comes back to the foreground (no polling on the list).
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.refresh() }
    }

    LaunchedEffect(state.userMessage) {
        state.userMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearUserMessage()
        }
    }

    if (state.isSettingsOpen) {
        BridgeSettingsDialog(
            initialBaseUrl = state.config?.baseUrl.orEmpty(),
            initialToken = state.config?.token.orEmpty(),
            connectionTest = state.connectionTest,
            isTesting = state.isTestingConnection,
            onTest = viewModel::testConnection,
            onSave = viewModel::saveBridgeSettings,
            onDismiss = { viewModel.setSettingsOpen(false) }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Devices") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::refresh, enabled = !state.isLoading) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                    IconButton(onClick = { viewModel.setSettingsOpen(true) }) {
                        Icon(Icons.Default.Settings, contentDescription = "Bridge settings")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.isLoading && state.hasLoaded) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                state.error?.let { error ->
                    item {
                        BridgeErrorCard(
                            error = error,
                            onRetry = viewModel::refresh,
                            onOpenSettings = { viewModel.setSettingsOpen(true) }
                        )
                    }
                }
                when {
                    !state.hasLoaded -> item { LoadingBox() }
                    state.devices.isEmpty() && state.error == null -> item {
                        EmptyBox("The bridge has no devices yet.")
                    }
                    else -> items(state.devices, key = { it.id }) { device ->
                        if (device.isPlug) {
                            PlugCard(
                                device = device,
                                pendingOn = state.pendingSwitch[device.id],
                                stale = state.isStale,
                                onToggle = { viewModel.toggle(device.id) },
                                onClick = { onOpenPlug(device.id) }
                            )
                        } else {
                            UnsupportedDeviceCard(device)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlugCard(
    device: DeviceSummary,
    pendingOn: Boolean?,
    stale: Boolean,
    onToggle: () -> Unit,
    onClick: () -> Unit
) {
    val online = device.online
    val isOn = pendingOn ?: device.isOn
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Default.Lightbulb,
                contentDescription = null,
                tint = if (isOn == true && online) OnGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(36.dp)
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!stale) StatusDot(online)
                    if (!stale) Spacer(Modifier.width(6.dp))
                    val status = (if (stale) "Last known · " else "") + when {
                        !online -> "Offline"
                        isOn == true -> "On · ${DeviceFormat.formatWatts(device.powerW)}"
                        isOn == false -> "Off"
                        else -> "Online"
                    }
                    Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (pendingOn != null) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Switch(
                checked = isOn == true,
                onCheckedChange = { onToggle() },
                enabled = online && !stale && pendingOn == null && device.isOn != null
            )
        }
    }
}

@Composable
private fun UnsupportedDeviceCard(device: DeviceSummary) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.DeviceUnknown, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(16.dp))
            Column {
                Text(device.name, style = MaterialTheme.typography.titleSmall)
                Text(
                    "${device.type.replaceFirstChar { it.uppercase() }} · not supported in this app yet",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
