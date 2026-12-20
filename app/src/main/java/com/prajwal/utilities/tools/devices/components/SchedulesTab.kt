package com.prajwal.utilities.tools.devices.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.prajwal.utilities.tools.devices.PlugDetailUiState
import com.prajwal.utilities.tools.devices.PlugDetailViewModel
import com.prajwal.utilities.tools.devices.data.network.Schedule
import com.prajwal.utilities.tools.devices.model.DeviceFormat

@Composable
fun SchedulesTab(
    state: PlugDetailUiState,
    viewModel: PlugDetailViewModel,
    onOpenBridgeSettings: () -> Unit
) {
    // The editor is open while adding, or while a schedule is being edited.
    var editing by remember { mutableStateOf<Schedule?>(null) }
    var adding by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<Schedule?>(null) }
    val section = state.schedules

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            section.error?.let { error ->
                item { BridgeErrorCard(error, onRetry = viewModel::loadSchedules, onOpenSettings = onOpenBridgeSettings) }
            }
            val list = section.data
            when {
                list == null && section.isLoading -> item { LoadingBox() }
                list == null -> Unit
                list.isEmpty() -> item { EmptyBox("No schedules yet. Add one to switch the plug automatically.") }
                else -> {
                    item {
                        Text(
                            "Times are IST (24 h).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    items(list, key = { it.id }) { schedule ->
                        ScheduleRow(
                            schedule = schedule,
                            busy = schedule.id in state.scheduleBusyIds,
                            onToggle = { viewModel.setScheduleEnabled(schedule, it) },
                            onEdit = { editing = schedule },
                            onDelete = { confirmDelete = schedule }
                        )
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = { adding = true },
            icon = { Icon(Icons.Default.Add, contentDescription = null) },
            text = { Text("Add schedule") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
        )
    }

    if (adding || editing != null) {
        ScheduleEditorDialog(
            existing = editing,
            isSaving = state.isSavingSchedule,
            onSave = { request ->
                viewModel.saveSchedule(editing, request) {
                    adding = false
                    editing = null
                }
            },
            onDismiss = {
                adding = false
                editing = null
            }
        )
    }

    confirmDelete?.let { schedule ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete schedule?") },
            text = {
                Text(
                    "\"${schedule.name.ifBlank { "Unnamed" }}\" — ${DeviceFormat.actionLabel(schedule.action).lowercase()} " +
                        "at ${schedule.time}, ${DeviceFormat.daysSummary(schedule.days).lowercase()}. This can't be undone."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteSchedule(schedule)
                    confirmDelete = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ScheduleRow(
    schedule: Schedule,
    busy: Boolean,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onEdit),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        schedule.time,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (schedule.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        DeviceFormat.actionLabel(schedule.action),
                        style = MaterialTheme.typography.titleSmall,
                        color = when (schedule.action) {
                            "on" -> OnGreen
                            "off" -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.padding(bottom = 3.dp)
                    )
                }
                val subtitle = listOf(schedule.name, DeviceFormat.daysSummary(schedule.days))
                    .filter { it.isNotBlank() }.joinToString(" · ")
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                schedule.lastRun?.let {
                    Text(
                        "Last ran ${DeviceFormat.formatDateTime(it)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Switch(checked = schedule.enabled, onCheckedChange = onToggle, enabled = !busy)
            IconButton(onClick = onDelete, enabled = !busy) {
                Icon(Icons.Default.Delete, contentDescription = "Delete schedule")
            }
        }
    }
}
