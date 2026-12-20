package com.prajwal.utilities.tools.wealthtracker.data

import com.prajwal.utilities.tools.wealthtracker.data.db.HoldingEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionEntity

/**
 * Portfolio-wide and per-asset-class XIRR from the transaction ledger plus today's market value.
 * Every transaction counts, including those of fully sold holdings (their sells are real inflows).
 */
object PortfolioXirr {

    const val RETIREMENT = "Retirement"

    /** Display order for asset classes; anything unknown goes after these. */
    private val ASSET_CLASS_ORDER = listOf("Equity", "Arbitrage", "Gold", "Debt", "Silver", "REITs", RETIREMENT)

    data class Result(
        /** Portfolio-wide XIRR as a decimal (0.12 = 12%), or null when it can't be calculated. */
        val xirr: Double?,
        /** Asset class → XIRR, in display order. Only classes that have holdings are present. */
        val byAssetClass: Map<String, Double?>,
        val holdingsIncluded: Int,
        /** Earliest transaction date used, if any. */
        val firstFlowAt: Long?
    )

    fun calculate(
        holdings: List<HoldingEntity>,
        transactions: List<TransactionEntity>,
        includeRetirement: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ): Result {
        val included = holdings.filter { includeRetirement || it.assetClass != RETIREMENT }
        val txsByHolding = transactions.groupBy { it.holdingId }

        fun xirrOf(group: List<HoldingEntity>): Double? {
            val flows = group.flatMap { XirrCalculator.cashFlowsFor(txsByHolding[it.id].orEmpty()) }
            val currentValue = group.sumOf { it.unitsHeld * it.latestPrice }
            return XirrCalculator.xirr(flows + XirrCalculator.CashFlow(nowMillis, currentValue))
        }

        val byAssetClass = included
            .groupBy { it.assetClass }
            .toList()
            .sortedBy { (assetClass, _) ->
                ASSET_CLASS_ORDER.indexOf(assetClass).let { if (it < 0) ASSET_CLASS_ORDER.size else it }
            }
            .associate { (assetClass, group) -> assetClass to xirrOf(group) }

        val includedIds = included.map { it.id }.toSet()
        val firstFlowAt = transactions
            .filter { it.holdingId in includedIds && it.units * it.pricePerUnit != 0.0 }
            .minOfOrNull { it.timestamp }

        return Result(
            xirr = if (included.isEmpty()) null else xirrOf(included),
            byAssetClass = byAssetClass,
            holdingsIncluded = included.size,
            firstFlowAt = firstFlowAt
        )
    }
}
