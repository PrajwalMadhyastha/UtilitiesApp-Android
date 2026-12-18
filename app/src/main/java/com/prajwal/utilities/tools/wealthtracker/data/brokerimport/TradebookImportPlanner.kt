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
    /** Usually one; more when a face-value split gave the same symbol a new ISIN. */
    val isins: List<String>,
    /** Trades not yet in the app. */
    val newTrades: List<PlannedTrade>,
    /** Tradebook trades skipped because the app already has them. */
    val duplicateTradesSkipped: Int,
    val existingTransactions: List<TransactionEntity>,
    /**
     * The app's own entries, from the tradebook's first day on, that it doesn't account for: the
     * seeded "Day Zero" BUY, in-app top-ups and sells, hand entries on other dates. From its first
     * trade on, the tradebook is the holding's history, so these are replaced by it. Bonus/split
     * entries (a ₹0 BUY after a priced BUY, see [TradebookImportPlanner.isBonusOrSplitIn]) are
     * never listed here: the tradebook doesn't contain them.
     */
    val entriesToReplace: List<TransactionEntity>,
    /**
     * The app's own entries dated before the tradebook's first day. A Console download covers at
     * most 365 days, so these are usually earlier years' trades: they're kept, never replaced.
     */
    val entriesBeforeTradebook: List<TransactionEntity>,
    /**
     * Entries an earlier tradebook import wrote after this file's last day: trades from a newer
     * file. Kept, never replaced, so importing an older year's file alone can't delete them.
     */
    val entriesKeptAfterTradebook: List<TransactionEntity>,
    /** Start (IST midnight) of the first day the tradebook has a trade for this holding. */
    val tradebookCoversFromMillis: Long,
    /** End (exclusive, IST) of the last day the tradebook covers for this holding. */
    val tradebookCoversUntilMillis: Long,
    /**
     * Tradebook trades the app already has (one entry, or same-day entries adding up to it), by
     * ISIN. With two ISINs (face-value split) one day can have equal trades under each, so the
     * import details export needs the ISIN to tell them apart.
     */
    val matchedTradesByIsin: Map<String, List<PlannedTrade>> = emptyMap(),
    /** [newTrades] by ISIN, for the same reason. */
    val newTradesByIsin: Map<String, List<PlannedTrade>> = emptyMap()
) {
    val appUnits: Double get() = holding.unitsHeld

    /** Units the holding will have after the import, for the given choices. */
    fun projectedUnits(replaceExisting: Boolean, adjustments: List<PlannedTrade> = emptyList()): Double {
        val replaced = if (replaceExisting) entriesToReplace.toSet() else emptySet()
        val kept = existingTransactions.filter { it !in replaced }
        val added = (newTrades + adjustments).map { it.toEntity(holding.id) }
        return TransactionLedger.recalculate(kept + added).units
    }

    fun unitsMatch(replaceExisting: Boolean, adjustments: List<PlannedTrade> = emptyList()): Boolean =
        abs(projectedUnits(replaceExisting, adjustments) - appUnits) < UNITS_MATCH_TOLERANCE

    /**
     * Starts selected when there's something to do and either the result lines up with the app's
     * units, or it's an incremental import: none of the app's entries are replaced, all of them
     * (bonus/split aside) came from earlier tradebook imports, and every new trade is newer than
     * all of them, so the new trades can't already be counted in them. Entries logged in the
     * app, and the base BUY the app seeds, carry a time of day and may already include the new
     * trades. Otherwise the owner checks it and opts in.
     */
    val includeByDefault: Boolean
        get() = (newTrades.isNotEmpty() || entriesToReplace.isNotEmpty()) &&
            (unitsMatch(replaceExisting = true) ||
                (entriesToReplace.isEmpty() && appHistoryIsImported && newTradesFollowAppHistory))

    /**
     * Every new trade is dated after all of the app's entries, bonus/split included: the file
     * continues the history. An older file's trades may already be stood in for by a bonus/split
     * or another entry, so those rows aren't pre-selected.
     */
    private val newTradesFollowAppHistory: Boolean
        get() {
            val latest = existingTransactions.maxOfOrNull { it.timestamp } ?: return false
            return newTrades.all { it.dateMillis > latest }
        }

    /**
     * The import would add units, and the app keeps entries from before the tradebook that weren't
     * imported (hand entries, the seeded base BUY). Those may already count the new trades, so
     * ticking the row could double the holding: the owner should pick the earlier years' files.
     */
    fun keptHistoryMayDouble(replaceExisting: Boolean, adjustments: List<PlannedTrade> = emptyList()): Boolean =
        newTrades.isNotEmpty() &&
            entriesBeforeTradebook.any { !TradebookImportPlanner.hasImportTimestamp(it.timestamp) } &&
            projectedUnits(replaceExisting, adjustments) > appUnits + UNITS_MATCH_TOLERANCE

    /**
     * A kept bonus/split is dated after some of the new trades. It may have been added to stand in
     * for units this (older) file now brings, so importing on top of it would double them: the
     * owner should delete that bonus/split from the holding first.
     */
    val newTradesPredateKeptBonus: Boolean
        get() = newTrades.any { trade ->
            existingTransactions.any {
                TradebookImportPlanner.isBonusOrSplitIn(it, existingTransactions) && it.timestamp > trade.dateMillis
            }
        }

    /** The app has entries for the holding, and every one bar bonus/split came from a tradebook import. */
    private val appHistoryIsImported: Boolean
        get() = existingTransactions.filterNot { TradebookImportPlanner.isBonusOrSplitIn(it, existingTransactions) }
            .let { own -> own.isNotEmpty() && own.all { TradebookImportPlanner.hasImportTimestamp(it.timestamp) } }

    /**
     * Every tradebook trade is already in the app, yet the app holds more units than the tradebook
     * once the extra entries go: the extras are most likely an earlier double import, so the fix is
     * to replace them, not to top up with a bonus/split. Check [entriesAfterTradebook] too: those
     * may be real trades the file predates.
     */
    fun mayBeDoubleImported(replaceExisting: Boolean, adjustments: List<PlannedTrade> = emptyList()): Boolean =
        replaceExisting && newTrades.isEmpty() && duplicateTradesSkipped > 0 && entriesToReplace.isNotEmpty() &&
            projectedUnits(replaceExisting, adjustments) < appUnits - UNITS_MATCH_TOLERANCE

    /**
     * Entries to replace dated after the tradebook's last day. The seeded "Day Zero" BUY is often
     * one; so is a real trade made after the file was downloaded, which replacing would delete.
     */
    val entriesAfterTradebook: List<TransactionEntity>
        get() = entriesToReplace.filter { it.timestamp >= tradebookCoversUntilMillis }

    private companion object {
        const val UNITS_MATCH_TOLERANCE = 0.001
    }
}

