package com.prajwal.utilities.tools.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prajwal.utilities.tools.devices.data.BridgeConfig
import com.prajwal.utilities.tools.devices.data.BridgeError
import com.prajwal.utilities.tools.devices.data.BridgeResult
import com.prajwal.utilities.tools.devices.data.DevicesPreferences
import com.prajwal.utilities.tools.devices.data.DevicesRepository
import com.prajwal.utilities.tools.devices.data.PlugCommand
import com.prajwal.utilities.tools.devices.data.network.DeviceSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DevicesUiState(
    val config: BridgeConfig? = null,
    /** From GET /devices, which carries is_on / power_w for plugs: no per-plug calls needed. */
    val devices: List<DeviceSummary> = emptyList(),
    /** Plugs with a switch command in flight; their card shows the optimistic value. */
    val pendingSwitch: Map<String, Boolean> = emptyMap(),
    val isLoading: Boolean = false,
    val hasLoaded: Boolean = false,
    val error: BridgeError? = null,
    val isSettingsOpen: Boolean = false,
    val connectionTest: String? = null,
    val isTestingConnection: Boolean = false,
    val userMessage: String? = null
) {
    /** The last refresh failed, so the cards show last-known values and can't be switched. */
    val isStale: Boolean get() = error != null && devices.isNotEmpty()
}

/** Devices home: the device list plus the bridge URL / token settings. */
class DevicesViewModel(
    private val repository: DevicesRepository,
    private val preferences: DevicesPreferences
) : ViewModel() {

    private val _uiState = MutableStateFlow(DevicesUiState())
    val uiState: StateFlow<DevicesUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            preferences.config.collect { cfg -> _uiState.update { it.copy(config = cfg) } }
        }
    }

    /** Loads the device list (one call). Called when the screen starts and on refresh. */
    fun refresh() {
        if (_uiState.value.isLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            when (val result = repository.devices()) {
                is BridgeResult.Success -> _uiState.update {
                    it.copy(devices = result.data, isLoading = false, hasLoaded = true, error = null)
                }
                is BridgeResult.Failure -> _uiState.update {
                    it.copy(isLoading = false, hasLoaded = true, error = result.error)
                }
            }
        }
    }

    /** Quick toggle from the card: optimistic, rolled back if the bridge says no. */
    fun toggle(plugId: String) {
        val state = _uiState.value
        if (plugId in state.pendingSwitch) return
        val current = state.devices.firstOrNull { it.id == plugId }?.isOn
        val target = current?.not()
        val command = when (target) {
            true -> PlugCommand.ON
            false -> PlugCommand.OFF
            null -> PlugCommand.TOGGLE
        }
        viewModelScope.launch {
            if (target != null) _uiState.update { it.copy(pendingSwitch = it.pendingSwitch + (plugId to target)) }
            val result = repository.switchPlug(plugId, command)
            _uiState.update { s ->
                val base = s.copy(pendingSwitch = s.pendingSwitch - plugId)
                when (result) {
                    is BridgeResult.Success -> base.copy(
                        devices = s.devices.map { d ->
                            if (d.id == plugId) {
                                d.copy(online = result.data.online, isOn = result.data.isOn, powerW = result.data.powerW)
                            } else d
                        }
                    )
                    is BridgeResult.Failure -> base.copy(userMessage = result.error.message)
                }
            }
        }
    }

    fun setSettingsOpen(open: Boolean) {
        _uiState.update { it.copy(isSettingsOpen = open, connectionTest = null) }
    }

    fun saveBridgeSettings(baseUrl: String, token: String) {
        if (DevicesRepository.normaliseBaseUrl(baseUrl) == null) {
            _uiState.update { it.copy(connectionTest = BridgeError.InvalidUrl(baseUrl).message) }
            return
        }
        viewModelScope.launch {
            preferences.save(baseUrl, token)
            _uiState.update { it.copy(isSettingsOpen = false, connectionTest = null, userMessage = "Bridge settings saved") }
            refresh()
        }
    }

    /**
     * Checks the values typed in the dialog without saving them: /health (no token), then
     * /devices (token).
     */
    fun testConnection(baseUrl: String, token: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingConnection = true, connectionTest = null) }
            val probe = DevicesRepository(
                flowOf(BridgeConfig(baseUrl.trim(), token.trim().removePrefix("Bearer ").trim()))
            )
            val text = when (val health = probe.health()) {
                is BridgeResult.Failure -> health.error.message
                is BridgeResult.Success -> {
                    val version = health.data.version?.let { " v$it" } ?: ""
                    when (val devices = probe.devices()) {
                        is BridgeResult.Success -> "Connected to device-bridge$version · ${devices.data.size} device(s)"
                        is BridgeResult.Failure -> "Bridge$version is up, but: ${devices.error.message}"
                    }
                }
            }
            _uiState.update { it.copy(isTestingConnection = false, connectionTest = text) }
        }
    }

    fun clearUserMessage() {
        _uiState.update { it.copy(userMessage = null) }
    }
}
