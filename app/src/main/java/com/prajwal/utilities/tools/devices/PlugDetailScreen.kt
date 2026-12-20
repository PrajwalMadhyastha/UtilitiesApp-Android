package com.prajwal.utilities.tools.devices

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.prajwal.utilities.tools.devices.components.ActivityTab
import com.prajwal.utilities.tools.devices.components.BridgeSettingsDialog
import com.prajwal.utilities.tools.devices.components.ControlTab
import com.prajwal.utilities.tools.devices.components.EnergyTab
import com.prajwal.utilities.tools.devices.components.PlugSettingsTab
import com.prajwal.utilities.tools.devices.components.SchedulesTab
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** How often the plug's live state is polled while this screen is in the foreground. */
private const val POLL_INTERVAL_MS = 5_000L

private enum class PlugTab(val title: String) {
    CONTROL("Control"), SCHEDULES("Schedules"), ENERGY("Energy"), ACTIVITY("Activity"), SETTINGS("Settings")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlugDetailScreen(
    viewModel: PlugDetailViewModel,
    bridgeViewModel: DevicesViewModel,
    onNavigateBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val bridgeState by bridgeViewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tab = PlugTab.entries[tabIndex]

    // Poll every 5 s while started; repeatOnLifecycle cancels the loop when the screen is
    // hidden or the app goes to the background, and restarts it (with an immediate fetch) on return.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                viewModel.pollState()
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    // History endpoints load only when their tab is first opened (then via refresh).
    LaunchedEffect(tab) {
        when (tab) {
            PlugTab.CONTROL -> Unit
            PlugTab.SCHEDULES -> if (!state.schedules.hasLoaded) viewModel.loadSchedules()
            PlugTab.ENERGY -> if (!state.energy.hasLoaded) viewModel.loadEnergy()
            PlugTab.ACTIVITY -> if (!state.events.hasLoaded) viewModel.loadEvents()
            PlugTab.SETTINGS -> if (!state.settings.hasLoaded) viewModel.loadSettings()
        }
    }

    LaunchedEffect(state.userMessage) {
        state.userMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearUserMessage()
        }
    }

    if (bridgeState.isSettingsOpen) {
        BridgeSettingsDialog(
            initialBaseUrl = bridgeState.config?.baseUrl.orEmpty(),
            initialToken = bridgeState.config?.token.orEmpty(),
            connectionTest = bridgeState.connectionTest,
            isTesting = bridgeState.isTestingConnection,
            onTest = bridgeViewModel::testConnection,
            onSave = { url, token ->
                bridgeViewModel.saveBridgeSettings(url, token)
                viewModel.refreshState()
            },
            onDismiss = { bridgeViewModel.setSettingsOpen(false) }
        )
    }
    val openBridgeSettings = { bridgeViewModel.setSettingsOpen(true) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.plug?.name ?: "Plug") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        when (tab) {
                            PlugTab.CONTROL -> viewModel.refreshState()
                            PlugTab.SCHEDULES -> viewModel.loadSchedules()
                            PlugTab.ENERGY -> viewModel.loadEnergy()
                            PlugTab.ACTIVITY -> viewModel.loadEvents()
                            PlugTab.SETTINGS -> viewModel.loadSettings()
                        }
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            ScrollableTabRow(selectedTabIndex = tabIndex, edgePadding = 8.dp) {
                PlugTab.entries.forEachIndexed { i, t ->
                    Tab(selected = i == tabIndex, onClick = { tabIndex = i }, text = { Text(t.title) })
                }
            }
            when (tab) {
                PlugTab.CONTROL -> ControlTab(state, viewModel, openBridgeSettings)
                PlugTab.SCHEDULES -> SchedulesTab(state, viewModel, openBridgeSettings)
                PlugTab.ENERGY -> EnergyTab(state, viewModel, openBridgeSettings)
                PlugTab.ACTIVITY -> ActivityTab(state, viewModel, openBridgeSettings)
                PlugTab.SETTINGS -> PlugSettingsTab(state, viewModel, openBridgeSettings)
            }
        }
    }
}