/**
 * An instrument from the tradebook that won't be imported: either no holding matches it, or
 * [matchingHoldings] > 1 holdings do and we can't tell which one the trades belong to.
 */
data class UnmatchedInstrument(
    val symbol: String,
    val isin: String,
    val tradeCount: Int,
    val matchingHoldings: Int = 0
)

/** First and last trade day (IST midnight) of a span of trades. */
data class TradeSpan(val fromMillis: Long, val toMillis: Long)

/**
 * Rows of one file that repeat an earlier run of the same file exactly: an export error (Console
 * has written a year twice in a consolidated file). Indexes are positions in that file's row
 * list; lines are for display. The copy at [fromIndex] is left out of the import.
 */
data class RepeatedBlock(
    val fileIndex: Int,
    val fromIndex: Int,
    val sourceFromIndex: Int,
    val rowCount: Int,
    val fromLine: Int,
    val toLine: Int,
    val sourceFromLine: Int,
    val sourceToLine: Int
)

data class TradebookImportPlan(
    val holdings: List<HoldingImportPlan>,
    val unmatched: List<UnmatchedInstrument>,
    /** Each picked file's first and last trade, sorted by first trade. */
    val fileSpans: List<TradeSpan> = emptyList(),
    /**
     * Stretches longer than [TradebookImportPlanner.GAP_DAYS] with no trade in any picked file,
     * inside a file as well as between files. Usually a tradebook for that period wasn't picked,
     * or the export left it out, and holdings will come out short.
     */
    val gaps: List<TradeSpan> = emptyList(),
    /** Copied runs of rows found inside a file and left out ([TradebookImportPlanner.repeatedBlocks]). */
    val repeatedBlocks: List<RepeatedBlock> = emptyList()
)

object TradebookImportPlanner {

    private const val UNITS_TOLERANCE = 0.001 // MF units are quoted to 3 decimals
    private const val DAY_MILLIS = 86_400_000L

    /** A quiet month between files is normal; longer than this, a file is probably missing. */
    const val GAP_DAYS = 45

    /** Each non-empty file's first and last trade day, sorted by first trade. */
    fun fileSpans(files: List<List<TradebookRow>>): List<TradeSpan> =
        files.filter { it.isNotEmpty() }
            .map { f -> TradeSpan(f.minOf { it.tradeDateMillis }, f.maxOf { it.tradeDateMillis }) }
            .sortedBy { it.fromMillis }

