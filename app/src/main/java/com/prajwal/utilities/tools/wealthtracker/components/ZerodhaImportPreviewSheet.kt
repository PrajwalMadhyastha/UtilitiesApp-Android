package com.prajwal.utilities.tools.wealthtracker.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.prajwal.utilities.tools.wealthtracker.ZerodhaImportSelection
import com.prajwal.utilities.tools.wealthtracker.data.MilestoneCalculator
import com.prajwal.utilities.tools.wealthtracker.data.brokerimport.HoldingImportPlan
import com.prajwal.utilities.tools.wealthtracker.data.brokerimport.PlannedTrade
import com.prajwal.utilities.tools.wealthtracker.data.brokerimport.TradebookImportPlan
import com.prajwal.utilities.tools.wealthtracker.data.brokerimport.ZerodhaTradebookParser
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionType
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

private data class RowChoice(
    val include: Boolean,
    val replaceExisting: Boolean,
    val adjustments: List<PlannedTrade> = emptyList()
)

private const val UNITS_EPSILON = 0.001

/** Whether importing the row with this choice would write anything at all. */
private fun HoldingImportPlan.writesSomething(choice: RowChoice): Boolean =
    newTrades.isNotEmpty() || choice.adjustments.isNotEmpty() || (choice.replaceExisting && entriesToReplace.isNotEmpty())

/**
 * Keeps a row's selection in step with its units: a change that breaks the match unselects it,
 * so the import never silently doubles (or under-counts) a holding, and a change that restores
 * the match selects it again, as adding a bonus/split does.
 */
private fun HoldingImportPlan.guarded(old: RowChoice, new: RowChoice): RowChoice {
    val wasMatching = unitsMatch(old.replaceExisting, old.adjustments)
    val nowMatching = unitsMatch(new.replaceExisting, new.adjustments)
    return when {
        wasMatching && !nowMatching -> new.copy(include = false)
        !wasMatching && nowMatching && writesSomething(new) -> new.copy(include = true)
        else -> new
    }
}

private fun fmtUnits(units: Double): String =
    if (abs(units - Math.rint(units)) < 1e-9) "%.0f".format(Locale.US, units)
    else "%.3f".format(Locale.US, units).trimEnd('0').trimEnd('.')

private fun istDateFormat(pattern: String) =
    SimpleDateFormat(pattern, Locale.getDefault()).apply { timeZone = ZerodhaTradebookParser.IST }

