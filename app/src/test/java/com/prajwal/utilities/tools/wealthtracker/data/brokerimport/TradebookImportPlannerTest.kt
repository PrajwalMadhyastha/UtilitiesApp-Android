package com.prajwal.utilities.tools.wealthtracker.data.brokerimport

import com.prajwal.utilities.tools.wealthtracker.data.db.HoldingEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class TradebookImportPlannerTest {

    private fun istMidnight(y: Int, m: Int, d: Int): Long =
        Calendar.getInstance(ZerodhaTradebookParser.IST).apply {
            clear(); set(y, m - 1, d)
        }.timeInMillis

    private val apr2 = istMidnight(2025, 4, 2)
    private val may9 = istMidnight(2025, 5, 9)
    private val hour = 60 * 60 * 1000L

    private fun row(
        symbol: String, isin: String, date: Long, type: String, qty: Double, price: Double, exec: String = "t"
    ) = TradebookRow(symbol, isin, date, "NSE", "EQ", type, qty, price, exec)

    private fun stock(id: Int, identifier: String, units: Double, invested: Double = units * 100) = HoldingEntity(
        id = id, assetClass = "Equity", instrumentType = "Stock", name = identifier,
        identifier = identifier, exchange = "NSE", unitsHeld = units, investedAmount = invested
    )

    private fun mf(id: Int, schemeCode: String, units: Double) = HoldingEntity(
        id = id, assetClass = "Equity", instrumentType = "MF", name = "Sample Fund",
        identifier = schemeCode, exchange = null, unitsHeld = units, investedAmount = units * 10
    )

    private fun tx(id: Int, holdingId: Int, ts: Long, units: Double, price: Double, type: String = TransactionType.BUY) =
        TransactionEntity(id = id, holdingId = holdingId, timestamp = ts, units = units, pricePerUnit = price, type = type)

    @Test
    fun partialFillsOnOneDayBecomeOneTradeAtWeightedPrice() {
        val rows = listOf(
            row("ACME", "INE1", may9, "BUY", 1.0, 300.0),
            row("ACME", "INE1", may9, "BUY", 15.0, 298.0)
        )
        val trade = TradebookImportPlanner.aggregate(rows).getValue("INE1").single()
        assertEquals(16.0, trade.units, 1e-9)
        assertEquals((300.0 + 15 * 298.0) / 16, trade.pricePerUnit, 1e-9)
        assertEquals(may9, trade.dateMillis)
    }

    @Test
    fun buysAndSellsOnTheSameDayStaySeparate() {
        val rows = listOf(
            row("ACME", "INE1", may9, "BUY", 5.0, 100.0),
            row("ACME", "INE1", may9, "SELL", 2.0, 110.0)
        )
        assertEquals(2, TradebookImportPlanner.aggregate(rows).getValue("INE1").size)
    }

    @Test
    fun overlappingFilesAreCountedOnce_butRepeatsWithinAFileAreKept() {
        val a = row("ACME", "INE1", apr2, "BUY", 1.0, 100.0, exec = "2025-04-02T09:30:06")
        val fileOne = listOf(a, a) // two identical genuine fills
        val fileTwo = listOf(a, a) // same period downloaded again
        val merged = TradebookImportPlanner.mergeFiles(listOf(fileOne, fileTwo))
        assertEquals(2, merged.size)
    }

    @Test
    fun matchesStocksBySymbolIgnoringExchangeSuffix() {
        val holdings = listOf(stock(1, "ACME.NS", 4.0))
        val plan = TradebookImportPlanner.plan(
            listOf(listOf(row("ACME", "INE1", apr2, "BUY", 4.0, 100.0))),
            holdings, emptyMap(), emptyMap()
        )
        assertEquals(1, plan.holdings.single().holding.id)
        assertTrue(plan.unmatched.isEmpty())
    }

    @Test
    fun matchesMutualFundsByIsinToSchemeCode() {
        val holdings = listOf(mf(7, "123456", 12.345))
        val plan = TradebookImportPlanner.plan(
            listOf(listOf(row("SAMPLE FUND - DIRECT PLAN", "INF9", apr2, "BUY", 12.345, 10.0))),
            holdings, emptyMap(), mapOf("INF9" to "123456")
        )
        assertEquals(7, plan.holdings.single().holding.id)
    }

    @Test
    fun unmatchedIsinsAreListedNotPlanned() {
        val plan = TradebookImportPlanner.plan(
            listOf(listOf(
                row("SOLDOFF", "INE2", apr2, "BUY", 3.0, 100.0),
                row("SOLDOFF", "INE2", may9, "SELL", 3.0, 120.0)
            )),
            listOf(stock(1, "ACME", 1.0)), emptyMap(), emptyMap()
        )
        assertTrue(plan.holdings.isEmpty())
        assertEquals(UnmatchedInstrument("SOLDOFF", "INE2", 2), plan.unmatched.single())
    }

    @Test
    fun syntheticOpeningEntryIsDetectedAndPreTickedWhenItIsTheOnlyEntry() {
        val holding = stock(1, "ACME", 20.0)
        val seeded = tx(10, 1, istMidnight(2026, 6, 1) + 5 * hour, 20.0, 100.0)
        val plan = TradebookImportPlanner.plan(
            listOf(listOf(
                row("ACME", "INE1", apr2, "BUY", 4.0, 90.0),
                row("ACME", "INE1", may9, "BUY", 16.0, 105.0)
            )),
            listOf(holding), mapOf(1 to listOf(seeded)), emptyMap()
        ).holdings.single()

        assertEquals(seeded, plan.openingEntry)
        assertTrue(plan.removeOpeningEntryByDefault)
        assertEquals(2, plan.newTrades.size)
        assertEquals(20.0, plan.projectedUnits(removeOpeningEntry = true), 1e-9)
        assertEquals(40.0, plan.projectedUnits(removeOpeningEntry = false), 1e-9)
    }

    @Test
    fun openingEntryIsNotPreTickedWhenOtherRealEntriesExist() {
        val holding = stock(1, "ACME", 20.0)
        val seeded = tx(10, 1, istMidnight(2026, 1, 1), 20.0, 100.0)
        val handEntered = tx(11, 1, istMidnight(2026, 3, 1), 5.0, 120.0)
        val plan = TradebookImportPlanner.plan(
            listOf(listOf(row("ACME", "INE1", apr2, "BUY", 20.0, 90.0))),
            listOf(holding), mapOf(1 to listOf(seeded, handEntered)), emptyMap()
        ).holdings.single()

        assertNotNull(plan.openingEntry)
        assertFalse(plan.removeOpeningEntryByDefault)
    }

    @Test
    fun reImportIsIdempotentAndHandEnteredTradesCountAsDuplicates() {
        val holding = stock(1, "ACME", 16.0)
        // Already in the app: the Apr 2 buy (logged by hand, at 11:00) and the May 9 buy
        val existing = listOf(
            tx(1, 1, apr2 + 11 * hour, 4.0, 100.0),
            tx(2, 1, may9, 12.0, 105.0)
        )
        val plan = TradebookImportPlanner.plan(
            listOf(listOf(
                row("ACME", "INE1", apr2, "BUY", 4.0, 100.2),
                row("ACME", "INE1", may9, "BUY", 12.0, 105.0)
            )),
            listOf(holding), mapOf(1 to existing), emptyMap()
        ).holdings.single()

        assertTrue(plan.newTrades.isEmpty())
        assertEquals(2, plan.duplicateTradesSkipped)
        assertNull("nothing new, so nothing to replace", plan.openingEntry)
    }

    @Test
    fun mismatchFromBonusIsVisibleAndFixedByZeroCostAdjustment() {
        // App says 20 units; tradebook only has the original 10 (a 1:1 bonus isn't in the tradebook)
        val holding = stock(1, "ACME", 20.0)
        val seeded = tx(10, 1, istMidnight(2026, 6, 1), 20.0, 50.0)
        val plan = TradebookImportPlanner.plan(
            listOf(listOf(row("ACME", "INE1", apr2, "BUY", 10.0, 100.0))),
            listOf(holding), mapOf(1 to listOf(seeded)), emptyMap()
        ).holdings.single()

        // The seeded entry has 20 units == unitsHeld, so it is still the opening-entry candidate
        assertEquals(seeded, plan.openingEntry)
        assertEquals(10.0, plan.projectedUnits(removeOpeningEntry = true), 1e-9)
        val bonus = PlannedTrade(may9, TransactionType.BUY, 10.0, 0.0)
        assertEquals(20.0, plan.projectedUnits(removeOpeningEntry = true, adjustments = listOf(bonus)), 1e-9)
    }
}
