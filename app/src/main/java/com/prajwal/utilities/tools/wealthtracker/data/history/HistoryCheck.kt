package com.prajwal.utilities.tools.wealthtracker.data.history

import com.prajwal.utilities.tools.wealthtracker.data.TransactionLedger
import com.prajwal.utilities.tools.wealthtracker.data.db.HoldingEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionEntity
import kotlin.math.abs

/**
 * Self-check for the rebuilt history: finds the holdings whose past values can't be trusted, so the chart can say
 * which one is off instead of being silently wrong.
 */
object HistoryCheck {

    enum class Kind {
        /** The ledger's units differ from the holding's units. */
        UNITS_MISMATCH,

        /** The holding's value jumps by 40%+ in one step and its trades don't explain it: usually a split/bonus
         *  missing from the ledger, dated differently, or prices that don't match the ledger's units.
         *  [Finding.before]/[Finding.after] are the closes either side; [Finding.valueFactor] the value jump. */
        PRICE_JUMP,

        /** The rebuilt value for yesterday is far from today's live value. [Finding.before] = rebuilt, [Finding.after] = live. */
        LIVE_GAP
    }

    data class Finding(
        val kind: Kind,
        val holdingName: String,
        val dateMillis: Long?,
        val before: Double,
        val after: Double,
        /** For [Kind.PRICE_JUMP]: how much the holding's value jumps once its trades are counted. */
        val valueFactor: Double? = null
    ) {
        val ratio: Double get() = valueFactor ?: if (before != 0.0) after / before else Double.NaN
    }

    private const val JUMP_UP = 1.4
    private const val JUMP_DOWN = 1 / 1.4
    private const val LIVE_TOLERANCE = 0.15

    fun run(
        holdings: List<HoldingEntity>,
        txsByHolding: Map<Int, List<TransactionEntity>>,
        prices: Map<Int, PriceSeries>,
        retirementRebuiltYesterday: Double?,
        nowMillis: Long
    ): List<Finding> {
        val findings = mutableListOf<Finding>()
        val yesterday = nowMillis - PortfolioHistory.DAY_MS

        for (h in holdings.filter { it.assetClass != PortfolioHistory.RETIREMENT }) {
            val txs = txsByHolding[h.id].orEmpty()
            if (txs.isEmpty()) continue
            val totals = TransactionLedger.recalculate(txs)
            if (abs(totals.units - h.unitsHeld) > maxOf(1e-3, h.unitsHeld * 1e-3)) {
                findings += Finding(Kind.UNITS_MISMATCH, h.name, null, totals.units, h.unitsHeld)
            }

            val series = prices[h.id] ?: continue
            biggestUnexplainedJump(series, txs, nowMillis)?.let { j ->
                findings += Finding(Kind.PRICE_JUMP, h.name, j.at, j.before, j.after, j.factor)
            }

            // Yesterday's rebuilt value vs today's live value
            val unitsYesterday = TransactionLedger.recalculate(txs.filter { it.timestamp <= yesterday }).units
            val close = series.closeOnOrBefore(yesterday)
            val live = h.unitsHeld * h.latestPrice
            if (close != null && h.latestPrice > 0 && unitsYesterday > 0) {
                val rebuilt = unitsYesterday * close
                if (abs(live - rebuilt) > rebuilt * LIVE_TOLERANCE) {
                    findings += Finding(Kind.LIVE_GAP, h.name, yesterday, rebuilt, live)
                }
            }
        }

        // PF/NPS: snapshot-based value vs today's live value
        val retirement = holdings.filter { it.assetClass == PortfolioHistory.RETIREMENT }
        if (retirement.isNotEmpty() && retirementRebuiltYesterday != null && retirementRebuiltYesterday > 0) {
            val live = retirement.sumOf { it.unitsHeld * it.latestPrice }
            if (abs(live - retirementRebuiltYesterday) > retirementRebuiltYesterday * LIVE_TOLERANCE) {
                findings += Finding(Kind.LIVE_GAP, "PF/NPS", yesterday, retirementRebuiltYesterday, live)
            }
        }
        return findings
    }

    /**
     * The largest one-step jump in a holding's value that its trades don't explain. Across each pair of closes the
     * value should carry over: units before × close before ≈ units after × close after − cash put in, counting
     * trades a little either side (bonus entries are often dated a day or two off the ex-date). A 1:1 bonus recorded
     * as a ₹0 BUY doubles the units while the price halves, so it passes; a missing bonus, one dated weeks away,
     * or prices that don't match the ledger's units show up as a ×0.5 or ×2 jump.
     * Returns (date of the later close, close before, close after, value factor).
     */
    private fun biggestUnexplainedJump(
        series: PriceSeries,
        txs: List<TransactionEntity>,
        nowMillis: Long
    ): Jump? {
        val sorted = txs.sortedBy { it.timestamp }
        val times = LongArray(sorted.size) { sorted[it].timestamp }
        var best: Jump? = null
        var bestSize = JUMP_UP
        var txIdx = 0
        var running = TransactionLedger.Totals(0.0, 0.0)
        for (i in 1 until series.dates.size) {
            val t0 = series.dates[i - 1]
            val t1 = series.dates[i]
            if (t1 > nowMillis) break
            while (txIdx < sorted.size && sorted[txIdx].timestamp <= t0) {
                running = TransactionLedger.apply(running, sorted[txIdx])
                txIdx++
            }
            if (running.units <= 0.0) continue
            val c0 = series.closes[i - 1]
            val c1 = series.closes[i]
            val priceStep = c1 / c0
            // Only big price steps can produce a big unexplained value step; skip the rest cheaply.
            if (priceStep < JUMP_UP && priceStep > JUMP_DOWN) continue

            val windowEnd = t1 + 3 * PortfolioHistory.DAY_MS
            var after = running
            var cash = 0.0
            var j = firstAfter(times, t0)
            while (j < sorted.size && sorted[j].timestamp <= windowEnd) {
                val tx = sorted[j]
                after = TransactionLedger.apply(after, tx)
                cash += if (tx.type == com.prajwal.utilities.tools.wealthtracker.data.db.TransactionType.SELL)
                    -tx.units * tx.pricePerUnit else tx.units * tx.pricePerUnit
                j++
            }
            val valueBefore = running.units * c0
            val factor = (after.units * c1 - cash) / valueBefore
            val size = if (factor >= 1) factor else if (factor > 0) 1 / factor else Double.MAX_VALUE
            if (size >= bestSize && (factor >= JUMP_UP || factor <= JUMP_DOWN)) {
                bestSize = size
                best = Jump(t1, c0, c1, factor)
            }
        }
        return best
    }

    private data class Jump(val at: Long, val before: Double, val after: Double, val factor: Double)

    /** Index of the first of the sorted [times] that is after [t]. */
    private fun firstAfter(times: LongArray, t: Long): Int {
        var lo = 0
        var hi = times.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (times[mid] <= t) lo = mid + 1 else hi = mid
        }
        return lo
    }
}