/**
 * Shows what a Zerodha tradebook import will do, per holding, before anything is written.
 * The user picks holdings, whether to replace the app's own entries from the tradebook's first day
 * on (earlier ones are always kept), and adds bonus/split adjustments (zero-cost BUYs) where the
 * units don't line up.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZerodhaImportPreviewSheet(
    plan: TradebookImportPlan,
    /** Display names of the picked files, in pick order (the index a repeated block names). */
    fileNames: List<String>,
    skippedLines: Int,
    amfiUnavailable: Boolean,
    onConfirm: (List<ZerodhaImportSelection>) -> Unit,
    onDismiss: () -> Unit,
    onExportDetails: () -> Unit = {}
) {
    val choices = remember(plan) {
        mutableStateMapOf<Int, RowChoice>().apply {
            plan.holdings.forEach { p ->
                // Units that still differ after replacing start unticked: the owner checks them first.
                put(p.holding.id, RowChoice(include = p.includeByDefault, replaceExisting = p.entriesToReplace.isNotEmpty()))
            }
        }
    }
    var adjustmentFor by remember { mutableStateOf<HoldingImportPlan?>(null) }
    var showUnmatched by remember { mutableStateOf(false) }

    adjustmentFor?.let { p ->
        val choice = choices.getValue(p.holding.id)
        val missing = p.appUnits - p.projectedUnits(choice.replaceExisting, choice.adjustments)
        BonusSplitDialog(
            holdingName = p.holding.name.ifBlank { p.symbol },
            // Only suggest units when the shortfall can't come from replacing app entries. If it can,
            // the missing units may be a missing year's tradebook, a double import or real trades the
            // file predates, and a pre-filled bonus would paper over that. The owner types the units.
            suggestedUnits = if (
                missing > 0 && !(choice.replaceExisting && p.entriesToReplace.isNotEmpty())
            ) missing else 0.0,
            onDismiss = { adjustmentFor = null },
            onAdd = { trade ->
                val adjustments = choice.adjustments + trade
                choices[p.holding.id] = choice.copy(
                    adjustments = adjustments,
                    include = choice.include || p.unitsMatch(choice.replaceExisting, adjustments)
                )
                adjustmentFor = null
            }
        )
    }

    val selectedCount = plan.holdings.count { p ->
        choices[p.holding.id]?.let { it.include && p.writesSomething(it) } == true
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
        ) {
            Text("Import Zerodha tradebook", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Nothing is saved until you tap Import. After import, the trades set each holding's units.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (amfiUnavailable) {
                Spacer(Modifier.height(8.dp))
                WarningLine("Couldn't load the AMFI list, so mutual funds can't be matched. Check your connection and try again.")
            }
            if (skippedLines > 0) {
                Spacer(Modifier.height(8.dp))
                WarningLine("$skippedLines row(s) couldn't be read and were skipped.")
            }
            if (plan.fileSpans.isNotEmpty()) {
                val spanFmt = remember { istDateFormat("dd MMM yy") }
                Spacer(Modifier.height(8.dp))
                Text(
                    "${plan.fileSpans.size} file${if (plan.fileSpans.size == 1) "" else "s"}, trades from: " +
                        plan.fileSpans.joinToString(" · ") {
                            "${spanFmt.format(Date(it.fromMillis))} – ${spanFmt.format(Date(it.toMillis))}"
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                plan.repeatedBlocks.forEach { b ->
                    Spacer(Modifier.height(4.dp))
                    WarningLine(
                        "${fileNames.getOrNull(b.fileIndex) ?: "File ${b.fileIndex + 1}"}: lines ${b.fromLine}–${b.toLine} " +
                            "repeat lines ${b.sourceFromLine}–${b.sourceToLine} (${b.rowCount} rows), most likely an " +
                            "export error. The copy was left out."
                    )
                }
                plan.gaps.forEach { gap ->
                    Spacer(Modifier.height(4.dp))
                    WarningLine(
                        "No trades in any file from ${spanFmt.format(Date(gap.fromMillis))} to " +
                            "${spanFmt.format(Date(gap.toMillis))}. If you traded then, add the tradebook for that " +
                            "period, or holdings will come out short."
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (plan.holdings.isEmpty()) {
                    item {
                        Text(
                            "None of the instruments in this file match exactly one holding in the app.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                items(plan.holdings, key = { it.holding.id }) { p ->
                    val choice = choices.getValue(p.holding.id)
                    HoldingPlanCard(
                        plan = p,
                        choice = choice,
                        hasGaps = plan.gaps.isNotEmpty(),
                        onChoiceChange = { choices[p.holding.id] = it },
                        onAddAdjustment = { adjustmentFor = p }
                    )
                }
                if (plan.unmatched.isNotEmpty()) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showUnmatched = !showUnmatched }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Not imported (${plan.unmatched.size})",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(if (showUnmatched) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
                        }
                    }
                    if (showUnmatched) {
                        items(plan.unmatched, key = { "unmatched-${it.isin}" }) { u ->
                            Text(
                                if (u.matchingHoldings > 1) {
                                    "${u.symbol} · ${u.tradeCount} trade(s) · matches ${u.matchingHoldings} holdings, can't tell which"
                                } else {
                                    "${u.symbol} · ${u.tradeCount} trade(s) · not in app"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                // One CSV row per tradebook line with what the import does with it; saved on the device.
                TextButton(onClick = onExportDetails) { Text("Export details") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = selectedCount > 0,
                    onClick = {
                        onConfirm(
                            plan.holdings.mapNotNull { p ->
                                val c = choices.getValue(p.holding.id)
                                // A ticked row that would write nothing (Replace off, no trades) isn't an import.
                                if (!c.include || !p.writesSomething(c)) null
                                else ZerodhaImportSelection(p.holding.id, c.replaceExisting && p.entriesToReplace.isNotEmpty(), c.adjustments)
                            }
                        )
                    }
                ) { Text("Import $selectedCount") }
            }
        }
    }
}

@Composable
private fun WarningLine(text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun HoldingPlanCard(
    plan: HoldingImportPlan,
    choice: RowChoice,
    hasGaps: Boolean,
    onChoiceChange: (RowChoice) -> Unit,
    onAddAdjustment: () -> Unit
) {
    val dateFmt = remember { istDateFormat("dd MMM yy") }
    val hasNew = plan.newTrades.isNotEmpty()
    val hasWork = hasNew || plan.entriesToReplace.isNotEmpty() || choice.adjustments.isNotEmpty()
    val projected = plan.projectedUnits(choice.replaceExisting, choice.adjustments)
    val mismatch = abs(projected - plan.appUnits) > UNITS_EPSILON
    val likelyDoubled = plan.mayBeDoubleImported(choice.replaceExisting, choice.adjustments)
    val buyAmount = plan.newTrades.filter { it.type == TransactionType.BUY }.sumOf { it.units * it.pricePerUnit }

    Card(
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = choice.include,
                    enabled = hasWork,
                    onCheckedChange = { onChoiceChange(choice.copy(include = it)) }
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        plan.holding.name.ifBlank { plan.symbol },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    val summary = if (hasNew) {
                        val first = dateFmt.format(Date(plan.newTrades.first().dateMillis))
                        val last = dateFmt.format(Date(plan.newTrades.last().dateMillis))
                        "${plan.newTrades.size} new trade(s), $first – $last · bought ${MilestoneCalculator.formatInr(buyAmount)}"
                    } else if (hasWork) "No new trades" else "Up to date"
                    Text(summary, style = MaterialTheme.typography.bodySmall)
                    if (plan.duplicateTradesSkipped > 0) {
                        Text(
                            "${plan.duplicateTradesSkipped} already in app, skipped",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (hasWork) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp, top = 4.dp)) {
                    if (mismatch) {
                        Icon(Icons.Default.Warning, contentDescription = "Units differ", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        "Units after import: ${fmtUnits(projected)}  (app now: ${fmtUnits(plan.appUnits)})",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (mismatch) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            val from = dateFmt.format(Date(plan.tradebookCoversFromMillis))
            val end = dateFmt.format(Date(plan.tradebookCoversUntilMillis - 1))
            val showMismatchHint = mismatch && !choice.include && hasWork
            val after = plan.entriesAfterTradebook.size
            if (showMismatchHint) {
                Text(
                    if (likelyDoubled) {
                        "Not selected because the units differ. Every trade in this tradebook ($from – $end) is already " +
                            "in the app, but the app has ${fmtUnits(plan.appUnits - projected)} more units. If you bought " +
                            "any before $from, pick those years' tradebooks too. Otherwise they're probably from an " +
                            "earlier double import: tick to replace the entries below."
                    } else if (projected > plan.appUnits && !choice.replaceExisting && plan.entriesToReplace.isNotEmpty()) {
                        "Not selected because the units differ: with Replace off, the tradebook is added on top of the " +
                            "app's own entries and the holding would double. Tick Replace below."
                    } else if (plan.keptHistoryMayDouble(choice.replaceExisting, choice.adjustments)) {
                        "Not selected because the units differ: the app's entries from before $from are kept, and " +
                            "they may already include these trades. Pick the earlier years' tradebooks too, so " +
                            "those entries are checked, rather than ticking this."
                    } else if (projected > plan.appUnits && plan.newTradesPredateKeptBonus) {
                        "Not selected because the units differ: these trades are older than a bonus/split in the " +
                            "app, which may stand in for them. If it does, delete that bonus/split from the holding " +
                            "first, then import again. If it's a real bonus/split, tick to import."
                    } else if (projected > plan.appUnits) {
                        "Not selected because the units differ: the tradebook has trades not yet in the app. " +
                            "Check them, then tick to import."
                    } else {
                        // The tradebook accounts for fewer units than the app. Unticking Replace isn't the
                        // fix: replaced entries (like the seeded base BUY) usually already include these trades.
                        val missingFile = if (hasGaps) "a tradebook is missing (see the gap warning at the top)"
                        else "a tradebook may be missing (check the file dates at the top)"
                        "Not selected because the tradebook has ${fmtUnits(plan.appUnits - projected)} fewer units " +
                            "than the app: $missingFile, or units were bought before $from. Add those tradebooks" +
                            (if (choice.replaceExisting && after > 0) ", and a newer one if you've traded after $end" else "") +
                            ". If the difference is a bonus/split, add it below."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, top = 2.dp)
                )
            }

            if (plan.entriesBeforeTradebook.isNotEmpty() && hasWork) {
                val n = plan.entriesBeforeTradebook.size
                Text(
                    "$n app entr${if (n == 1) "y" else "ies"} before $from kept: this tradebook starts on $from. " +
                        "To check older years too, pick every year's tradebook together.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, top = 2.dp)
                )
            }

            if (plan.entriesKeptAfterTradebook.isNotEmpty() && hasWork) {
                val n = plan.entriesKeptAfterTradebook.size
                Text(
                    "$n imported trade${if (n == 1) "" else "s"} after $end kept: they came from a newer tradebook.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, top = 2.dp)
                )
            }

            // Covered by the mismatch hint when it shows.
            if (after > 0 && choice.replaceExisting && !showMismatchHint) {
                Text(
                    "$after of the entries below ${if (after == 1) "is" else "are"} dated after $end, the tradebook's " +
                        "last trade. If you've traded since, import a newer tradebook first, or replacing deletes those trades.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, top = 2.dp)
                )
            }

            if (plan.entriesToReplace.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = choice.replaceExisting,
                        onCheckedChange = { onChoiceChange(plan.guarded(choice, choice.copy(replaceExisting = it))) }
                    )
                    Text(
                        "Replace ${plan.entriesToReplace.size} app entr${if (plan.entriesToReplace.size == 1) "y" else "ies"} with tradebook history",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                plan.entriesToReplace.forEach { tx ->
                    Text(
                        "${dateFmt.format(Date(tx.timestamp))} · ${tx.type} · ${fmtUnits(tx.units)} units",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 48.dp)
                    )
                }
            }

            choice.adjustments.forEachIndexed { index, adj ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp)) {
                    Text(
                        "Bonus / split: +${fmtUnits(adj.units)} units on ${dateFmt.format(Date(adj.dateMillis))}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        onChoiceChange(plan.guarded(choice, choice.copy(adjustments = choice.adjustments.filterIndexed { i, _ -> i != index })))
                    }) { Text("Remove") }
                }
            }

            // A likely double import is fixed by replacing the extra entries, not by a bonus/split.
            if (mismatch && projected < plan.appUnits && hasWork && !likelyDoubled) {
                TextButton(onClick = onAddAdjustment) { Text("Add bonus/split") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BonusSplitDialog(
    holdingName: String,
    suggestedUnits: Double,
    onDismiss: () -> Unit,
    onAdd: (PlannedTrade) -> Unit
) {
    var unitsStr by remember { mutableStateOf(if (suggestedUnits > 0) fmtUnits(suggestedUnits) else "") }
    var exDateMillis by remember { mutableStateOf<Long?>(null) }
    var showPicker by remember { mutableStateOf(false) }
    val dateFmt = remember { istDateFormat("dd MMM yyyy") }
    val units = unitsStr.toDoubleOrNull()

    if (showPicker) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = exDateMillis)
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    // The picker returns UTC midnight; store IST midday of the same calendar day. Midday
                    // keeps a bonus after that day's trades and never on IST midnight, which marks
                    // trades written by a tradebook import (TradebookImportPlanner.hasImportTimestamp).
                    pickerState.selectedDateMillis?.let { utc ->
                        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utc }
                        exDateMillis = Calendar.getInstance(ZerodhaTradebookParser.IST).apply {
                            clear()
                            set(c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH), 12, 0, 0)
                        }.timeInMillis
                    }
                    showPicker = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showPicker = false }) { Text("Cancel") } }
        ) {
            DatePicker(state = pickerState)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bonus / split – $holdingName") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Adds the extra units at ₹0 on the ex-date. Your invested amount and XIRR stay the same; the average cost per unit goes down.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = unitsStr,
                    onValueChange = { unitsStr = it },
                    label = { Text("Extra units") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = unitsStr.isNotEmpty() && (units == null || units <= 0.0)
                )
                OutlinedButton(onClick = { showPicker = true }) {
                    Text(exDateMillis?.let { "Ex-date: ${dateFmt.format(Date(it))}" } ?: "Pick ex-date")
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = units != null && units > 0.0 && exDateMillis != null,
                onClick = { onAdd(PlannedTrade(exDateMillis!!, TransactionType.BUY, units!!, 0.0)) }
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
