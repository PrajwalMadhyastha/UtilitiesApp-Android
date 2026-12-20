package com.prajwal.utilities.tools.wealthtracker.data.history

import com.prajwal.utilities.tools.wealthtracker.data.db.HoldingEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryCheckTest {

    private val day = PortfolioHistory.DAY_MS
    private val now = 1_800_000_000_000L
    private val d0 = now - 100 * day
    private val exDate = d0 + 50 * day

    private fun holding(units: Double, price: Double, assetClass: String = "Equity") = HoldingEntity(
        id = 1, assetClass = assetClass, instrumentType = "Stock", name = "ACME", identifier = "ACME",
        exchange = "NSE", unitsHeld = units, investedAmount = 1_000.0, latestPrice = price
    )

    private fun tx(at: Long, type: String, units: Double, price: Double) =
        TransactionEntity(holdingId = 1, timestamp = at, units = units, pricePerUnit = price, type = type)

    /** Daily closes: [before] until the ex-date, then [after]. */
    private fun series(before: Double, after: Double) = PriceSeries.of(
        (0..99).map { k -> (d0 + k * day) to (if (d0 + k * day < exDate) before else after) }
    )

    private fun run(h: HoldingEntity, txs: List<TransactionEntity>, s: PriceSeries, pfYesterday: Double? = null) =
        HistoryCheck.run(listOf(h), mapOf(1 to txs), mapOf(1 to s), pfYesterday, now)

    @Test
    fun bonusRecordedNearExDatePasses() {
        val txs = listOf(
            tx(d0, TransactionType.BUY, 10.0, 100.0),
            tx(exDate + day / 2, TransactionType.BUY, 10.0, 0.0) // 1:1 bonus at midday of the ex-date
        )
        assertTrue(run(holding(20.0, 50.0), txs, series(100.0, 50.0)).isEmpty())
    }

    @Test
    fun bonusMissingFromLedgerIsFlagged() {
        val txs = listOf(tx(d0, TransactionType.BUY, 10.0, 100.0))
        val f = run(holding(10.0, 50.0), txs, series(100.0, 50.0)).single { it.kind == HistoryCheck.Kind.PRICE_JUMP }
        assertEquals(0.5, f.ratio, 1e-9)
        assertEquals(exDate, f.dateMillis)
        assertEquals(100.0, f.before, 0.0)
        assertEquals(50.0, f.after, 0.0)
    }

    @Test
    fun bonusDatedWeeksLaterIsFlagged() {
        val txs = listOf(
            tx(d0, TransactionType.BUY, 10.0, 100.0),
            tx(exDate + 20 * day, TransactionType.BUY, 10.0, 0.0)
        )
        val findings = run(holding(20.0, 50.0), txs, series(100.0, 50.0))
        assertEquals(0.5, findings.single { it.kind == HistoryCheck.Kind.PRICE_JUMP }.ratio, 1e-9)
    }

    @Test
    fun pricesThatDontMatchRecordedBonusAreFlagged() {
        // Bonus recorded, but the price history quarters instead of halving
        val txs = listOf(
            tx(d0, TransactionType.BUY, 10.0, 100.0),
            tx(exDate, TransactionType.BUY, 10.0, 0.0)
        )
        val f = run(holding(20.0, 25.0), txs, series(100.0, 25.0)).single { it.kind == HistoryCheck.Kind.PRICE_JUMP }
        assertEquals(0.5, f.ratio, 1e-9)
    }

    @Test
    fun sellingEverythingJustBeforeAJumpIsNotFlagged() {
        // Sold at the old price hours before the drop: the cash taken out accounts for the whole value
        val txs = listOf(
            tx(d0, TransactionType.BUY, 10.0, 100.0),
            tx(exDate - day / 2, TransactionType.SELL, 10.0, 100.0)
        )
        assertTrue(run(holding(0.0, 50.0), txs, series(100.0, 50.0)).none { it.kind == HistoryCheck.Kind.PRICE_JUMP })
    }

    @Test
    fun unitsMismatchAndLiveGap() {
        val txs = listOf(tx(d0, TransactionType.BUY, 10.0, 100.0))
        val findings = run(holding(12.0, 100.0), txs, series(100.0, 100.0))
        val units = findings.single { it.kind == HistoryCheck.Kind.UNITS_MISMATCH }
        assertEquals(10.0, units.before, 0.0)
        assertEquals(12.0, units.after, 0.0)
        // 12 × 100 live vs 10 × 100 rebuilt = ×1.2 → over the 15% tolerance
        val gap = findings.single { it.kind == HistoryCheck.Kind.LIVE_GAP }
        assertEquals(1.2, gap.ratio, 1e-9)
    }

    @Test
    fun pfNpsLiveGapUsesSnapshotValue() {
        val pf = HoldingEntity(
            id = 2, assetClass = "Retirement", instrumentType = "PF", name = "EPF", identifier = "EPF",
            exchange = null, unitsHeld = 1.0, investedAmount = 5_00_000.0, latestPrice = 6_00_000.0, isManual = true
        )
        val gap = HistoryCheck.run(listOf(pf), emptyMap(), emptyMap(), 4_00_000.0, now).single()
        assertEquals(HistoryCheck.Kind.LIVE_GAP, gap.kind)
        assertEquals("PF/NPS", gap.holdingName)
        assertTrue(HistoryCheck.run(listOf(pf), emptyMap(), emptyMap(), 5_80_000.0, now).isEmpty())
    }

    @Test
    fun consistentHistoryHasNoFindings() {
        val txs = listOf(tx(d0, TransactionType.BUY, 10.0, 100.0))
        assertTrue(run(holding(10.0, 104.0), txs, series(100.0, 103.0)).isEmpty())
    }
}
