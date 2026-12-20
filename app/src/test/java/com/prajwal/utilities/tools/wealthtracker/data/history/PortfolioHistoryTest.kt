package com.prajwal.utilities.tools.wealthtracker.data.history

import com.prajwal.utilities.tools.wealthtracker.data.db.AssetSnapshotEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.HoldingEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortfolioHistoryTest {

    private val day = PortfolioHistory.DAY_MS
    private val now = 1_800_000_000_000L
    private val d0 = now - 100 * day // first trade

    private fun holding(id: Int, assetClass: String = "Equity", units: Double, price: Double, invested: Double, manual: Boolean = false) =
        HoldingEntity(
            id = id, assetClass = assetClass, instrumentType = "Stock", name = "H$id", identifier = "H$id",
            exchange = "NSE", unitsHeld = units, investedAmount = invested, latestPrice = price, isManual = manual
        )

    private fun tx(holdingId: Int, at: Long, type: String, units: Double, price: Double) =
        TransactionEntity(holdingId = holdingId, timestamp = at, units = units, pricePerUnit = price, type = type)

    /** Price 100 until day 50, then 120. */
    private val steppedPrice = PriceSeries.of(listOf(d0 to 100.0, d0 + 50 * day to 120.0))

    private fun pointAt(points: List<PortfolioHistory.Point>, t: Long) = points.last { it.dateMillis <= t }

    @Test
    fun unitsAndInvestedFollowTheLedger() {
        // buy 10 @100, day 30 bonus +10, day 60 sell 5 @ 60, live: 15 units @ 130
        val h = holding(1, units = 15.0, price = 130.0, invested = 750.0)
        val txs = listOf(
            tx(1, d0, TransactionType.BUY, 10.0, 100.0),
            tx(1, d0 + 30 * day, TransactionType.BUY, 10.0, 0.0),
            tx(1, d0 + 60 * day, TransactionType.SELL, 5.0, 60.0)
        )
        val prices = mapOf(1 to PriceSeries.of(listOf(d0 to 100.0, d0 + 30 * day to 50.0, d0 + 60 * day to 60.0)))
        val r = PortfolioHistory.build(listOf(h), txs, prices, emptyList(), includeRetirement = true, nowMillis = now)
        val daily = r.daily

        val beforeBonus = pointAt(r.weekly, d0 + 28 * day)
        assertEquals(1_000.0, beforeBonus.invested, 1e-9)
        assertEquals(1_000.0, beforeBonus.value, 1e-9) // 10 × 100

        val afterBonus = pointAt(daily, d0 + 40 * day)
        assertEquals(1_000.0, afterBonus.invested, 1e-9)
        assertEquals(1_000.0, afterBonus.value, 1e-9) // 20 × 50

        val afterSell = pointAt(daily, d0 + 70 * day)
        assertEquals(750.0, afterSell.invested, 1e-9) // average cost 50 × 15
        assertEquals(900.0, afterSell.value, 1e-9) // 15 × 60
        assertEquals(1_000.0 - 300.0, afterSell.netInflow, 1e-9)
    }

    @Test
    fun lastPointIsTheLiveValue() {
        val h = holding(1, units = 10.0, price = 135.0, invested = 1_000.0)
        val r = PortfolioHistory.build(
            listOf(h), listOf(tx(1, d0, TransactionType.BUY, 10.0, 100.0)),
            mapOf(1 to steppedPrice), emptyList(), includeRetirement = true, nowMillis = now
        )
        for (series in listOf(r.weekly, r.daily)) {
            assertEquals(now, series.last().dateMillis)
            assertEquals(1_350.0, series.last().value, 1e-9)
            assertEquals(1_000.0, series.last().invested, 1e-9)
        }
    }

    @Test
    fun unsyncedHoldingFallsBackToLastCloseThenCost() {
        val synced = holding(1, units = 10.0, price = 0.0, invested = 1_000.0)
        val txs = listOf(tx(1, d0, TransactionType.BUY, 10.0, 100.0))
        val withHistory = PortfolioHistory.build(listOf(synced), txs, mapOf(1 to steppedPrice), emptyList(), true, now)
        assertEquals(1_200.0, withHistory.weekly.last().value, 1e-9)
        val noHistory = PortfolioHistory.build(listOf(synced), txs, emptyMap(), emptyList(), true, now)
        assertEquals(1_000.0, noHistory.weekly.last().value, 1e-9)
    }

    @Test
    fun valueUsesLastCloseOnOrBeforeAndNothingBeforeFirstTrade() {
        val a = holding(1, units = 10.0, price = 120.0, invested = 1_000.0)
        val b = holding(2, units = 10.0, price = 120.0, invested = 1_000.0)
        val txs = listOf(
            tx(1, d0, TransactionType.BUY, 10.0, 100.0),
            tx(2, d0 + 60 * day, TransactionType.BUY, 10.0, 100.0)
        )
        val prices = mapOf(1 to steppedPrice, 2 to steppedPrice)
        val r = PortfolioHistory.build(listOf(a, b), txs, prices, emptyList(), includeRetirement = true, nowMillis = now)

        assertEquals(d0, r.weekly.first().dateMillis)
        val day49 = pointAt(r.weekly, d0 + 49 * day)
        assertEquals(1_000.0, day49.value, 1e-9) // only holding 1, at 100
        val day56 = pointAt(r.weekly, d0 + 56 * day)
        assertEquals(1_200.0, day56.value, 1e-9) // holding 1 at 120; holding 2 not bought yet
        val day63 = pointAt(r.weekly, d0 + 63 * day)
        assertEquals(2_400.0, day63.value, 1e-9)
    }

    @Test
    fun holdingWithoutPriceHistoryIsValuedAtCostAndReported() {
        val h = holding(1, units = 10.0, price = 150.0, invested = 1_000.0)
        val r = PortfolioHistory.build(
            listOf(h), listOf(tx(1, d0, TransactionType.BUY, 10.0, 100.0)),
            emptyMap(), emptyList(), includeRetirement = true, nowMillis = now
        )
        assertEquals(listOf("H1"), r.missingPriceHistory)
        assertEquals(1_000.0, pointAt(r.weekly, d0 + 50 * day).value, 1e-9)
        assertEquals(1_500.0, r.weekly.last().value, 1e-9)
    }

    @Test
    fun retirementToggleAndSnapshotsForPfNps() {
        val eq = holding(1, units = 10.0, price = 120.0, invested = 1_000.0)
        val pf = holding(2, assetClass = "Retirement", units = 1.0, price = 9_000.0, invested = 7_000.0, manual = true)
        val txs = listOf(
            tx(1, d0, TransactionType.BUY, 10.0, 100.0),
            tx(2, d0 + 10 * day, TransactionType.BUY, 1.0, 5_000.0),
            tx(2, d0 + 80 * day, TransactionType.BUY, 1.0, 2_000.0) // contribution after the snapshot
        )
        val snapshot = AssetSnapshotEntity(recordedAt = d0 + 40 * day, retirementInvested = 6_000.0, retirementCurrent = 6_600.0)
        val prices = mapOf(1 to steppedPrice)

        val without = PortfolioHistory.build(listOf(eq, pf), txs, prices, listOf(snapshot), includeRetirement = false, nowMillis = now)
        assertFalse(without.weekly.any { "Retirement" in it.byAssetClass })
        assertFalse(without.retirementFromSnapshots)

        val with = PortfolioHistory.build(listOf(eq, pf), txs, prices, listOf(snapshot), includeRetirement = true, nowMillis = now)
        assertTrue(with.retirementFromSnapshots)
        fun pfAt(t: Long) = pointAt(with.daily.takeIf { t >= it.first().dateMillis } ?: with.weekly, t).byAssetClass.getValue("Retirement")

        // Before the snapshot: ledger at cost
        assertEquals(5_000.0, pfAt(d0 + 20 * day).value, 1e-9)
        // After the snapshot: the snapshot's values
        assertEquals(6_600.0, pfAt(d0 + 50 * day).value, 1e-9)
        assertEquals(6_000.0, pfAt(d0 + 50 * day).invested, 1e-9)
        // After a later contribution: snapshot + contribution at cost
        assertEquals(8_600.0, pfAt(d0 + 90 * day).value, 1e-9)
        assertEquals(8_000.0, pfAt(d0 + 90 * day).invested, 1e-9)
        // Now: live
        assertEquals(9_000.0, with.weekly.last().byAssetClass.getValue("Retirement").value, 1e-9)
    }

    @Test
    fun retirementWithoutSnapshotsIsAtCost() {
        val pf = holding(2, assetClass = "Retirement", units = 1.0, price = 6_000.0, invested = 5_000.0, manual = true)
        val r = PortfolioHistory.build(
            listOf(pf), listOf(tx(2, d0, TransactionType.BUY, 1.0, 5_000.0)),
            emptyMap(), emptyList(), includeRetirement = true, nowMillis = now
        )
        assertTrue(r.retirementAtCost)
        assertTrue(r.missingPriceHistory.isEmpty())
        assertEquals(5_000.0, pointAt(r.weekly, d0 + 50 * day).value, 1e-9)
    }

    @Test
    fun rangeChangeSplitsInvestedAndMarket() {
        val h = holding(1, units = 20.0, price = 120.0, invested = 2_100.0)
        val txs = listOf(
            tx(1, d0, TransactionType.BUY, 10.0, 100.0),
            tx(1, d0 + 60 * day, TransactionType.BUY, 10.0, 110.0)
        )
        val r = PortfolioHistory.build(listOf(h), txs, mapOf(1 to steppedPrice), emptyList(), includeRetirement = true, nowMillis = now)
        val change = PortfolioHistory.rangeChange(r.weekly)!!
        assertEquals(1_000.0, change.startValue, 1e-9)
        assertEquals(2_400.0, change.endValue, 1e-9)
        assertEquals(1_100.0, change.invested, 1e-9)
        assertEquals(300.0, change.market, 1e-9)
        assertEquals(change.change, change.invested + change.market, 1e-9)
    }

    @Test
    fun soldAtAGainDoesNotCountAsMarketLoss() {
        // Bought 10 @100 (price rises to 120 by day 50), sold all @120 on day 60.
        val h = holding(1, units = 0.0, price = 120.0, invested = 0.0)
        val txs = listOf(
            tx(1, d0, TransactionType.BUY, 10.0, 100.0),
            tx(1, d0 + 60 * day, TransactionType.SELL, 10.0, 120.0)
        )
        val r = PortfolioHistory.build(listOf(h), txs, mapOf(1 to steppedPrice), emptyList(), includeRetirement = true, nowMillis = now)
        val window = r.daily.filter { it.dateMillis >= d0 + 55 * day }
        val change = PortfolioHistory.rangeChange(window)!!
        assertEquals(0.0, change.market, 1e-9)
        assertEquals(-1_200.0, change.invested, 1e-9)
    }

    @Test
    fun emptyLedgerGivesEmptyHistory() {
        val r = PortfolioHistory.build(emptyList(), emptyList(), emptyMap(), emptyList(), includeRetirement = true, nowMillis = now)
        assertTrue(r.isEmpty)
    }

    @Test
    fun sampleDatesEndExactlyAtEnd() {
        assertEquals(listOf(0L, 7L, 14L, 20L), PortfolioHistory.sampleDates(0L, 20L, 7L))
        assertEquals(listOf(0L, 7L, 14L), PortfolioHistory.sampleDates(0L, 14L, 7L))
        assertEquals(listOf(5L), PortfolioHistory.sampleDates(5L, 5L, 7L))
    }
}
