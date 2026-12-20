package com.prajwal.utilities.tools.devices.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.prajwal.utilities.tools.devices.PlugDetailUiState
import com.prajwal.utilities.tools.devices.PlugDetailViewModel
import com.prajwal.utilities.tools.devices.data.EnergyPeriod
import com.prajwal.utilities.tools.devices.data.network.EnergySummary
import com.prajwal.utilities.tools.devices.data.network.PowerSample
import com.prajwal.utilities.tools.devices.model.DeviceFormat
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnergyTab(
    state: PlugDetailUiState,
    viewModel: PlugDetailViewModel,
    onOpenBridgeSettings: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val periods = listOf(EnergyPeriod.DAY to "Daily · 30 days", EnergyPeriod.MONTH to "Monthly · 12 months")
            periods.forEachIndexed { i, (period, label) ->
                SegmentedButton(
                    selected = state.energyPeriod == period,
                    onClick = { viewModel.setEnergyPeriod(period) },
                    shape = SegmentedButtonDefaults.itemShape(index = i, count = periods.size)
                ) { Text(label) }
            }
        }

        val energy = state.energy
        energy.error?.let { BridgeErrorCard(it, onRetry = viewModel::loadEnergy, onOpenSettings = onOpenBridgeSettings) }
        when {
            energy.data != null -> EnergyCard(energy.data, state.energyPeriod)
            energy.isLoading -> LoadingBox(height = 260.dp)
        }

        val power = state.power
        if (energy.error == null) {
            power.error?.let { BridgeErrorCard(it, onRetry = viewModel::loadEnergy, onOpenSettings = onOpenBridgeSettings) }
        }
        when {
            power.data != null -> PowerCard(power.data)
            power.isLoading -> LoadingBox(height = 200.dp)
        }

        Text(
            "History starts on 20 Dec 2026. Days with no reported energy are estimated from per-minute power.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun EnergyCard(summary: EnergySummary, period: EnergyPeriod) {
    Card(Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(2.dp)) {
        Column(Modifier.padding(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Total(DeviceFormat.formatKwh(summary.totalKwh), "Energy")
                Total(DeviceFormat.formatCost(summary.totalCost, summary.currency), "Cost")
                Total(DeviceFormat.formatCost(summary.ratePerKwh, summary.currency), "per kWh")
            }
            Spacer(Modifier.height(16.dp))
            val buckets = summary.buckets.sortedBy { it.period }
            if (buckets.isEmpty() || buckets.all { it.kwh <= 0.0 }) {
                EmptyBox(
                    if (period == EnergyPeriod.DAY) "No energy recorded in the last 30 days yet."
                    else "No energy recorded in the last 12 months yet."
                )
            } else {
                val max = buckets.maxOf { it.kwh }
                EnergyBarChart(
                    values = buckets.map { it.kwh },
                    startLabel = DeviceFormat.bucketLabel(buckets.first().period),
                    endLabel = DeviceFormat.bucketLabel(buckets.last().period),
                    maxLabel = "max ${DeviceFormat.formatKwh(max)}"
                )
                val last = buckets.last()
                Spacer(Modifier.height(8.dp))
                Text(
                    "${if (period == EnergyPeriod.DAY) "Today" else "This month"}: " +
                        "${DeviceFormat.formatKwh(last.kwh)} · ${DeviceFormat.formatCost(last.cost, summary.currency)}" +
                        if (last.kwhReported <= 0.0 && last.kwh > 0.0) " (estimated)" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun Total(value: String, label: String) {
    Column {
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val hourFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

@Composable
private fun PowerCard(samples: List<PowerSample>) {
    val now = remember(samples) { ZonedDateTime.now(DeviceFormat.IST) }
    val points = remember(samples, now) { DeviceFormat.powerChartPoints(samples, now, 24) }
    Card(Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(2.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Power · last 24 h", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            if (points.isEmpty()) {
                EmptyBox("No power samples in the last 24 hours yet.")
            } else {
                val maxW = points.maxOf { it.second }
                val avgOn = samples.filter { it.isOn && it.powerW > 0 }.map { it.powerW }.average().takeIf { !it.isNaN() }
                PowerLineChart(
                    points = points,
                    gapThreshold = DeviceFormat.powerGapThreshold(24),
                    startLabel = now.minusHours(24).format(hourFmt),
                    endLabel = "now",
                    maxLabel = "max ${DeviceFormat.formatWatts(maxW)}"
                )
                avgOn?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Average while on: ${DeviceFormat.formatWatts(it)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
