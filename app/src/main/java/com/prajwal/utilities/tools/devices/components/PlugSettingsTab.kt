package com.prajwal.utilities.tools.devices.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.prajwal.utilities.tools.devices.PlugDetailUiState
import com.prajwal.utilities.tools.devices.PlugDetailViewModel
import com.prajwal.utilities.tools.devices.data.network.PlugSettingsPatch
import com.prajwal.utilities.tools.devices.model.DeviceFormat

@Composable
fun PlugSettingsTab(
    state: PlugDetailUiState,
    viewModel: PlugDetailViewModel,
    onOpenBridgeSettings: () -> Unit
) {
    val section = state.settings
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        section.error?.let { BridgeErrorCard(it, onRetry = viewModel::loadSettings, onOpenSettings = onOpenBridgeSettings) }
        if (state.isSavingSettings) LinearProgressIndicator(Modifier.fillMaxWidth())

        val settings = section.data
        if (settings == null) {
            if (section.isLoading) LoadingBox()
        } else {
            val enabled = !state.isSavingSettings
            OptionCard(
                title = "After a power cut",
                options = DeviceFormat.POWER_ON_BEHAVIOURS,
                selected = settings.powerOnBehaviour,
                enabled = enabled,
                onSelect = { viewModel.updateSettings(PlugSettingsPatch(powerOnBehaviour = it)) }
            )
            OptionCard(
                title = "Indicator LED",
                options = DeviceFormat.LED_MODES,
                selected = settings.ledMode,
                enabled = enabled,
                onSelect = { viewModel.updateSettings(PlugSettingsPatch(ledMode = it)) }
            )
            Card(Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(1.dp)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Child lock", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Disables the plug's physical button",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.childLock == true,
                        onCheckedChange = { viewModel.updateSettings(PlugSettingsPatch(childLock = it)) },
                        enabled = enabled && settings.childLock != null
                    )
                }
            }
        }
        Text(
            "Bridge URL and token are under Devices → settings (gear icon).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.clickable(onClick = onOpenBridgeSettings)
        )
    }
}

@Composable
private fun OptionCard(
    title: String,
    options: List<Pair<String, String>>,
    selected: String?,
    enabled: Boolean,
    onSelect: (String) -> Unit
) {
    Card(Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(1.dp)) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            if (selected == null) {
                Text(
                    "The plug didn't report this setting.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
            options.forEach { (value, label) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = value == selected,
                            enabled = enabled,
                            role = Role.RadioButton,
                            onClick = { if (value != selected) onSelect(value) }
                        )
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = value == selected, onClick = null, enabled = enabled)
                    Text(label, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}
