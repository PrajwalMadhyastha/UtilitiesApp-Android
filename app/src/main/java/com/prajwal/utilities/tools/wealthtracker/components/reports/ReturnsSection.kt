package com.prajwal.utilities.tools.wealthtracker.components.reports

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.prajwal.utilities.tools.wealthtracker.data.PortfolioXirr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val XirrColor = Color(0xFF6366F1)
private val GainColor = Color(0xFF16A34A)

private fun formatPct(pct: Double): String = "${if (pct >= 0) "+" else ""}${"%.2f".format(pct)}%"

@Composable
fun ReturnsSection(absoluteReturnPct: Double, xirr: PortfolioXirr.Result?) {
    val sinceFormat = remember { SimpleDateFormat("MMM yyyy", Locale.getDefault()) }
    val returnPositive = absoluteReturnPct >= 0
    val returnColor = if (returnPositive) GainColor else MaterialTheme.colorScheme.error
    Card(modifier = Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(2.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Absolute Return
                Card(
                    modifier = Modifier.weight(1f),
                    colors = CardDefaults.cardColors(containerColor = returnColor.copy(alpha = 0.1f))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Abs Ret", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            formatPct(absoluteReturnPct),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = returnColor
                        )
                    }
                }
                // XIRR
                val portfolioXirr = xirr?.xirr
                val xirrPositive = portfolioXirr != null && portfolioXirr >= 0
                Card(
                    modifier = Modifier.weight(1f),
                    colors = CardDefaults.cardColors(
                        containerColor = if (xirrPositive) XirrColor.copy(alpha = 0.1f)
                        else MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("XIRR", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (portfolioXirr != null) {
                            Text(
                                formatPct(portfolioXirr * 100),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (xirrPositive) XirrColor else MaterialTheme.colorScheme.error
                            )
                            xirr.firstFlowAt?.let { since ->
                                Text(
                                    "since ${sinceFormat.format(Date(since))}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            Text(
                                "—",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                if (xirr == null) "Calculating…" else "Not enough history",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // XIRR by asset class
            val byClass = xirr?.byAssetClass.orEmpty()
            if (byClass.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "XIRR by asset class",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    byClass.forEach { (assetClass, classXirr) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(assetClass, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                classXirr?.let { formatPct(it * 100) } ?: "—",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = when {
                                    classXirr == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                    classXirr >= 0 -> GainColor
                                    else -> MaterialTheme.colorScheme.error
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