    /**
     * Stretches longer than [GAP_DAYS] between consecutive trade days (IST midnight), across all
     * picked files: a gap inside one consolidated file counts as much as one between files.
     */
    fun gaps(tradeDays: Collection<Long>): List<TradeSpan> =
        tradeDays.distinct().sorted().zipWithNext()
            .filter { (a, b) -> b - a > GAP_DAYS * DAY_MILLIS }
            .map { (a, b) -> TradeSpan(a, b) }

    /** A copied run must be at least this long, and span at least two trade days. */
    private const val MIN_REPEATED_ROWS = 3

    /**
     * Runs of rows in one file that exactly repeat (by [FillKey]) an earlier run of the same file,
     * the earlier run ending before the copy starts. A run counts only with at least
     * [MIN_REPEATED_ROWS] rows over at least two trade days: genuine identical fills (partial
     * fills at the same second, two equal SIPs on one day) all fall on a single day, while a copy
     * repeats days of different trades in the same order.
     */
    fun repeatedBlocks(rows: List<TradebookRow>, fileIndex: Int = 0): List<RepeatedBlock> {
        val keys = rows.map { it.fillKey() }
        val earlier = hashMapOf<FillKey, MutableList<Int>>()
        val blocks = mutableListOf<RepeatedBlock>()
        var j = 0
        while (j < keys.size) {
            var bestStart = -1
            var bestLen = 0
            for (i in earlier[keys[j]].orEmpty()) {
                var len = 0
                while (j + len < keys.size && i + len < j && keys[i + len] == keys[j + len]) len++
                if (len > bestLen) { bestLen = len; bestStart = i }
            }
            val days = if (bestLen > 0) (j until j + bestLen).map { rows[it].tradeDateMillis }.toSet().size else 0
            if (bestLen >= MIN_REPEATED_ROWS && days >= 2) {
                blocks += RepeatedBlock(
                    fileIndex = fileIndex,
                    fromIndex = j,
                    sourceFromIndex = bestStart,
                    rowCount = bestLen,
                    fromLine = rows[j].lineNumber,
                    toLine = rows[j + bestLen - 1].lineNumber,
                    sourceFromLine = rows[bestStart].lineNumber,
                    sourceToLine = rows[bestStart + bestLen - 1].lineNumber
                )
                // The copy's rows aren't sources for later copies: the original run already is.
                j += bestLen
            } else {
                earlier.getOrPut(keys[j]) { mutableListOf() } += j
                j++
            }
        }
        return blocks
    }

    /** Each file with its [repeatedBlocks] taken out, and the blocks found. */
    fun withoutRepeatedBlocks(files: List<List<TradebookRow>>): Pair<List<List<TradebookRow>>, List<RepeatedBlock>> {
        val blocks = files.flatMapIndexed { fi, rows -> repeatedBlocks(rows, fi) }
        val cleaned = files.mapIndexed { fi, rows ->
            val copied = blocks.filter { it.fileIndex == fi }
                .flatMap { b -> b.fromIndex until b.fromIndex + b.rowCount }.toSet()
            rows.filterIndexed { i, _ -> i !in copied }
        }
        return cleaned to blocks
    }

    /**
     * What identifies a fill across downloads. The symbol is left out: Coin has written the same
     * fund's name in different case in different downloads ("HDFC SMALL CAP FUND - DIRECT PLAN"
     * vs "HDFC Small Cap Fund - Direct Plan"), and the ISIN already says which instrument it is.
     */
    internal data class FillKey(
        val isin: String,
        val tradeDateMillis: Long,
        val exchange: String?,
        val segment: String?,
        val tradeType: String,
        val quantity: Double,
        val price: Double,
        val executionTime: String?
    )

    internal fun TradebookRow.fillKey() = FillKey(
        isin = isin.trim().uppercase(Locale.ROOT),
        tradeDateMillis = tradeDateMillis,
        exchange = exchange?.trim()?.uppercase(Locale.ROOT),
        segment = segment?.trim()?.uppercase(Locale.ROOT),
        tradeType = tradeType,
        quantity = quantity,
        price = price,
        executionTime = executionTime?.trim()
    )

    /**
     * Merges the rows of several files. Overlapping downloads contain the same fills, so for each
     * distinct fill ([FillKey]) the count is the highest seen in any single file (not the sum).
     * Identical fills inside one file are kept: they can be genuine separate fills. Each fill keeps
     * the row first seen for it, so one spelling of the name is used throughout.
     */
    fun mergeFiles(files: List<List<TradebookRow>>): List<TradebookRow> {
        val maxCount = linkedMapOf<FillKey, Int>()
        val firstSeen = hashMapOf<FillKey, TradebookRow>()
        for (file in files) {
            for (row in file) firstSeen.putIfAbsent(row.fillKey(), row)
            for ((key, count) in file.groupingBy { it.fillKey() }.eachCount()) {
                maxCount[key] = maxOf(maxCount[key] ?: 0, count)
            }
        }
        return maxCount.flatMap { (key, count) -> List(count) { firstSeen.getValue(key) } }
    }

