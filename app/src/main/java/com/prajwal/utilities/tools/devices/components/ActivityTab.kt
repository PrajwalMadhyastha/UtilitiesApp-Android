package com.prajwal.utilities.tools.devices.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.prajwal.utilities.tools.devices.PlugDetailUiState
import com.prajwal.utilities.tools.devices.PlugDetailViewModel
import com.prajwal.utilities.tools.devices.data.network.DeviceEvent
import com.prajwal.utilities.tools.devices.model.DeviceFormat

@Composable
fun ActivityTab(
    state: PlugDetailUiState,
    viewModel: PlugDetailViewModel,
    onOpenBridgeSettings: () -> Unit
) {
    val section = state.events
    LazyColumn(contentPadding = PaddingValues(16.dp)) {
        section.error?.let { error ->
            item { BridgeErrorCard(error, onRetry = viewModel::loadEvents, onOpenSettings = onOpenBridgeSettings) }
        }
        val events = section.data?.let { DeviceFormat.mergeScheduleEvents(it) }
        when {
            events == null && section.isLoading -> item { LoadingBox() }
            events == null -> Unit
            events.isEmpty() -> item { EmptyBox("No activity yet.") }
            else -> itemsIndexed(events) { i, event ->
                EventRow(event)
                if (i < events.lastIndex) HorizontalDivider()
            }
        }
    }
}

@Composable
private fun EventRow(event: DeviceEvent) {
    val tone = DeviceFormat.eventTone(event.kind)
    val icon: ImageVector = when (event.kind) {
        "on", "off" -> Icons.Default.PowerSettingsNew
        "online" -> Icons.Default.Wifi
        "offline" -> Icons.Default.CloudOff
        "fault" -> Icons.Default.Warning
        "schedule", "schedule_failed" -> Icons.Default.Schedule
        else -> Icons.Default.Circle
    }
    val tint = when (tone) {
        DeviceFormat.EventTone.ON -> OnGreen
        DeviceFormat.EventTone.OFF -> OffGrey
        DeviceFormat.EventTone.WARNING -> WarnAmber
        DeviceFormat.EventTone.NEUTRAL -> MaterialTheme.colorScheme.primary
    }
    Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(DeviceFormat.eventText(event), style = MaterialTheme.typography.bodyLarge)
            Text(
                DeviceFormat.formatDateTime(event.time),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
