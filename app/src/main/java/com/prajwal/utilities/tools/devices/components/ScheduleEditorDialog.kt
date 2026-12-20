package com.prajwal.utilities.tools.devices.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.prajwal.utilities.tools.devices.data.network.Schedule
import com.prajwal.utilities.tools.devices.data.network.ScheduleRequest
import com.prajwal.utilities.tools.devices.model.DeviceFormat

private val ACTIONS = listOf("on" to "On", "off" to "Off", "toggle" to "Toggle")

/** Add (existing == null) or edit a schedule. Time is entered in IST, 24 h. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ScheduleEditorDialog(
    existing: Schedule?,
    isSaving: Boolean,
    onSave: (ScheduleRequest) -> Unit,
    onDismiss: () -> Unit
) {
    val initialTime = existing?.let { DeviceFormat.parseHhMm(it.time) } ?: (8 to 0)
    val timeState = rememberTimePickerState(initialHour = initialTime.first, initialMinute = initialTime.second, is24Hour = true)
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var days by remember { mutableStateOf(existing?.days?.toSet() ?: DeviceFormat.EVERY_DAY) }
    var action by remember { mutableStateOf(existing?.action ?: "on") }
    var enabled by remember { mutableStateOf(existing?.enabled ?: true) }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text(if (existing == null) "New schedule" else "Edit schedule") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Time (IST)", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(8.dp))
                // The dial is tapped, not typed: TimeInput's text fields proved unreliable with
                // some keyboards (the hour field could get stuck).
                TimePicker(state = timeState, modifier = Modifier.align(Alignment.CenterHorizontally))

                Text("Action", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(8.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    ACTIONS.forEachIndexed { i, (value, label) ->
                        SegmentedButton(
                            selected = action == value,
                            onClick = { action = value },
                            shape = SegmentedButtonDefaults.itemShape(index = i, count = ACTIONS.size)
                        ) { Text(label) }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Text("Days", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DeviceFormat.DAY_SHORT.forEachIndexed { i, label ->
                        FilterChip(
                            selected = i in days,
                            onClick = { days = if (i in days) days - i else days + i },
                            label = { Text(label) }
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AssistChip(onClick = { days = DeviceFormat.EVERY_DAY }, label = { Text("Every day") })
                    AssistChip(onClick = { days = DeviceFormat.WEEKDAYS }, label = { Text("Weekdays") })
                    AssistChip(onClick = { days = DeviceFormat.WEEKENDS }, label = { Text("Weekends") })
                }
                if (days.isEmpty()) {
                    Text("Pick at least one day", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }

                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(60) },
                    label = { Text("Name (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Enabled", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = days.isNotEmpty() && !isSaving,
                onClick = {
                    onSave(
                        ScheduleRequest(
                            name = name.trim(),
                            time = DeviceFormat.formatHhMm(timeState.hour, timeState.minute),
                            days = days.sorted(),
                            action = action,
                            enabled = enabled
                        )
                    )
                }
            ) { Text(if (isSaving) "Saving…" else "Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !isSaving) { Text("Cancel") } }
    )
}
