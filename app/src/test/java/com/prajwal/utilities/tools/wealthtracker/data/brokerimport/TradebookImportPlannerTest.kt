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

    /**
     * Runs the planner, then checks the import details export against every scenario here: each
     * line gets exactly one outcome and none falls through as untraced.
     */
    private fun planTraced(
        files: List<List<TradebookRow>>,
        holdings: List<HoldingEntity>,
        existingTxs: Map<Int, List<TransactionEntity>>,
        isinToSchemeCode: Map<String, String>
    ): TradebookImportPlan {
        val plan = TradebookImportPlanner.plan(files, holdings, existingTxs, isinToSchemeCode)
        val traced = files.mapIndexed { fi, rows ->
            TradebookFile(
                "file$fi.csv",
                TradebookParseResult(rows, rows.mapIndexed { i, r -> TradebookLine(i + 2, emptyMap(), r, null) })
            )
        }
        val details = ImportDetailsReport.lineDetails(traced, plan)
        assertEquals(files.sumOf { it.size }, details.size)
        assertTrue(details.toString(), details.none { it.detail == ImportDetailsReport.NOT_TRACED })
        return plan
    }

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
    fun overlappingFilesWithTheFundNameInDifferentCaseAreCountedOnce() {
        // Coin changed how it writes the fund name between downloads; the fill is the same.
        val exec = "2025-04-02T09:30:06"
        val upper = row("HDFC SMALL CAP FUND - DIRECT PLAN", "INF179KA1RW5", apr2, "BUY", 12.345, 100.0, exec = exec)
        val mixed = upper.copy(symbol = "HDFC Small Cap Fund - Direct Plan")
        val merged = TradebookImportPlanner.mergeFiles(listOf(listOf(upper), listOf(mixed)))
        assertEquals(1, merged.size)
    }

    @Test
    fun fundNamedTwoWaysAcrossOverlappingFilesIsImportedOnce() {
        val isin = "INF179KA1RW5"
        val holding = mf(1, "130503", 20.0)
        fun fill(name: String, date: Long, exec: String, qty: Double) =
            row(name, isin, date, "BUY", qty, 100.0, exec = exec)
        // FY24-25 download (upper case) overlaps the later one (mixed case) on the May 9 purchase.
        val older = listOf(
            fill("HDFC SMALL CAP FUND - DIRECT PLAN", apr2, "2025-04-02T10:00:00", 12.0),
            fill("HDFC SMALL CAP FUND - DIRECT PLAN", may9, "2025-05-09T10:00:00", 8.0)
        )
        val newer = listOf(
            fill("HDFC Small Cap Fund - Direct Plan", may9, "2025-05-09T10:00:00", 8.0)
        )
        val plan = planTraced(
            listOf(older, newer), listOf(holding), emptyMap(), mapOf(isin to "130503")
        )

        val p = plan.holdings.single()
        assertEquals(listOf(12.0, 8.0), p.newTrades.map { it.units })
        assertEquals(20.0, p.projectedUnits(replaceExisting = true), 1e-9)
        assertEquals("one spelling, the first seen", "HDFC SMALL CAP FUND - DIRECT PLAN", p.symbol)
    }

    @Test
    fun repeatsWithinAFileAreKeptWhateverTheirName() {
        val exec = "2025-04-02T09:30:06"
        val a = row("HDFC SMALL CAP FUND - DIRECT PLAN", "INF179KA1RW5", apr2, "BUY", 1.0, 100.0, exec = exec)
        val b = a.copy(symbol = "HDFC Small Cap Fund - Direct Plan")
        // Two fills in one file, then the same period downloaded again.
        val merged = TradebookImportPlanner.mergeFiles(listOf(listOf(a, b), listOf(b, b)))
        assertEquals(2, merged.size)
    }

    @Test
    fun matchesStocksBySymbolIgnoringExchangeSuffix() {
        val holdings = listOf(stock(1, "ACME.NS", 4.0))
        val plan = planTraced(
            listOf(listOf(row("ACME", "INE1", apr2, "BUY", 4.0, 100.0))),
            holdings, emptyMap(), emptyMap()
        )
        assertEquals(1, plan.holdings.single().holding.id)
        assertTrue(plan.unmatched.isEmpty())
    }

    @Test
    fun matchesMutualFundsByIsinToSchemeCode() {
        val holdings = listOf(mf(7, "123456", 12.345))
        val plan = planTraced(
            listOf(listOf(row("SAMPLE FUND - DIRECT PLAN", "INF9", apr2, "BUY", 12.345, 10.0))),
            holdings, emptyMap(), mapOf("INF9" to "123456")
        )
        assertEquals(7, plan.holdings.single().holding.id)
    }

    @Test
    fun unmatchedIsinsAreListedNotPlanned() {
        val plan = planTraced(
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
    fun loneSeededEntryIsReplaced() {
        val holding = stock(1, "ACME", 20.0)
        val seeded = tx(10, 1, istMidnight(2026, 6, 1) + 5 * hour, 20.0, 100.0)
        val plan = planTraced(
            listOf(listOf(
                row("ACME", "INE1", apr2, "BUY", 4.0, 90.0),
                row("ACME", "INE1", may9, "BUY", 16.0, 105.0)
            )),
            listOf(holding), mapOf(1 to listOf(seeded)), emptyMap()
        ).holdings.single()

        assertEquals(listOf(seeded), plan.entriesToReplace)
        assertTrue(plan.includeByDefault)
        assertEquals(2, plan.newTrades.size)
        assertEquals(20.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertEquals(40.0, plan.projectedUnits(replaceExisting = false), 1e-9)
    }

    @Test
    fun handEnteredEntriesOnOtherDaysAreReplacedToo() {
        // The owner logged a Zerodha buy by hand on the wrong day: the tradebook date wins.
        val holding = stock(1, "ACME", 25.0)
        val seeded = tx(10, 1, istMidnight(2026, 1, 1) + 14 * hour, 20.0, 100.0)
        val handEntered = tx(11, 1, istMidnight(2026, 3, 1) + 14 * hour, 5.0, 120.0)
        val plan = planTraced(
            listOf(listOf(
                row("ACME", "INE1", apr2, "BUY", 20.0, 90.0),
                row("ACME", "INE1", may9, "BUY", 5.0, 118.0)
            )),
            listOf(holding), mapOf(1 to listOf(seeded, handEntered)), emptyMap()
        ).holdings.single()

        assertEquals(listOf(seeded, handEntered), plan.entriesToReplace)
        assertEquals(25.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertTrue(plan.includeByDefault)
    }

    @Test
    fun reImportIsIdempotentAndHandEnteredTradesCountAsDuplicates() {
        val holding = stock(1, "ACME", 16.0)
        // Already in the app: the Apr 2 buy (logged by hand, at 11:00) and the May 9 buy
        val existing = listOf(
            tx(1, 1, apr2 + 11 * hour, 4.0, 100.0),
            tx(2, 1, may9, 12.0, 105.0)
        )
        val plan = planTraced(
            listOf(listOf(
                row("ACME", "INE1", apr2, "BUY", 4.0, 100.2),
                row("ACME", "INE1", may9, "BUY", 12.0, 105.0)
            )),
            listOf(holding), mapOf(1 to existing), emptyMap()
        ).holdings.single()

        assertTrue(plan.newTrades.isEmpty())
        assertEquals(2, plan.duplicateTradesSkipped)
        assertEquals(plan.duplicateTradesSkipped, plan.matchedTradesByIsin.values.sumOf { it.size })
        assertTrue("everything matched, so nothing to replace", plan.entriesToReplace.isEmpty())
        assertFalse("up to date, nothing to do", plan.includeByDefault)
    }

    @Test
    fun mismatchFromBonusIsVisibleAndFixedByZeroCostAdjustment() {
        // App says 20 units; tradebook only has the original 10 (a 1:1 bonus isn't in the tradebook)
        val holding = stock(1, "ACME", 20.0)
        val seeded = tx(10, 1, istMidnight(2026, 6, 1) + 14 * hour, 20.0, 50.0)
        val plan = planTraced(
            listOf(listOf(row("ACME", "INE1", apr2, "BUY", 10.0, 100.0))),
            listOf(holding), mapOf(1 to listOf(seeded)), emptyMap()
        ).holdings.single()

        assertEquals(listOf(seeded), plan.entriesToReplace)
        assertEquals(10.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertFalse("units differ after replacing, so start unticked", plan.includeByDefault)
        assertFalse("new trades to add: a missing bonus, not a double import", plan.mayBeDoubleImported(replaceExisting = true))
        val bonus = PlannedTrade(may9, TransactionType.BUY, 10.0, 0.0)
        assertEquals(20.0, plan.projectedUnits(replaceExisting = true, adjustments = listOf(bonus)), 1e-9)
        assertTrue(plan.unitsMatch(replaceExisting = true, adjustments = listOf(bonus)))
    }

    @Test
    fun faceValueSplitWithNewIsinBecomesOnePlanForTheHolding() {
        // 10 bought on the old ISIN, 1:5 split (new ISIN, same symbol), 5 more bought on the new ISIN.
        // The app holds 55. The tradebook nets 15, so a single +40 bonus/split fixes it.
        val holding = stock(1, "ACME", 55.0)
        val seeded = tx(10, 1, istMidnight(2026, 6, 1) + 14 * hour, 55.0, 20.0)
        val plan = planTraced(
            listOf(listOf(
                row("ACME", "INE_OLD", apr2, "BUY", 10.0, 500.0),
                row("ACME", "INE_NEW", may9, "BUY", 5.0, 110.0)
            )),
            listOf(holding), mapOf(1 to listOf(seeded)), emptyMap()
        )

        val p = plan.holdings.single()
        assertEquals(listOf("INE_OLD", "INE_NEW"), p.isins)
        assertEquals(2, p.newTrades.size)
        assertEquals(15.0, p.projectedUnits(replaceExisting = true), 1e-9)
        val split = PlannedTrade(istMidnight(2025, 4, 20), TransactionType.BUY, 40.0, 0.0)
        assertEquals(55.0, p.projectedUnits(replaceExisting = true, adjustments = listOf(split)), 1e-9)
    }

    @Test
    fun sameDayBuyIsAppliedBeforeSell() {
        // Bought 10 and sold 4 on the holding's first day: 6 must remain whatever the input order.
        val holding = stock(1, "ACME", 6.0)
        val plan = planTraced(
            listOf(listOf(
                row("ACME", "INE1", apr2, "SELL", 4.0, 110.0),
                row("ACME", "INE1", apr2, "BUY", 10.0, 100.0)
            )),
            listOf(holding), emptyMap(), emptyMap()
        ).holdings.single()

        val sell = plan.newTrades.single { it.type == TransactionType.SELL }
        val buy = plan.newTrades.single { it.type == TransactionType.BUY }
        assertTrue(sell.dateMillis > buy.dateMillis)
        assertEquals(6.0, plan.projectedUnits(replaceExisting = false), 1e-9)
    }

    @Test
    fun isinMatchingTwoHoldingsIsSkippedAsAmbiguous() {
        // Same fund kept as two holdings (e.g. one per platform): don't guess which gets the trades.
        val holdings = listOf(mf(1, "123456", 10.0), mf(2, "123456", 5.0))
        val plan = planTraced(
            listOf(listOf(row("SAMPLE FUND", "INF9", apr2, "BUY", 10.0, 10.0))),
            holdings, emptyMap(), mapOf("INF9" to "123456")
        )
        assertTrue(plan.holdings.isEmpty())
        assertEquals(UnmatchedInstrument("SAMPLE FUND", "INF9", 1, matchingHoldings = 2), plan.unmatched.single())
    }

    @Test
    fun handEnteredSplitEntriesThatSumToTheDaysTradeAreDuplicates() {
        // Owner logged the May 9 order as 1 + 15; the tradebook combines it into 16.
        val holding = stock(1, "ACME", 16.0)
        val existing = listOf(
            tx(1, 1, may9 + 10 * hour, 1.0, 300.0),
            tx(2, 1, may9 + 11 * hour, 15.0, 298.0)
        )
        val plan = planTraced(
            listOf(listOf(
                row("ACME", "INE1", may9, "BUY", 1.0, 300.0),
                row("ACME", "INE1", may9, "BUY", 15.0, 298.0)
            )),
            listOf(holding), mapOf(1 to existing), emptyMap()
        ).holdings.single()

        assertTrue(plan.newTrades.isEmpty())
        assertEquals(1, plan.duplicateTradesSkipped)
        assertEquals(plan.duplicateTradesSkipped, plan.matchedTradesByIsin.values.sumOf { it.size })
    }

    @Test
    fun sameDayEntriesThatDoNotSumUpAreNotTreatedAsDuplicates() {
        val holding = stock(1, "ACME", 3.0)
        val existing = listOf(
            tx(1, 1, may9 + 10 * hour, 1.0, 300.0),
            tx(2, 1, may9 + 11 * hour, 2.0, 298.0)
        )
        val plan = planTraced(
            listOf(listOf(row("ACME", "INE1", may9, "BUY", 16.0, 298.0))),
            listOf(holding), mapOf(1 to existing), emptyMap()
        ).holdings.single()

        assertEquals(1, plan.newTrades.size)
        assertEquals(0, plan.duplicateTradesSkipped)
        assertEquals(plan.duplicateTradesSkipped, plan.matchedTradesByIsin.values.sumOf { it.size })
    }

    // ---- Regression: wealth-zerodha-import-doubles ----
    // Holdings the owner had changed in the app (top-up / sell) came out doubled: only a lone
    // seeded BUY equal to the current units was ever offered for removal.

    @Test
    fun seededBuyPlusInAppTopUpIsReplacedNotDoubled() {
        val holding = stock(1, "ACME", 15.0)
        val seeded = tx(1, 1, istMidnight(2026, 1, 10) + 14 * hour, 10.0, 100.0)
        val topUp = tx(2, 1, istMidnight(2026, 3, 3) + 19 * hour, 5.0, 100.0)
        val plan = planTraced(
            listOf(listOf(
                row("ACME", "INE1", apr2, "BUY", 10.0, 90.0),
                row("ACME", "INE1", may9, "BUY", 5.0, 120.0)
            )),
            listOf(holding), mapOf(1 to listOf(seeded, topUp)), emptyMap()
        ).holdings.single()

        assertEquals(listOf(seeded, topUp), plan.entriesToReplace)
        assertEquals(15.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertTrue(plan.includeByDefault)
    }

    @Test
    fun seededBuyPlusInAppSellIsReplacedNotDoubled() {
        val holding = stock(1, "ACME", 15.0)
        val seeded = tx(1, 1, istMidnight(2025, 11, 1) + 9 * hour, 20.0, 100.0)
        val sell = tx(2, 1, istMidnight(2026, 2, 1) + 9 * hour, 5.0, 130.0, TransactionType.SELL)
        val plan = planTraced(
            listOf(listOf(
                row("ACME", "INE1", apr2, "BUY", 20.0, 90.0),
                row("ACME", "INE1", istMidnight(2025, 12, 15), "SELL", 5.0, 125.0)
            )),
            listOf(holding), mapOf(1 to listOf(seeded, sell)), emptyMap()
        ).holdings.single()

        assertEquals(listOf(seeded, sell), plan.entriesToReplace)
        assertEquals(15.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertTrue(plan.includeByDefault)
    }

    @Test
    fun bonusSplitEntriesAreKeptWhenReplacing() {
        // 10 bought, then a 1:1 bonus the owner already recorded as a ₹0 BUY → 20 units.
        val holding = stock(1, "ACME", 20.0)
        val seeded = tx(1, 1, istMidnight(2026, 1, 1) + 14 * hour, 10.0, 100.0)
        val bonus = tx(2, 1, istMidnight(2026, 2, 1), 10.0, 0.0)
        val plan = planTraced(
            listOf(listOf(row("ACME", "INE1", apr2, "BUY", 10.0, 90.0))),
            listOf(holding), mapOf(1 to listOf(seeded, bonus)), emptyMap()
        ).holdings.single()

        assertEquals(listOf(seeded), plan.entriesToReplace)
        assertEquals(20.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertTrue(plan.includeByDefault)
    }

    @Test
    fun alreadyDoubledHoldingIsCleanedUpOnReimport() {
        // State left by the bug: old app entries + the imported tradebook trades (30 units).
        val holding = stock(1, "ACME", 30.0)
        val seeded = tx(1, 1, istMidnight(2026, 1, 10) + 14 * hour, 10.0, 100.0)
        val topUp = tx(2, 1, istMidnight(2026, 3, 3) + 19 * hour, 5.0, 100.0)
        val importedA = tx(3, 1, apr2, 10.0, 90.0)
        val importedB = tx(4, 1, may9, 5.0, 120.0)
        val plan = planTraced(
            listOf(listOf(
                row("ACME", "INE1", apr2, "BUY", 10.0, 90.0),
                row("ACME", "INE1", may9, "BUY", 5.0, 120.0)
            )),
            listOf(holding), mapOf(1 to listOf(seeded, topUp, importedA, importedB)), emptyMap()
        ).holdings.single()

        assertTrue(plan.newTrades.isEmpty())
        assertEquals(listOf(seeded, topUp), plan.entriesToReplace)
        assertEquals(15.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertFalse("app units are the doubled figure, so the row starts unticked", plan.includeByDefault)
        assertTrue(plan.mayBeDoubleImported(replaceExisting = true))
        assertEquals("the seeded and top-up entries postdate the 2025 trades", listOf(seeded, topUp), plan.entriesAfterTradebook)
        assertFalse("keeping the extra entries leaves it doubled, not a cleanup", plan.mayBeDoubleImported(replaceExisting = false))
    }

    @Test
    fun appEntryAfterTheTradebookEndsIsCalledOut() {
        // Tradebook downloaded up to May 9; the owner then logged a real 5-unit buy on Jun 20 in the app.
        val holding = stock(1, "ACME", 20.0)
        val importedA = tx(1, 1, apr2, 10.0, 90.0)
        val importedB = tx(2, 1, may9, 5.0, 120.0)
        val laterBuy = tx(3, 1, istMidnight(2025, 6, 20) + 10 * hour, 5.0, 130.0)
        val plan = planTraced(
            listOf(listOf(
                row("ACME", "INE1", apr2, "BUY", 10.0, 90.0),
                row("ACME", "INE1", may9, "BUY", 5.0, 120.0)
            )),
            listOf(holding), mapOf(1 to listOf(importedA, importedB, laterBuy)), emptyMap()
        ).holdings.single()

        assertEquals(listOf(laterBuy), plan.entriesToReplace)
        assertFalse("the extra entry is newer than the tradebook", plan.includeByDefault)
        assertTrue(plan.mayBeDoubleImported(replaceExisting = true))
        assertEquals("may be a real trade the file predates", listOf(laterBuy), plan.entriesAfterTradebook)
    }

    @Test
    fun appEntryLaterOnTheTradebooksLastDayStillCountsAsCovered() {
        // Doubled state where the extra entry was logged by hand at 19:00 on the tradebook's last day.
        val holding = stock(1, "ACME", 20.0)
        val importedA = tx(1, 1, apr2, 10.0, 90.0)
        val importedB = tx(2, 1, may9, 5.0, 120.0)
        val handB = tx(3, 1, may9 + 19 * hour, 5.0, 120.0)
        val plan = planTraced(
            listOf(listOf(
                row("ACME", "INE1", apr2, "BUY", 10.0, 90.0),
                row("ACME", "INE1", may9, "BUY", 5.0, 120.0)
            )),
            listOf(holding), mapOf(1 to listOf(importedA, importedB, handB)), emptyMap()
        ).holdings.single()

        assertEquals(listOf(handB), plan.entriesToReplace)
        assertTrue(plan.mayBeDoubleImported(replaceExisting = true))
        assertTrue("logged on the tradebook's last day, so covered", plan.entriesAfterTradebook.isEmpty())
    }

    @Test
    fun secondImportAfterARealImportFindsNothingToDo() {
        // First import: seeded BUY + in-app top-up replaced by the tradebook; a ₹0 bonus kept.
        val trades = listOf(
            row("ACME", "INE1", apr2, "BUY", 10.0, 90.0),
            row("ACME", "INE1", may9, "BUY", 5.0, 120.0),
            row("ACME", "INE1", may9, "SELL", 3.0, 125.0)
        )
        val seeded = tx(1, 1, istMidnight(2026, 1, 10) + 14 * hour, 10.0, 100.0)
        val topUp = tx(2, 1, istMidnight(2026, 3, 3) + 19 * hour, 2.0, 100.0)
        // Recorded after the seeded BUY: a bonus needs shares before it (see isBonusOrSplitIn).
        val bonus = tx(3, 1, istMidnight(2026, 2, 1), 12.0, 0.0)
        val first = planTraced(
            listOf(trades), listOf(stock(1, "ACME", 24.0)), mapOf(1 to listOf(seeded, topUp, bonus)), emptyMap()
        ).holdings.single()
        assertEquals(listOf(seeded, topUp), first.entriesToReplace)
        assertTrue(first.includeByDefault)

        // What the import writes: the bonus kept, the tradebook trades inserted.
        val ledger = listOf(bonus) + first.newTrades.mapIndexed { i, t -> t.toEntity(1).copy(id = 10 + i) }
        val units = first.projectedUnits(replaceExisting = true)
        assertEquals(24.0, units, 1e-9)

        val second = planTraced(
            listOf(trades), listOf(stock(1, "ACME", units)), mapOf(1 to ledger), emptyMap()
        ).holdings.single()
        assertTrue(second.newTrades.isEmpty())
        assertEquals(3, second.duplicateTradesSkipped)
        assertEquals(second.duplicateTradesSkipped, second.matchedTradesByIsin.values.sumOf { it.size })
        assertTrue("the kept bonus is never replaced", second.entriesToReplace.isEmpty())
        assertEquals(24.0, second.projectedUnits(replaceExisting = true), 1e-9)
        assertFalse("nothing to do, so unticked", second.includeByDefault)
        assertFalse(second.mayBeDoubleImported(replaceExisting = true))
    }

    @Test
    fun laterYearFileOnItsOwnKeepsEarlierYears() {
        // Correctly imported from FY23 (10) and FY25 (5) = 15 units; the owner re-imports only FY25.
        val holding = stock(1, "ACME", 15.0)
        val fy23 = tx(1, 1, istMidnight(2023, 6, 1), 10.0, 80.0)
        val fy25 = tx(2, 1, may9, 5.0, 120.0)
        val plan = planTraced(
            listOf(listOf(row("ACME", "INE1", may9, "BUY", 5.0, 120.0))),
            listOf(holding), mapOf(1 to listOf(fy23, fy25)), emptyMap()
        ).holdings.single()

        assertTrue(plan.newTrades.isEmpty())
        assertTrue("the file doesn't cover 2023, so the 2023 buy isn't replaced", plan.entriesToReplace.isEmpty())
        assertEquals(listOf(fy23), plan.entriesBeforeTradebook)
        assertEquals(15.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertFalse("nothing to do", plan.includeByDefault)
        assertFalse(plan.mayBeDoubleImported(replaceExisting = true))
    }

    @Test
    fun newMonthFileAddsItsTradeOnTopOfEarlierHistory() {
        // 15 units from earlier years (the app recalculates units from its entries); the new file
        // only has a Jun 2025 buy of 2.
        val holding = stock(1, "ACME", 15.0)
        val fy23 = tx(1, 1, istMidnight(2023, 6, 1), 10.0, 80.0)
        val fy25 = tx(2, 1, may9, 5.0, 120.0)
        val jun = istMidnight(2025, 6, 12)
        val plan = planTraced(
            listOf(listOf(row("ACME", "INE1", jun, "BUY", 2.0, 130.0))),
            listOf(holding), mapOf(1 to listOf(fy23, fy25)), emptyMap()
        ).holdings.single()

        assertEquals(1, plan.newTrades.size)
        assertTrue("earlier years stay", plan.entriesToReplace.isEmpty())
        assertEquals(listOf(fy23, fy25), plan.entriesBeforeTradebook)
        assertEquals(17.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertFalse("units change, as they should with a new trade", plan.unitsMatch(replaceExisting = true))
        assertTrue("only new trades, nothing replaced: starts ticked", plan.includeByDefault)
    }

    @Test
    fun newTradesThatAlsoReplaceEntriesStillNeedMatchingUnits() {
        // Seeded 10 units, but the tradebook has 10 bought plus a later 2 not reflected in the app.
        val holding = stock(1, "ACME", 10.0)
        val seeded = tx(1, 1, istMidnight(2026, 1, 1) + 14 * hour, 10.0, 100.0)
        val plan = planTraced(
            listOf(listOf(
                row("ACME", "INE1", apr2, "BUY", 10.0, 90.0),
                row("ACME", "INE1", may9, "BUY", 2.0, 120.0)
            )),
            listOf(holding), mapOf(1 to listOf(seeded)), emptyMap()
        ).holdings.single()

        assertEquals(listOf(seeded), plan.entriesToReplace)
        assertEquals(12.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertFalse("replacing app entries and the units differ: owner checks first", plan.includeByDefault)
        assertFalse("no entries before the tradebook are kept", plan.keptHistoryMayDouble(replaceExisting = true))
    }

    @Test
    fun holdingWithUnitsButNoEntriesYetIsNotPreTicked() {
        // 15 units in the app, but the background job hasn't created its entries yet;
        // the file only has a 5-unit buy, so importing it would set the units to 5.
        val holding = stock(1, "ACME", 15.0)
        val plan = planTraced(
            listOf(listOf(row("ACME", "INE1", may9, "BUY", 5.0, 120.0))),
            listOf(holding), emptyMap(), emptyMap()
        ).holdings.single()

        assertEquals(5.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertFalse("units would drop from 15 to 5: owner checks first", plan.includeByDefault)
    }

    @Test
    fun holdingWithNoEntriesIsPreTickedWhenTheFileAccountsForItsUnits() {
        val holding = stock(1, "ACME", 15.0)
        val plan = planTraced(
            listOf(listOf(
                row("ACME", "INE1", apr2, "BUY", 10.0, 90.0),
                row("ACME", "INE1", may9, "BUY", 5.0, 120.0)
            )),
            listOf(holding), emptyMap(), emptyMap()
        ).holdings.single()

        assertTrue(plan.unitsMatch(replaceExisting = true))
        assertTrue(plan.includeByDefault)
    }

    @Test
    fun seededBaseBuyBeforeABackdatedEntryIsNotAnIncrementalImport() {
        // Holding added in 2026 with 15 units (already including a May 2025 buy of 5). The owner
        // then logged a 2023 top-up of 3 at 10:00, so the app seeded a 15-unit base BUY one
        // second earlier. Both are older than the FY25 file, so they're kept; adding the file's
        // May buy on top would give 23 against the app's 18.
        val holding = stock(1, "ACME", 18.0)
        val topUpAt = istMidnight(2023, 6, 1) + 10 * hour
        val base = tx(1, 1, topUpAt - 1000, 15.0, 80.0)
        val topUp = tx(2, 1, topUpAt, 3.0, 90.0)
        val plan = planTraced(
            listOf(listOf(row("ACME", "INE1", may9, "BUY", 5.0, 120.0))),
            listOf(holding), mapOf(1 to listOf(base, topUp)), emptyMap()
        ).holdings.single()

        assertTrue(plan.entriesToReplace.isEmpty())
        assertEquals(23.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertFalse("the app's entries weren't imported, so the owner checks first", plan.includeByDefault)
        assertTrue("kept earlier entries may already count the May buy", plan.keptHistoryMayDouble(replaceExisting = true))
    }

    @Test
    fun handLoggedHistoryPlusNewTradesIsNotPreTicked() {
        // Entries logged in the app carry a time of day; the new trade may already be counted in them.
        val holding = stock(1, "ACME", 15.0)
        val hand = tx(1, 1, istMidnight(2023, 6, 1) + 14 * hour, 15.0, 80.0)
        val plan = planTraced(
            listOf(listOf(row("ACME", "INE1", may9, "BUY", 2.0, 120.0))),
            listOf(holding), mapOf(1 to listOf(hand)), emptyMap()
        ).holdings.single()

        assertEquals(1, plan.newTrades.size)
        assertFalse(plan.includeByDefault)
    }

    @Test
    fun earlierImportedSellAndKeptBonusStillCountAsAnIncrementalImport() {
        // An earlier import wrote a buy at IST midnight and a sell at midnight + 1 ms; a ₹0 bonus
        // was added from the preview. A new trade on top of that is a plain incremental import.
        val holding = stock(1, "ACME", 14.0)
        val buy = tx(1, 1, istMidnight(2023, 6, 1), 10.0, 80.0)
        val sell = tx(2, 1, istMidnight(2023, 9, 1) + 1, 3.0, 95.0, TransactionType.SELL)
        val bonus = tx(3, 1, istMidnight(2023, 12, 1), 7.0, 0.0)
        val plan = planTraced(
            listOf(listOf(row("ACME", "INE1", may9, "BUY", 2.0, 120.0))),
            listOf(holding), mapOf(1 to listOf(buy, sell, bonus)), emptyMap()
        ).holdings.single()

        assertTrue(plan.entriesToReplace.isEmpty())
        assertEquals(16.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertTrue(plan.includeByDefault)
        assertFalse("imported history can't already count the new trade", plan.keptHistoryMayDouble(replaceExisting = true))
        assertFalse("the bonus is older than the new trade", plan.newTradesPredateKeptBonus)
    }

    @Test
    fun zeroPriceSeededBuyIsReplacedNotKeptAsABonus() {
        // A holding with ₹0 invested gets its base BUY seeded at ₹0. With no priced BUY before it,
        // it's the starting position, not a bonus, so the tradebook replaces it.
        val holding = stock(1, "ACME", 15.0, invested = 0.0)
        val seeded = tx(1, 1, istMidnight(2026, 1, 10) + 14 * hour, 15.0, 0.0)
        val plan = planTraced(
            listOf(listOf(
                row("ACME", "INE1", apr2, "BUY", 10.0, 90.0),
                row("ACME", "INE1", may9, "BUY", 5.0, 120.0)
            )),
            listOf(holding), mapOf(1 to listOf(seeded)), emptyMap()
        ).holdings.single()

        assertEquals(listOf(seeded), plan.entriesToReplace)
        assertEquals(15.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertTrue(plan.includeByDefault)
    }

    @Test
    fun zeroPriceBuyAfterAPricedBuyIsStillKeptAsABonus() {
        // Imported 10 at IST midnight, then a ₹0 bonus of 10 dated later: the bonus stays.
        val holding = stock(1, "ACME", 20.0)
        val buy = tx(1, 1, apr2, 10.0, 90.0)
        val bonus = tx(2, 1, istMidnight(2025, 8, 1), 10.0, 0.0)
        val plan = planTraced(
            listOf(listOf(row("ACME", "INE1", apr2, "BUY", 10.0, 90.0))),
            listOf(holding), mapOf(1 to listOf(buy, bonus)), emptyMap()
        ).holdings.single()

        assertTrue(plan.entriesToReplace.isEmpty())
        assertEquals(20.0, plan.projectedUnits(replaceExisting = true), 1e-9)
    }

    @Test
    fun olderYearFileOnItsOwnKeepsNewerImportedTrades() {
        // FY24 (Apr 2023) and FY25 (Apr + May 2025) were imported before: 4 + 10 + 5 = 19 units.
        // The owner now picks only the FY24 file. The FY25 entries came from an import and are
        // dated after this file ends, so they're kept, not replaced.
        val holding = stock(1, "ACME", 19.0)
        val fy24 = tx(1, 1, istMidnight(2023, 4, 3), 4.0, 70.0)
        val fy25a = tx(2, 1, apr2, 10.0, 90.0)
        val fy25b = tx(3, 1, may9, 5.0, 120.0)
        val plan = planTraced(
            listOf(listOf(row("ACME", "INE1", istMidnight(2023, 4, 3), "BUY", 4.0, 70.0))),
            listOf(holding), mapOf(1 to listOf(fy24, fy25a, fy25b)), emptyMap()
        ).holdings.single()

        assertTrue(plan.newTrades.isEmpty())
        assertTrue("imported trades after the file are kept", plan.entriesToReplace.isEmpty())
        assertEquals(listOf(fy25a, fy25b), plan.entriesKeptAfterTradebook)
        assertEquals(19.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertFalse("nothing to do", plan.includeByDefault)
    }

    @Test
    fun seededBuyAfterTheFileIsStillReplacedAlongsideKeptImports() {
        // An imported FY25 buy plus a later hand-made seed: only the seed is replaced.
        val holding = stock(1, "ACME", 25.0)
        val imported = tx(1, 1, may9, 5.0, 120.0)
        val seeded = tx(2, 1, istMidnight(2026, 1, 10) + 14 * hour, 20.0, 100.0)
        val plan = planTraced(
            listOf(listOf(row("ACME", "INE1", apr2, "BUY", 20.0, 90.0))),
            listOf(holding), mapOf(1 to listOf(imported, seeded)), emptyMap()
        ).holdings.single()

        assertEquals(listOf(seeded), plan.entriesToReplace)
        assertEquals(listOf(imported), plan.entriesKeptAfterTradebook)
        assertEquals(25.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertTrue(plan.includeByDefault)
    }

    @Test
    fun olderYearFileOnTopOfAStandInBonusIsNotPreTicked() {
        // FY26 imported alone (a 5-unit buy), and the 10-unit shortfall from earlier years was
        // added as a ₹0 bonus at IST midday. Now the FY24 file brings the real 10 units, older
        // than everything in the app: adding them would give 25 against 15, so the owner checks.
        val holding = stock(1, "ACME", 15.0)
        val fy26 = tx(1, 1, istMidnight(2025, 6, 2), 5.0, 120.0)
        val standIn = tx(2, 1, istMidnight(2025, 6, 2) + 12 * hour, 10.0, 0.0)
        val plan = planTraced(
            listOf(listOf(row("ACME", "INE1", istMidnight(2023, 6, 1), "BUY", 10.0, 70.0))),
            listOf(holding), mapOf(1 to listOf(fy26, standIn)), emptyMap()
        ).holdings.single()

        assertEquals(1, plan.newTrades.size)
        assertTrue(plan.entriesToReplace.isEmpty())
        assertEquals(25.0, plan.projectedUnits(replaceExisting = true), 1e-9)
        assertFalse("the new trades are older than the app's entries", plan.includeByDefault)
        assertTrue("the kept bonus may stand in for these units", plan.newTradesPredateKeptBonus)
    }

    @Test
    fun gapBetweenFilesIsReported() {
        // Monthly SIPs inside each file; nothing from Dec 2019 to Jul 2020 in either file.
        val y2019 = monthly("HDFC SMALL CAP FUND - DIRECT PLAN", "INF1", 2019, 6, 7)
        val y2020 = monthly("EDELWEISS GREATER CHINA", "INF2", 2020, 7, 12)
        val plan = planTraced(listOf(y2020, y2019), emptyList(), emptyMap(), emptyMap())

        assertEquals(
            "files sorted by their first trade",
            listOf(
                TradeSpan(istMidnight(2019, 6, 5), istMidnight(2019, 12, 5)),
                TradeSpan(istMidnight(2020, 7, 5), istMidnight(2021, 6, 5))
            ),
            plan.fileSpans
        )
        assertEquals(listOf(TradeSpan(istMidnight(2019, 12, 5), istMidnight(2020, 7, 5))), plan.gaps)
    }

    @Test
    fun overlappingOrCloseFilesHaveNoGap() {
        val a = monthly("X", "INF1", 2023, 4, 12)  // Apr 2023 – Mar 2024
        val b = monthly("X", "INF1", 2024, 3, 12)  // Mar 2024 – Feb 2025, overlaps a
        // Next file starts a month after b ends: a normal quiet month, not a missing file.
        val c = monthly("X", "INF1", 2025, 3, 1)
        val plan = planTraced(listOf(a, b, c), emptyList(), emptyMap(), emptyMap())

        assertEquals(3, plan.fileSpans.size)
        assertTrue(plan.gaps.isEmpty())
    }

    @Test
    fun aFileInsideAnotherDoesNotHideAGap() {
        // b lies inside a, then c starts long after a ends.
        val a = monthly("X", "INF1", 2023, 1, 12)
        val b = monthly("X", "INF1", 2023, 5, 2)
        val c = monthly("X", "INF1", 2024, 9, 1)
        val plan = planTraced(listOf(a, b, c), emptyList(), emptyMap(), emptyMap())

        assertEquals(listOf(TradeSpan(istMidnight(2023, 12, 5), istMidnight(2024, 9, 5))), plan.gaps)
    }

    /** One MF row per month from (y, m) for [months] months, on the 5th, at IST midnight. */
    private fun monthly(symbol: String, isin: String, y: Int, m: Int, months: Int, qty: Double = 10.0) =
        (0 until months).map { k ->
            val total = (m - 1) + k
            val date = istMidnight(y + total / 12, total % 12 + 1, 5)
            row(symbol, isin, date, "BUY", qty + k, 40.0 + k, exec = "T00:00:00")
        }

    @Test
    fun gapInsideASingleFileIsReported() {
        // One consolidated file: 2020 monthly, nothing in 2021, then 2022 monthly.
        val file = monthly("FUND", "INF1", 2020, 1, 12) + monthly("FUND", "INF1", 2022, 1, 12)
        val plan = planTraced(listOf(file), emptyList(), emptyMap(), emptyMap())
        assertEquals(listOf(TradeSpan(istMidnight(2020, 12, 5), istMidnight(2022, 1, 5))), plan.gaps)
    }

    @Test
    fun repeatedBlockInOneFileIsLeftOut() {
        // Console wrote 2020 twice where 2021 should be: the second copy must not be imported.
        val y2020 = (monthly("FUND A", "INF1", 2020, 1, 12) + monthly("FUND B", "INF2", 2020, 7, 6))
            .sortedBy { it.tradeDateMillis }
        val y2022 = monthly("FUND A", "INF1", 2022, 1, 3)
        val file = y2020 + y2020 + y2022
        val units2020 = y2020.filter { it.isin == "INF1" }.sumOf { it.quantity }
        val units2022 = y2022.sumOf { it.quantity }
        val holding = mf(1, "111", units2020 + units2022)
        val plan = planTraced(listOf(file), listOf(holding), emptyMap(), mapOf("INF1" to "111"))

        assertEquals(units2020 + units2022, plan.holdings.single().projectedUnits(replaceExisting = true), 1e-9)
        val block = plan.repeatedBlocks.single()
        assertEquals(0, block.fileIndex)
        assertEquals(y2020.size, block.fromIndex)
        assertEquals(0, block.sourceFromIndex)
        assertEquals(y2020.size, block.rowCount)
        assertEquals(listOf(TradeSpan(istMidnight(2020, 12, 5), istMidnight(2022, 1, 5))), plan.gaps)
    }

    @Test
    fun identicalFillsOnOneDayAreNotARepeatedBlock() {
        // Partial fills at the same second and price, and a 1 + 15 + 1 + 15 pattern: all genuine.
        val a = row("ACME", "INE1", apr2, "BUY", 1.0, 100.0, exec = "2025-04-02T09:30:06")
        val b = row("ACME", "INE1", apr2, "BUY", 15.0, 100.0, exec = "2025-04-02T09:30:06")
        for (rows in listOf(listOf(a, a, a, a), listOf(a, b, a, b), listOf(a, b, a, b, a, b))) {
            assertTrue(TradebookImportPlanner.repeatedBlocks(rows).isEmpty())
            val plan = planTraced(listOf(rows), listOf(stock(1, "ACME", 0.0)), emptyMap(), emptyMap())
            assertEquals(rows.sumOf { it.quantity }, plan.holdings.single().projectedUnits(replaceExisting = true), 1e-9)
        }
    }

    @Test
    fun singleRepeatedSipRowIsKept() {
        // Two equal SIPs on one day, between other months: both count.
        val months = monthly("FUND", "INF1", 2024, 1, 6)
        val rows = months.take(3) + months[2] + months.drop(3)
        assertTrue(TradebookImportPlanner.repeatedBlocks(rows).isEmpty())
        val plan = planTraced(listOf(rows), listOf(mf(1, "111", 0.0)), emptyMap(), mapOf("INF1" to "111"))
        assertEquals(rows.sumOf { it.quantity }, plan.holdings.single().projectedUnits(replaceExisting = true), 1e-9)
    }

    @Test
    fun repeatedRunOfTwoDaysIsTooShortToBeACopy() {
        // Two rows repeated: below the three-row minimum, so kept.
        val m = monthly("FUND", "INF1", 2024, 1, 4)
        val rows = m.take(2) + m.take(2) + m.drop(2)
        assertTrue(TradebookImportPlanner.repeatedBlocks(rows).isEmpty())
    }
}
