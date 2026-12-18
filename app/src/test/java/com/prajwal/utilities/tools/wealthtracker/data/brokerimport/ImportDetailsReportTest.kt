package com.prajwal.utilities.tools.wealthtracker.data.brokerimport

import com.prajwal.utilities.tools.wealthtracker.data.db.HoldingEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/** Synthetic tradebooks only — never anyone's real trades. */
class ImportDetailsReportTest {

    private val header =
        "symbol,isin,trade_date,exchange,segment,series,trade_type,auction,quantity,price,trade_id,order_id,order_execution_time"

    private fun istMidnight(y: Int, m: Int, d: Int): Long =
        Calendar.getInstance(ZerodhaTradebookParser.IST).apply { clear(); set(y, m - 1, d) }.timeInMillis

    private val hour = 60 * 60 * 1000L

    private fun file(name: String, vararg lines: String) =
        TradebookFile(name, ZerodhaTradebookParser.parse((listOf(header) + lines).joinToString("\n")))

    private fun stock(id: Int, identifier: String, units: Double) = HoldingEntity(
        id = id, assetClass = "Equity", instrumentType = "Stock", name = identifier,
        identifier = identifier, exchange = "NSE", unitsHeld = units, investedAmount = units * 100
    )

    private fun mf(id: Int, schemeCode: String, units: Double) = HoldingEntity(
        id = id, assetClass = "Equity", instrumentType = "MF", name = "Sample Fund $id",
        identifier = schemeCode, exchange = null, unitsHeld = units, investedAmount = units * 10
    )

    private fun tx(id: Int, holdingId: Int, ts: Long, units: Double, price: Double) =
        TransactionEntity(id = id, holdingId = holdingId, timestamp = ts, units = units, pricePerUnit = price, type = TransactionType.BUY)

    private fun details(
        files: List<TradebookFile>,
        holdings: List<HoldingEntity>,
        existing: Map<Int, List<TransactionEntity>> = emptyMap(),
        schemes: Map<String, String> = emptyMap()
    ): List<LineDetail> {
        val plan = TradebookImportPlanner.plan(files.map { it.parsed.rows }, holdings, existing, schemes)
        val out = ImportDetailsReport.lineDetails(files, plan)
        // Every non-blank data line is explained exactly once, and none falls through the planner.
        assertEquals(files.sumOf { it.parsed.lines.size }, out.size)
        assertTrue(out.none { it.detail == ImportDetailsReport.NOT_TRACED })
        return out
    }

    private val a = file(
        "a.csv",
        "ACME,INE1,09/05/25,NSE,EQ,EQ,buy,FALSE,1,300,1,1,2025-05-09T09:30:00",   // line 2: combined, new
        "ACME,INE1,09/05/25,NSE,EQ,EQ,buy,FALSE,15,298,1,1,2025-05-09T09:31:00",  // line 3: combined, new
        "ACME,INE1,02/04/25,NSE,EQ,EQ,buy,FALSE,4,100,1,1,2025-04-02T10:00:00",   // line 4: already in app
        "OTHER,INE2,02/04/25,NSE,EQ,EQ,buy,FALSE,3,50,1,1,2025-04-02T11:00:00",   // line 5: no holding
        "ACME,INE1,03/04/25,NSE,EQ,EQ,buy,FALSE,abc,100,1,1,2025-04-03T10:00:00"  // line 6: skipped
    )
    private val b = file(
        "b.csv",
        "ACME,INE1,09/05/25,NSE,EQ,EQ,buy,FALSE,15,298,1,1,2025-05-09T09:31:00",  // line 2: merged into a.csv line 3
        "ACME,INE1,01/06/25,NSE,EQ,EQ,sell,FALSE,2,310,1,1,2025-06-01T14:00:00"   // line 3: new
    )
    private val acmeExisting = mapOf(1 to listOf(tx(1, 1, istMidnight(2025, 4, 2) + 14 * hour, 4.0, 100.0)))

