package com.prajwal.utilities.tools.wealthtracker.tabs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.prajwal.utilities.tools.wealthtracker.data.AllocationGroup
import com.prajwal.utilities.tools.wealthtracker.data.AllocationResult
import com.prajwal.utilities.tools.wealthtracker.data.AllocationTarget
import com.prajwal.utilities.tools.wealthtracker.data.LumpsumAllocator
import com.prajwal.utilities.tools.wealthtracker.data.MilestoneCalculator
import com.prajwal.utilities.tools.wealthtracker.data.db.HoldingEntity

private val PERCENT_INPUT = Regex("""\d{0,3}(\.\d{0,2})?""")
private val AMOUNT_INPUT = Regex("""\d*\.?\d{0,2}""")

/**
 * Lump-sum allocation calculator, two levels:
 *  1. a % of the lump sum per group (asset class × instrument type, e.g. "Equity · Mutual funds");
 *  2. a % of the group's amount per holding. Holdings without a % get nothing; the rest of the
 *     group's amount is shown as not yet assigned.
 * Both levels of % are saved; the amount resets each visit. Groups at 0% are collapsed until tapped.
 */
@Composable
fun AllocateTab(
    holdings: List<HoldingEntity>,
    savedGroupPercents: Map<String, Double>,
    savedHoldingPercents: Map<String, Double>,
    onGroupPercentsChange: (Map<String, Double>) -> Unit,
    onHoldingPercentsChange: (Map<String, Double>) -> Unit
) {
    val groups = remember(holdings) { LumpsumAllocator.groupHoldings(holdings) }
    if (groups.isEmpty()) {
        EmptyAllocateState()
        return
    }

    var amountText by remember { mutableStateOf("") }
    val groupTexts = remember { mutableStateMapOf<String, String>() }
    val holdingTexts = remember { mutableStateMapOf<String, String>() }
    var groupsLoaded by remember { mutableStateOf(false) }
    var holdingsLoaded by remember { mutableStateOf(false) }
    var manuallyExpanded by remember { mutableStateOf(setOf<String>()) }

    // Saved %s arrive asynchronously from DataStore: fill the fields once, then the fields are the
    // source of truth (so saving doesn't fight with typing).
    LaunchedEffect(savedGroupPercents) {
        if (!groupsLoaded && savedGroupPercents.isNotEmpty()) {
            savedGroupPercents.forEach { (k, v) -> groupTexts.putIfAbsent(k, formatPercent(v)) }
            groupsLoaded = true
        }
    }
    LaunchedEffect(savedHoldingPercents) {
        if (!holdingsLoaded && savedHoldingPercents.isNotEmpty()) {
            savedHoldingPercents.forEach { (k, v) -> holdingTexts.putIfAbsent(k, formatPercent(v)) }
            holdingsLoaded = true
        }
    }

    fun parsePercent(text: String?): Double = text?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 0.0
    fun positivePercents(texts: Map<String, String>): Map<String, Double> =
        texts.mapValues { parsePercent(it.value) }.filterValues { it > 0.0 }

    val amount = amountText.toDoubleOrNull() ?: 0.0
    val groupResult = LumpsumAllocator.allocate(
        amount,
        groups.map { AllocationTarget(it.key, it.label, parsePercent(groupTexts[it.key])) }
    )
    val groupAmounts = groupResult.lines.associate { it.key to it.amount }
    val holdingResults = groups.associate { group ->
        group.key to LumpsumAllocator.allocate(
            groupAmounts[group.key] ?: 0.0,
            group.holdings.map { AllocationTarget(it.id.toString(), it.name, parsePercent(holdingTexts[it.id.toString()])) }
        )
    }
    val assignedTotal = holdingResults.values.sumOf { it.allocatedAmount }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Lump sum to invest", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { if (it.isEmpty() || it.matches(AMOUNT_INPUT)) amountText = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Amount") },
                        prefix = { Text("₹") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    )
                    Text(
                        "Give each group a % of the lump sum, then give the holdings you want to buy a % of their group.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                    )
                }
            }
        }

        items(groups, key = { it.key }) { group ->
            val groupPercent = parsePercent(groupTexts[group.key])
            GroupCard(
                group = group,
                percentText = groupTexts[group.key].orEmpty(),
                groupAmount = groupAmounts[group.key] ?: 0.0,
                holdingResult = holdingResults.getValue(group.key),
                showAmounts = amount > 0.0 && !groupResult.isOverAllocated,
                expanded = groupPercent > 0.0 || group.key in manuallyExpanded,
                holdingPercentText = { holdingTexts[it.id.toString()].orEmpty() },
                onToggleExpanded = {
                    manuallyExpanded = if (group.key in manuallyExpanded) manuallyExpanded - group.key else manuallyExpanded + group.key
                },
                onPercentChange = { text ->
                    if (text.isEmpty() || text.matches(PERCENT_INPUT)) {
                        groupTexts[group.key] = text
                        groupsLoaded = true
                        // Only current groups: drops stale keys such as v1's class-only "Equity".
                        onGroupPercentsChange(positivePercents(groupTexts).filterKeys { k -> groups.any { it.key == k } })
                    }
                },
                onHoldingPercentChange = { holding, text ->
                    if (text.isEmpty() || text.matches(PERCENT_INPUT)) {
                        holdingTexts[holding.id.toString()] = text
                        holdingsLoaded = true
                        onHoldingPercentsChange(positivePercents(holdingTexts))
                    }
                }
            )
        }

        item {
            AllocationSummaryCard(
                groupResult = groupResult,
                assigned = assignedTotal,
                hasAmount = amount > 0.0
            )
        }
    }
}

