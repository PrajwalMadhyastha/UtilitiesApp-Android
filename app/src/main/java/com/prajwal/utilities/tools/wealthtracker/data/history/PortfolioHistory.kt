package com.prajwal.utilities.tools.wealthtracker.data.history

import com.prajwal.utilities.tools.wealthtracker.data.TransactionLedger
import com.prajwal.utilities.tools.wealthtracker.data.db.AssetSnapshotEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.HoldingEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionType

/**
 * Rebuilds what the portfolio was worth on past dates from the transaction ledger and price history.
 *
 * - Market-linked holdings: units held on the date (from the ledger) × the last close on or before it.
 *   A holding with no usable close is valued at cost and reported in [Result.missingPriceHistory].
 * - PF/NPS (Retirement) has no price history: it uses the latest saved snapshot on or before the date,
 *   plus any ledger contributions since then at cost; with no snapshot it is valued at cost.
 * - The last point is always "now", using the live holdings, so it matches the Portfolio tab exactly.
 */
object PortfolioHistory {

    const val RETIREMENT = "Retirement"
    const val DAY_MS = 24L * 60 * 60 * 1000
    const val DAILY_WINDOW_DAYS = 92

    data class ClassPoint(val invested: Double, val value: Double)

    data class Point(
        val dateMillis: Long,
        /** Cost basis (average cost), same meaning as the app's "Invested". */
        val invested: Double,
        val value: Double,
        /** Cumulative cash put in minus cash taken out; used to split a change into "invested" and "market". */
        val netInflow: Double,
        val byAssetClass: Map<String, ClassPoint>
    ) {
        val gain: Double get() = value - invested
    }

    data class Result(
        /** Whole history, one point a week, ending now. */
        val weekly: List<Point>,
        /** Last [DAILY_WINDOW_DAYS] days, one point a day, ending now. */
        val daily: List<Point>,
        /** Names of holdings valued at cost because they have no price history. */
        val missingPriceHistory: List<String>,
        val retirementFromSnapshots: Boolean,
        val retirementAtCost: Boolean,
        /** Holdings whose rebuilt past values look wrong; see [HistoryCheck]. */
        val findings: List<HistoryCheck.Finding> = emptyList(),
        /** Names of holdings (SGBs) whose past prices are estimated from the gold price. */
        val estimatedFromGold: List<String> = emptyList()
    ) {
        val isEmpty: Boolean get() = weekly.isEmpty()
    }

    data class RangeChange(
        val startValue: Double,
        val endValue: Double,
        /** Net money put in during the range. */
        val invested: Double,
        /** What the market added (or took away) during the range. */
        val market: Double
    ) {
        val change: Double get() = endValue - startValue
        /** Market gain relative to the starting value plus what was added; null if nothing to compare to. */
        val marketPct: Double? get() {
            val base = startValue + maxOf(invested, 0.0)
            return if (base > 0) market / base * 100 else null
        }
    }

    fun rangeChange(points: List<Point>): RangeChange? {
        if (points.size < 2) return null
        val first = points.first()
        val last = points.last()
        val invested = last.netInflow - first.netInflow
        return RangeChange(first.value, last.value, invested, (last.value - first.value) - invested)
    }

    /** [start], [start] + step, … strictly before [end], then [end]. */
    fun sampleDates(start: Long, end: Long, stepMs: Long): List<Long> {
        if (start >= end) return listOf(end)
        val dates = ArrayList<Long>()
        var t = start
        while (t < end) {
            dates.add(t)
            t += stepMs
        }
        dates.add(end)
        return dates
    }

    fun build(
        holdings: List<HoldingEntity>,
        transactions: List<TransactionEntity>,
        prices: Map<Int, PriceSeries>,
        snapshots: List<AssetSnapshotEntity>,
        includeRetirement: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
        /** Holdings whose series is an estimate (SGBs from the gold price). */
        estimated: Set<Int> = emptySet()
    ): Result {
        val included = holdings.filter { includeRetirement || it.assetClass != RETIREMENT }
        val includedIds = included.map { it.id }.toSet()
        val txsByHolding = transactions
            .filter { it.holdingId in includedIds }
            .groupBy { it.holdingId }
            .mapValues { (_, txs) -> txs.sortedBy { it.timestamp } }

        val retirementHoldings = included.filter { it.assetClass == RETIREMENT }
        val retirementSnapshots = if (retirementHoldings.isEmpty()) emptyList() else
            snapshots
                .filter { it.retirementInvested > 0 || it.retirementCurrent > 0 }
                .sortedBy { it.recordedAt }

        val start = listOfNotNull(
            txsByHolding.values.mapNotNull { it.firstOrNull()?.timestamp }.minOrNull(),
            retirementSnapshots.firstOrNull()?.recordedAt
        ).minOrNull()?.takeIf { it < nowMillis }
            ?: return Result(emptyList(), emptyList(), emptyList(), false, false)

        val missing = included
            .filter { it.assetClass != RETIREMENT && !it.isManual && txsByHolding[it.id] != null }
            .filter { prices[it.id]?.isEmpty != false }
            .map { it.name }

        val calc = Calculator(included, txsByHolding, prices, retirementSnapshots, nowMillis)
        val weekly = calc.pointsAt(sampleDates(start, nowMillis, 7 * DAY_MS))
        val dailyStart = maxOf(start, nowMillis - DAILY_WINDOW_DAYS * DAY_MS)
        val daily = calc.pointsAt(sampleDates(dailyStart, nowMillis, DAY_MS))

        val retirementYesterday = if (retirementHoldings.isEmpty()) null else
            calc.pointsAt(listOf(nowMillis - DAY_MS)).firstOrNull()?.byAssetClass?.get(RETIREMENT)?.value

        return Result(
            weekly = weekly,
            daily = daily,
            missingPriceHistory = missing,
            retirementFromSnapshots = retirementHoldings.isNotEmpty() && retirementSnapshots.isNotEmpty(),
            retirementAtCost = retirementHoldings.isNotEmpty() && retirementSnapshots.isEmpty(),
            findings = HistoryCheck.run(included, txsByHolding, prices, retirementYesterday, nowMillis),
            estimatedFromGold = included.filter { it.id in estimated && it.id in prices }.map { it.name }
        )
    }