    @Test
    fun everyOutcomeIsLabelled() {
        val d = details(listOf(a, b), listOf(stock(1, "ACME", 18.0)), acmeExisting)
        assertEquals(
            listOf(
                Triple("a.csv", 2, LineOutcome.NEW_TRADE),
                Triple("a.csv", 3, LineOutcome.NEW_TRADE),
                Triple("a.csv", 4, LineOutcome.ALREADY_IN_APP),
                Triple("a.csv", 5, LineOutcome.NOT_IMPORTED),
                Triple("a.csv", 6, LineOutcome.SKIPPED),
                Triple("b.csv", 2, LineOutcome.MERGED),
                Triple("b.csv", 3, LineOutcome.NEW_TRADE)
            ),
            d.map { Triple(it.fileName, it.lineNumber, it.outcome) }
        )
        assertTrue(d[0].detail, d[0].detail.startsWith("combined with 1 other fill(s) into one BUY of 16 units"))
        assertTrue(d[0].detail.endsWith("written only if the holding is ticked"))
        assertEquals("ACME", d[0].holdingName)
        assertTrue(d[2].detail, d[2].detail.contains("already has this day's BUY of 4 units"))
        assertEquals("no matching holding", d[3].detail)
        assertEquals("quantity not a positive number", d[4].detail)
        assertEquals("same fill as a.csv line 3", d[5].detail)
        assertFalse(d[6].detail.startsWith("combined"))
    }

    @Test
    fun fileWithMoreCopiesOfAFillSuppliesItAndTheOtherIsMerged() {
        val fill = "ACME,INE1,02/04/25,NSE,EQ,EQ,buy,FALSE,1,100,1,1,2025-04-02T10:00:00"
        val once = file("once.csv", fill)
        val twice = file("twice.csv", fill, fill)
        val d = details(listOf(once, twice), listOf(stock(1, "ACME", 2.0)))
        assertEquals(LineOutcome.MERGED, d[0].outcome)
        assertEquals("same fill as twice.csv line 2", d[0].detail)
        assertEquals(listOf(LineOutcome.NEW_TRADE, LineOutcome.NEW_TRADE), d.drop(1).map { it.outcome })
        assertTrue(d[1].detail.startsWith("combined with 1 other fill(s)"))
    }

    @Test
    fun fundNamedTwoWaysInOverlappingFilesIsMerged() {
        val upper = file("y1.csv", "SAMPLE FUND - DIRECT PLAN,INF9,02/04/25,BSE,MF,,buy,FALSE,12.345,10,1,1,2025-04-02T00:00:00")
        val mixed = file("y2.csv", "Sample Fund - Direct Plan,INF9,02/04/25,BSE,MF,,buy,FALSE,12.345,10,1,1,2025-04-02T00:00:00")
        val d = details(listOf(upper, mixed), listOf(mf(1, "123456", 12.345)), schemes = mapOf("INF9" to "123456"))
        assertEquals(listOf(LineOutcome.NEW_TRADE, LineOutcome.MERGED), d.map { it.outcome })
    }

    @Test
    fun ambiguousHoldingIsNotImportedWithTheCount() {
        val f = file("mf.csv", "SAMPLE FUND,INF9,02/04/25,BSE,MF,,buy,FALSE,10,10,1,1,2025-04-02T00:00:00")
        val d = details(listOf(f), listOf(mf(1, "123456", 10.0), mf(2, "123456", 5.0)), schemes = mapOf("INF9" to "123456"))
        assertEquals(LineOutcome.NOT_IMPORTED, d.single().outcome)
        assertEquals("matches 2 holdings", d.single().detail)
    }

    @Test
    fun mutualFundWithoutASchemeCodeIsNotImported() {
        // E.g. an older ISIN the current AMFI list no longer has.
        val f = file("mf.csv", "SAMPLE FUND,INF_OLD,02/04/25,BSE,MF,,buy,FALSE,10,10,1,1,2025-04-02T00:00:00")
        val d = details(listOf(f), listOf(mf(1, "123456", 10.0)), schemes = mapOf("INF_NEW" to "123456"))
        assertEquals("no matching holding", d.single().detail)
    }

    @Test
    fun handEnteredSameDayEntriesThatSumUpMarkTheFillsAsAlreadyInApp() {
        val f = file(
            "a.csv",
            "ACME,INE1,09/05/25,NSE,EQ,EQ,buy,FALSE,1,300,1,1,2025-05-09T09:30:00",
            "ACME,INE1,09/05/25,NSE,EQ,EQ,buy,FALSE,15,298,1,1,2025-05-09T09:31:00"
        )
        val may9 = istMidnight(2025, 5, 9)
        val existing = mapOf(1 to listOf(tx(1, 1, may9 + 10 * hour, 1.0, 300.0), tx(2, 1, may9 + 11 * hour, 15.0, 298.0)))
        val d = details(listOf(f), listOf(stock(1, "ACME", 16.0)), existing)
        assertEquals(listOf(LineOutcome.ALREADY_IN_APP, LineOutcome.ALREADY_IN_APP), d.map { it.outcome })
    }

