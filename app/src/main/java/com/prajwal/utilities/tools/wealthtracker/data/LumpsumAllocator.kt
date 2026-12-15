package com.prajwal.utilities.tools.wealthtracker.data

import kotlin.math.floor
import kotlin.math.roundToLong

/** One bucket the lump sum is split into (an asset class, or a holding). */
data class AllocationTarget(val key: String, val label: String, val percent: Double)

data class AllocationLine(val key: String, val label: String, val percent: Double, val amount: Double)

data class AllocationResult(
    val lines: List<AllocationLine>,
    val totalPercent: Double,
    /** Sum of [lines]; equals totalAmount × totalPercent / 100, in whole rupees. */
    val allocatedAmount: Double,
    /** Money left over when the percentages add up to less than 100. */
    val unallocatedAmount: Double,
    /** True when the percentages add up to more than 100; no amounts are produced then. */
    val isOverAllocated: Boolean
) {
    companion object {
        val EMPTY = AllocationResult(emptyList(), 0.0, 0.0, 0.0, false)
    }
}

/**
 * Splits a lump-sum investment across buckets by percentage, in whole rupees, so the parts
 * always add up exactly. Used by the Allocate tab.
 */
object LumpsumAllocator {

    private const val PERCENT_TOLERANCE = 1e-6

    fun allocate(totalAmount: Double, targets: List<AllocationTarget>): AllocationResult {
        val active = targets.filter { it.percent > 0.0 }
        val totalPercent = active.sumOf { it.percent }
        if (totalAmount <= 0.0 || active.isEmpty()) {
            return AllocationResult.EMPTY.copy(totalPercent = totalPercent)
        }
        if (totalPercent > 100.0 + PERCENT_TOLERANCE) {
            return AllocationResult(emptyList(), totalPercent, 0.0, 0.0, isOverAllocated = true)
        }

        val wholeTotal = totalAmount.roundToLong()
        val targetSum = (wholeTotal * totalPercent / 100.0).roundToLong()
        val rounded = active.map { (wholeTotal * it.percent / 100.0).roundToLong() }.toMutableList()

        // Rounding each line can drift by a rupee or two: settle the difference on the largest line.
        val drift = targetSum - rounded.sum()
        if (drift != 0L) {
            val largest = active.indices.maxByOrNull { active[it].percent } ?: 0
            rounded[largest] += drift
        }

        val lines = active.mapIndexed { i, t ->
            AllocationLine(t.key, t.label, t.percent, rounded[i].toDouble())
        }
        return AllocationResult(
            lines = lines,
            totalPercent = totalPercent,
            allocatedAmount = targetSum.toDouble(),
            unallocatedAmount = (wholeTotal - targetSum).toDouble(),
            isOverAllocated = false
        )
    }

    /** Splits [amount] equally across [keys] in whole rupees; leftover rupees go to the first keys. */
    fun splitEqually(amount: Double, keys: List<String>): Map<String, Double> {
        if (keys.isEmpty()) return emptyMap()
        val whole = amount.roundToLong()
        val base = floor(whole.toDouble() / keys.size).toLong()
        val extra = whole - base * keys.size
        return keys.mapIndexed { i, key -> key to (base + if (i < extra) 1 else 0).toDouble() }.toMap()
    }

    /** Serialises per-class percentages for DataStore, e.g. "Equity=82.0;Gold=10.0". */
    fun encodePercents(percents: Map<String, Double>): String =
        percents.entries.joinToString(";") { (key, value) -> "$key=$value" }

    /** Parses [encodePercents] output; malformed, blank-keyed or negative entries are skipped. */
    fun decodePercents(raw: String?): Map<String, Double> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split(";").mapNotNull { entry ->
            val key = entry.substringBefore("=", missingDelimiterValue = "").trim()
            val value = entry.substringAfter("=", missingDelimiterValue = "").toDoubleOrNull()
            if (key.isEmpty() || value == null || !value.isFinite() || value < 0.0) null else key to value
        }.toMap()
    }
}