    /** Groups fills by (ISIN, day, side) into one trade with summed units and weighted-average price. */
    fun aggregate(rows: List<TradebookRow>): Map<String, List<PlannedTrade>> =
        rows.groupBy { it.isin }.mapValues { (_, isinRows) ->
            isinRows.groupBy { it.tradeDateMillis to it.tradeType }
                .map { (key, fills) ->
                    val units = fills.sumOf { it.quantity }
                    val cost = fills.sumOf { it.quantity * it.price }
                    PlannedTrade(
                        // Same-day buys and sells share a date; nudge sells 1 ms later so the
                        // ledger (sorted by time) always applies the day's buys first.
                        dateMillis = key.first + if (key.second == TransactionType.SELL) 1 else 0,
                        type = key.second,
                        units = units,
                        pricePerUnit = if (units > 0) cost / units else 0.0
                    )
                }
                .sortedBy { it.dateMillis }
        }

    fun plan(
        pickedFiles: List<List<TradebookRow>>,
        holdings: List<HoldingEntity>,
        existingTxs: Map<Int, List<TransactionEntity>>,
        isinToSchemeCode: Map<String, String>
    ): TradebookImportPlan {
        val (files, repeated) = withoutRepeatedBlocks(pickedFiles)
        val rows = mergeFiles(files)
        // First spelling seen per ISIN, so the preview shows one name for a fund Coin spells two ways.
        val symbolByIsin = rows.groupBy { it.isin }.mapValues { (_, r) -> r.first().symbol }
        val tradesByIsin = aggregate(rows)

        // Resolve each ISIN to a holding first, then plan per holding: a face-value split gives
        // a stock a new ISIN under the same symbol, and both ISINs must land in one plan.
        val byHolding = linkedMapOf<Int, MutableList<String>>()
        val unmatched = mutableListOf<UnmatchedInstrument>()
        for ((isin, trades) in tradesByIsin) {
            val matches = findHoldings(holdings, symbolByIsin.getValue(isin), isin, isinToSchemeCode)
            if (matches.size == 1) {
                byHolding.getOrPut(matches.single().id) { mutableListOf() } += isin
            } else {
                // None, or ambiguous (e.g. the same fund kept as two holdings): never guess.
                unmatched += UnmatchedInstrument(symbolByIsin.getValue(isin), isin, trades.size, matches.size)
            }
        }

        val plans = mutableListOf<HoldingImportPlan>()
        for ((holdingId, isins) in byHolding) {
            val holding = holdings.first { it.id == holdingId }
            val trades = isins.flatMap { isin -> tradesByIsin.getValue(isin).map { isin to it } }
                .sortedBy { it.second.dateMillis }

            val existing = existingTxs[holding.id].orEmpty().sortedBy { it.timestamp }
            val unconsumed = existing.toMutableList()
            val newTrades = mutableListOf<PlannedTrade>()
            val matchedByIsin = linkedMapOf<String, MutableList<PlannedTrade>>()
            val newByIsin = linkedMapOf<String, MutableList<PlannedTrade>>()
            for ((isin, trade) in trades) {
                val match = unconsumed.firstOrNull { tx ->
                    tx.type == trade.type &&
                        istDay(tx.timestamp) == istDay(trade.dateMillis) &&
                        abs(tx.units - trade.units) < UNITS_TOLERANCE
                }
                if (match != null) {
                    unconsumed.remove(match)
                    matchedByIsin.getOrPut(isin) { mutableListOf() } += trade
                    continue
                }
                // The owner may have logged one tradebook day as several entries (e.g. 1 + 15
                // for a 16-unit order). If that day's same-side entries add up, it's a duplicate.
                val sameDay = unconsumed.filter { tx ->
                    tx.type == trade.type && istDay(tx.timestamp) == istDay(trade.dateMillis)
                }
                if (sameDay.size > 1 && abs(sameDay.sumOf { it.units } - trade.units) < UNITS_TOLERANCE) {
                    unconsumed.removeAll(sameDay)
                    matchedByIsin.getOrPut(isin) { mutableListOf() } += trade
                } else {
                    newTrades += trade
                    newByIsin.getOrPut(isin) { mutableListOf() } += trade
                }
            }

            // IST has no DST, so the raw offset turns an IST day number back into UTC millis.
            val coversFrom = istDay(trades.first().second.dateMillis) * DAY_MILLIS - ZerodhaTradebookParser.IST.rawOffset
            val coversUntil = (istDay(trades.last().second.dateMillis) + 1) * DAY_MILLIS - ZerodhaTradebookParser.IST.rawOffset
            val own = unconsumed.filterNot { isBonusOrSplitIn(it, existing) }
            val entriesBefore = own.filter { it.timestamp < coversFrom }
            // Trades an earlier import wrote after this file ends belong to another (newer) file:
            // keep them. Hand entries and the seeded base BUY there are still replaced.
            val keptAfter = own.filter { it.timestamp >= coversUntil && hasImportTimestamp(it.timestamp) }
            val entriesToReplace = own - entriesBefore.toSet() - keptAfter.toSet()

            plans += HoldingImportPlan(
                holding = holding,
                symbol = symbolByIsin.getValue(isins.first()),
                isins = isins,
                newTrades = newTrades,
                duplicateTradesSkipped = matchedByIsin.values.sumOf { it.size },
                existingTransactions = existing,
                entriesToReplace = entriesToReplace,
                entriesBeforeTradebook = entriesBefore,
                entriesKeptAfterTradebook = keptAfter,
                tradebookCoversFromMillis = coversFrom,
                tradebookCoversUntilMillis = coversUntil,
                matchedTradesByIsin = matchedByIsin,
                newTradesByIsin = newByIsin
            )
        }

        val spans = fileSpans(files)
        return TradebookImportPlan(
            holdings = plans.sortedBy { it.holding.name.ifBlank { it.symbol }.lowercase(Locale.ROOT) },
            unmatched = unmatched.sortedBy { it.symbol.lowercase(Locale.ROOT) },
            fileSpans = spans,
            gaps = gaps(rows.map { it.tradeDateMillis }),
            repeatedBlocks = repeated
        )
    }

