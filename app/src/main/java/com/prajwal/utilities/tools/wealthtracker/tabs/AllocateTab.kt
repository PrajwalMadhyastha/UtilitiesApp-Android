package com.prajwal.utilities.tools.wealthtracker.tabs

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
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
import com.prajwal.utilities.tools.wealthtracker.data.AllocationTarget
import com.prajwal.utilities.tools.wealthtracker.data.LumpsumAllocator
import com.prajwal.utilities.tools.wealthtracker.data.MilestoneCalculator
import com.prajwal.utilities.tools.wealthtracker.data.db.HoldingEntity

/** Asset classes in the order the rest of the app lists them. Retirement (PF/NPS) can't take a lump sum. */
private val ALLOCATABLE_CLASS_ORDER = listOf("Equity", "Arbitrage", "Debt", "Gold", "Silver", "REITs")
private const val RETIREMENT_CLASS = "Retirement"

/**
 * Lump-sum allocation calculator: the user enters an amount and a % per asset class; each class's
 * share is split equally across the holdings ticked in it. Percentages are persisted via
 * [onPercentsChange]; the amount and the ticks reset each visit.
 */
@Composable
fun AllocateTab(
    holdings: List<HoldingEntity>,
    savedPercents: Map<String, Double>,
    onPercentsChange: (Map<String, Double>) -> Unit
) {
    val eligible = remember(holdings) {
        holdings.filter { it.assetClass != RETIREMENT_CLASS && it.unitsHeld > 0.0 }
    }
    val holdingsByClass = remember(eligible) {
        val grouped = eligible.groupBy { it.assetClass }
        val ordered = ALLOCATABLE_CLASS_ORDER.filter { it in grouped } + grouped.keys.filter { it !in ALLOCATABLE_CLASS_ORDER }.sorted()
        ordered.associateWith { cls -> grouped.getValue(cls).sortedBy { it.name.lowercase() } }
    }

    if (holdingsByClass.isEmpty()) {
        EmptyAllocateState()
        return
    }

    var amountText by remember { mutableStateOf("") }
    val percentTexts = remember { mutableStateMapOf<String, String>() }
    var percentsLoaded by remember { mutableStateOf(false) }
    var untickedIds by remember { mutableStateOf(setOf<Int>()) }

    // Saved percentages arrive asynchronously from DataStore: fill the fields once, then the
    // fields are the source of truth (so saving doesn't fight with typing).
    LaunchedEffect(savedPercents) {
        if (!percentsLoaded && savedPercents.isNotEmpty()) {
            savedPercents.forEach { (cls, pct) -> percentTexts.putIfAbsent(cls, formatPercent(pct)) }
            percentsLoaded = true
        }
    }

    fun percentOf(cls: String): Double = percentTexts[cls]?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: 0.0
    fun tickedIn(cls: String): List<HoldingEntity> = holdingsByClass[cls].orEmpty().filter { it.id !in untickedIds }

    val amount = amountText.toDoubleOrNull() ?: 0.0
    val targets = holdingsByClass.keys
        .filter { tickedIn(it).isNotEmpty() }
        .map { AllocationTarget(key = it, label = it, percent = percentOf(it)) }
    val result = LumpsumAllocator.allocate(amount, targets)
    val classAmounts = result.lines.associate { it.key to it.amount }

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
                        onValueChange = { text -> if (text.isEmpty() || text.matches(Regex("""\d*\.?\d{0,2}"""))) amountText = text },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Amount") },
                        prefix = { Text("₹") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    )
                    Text(
                        "Set a % for each asset class. Each class's share is split equally across the holdings you tick.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                    )
                }
            }
        }

        items(holdingsByClass.keys.toList(), key = { it }) { cls ->
            val ticked = tickedIn(cls)
            val classAmount = classAmounts[cls] ?: 0.0
            val holdingAmounts = LumpsumAllocator.splitEqually(classAmount, ticked.map { it.id.toString() })
            AssetClassCard(
                assetClass = cls,
                holdings = holdingsByClass.getValue(cls),
                percentText = percentTexts[cls].orEmpty(),
                classAmount = classAmount,
                showAmounts = amount > 0.0 && !result.isOverAllocated,
                isExcluded = ticked.isEmpty(),
                isTicked = { it.id !in untickedIds },
                amountFor = { holdingAmounts[it.id.toString()] ?: 0.0 },
                onPercentChange = { text ->
                    if (text.isEmpty() || text.matches(Regex("""\d{0,3}(\.\d{0,2})?"""))) {
                        percentTexts[cls] = text
                        percentsLoaded = true
                        onPercentsChange(
                            holdingsByClass.keys.associateWith { percentOf(it) }.filterValues { it > 0.0 }
                        )
                    }
                },
                onTickChange = { holding, tick ->
                    untickedIds = if (tick) untickedIds - holding.id else untickedIds + holding.id
                }
            )
        }

        item {
            AllocationSummaryCard(
                totalPercent = result.totalPercent,
                isOverAllocated = result.isOverAllocated,
                allocated = result.allocatedAmount,
                unallocated = result.unallocatedAmount,
                hasAmount = amount > 0.0
            )
        }
    }
}

@Composable
private fun AssetClassCard(
    assetClass: String,
    holdings: List<HoldingEntity>,
    percentText: String,
    classAmount: Double,
    showAmounts: Boolean,
    isExcluded: Boolean,
    isTicked: (HoldingEntity) -> Boolean,
    amountFor: (HoldingEntity) -> Double,
    onPercentChange: (String) -> Unit,
    onTickChange: (HoldingEntity, Boolean) -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(2.dp)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(assetClass, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        when {
                            isExcluded -> "Excluded: no holdings ticked"
                            showAmounts -> MilestoneCalculator.formatInrExact(classAmount)
                            else -> "${holdings.size} holding${if (holdings.size == 1) "" else "s"}"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isExcluded) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        fontWeight = if (showAmounts && !isExcluded) FontWeight.SemiBold else FontWeight.Normal
                    )
                }
                OutlinedTextField(
                    value = percentText,
                    onValueChange = onPercentChange,
                    modifier = Modifier.width(104.dp),
                    placeholder = { Text("0") },
                    suffix = { Text("%") },
                    singleLine = true,
                    enabled = !isExcluded,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            holdings.forEach { holding ->
                val ticked = isTicked(holding)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Checkbox(checked = ticked, onCheckedChange = { onTickChange(holding, it) })
                    Text(
                        holding.name,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (ticked) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (ticked && showAmounts) {
                        Text(
                            MilestoneCalculator.formatInrExact(amountFor(holding)),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AllocationSummaryCard(
    totalPercent: Double,
    isOverAllocated: Boolean,
    allocated: Double,
    unallocated: Double,
    hasAmount: Boolean
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (isOverAllocated) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SummaryRow("Total", "${formatPercent(totalPercent)}%", emphasise = true)
            when {
                isOverAllocated -> Text(
                    "Percentages add up to more than 100%. Reduce them to see the amounts.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                hasAmount -> {
                    SummaryRow("Allocated", MilestoneCalculator.formatInrExact(allocated))
                    if (unallocated > 0.0) SummaryRow("Not allocated", MilestoneCalculator.formatInrExact(unallocated))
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
                "Add holdings in the Holdings tab, then come back to split a lump sum across them.",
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
