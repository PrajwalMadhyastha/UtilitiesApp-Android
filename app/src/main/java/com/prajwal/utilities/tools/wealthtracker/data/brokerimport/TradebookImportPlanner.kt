package com.prajwal.utilities.tools.wealthtracker.data.brokerimport

import com.prajwal.utilities.tools.wealthtracker.data.TransactionLedger
import com.prajwal.utilities.tools.wealthtracker.data.db.HoldingEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionType
import java.util.Locale
import kotlin.math.abs

/** One trade to write: all fills of one instrument, one day and one side, at a weighted-average price. */
data class PlannedTrade(
    val dateMillis: Long,
    val type: String,
    val units: Double,
    val pricePerUnit: Double
) {
    fun toEntity(holdingId: Int) = TransactionEntity(
        holdingId = holdingId,
        timestamp = dateMillis,
        units = units,
        pricePerUnit = pricePerUnit,
        type = type
    )
}

data class HoldingImportPlan(
    val holding: HoldingEntity,
    val symbol: String,
    val isin: String,
    /** Trades not yet in the app. */
    val newTrades: List<PlannedTrade>,
    /** Tradebook trades skipped because the app already has them. */
    val duplicateTradesSkipped: Int,
    val existingTransactions: List<TransactionEntity>,
    /** The synthetic "Day Zero" BUY candidate, if any. */
    val openingEntry: TransactionEntity?,
    val removeOpeningEntryByDefault: Boolean
) {
    val appUnits: Double get() = holding.unitsHeld

    /** Units the holding will have after the import, for the given choices. */
    fun projectedUnits(removeOpeningEntry: Boolean, adjustments: List<PlannedTrade> = emptyList()): Double {
        val kept = existingTransactions.filter { !(removeOpeningEntry && it == openingEntry) }
        val added = (newTrades + adjustments).map { it.toEntity(holding.id) }
        return TransactionLedger.recalculate(kept + added).units
    }
}

data class UnmatchedInstrument(val symbol: String, val isin: String, val tradeCount: Int)

data class TradebookImportPlan(
    val holdings: List<HoldingImportPlan>,
    val unmatched: List<UnmatchedInstrument>
)

object TradebookImportPlanner {

    private const val UNITS_TOLERANCE = 0.001 // MF units are quoted to 3 decimals

    /**
     * Merges the rows of several files. Overlapping downloads contain the same fills, so for each
     * distinct fill the count is the highest seen in any single file (not the sum). Identical fills
     * inside one file are kept: they can be genuine separate fills.
     */
    fun mergeFiles(files: List<List<TradebookRow>>): List<TradebookRow> {
        val maxCount = linkedMapOf<TradebookRow, Int>()
        for (file in files) {
            for ((row, count) in file.groupingBy { it }.eachCount()) {
                maxCount[row] = maxOf(maxCount[row] ?: 0, count)
            }
        }
        return maxCount.flatMap { (row, count) -> List(count) { row } }
    }

    /** Groups fills by (ISIN, day, side) into one trade with summed units and weighted-average price. */
    fun aggregate(rows: List<TradebookRow>): Map<String, List<PlannedTrade>> =
        rows.groupBy { it.isin }.mapValues { (_, isinRows) ->
            isinRows.groupBy { it.tradeDateMillis to it.tradeType }
                .map { (key, fills) ->
                    val units = fills.sumOf { it.quantity }
                    val cost = fills.sumOf { it.quantity * it.price }
                    PlannedTrade(
                        dateMillis = key.first,
                        type = key.second,
                        units = units,
                        pricePerUnit = if (units > 0) cost / units else 0.0
                    )
                }
                .sortedBy { it.dateMillis }
        }

    fun plan(
        files: List<List<TradebookRow>>,
        holdings: List<HoldingEntity>,
        existingTxs: Map<Int, List<TransactionEntity>>,
        isinToSchemeCode: Map<String, String>
    ): TradebookImportPlan {
        val rows = mergeFiles(files)
        val symbolByIsin = rows.associate { it.isin to it.symbol }
        val tradesByIsin = aggregate(rows)

        val plans = mutableListOf<HoldingImportPlan>()
        val unmatched = mutableListOf<UnmatchedInstrument>()

        for ((isin, trades) in tradesByIsin) {
            val symbol = symbolByIsin.getValue(isin)
            val holding = findHolding(holdings, symbol, isin, isinToSchemeCode)
            if (holding == null) {
                unmatched += UnmatchedInstrument(symbol, isin, trades.size)
                continue
            }

            val existing = existingTxs[holding.id].orEmpty().sortedBy { it.timestamp }
            val unconsumed = existing.toMutableList()
            val newTrades = mutableListOf<PlannedTrade>()
            var duplicates = 0
            for (trade in trades) {
                val match = unconsumed.firstOrNull { tx ->
                    tx.type == trade.type &&
                        istDay(tx.timestamp) == istDay(trade.dateMillis) &&
                        abs(tx.units - trade.units) < UNITS_TOLERANCE
                }
                if (match != null) {
                    unconsumed.remove(match)
                    duplicates++
                } else {
                    newTrades += trade
                }
            }

            val openingEntry = unconsumed
                .firstOrNull { it.type == TransactionType.BUY }
                ?.takeIf { newTrades.isNotEmpty() && abs(it.units - holding.unitsHeld) < UNITS_TOLERANCE }

            plans += HoldingImportPlan(
                holding = holding,
                symbol = symbol,
                isin = isin,
                newTrades = newTrades,
                duplicateTradesSkipped = duplicates,
                existingTransactions = existing,
                openingEntry = openingEntry,
                removeOpeningEntryByDefault = openingEntry != null && existing.size == 1
            )
        }

        return TradebookImportPlan(
            holdings = plans.sortedBy { it.holding.name.ifBlank { it.symbol }.lowercase(Locale.ROOT) },
            unmatched = unmatched.sortedBy { it.symbol.lowercase(Locale.ROOT) }
        )
    }

    private fun findHolding(
        holdings: List<HoldingEntity>,
        symbol: String,
        isin: String,
        isinToSchemeCode: Map<String, String>
    ): HoldingEntity? {
        val schemeCode = isinToSchemeCode[isin]
        val normalizedSymbol = normalize(symbol)
        return holdings.firstOrNull { h ->
            if (h.isManual) return@firstOrNull false
            when {
                h.identifier.equals(isin, ignoreCase = true) -> true
                h.instrumentType == "MF" -> schemeCode != null && h.identifier.trim() == schemeCode
                else -> normalize(h.identifier) == normalizedSymbol
            }
        }
    }

    internal fun normalize(identifier: String): String =
        identifier.trim().uppercase(Locale.ROOT)
            .removePrefix("NSE:").removePrefix("BSE:")
            .removeSuffix(".NS").removeSuffix(".BO")

    private fun istDay(millis: Long): Long {
        val offset = ZerodhaTradebookParser.IST.getOffset(millis)
        return Math.floorDiv(millis + offset, 86_400_000L)
    }
}