    @Test
    fun faceValueSplitIsinsOnTheSameDayAreTracedSeparately() {
        val f = file(
            "split.csv",
            "ACME,INE_OLD,02/04/25,NSE,EQ,EQ,buy,FALSE,10,500,1,1,2025-04-02T10:00:00",
            "ACME,INE_NEW,02/04/25,NSE,EQ,EQ,buy,FALSE,5,110,1,1,2025-04-02T15:00:00"
        )
        val existing = mapOf(1 to listOf(tx(1, 1, istMidnight(2025, 4, 2) + 12 * hour, 10.0, 500.0)))
        val d = details(listOf(f), listOf(stock(1, "ACME", 15.0)), existing)
        assertEquals(listOf(LineOutcome.ALREADY_IN_APP, LineOutcome.NEW_TRADE), d.map { it.outcome })
    }

    @Test
    fun faceValueSplitIsinsWithEqualTradesOnTheSameDayAreTracedByIsin() {
        // Same day, side and units under both ISINs; the app already has one of them.
        val f = file(
            "split.csv",
            "ACME,INE_OLD,02/04/25,NSE,EQ,EQ,buy,FALSE,5,500,1,1,2025-04-02T10:00:00",
            "ACME,INE_NEW,02/04/25,NSE,EQ,EQ,buy,FALSE,5,110,1,1,2025-04-02T15:00:00"
        )
        val existing = mapOf(1 to listOf(tx(1, 1, istMidnight(2025, 4, 2) + 12 * hour, 5.0, 500.0)))
        val d = details(listOf(f), listOf(stock(1, "ACME", 10.0)), existing)
        assertEquals(listOf(LineOutcome.ALREADY_IN_APP, LineOutcome.NEW_TRADE), d.map { it.outcome })
    }

    @Test
    fun repeatedBlockLinesAreLabelled() {
        val y2020 = listOf(
            "FUND,INF9,06/01/20,BSE,MF,,buy,FALSE,10,40,1,1,2020-01-06T00:00:00",
            "FUND,INF9,05/02/20,BSE,MF,,buy,FALSE,11,41,1,1,2020-02-05T00:00:00",
            "FUND,INF9,05/03/20,BSE,MF,,buy,FALSE,12,42,1,1,2020-03-05T00:00:00"
        )
        val f = file("consolidated.csv", *(y2020 + y2020 + "FUND,INF9,05/01/22,BSE,MF,,buy,FALSE,9,60,1,1,2022-01-05T00:00:00").toTypedArray())
        val d = details(listOf(f), listOf(mf(1, "123456", 42.0)), schemes = mapOf("INF9" to "123456"))
        assertEquals(
            listOf(LineOutcome.NEW_TRADE, LineOutcome.NEW_TRADE, LineOutcome.NEW_TRADE,
                LineOutcome.REPEATED_COPY, LineOutcome.REPEATED_COPY, LineOutcome.REPEATED_COPY,
                LineOutcome.NEW_TRADE),
            d.map { it.outcome }
        )
        assertEquals("repeats line 3 (lines 5–7 repeat lines 2–4)", d[4].detail)
        assertFalse("originals aren't combined with their copies", d[0].detail.startsWith("combined"))
    }

    @Test
    fun csvHasTheHeaderAndQuotesNamesWithCommasAndQuotes() {
        val f = file(
            "Tradebook, \"MF\".csv",
            "\"FUND, GROWTH \"\"A\"\"\",INF9,02/04/25,BSE,MF,,buy,FALSE,10,10,1,1,2025-04-02T00:00:00"
        )
        val d = details(listOf(f), emptyList())
        val lines = ImportDetailsReport.toCsv(d).trimEnd('\n').split('\n')
        assertEquals(ImportDetailsReport.CSV_HEADER.joinToString(","), lines[0])
        assertEquals(
            "\"Tradebook, \"\"MF\"\".csv\",2,\"FUND, GROWTH \"\"A\"\"\",INF9,buy,10,10,2025-04-02T00:00:00,02/04/25," +
                "2025-04-02,,not imported,no matching holding",
            lines[1]
        )
    }
}
