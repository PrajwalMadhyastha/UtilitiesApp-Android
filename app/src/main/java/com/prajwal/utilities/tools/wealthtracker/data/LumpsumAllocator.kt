package com.prajwal.utilities.tools.wealthtracker.data

import com.prajwal.utilities.tools.wealthtracker.data.db.HoldingEntity
import kotlin.math.roundToLong

/** One bucket an amount is split into (a group of holdings, or a single holding). */
data class AllocationTarget(val key: String, val label: String, val percent: Double)

/** Holdings of one asset class and instrument type, allocated together. */
data class AllocationGroup(
    val key: String,
    val assetClass: String,
    val instrumentType: String,
    val label: String,
    val holdings: List<HoldingEntity>
)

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
 * Splits a lump-sum investment by percentage, in whole rupees, so the parts always add up exactly.
 * The Allocate tab uses it twice: lump sum → groups, then each group's amount → its holdings.
 */
object LumpsumAllocator {

    private const val PERCENT_TOLERANCE = 1e-6

    fun allocate(totalAmount: Double, targets: List<AllocationTarget>): AllocationResult {
        val active = targets.filter { it.percent > 0.0 }
        val totalPercent = active.sumOf { it.percent }
        if (totalPercent > 100.0 + PERCENT_TOLERANCE) {
            return AllocationResult(emptyList(), totalPercent, 0.0, 0.0, isOverAllocated = true)
        }
        if (totalAmount <= 0.0 || active.isEmpty()) {
            return AllocationResult.EMPTY.copy(totalPercent = totalPercent)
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

    /** Asset classes in the order the rest of the app lists them. */
    private val CLASS_ORDER = listOf("Equity", "Arbitrage", "Debt", "Gold", "Silver", "REITs")
    private val TYPE_ORDER = listOf("MF", "Stock")

    /** PF/NPS can't take a lump sum; SGBs have had no new issues since Feb 2024. */
    private const val EXCLUDED_CLASS = "Retirement"
    private const val EXCLUDED_TYPE = "SGB"

    /**
     * Groups holdings that can take a lump sum by asset class × instrument type
     * (e.g. "Equity · Mutual funds", "Gold · Stocks & ETFs"), in app order, holdings sorted by name.
     * Retirement, SGBs and fully sold holdings are left out.
     */
    fun groupHoldings(holdings: List<HoldingEntity>): List<AllocationGroup> {
        val eligible = holdings.filter {
            it.assetClass != EXCLUDED_CLASS &&
                !it.instrumentType.equals(EXCLUDED_TYPE, ignoreCase = true) &&
                it.unitsHeld > 0.0
        }
        fun rank(value: String, order: List<String>) = order.indexOf(value).let { if (it < 0) order.size else it }
        return eligible
            .groupBy { it.assetClass to it.instrumentType }
            .map { (k, list) ->
                val (cls, type) = k
                AllocationGroup(
                    key = "$cls|$type",
                    assetClass = cls,
                    instrumentType = type,
                    label = "$cls · ${typeLabel(type)}",
                    holdings = list.sortedBy { it.name.lowercase() }
                )
            }
            .sortedWith(
                compareBy<AllocationGroup>({ rank(it.assetClass, CLASS_ORDER) }, { it.assetClass })
                    .thenBy { rank(it.instrumentType, TYPE_ORDER) }
                    .thenBy { it.instrumentType }
            )
    }

    private fun typeLabel(type: String): String = when (type) {
        "MF" -> "Mutual funds"
        "Stock" -> "Stocks & ETFs"
        else -> type
    }

    /** Serialises percentages for DataStore, e.g. "Equity|MF=82.0;Gold|Stock=10.0". */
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