    private fun findHoldings(
        holdings: List<HoldingEntity>,
        symbol: String,
        isin: String,
        isinToSchemeCode: Map<String, String>
    ): List<HoldingEntity> {
        val schemeCode = isinToSchemeCode[isin]
        val normalizedSymbol = normalize(symbol)
        return holdings.filter { h ->
            if (h.isManual) return@filter false
            when {
                h.identifier.equals(isin, ignoreCase = true) -> true
                h.instrumentType == "MF" -> schemeCode != null && h.identifier.trim() == schemeCode
                // Stocks, ETFs, REITs/InvITs are all saved as "Stock"; SGBs trade on NSE by symbol.
                h.instrumentType == "Stock" || h.instrumentType == "SGB" -> normalize(h.identifier) == normalizedSymbol
                else -> false
            }
        }
    }

    internal fun normalize(identifier: String): String =
        identifier.trim().uppercase(Locale.ROOT)
            .removePrefix("NSE:").removePrefix("BSE:")
            .removeSuffix(".NS").removeSuffix(".BO")

    /**
     * A ₹0 BUY is a bonus/split only if a priced BUY comes before it: there must be shares for the
     * bonus to be on. A ₹0 BUY with none before it is the starting position the app seeds for a
     * holding with ₹0 invested (migration 4→5, legacy seeding), which the tradebook replaces.
     */
    internal fun isBonusOrSplitIn(tx: TransactionEntity, all: List<TransactionEntity>): Boolean =
        TransactionLedger.isBonusOrSplit(tx) &&
            all.any { it !== tx && it.type == TransactionType.BUY && it.pricePerUnit > 0.0 && it.timestamp <= tx.timestamp }

    /**
     * Imported trades sit exactly on IST midnight (sells 1 ms after it, see [aggregate]). Entries
     * logged in the app keep the time of day they were saved at, so they practically never do.
     *
     * This depends on the app's own dialogs: the top-up and sell dialogs in `HoldingsTab` and
     * `AddEditTransactionDialog` put the current time of day on the picked date, and the seeded
     * base BUY is dated 1 s before another entry or at the holding's last update. If a dialog
     * ever stores a bare date (midnight), hand entries would pass as imported and incremental
     * imports could be pre-selected on top of history that already counts their trades.
     */
    internal fun hasImportTimestamp(millis: Long): Boolean =
        Math.floorMod(millis + ZerodhaTradebookParser.IST.getOffset(millis), DAY_MILLIS) <= 1L

    internal fun istDay(millis: Long): Long {
        val offset = ZerodhaTradebookParser.IST.getOffset(millis)
        return Math.floorDiv(millis + offset, DAY_MILLIS)
    }
}