    private class Calculator(
        private val holdings: List<HoldingEntity>,
        private val txsByHolding: Map<Int, List<TransactionEntity>>,
        private val prices: Map<Int, PriceSeries>,
        private val retirementSnapshots: List<AssetSnapshotEntity>,
        private val nowMillis: Long
    ) {
        private data class Running(val totals: TransactionLedger.Totals, val netInflow: Double)

        /** Ledger totals and net inflow of each holding at each date (dates ascending). */
        private fun runningFor(holding: HoldingEntity, dates: List<Long>): List<Running> {
            val txs = txsByHolding[holding.id].orEmpty()
            var i = 0
            var totals = TransactionLedger.Totals(0.0, 0.0)
            var net = 0.0
            return dates.map { t ->
                while (i < txs.size && txs[i].timestamp <= t) {
                    val tx = txs[i]
                    totals = TransactionLedger.apply(totals, tx)
                    val cash = tx.units * tx.pricePerUnit
                    net += if (tx.type == TransactionType.SELL) -cash else cash
                    i++
                }
                Running(totals, net)
            }
        }

        fun pointsAt(dates: List<Long>): List<Point> {
            if (dates.isEmpty()) return emptyList()
            val n = dates.size
            val invested = DoubleArray(n)
            val value = DoubleArray(n)
            val net = DoubleArray(n)
            val classInvested = HashMap<String, DoubleArray>()
            val classValue = HashMap<String, DoubleArray>()

            fun add(assetClass: String, k: Int, inv: Double, v: Double, inflow: Double) {
                invested[k] += inv
                value[k] += v
                net[k] += inflow
                classInvested.getOrPut(assetClass) { DoubleArray(n) }[k] += inv
                classValue.getOrPut(assetClass) { DoubleArray(n) }[k] += v
            }

            // Market-linked holdings
            for (h in holdings.filter { it.assetClass != RETIREMENT }) {
                val running = runningFor(h, dates)
                val series = prices[h.id]
                for (k in 0 until n) {
                    val r = running[k]
                    val isNow = dates[k] >= nowMillis
                    val inv = if (isNow) h.investedAmount else r.totals.invested
                    val v = when {
                        // Not price-synced yet: fall back to the last known close, then to cost.
                        isNow -> h.latestPrice.takeIf { it > 0 }?.let { h.unitsHeld * it }
                            ?: series?.closeOnOrBefore(dates[k])?.let { h.unitsHeld * it }
                            ?: h.investedAmount
                        r.totals.units <= 0.0 -> 0.0
                        else -> series?.closeOnOrBefore(dates[k])?.let { r.totals.units * it } ?: r.totals.invested
                    }
                    add(h.assetClass, k, inv, v, r.netInflow)
                }
            }

            // PF/NPS: snapshots where available, ledger contributions at cost otherwise
            val retirement = holdings.filter { it.assetClass == RETIREMENT }
            if (retirement.isNotEmpty()) {
                val ledgerAt = { ts: List<Long> ->
                    val perHolding = retirement.map { runningFor(it, ts) }
                    DoubleArray(ts.size) { k -> perHolding.sumOf { it[k].totals.invested } }
                }
                val ledger = ledgerAt(dates)
                val snapIdx = dates.map { t -> retirementSnapshots.indexOfLast { it.recordedAt <= t } }
                val ledgerAtSnapshot = ledgerAt(retirementSnapshots.map { it.recordedAt })
                for (k in 0 until n) {
                    if (dates[k] >= nowMillis) {
                        val inv = retirement.sumOf { it.investedAmount }
                        add(RETIREMENT, k, inv, retirement.sumOf { it.unitsHeld * it.latestPrice }, inv)
                        continue
                    }
                    val s = snapIdx[k]
                    if (s >= 0) {
                        val snap = retirementSnapshots[s]
                        val since = maxOf(0.0, ledger[k] - ledgerAtSnapshot[s])
                        val inv = snap.retirementInvested + since
                        add(RETIREMENT, k, inv, snap.retirementCurrent + since, inv)
                    } else {
                        add(RETIREMENT, k, ledger[k], ledger[k], ledger[k])
                    }
                }
            }

            return (0 until n).map { k ->
                Point(
                    dateMillis = dates[k],
                    invested = invested[k],
                    value = value[k],
                    netInflow = net[k],
                    byAssetClass = classValue.keys.associateWith { c ->
                        ClassPoint(classInvested.getValue(c)[k], classValue.getValue(c)[k])
                    }
                )
            }
        }
    }
}