@Composable
private fun GroupCard(
    group: AllocationGroup,
    percentText: String,
    groupAmount: Double,
    holdingResult: AllocationResult,
    showAmounts: Boolean,
    expanded: Boolean,
    holdingPercentText: (HoldingEntity) -> String,
    onToggleExpanded: () -> Unit,
    onPercentChange: (String) -> Unit,
    onHoldingPercentChange: (HoldingEntity, String) -> Unit
) {
    val holdingAmounts = holdingResult.lines.associate { it.key to it.amount }
    Card(modifier = Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(2.dp)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onToggleExpanded),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(group.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        if (showAmounts && groupAmount > 0.0) MilestoneCalculator.formatInrExact(groupAmount)
                        else "${group.holdings.size} holding${if (group.holdings.size == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = if (showAmounts && groupAmount > 0.0) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
                PercentField(value = percentText, onValueChange = onPercentChange)
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse ${group.label}" else "Expand ${group.label}"
                )
            }

            if (expanded) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                group.holdings.forEach { holding ->
                    val holdingAmount = holdingAmounts[holding.id.toString()] ?: 0.0
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                holding.name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (showAmounts && holdingAmount > 0.0) {
                                Text(
                                    MilestoneCalculator.formatInrExact(holdingAmount),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        PercentField(value = holdingPercentText(holding), onValueChange = { onHoldingPercentChange(holding, it) })
                    }
                }
                GroupFooter(holdingResult = holdingResult, showAmounts = showAmounts && groupAmount > 0.0)
            }
        }
    }
}

/** Under an expanded group: how much of it is assigned to holdings, or an error over 100%. */
@Composable
private fun GroupFooter(holdingResult: AllocationResult, showAmounts: Boolean) {
    val text = when {
        holdingResult.isOverAllocated ->
            "Holding %s add up to ${formatPercent(holdingResult.totalPercent)}%. Keep them at 100% or less."
        holdingResult.totalPercent <= 0.0 -> "Set a % on the holdings you want to buy."
        showAmounts && holdingResult.unallocatedAmount > 0.0 ->
            "${formatPercent(holdingResult.totalPercent)}% assigned · ${MilestoneCalculator.formatInrExact(holdingResult.unallocatedAmount)} left to assign"
        else -> "${formatPercent(holdingResult.totalPercent)}% of this group assigned"
    }
    Text(
        text,
        modifier = Modifier.padding(top = 4.dp),
        style = MaterialTheme.typography.bodySmall,
        color = if (holdingResult.isOverAllocated) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun PercentField(value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.width(96.dp),
        placeholder = { Text("0") },
        suffix = { Text("%") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
    )
}

@Composable
private fun AllocationSummaryCard(groupResult: AllocationResult, assigned: Double, hasAmount: Boolean) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (groupResult.isOverAllocated) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SummaryRow("Total", "${formatPercent(groupResult.totalPercent)}%", emphasise = true)
            when {
                groupResult.isOverAllocated -> Text(
                    "Group percentages add up to more than 100%. Reduce them to see the amounts.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                hasAmount -> {
                    SummaryRow("To groups", MilestoneCalculator.formatInrExact(groupResult.allocatedAmount))
                    SummaryRow("Assigned to holdings", MilestoneCalculator.formatInrExact(assigned))
                    val unassigned = groupResult.allocatedAmount - assigned
                    if (unassigned > 0.0) SummaryRow("Not yet assigned", MilestoneCalculator.formatInrExact(unassigned))
                    if (groupResult.unallocatedAmount > 0.0) SummaryRow("Not allocated", MilestoneCalculator.formatInrExact(groupResult.unallocatedAmount))
                }
                else -> Text(
                    "Enter an amount to see how much goes where.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SummaryRow(label: String, value: String, emphasise: Boolean = false) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.bodyLarge, fontWeight = if (emphasise) FontWeight.Bold else FontWeight.SemiBold)
    }
}

@Composable
private fun EmptyAllocateState() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(32.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
            )
            Text("No holdings to allocate to", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                "Add stocks, ETFs or mutual funds in the Holdings tab, then come back to split a lump sum across them.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** 82.0 -> "82", 33.33 -> "33.33". */
private fun formatPercent(value: Double): String =
    if (value == Math.floor(value)) value.toLong().toString() else "%.2f".format(value).trimEnd('0').trimEnd('.')
