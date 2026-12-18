package com.prajwal.utilities.tools.wealthtracker.data.brokerimport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Calendar

class ZerodhaTradebookParserTest {

    private val header =
        "symbol,isin,trade_date,exchange,segment,series,trade_type,auction,quantity,price,trade_id,order_id,order_execution_time"

    // Synthetic data shaped like real Console exports — not anyone's real trades.
    private val equityCsv = """
        $header
        ACMEREIT,INE000A01011,02/04/25,NSE,EQ,RR,buy,FALSE,4,250.500000,111,9001,2025-04-02T09:30:06
        GOLDETF,INF000B01022,03/04/25,BSE,EQ,E,buy,FALSE,100,12.34,222,9002,2025-04-03T10:58:22
        ACMEREIT,INE000A01011,09/05/25,NSE,EQ,RR,sell,FALSE,2,260.75,333,9003,2025-05-09T15:02:28
        ,,,,,,,,,,,,
        ,,,,,,,,,,,,
        ,,,,,,,,,,,,
    """.trimIndent()

    private val mfCsv = """
        $header
        SAMPLE SMALL CAP FUND - DIRECT PLAN,INF000C01033,02/04/25,BSE,MF,,buy,FALSE,12.345,101.2345,1,1,2025-04-02T00:00:00
    """.trimIndent()

    private fun ymd(millis: Long): Triple<Int, Int, Int> {
        val c = Calendar.getInstance(ZerodhaTradebookParser.IST).apply { timeInMillis = millis }
        return Triple(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun parsesEquityExportAndIgnoresTrailingCommaRows() {
        val result = ZerodhaTradebookParser.parse(equityCsv)
        assertEquals(3, result.rows.size)
        assertTrue("padding rows must not count as skipped", result.skippedLines.isEmpty())

        val first = result.rows[0]
        assertEquals("ACMEREIT", first.symbol)
        assertEquals("INE000A01011", first.isin)
        assertEquals("BUY", first.tradeType)
        assertEquals(4.0, first.quantity, 0.0)
        assertEquals(250.5, first.price, 1e-9)
        assertEquals("SELL", result.rows[2].tradeType)
    }

    @Test
    fun dayMonthOrderIsNotSwapped() {
        // 02/04/25 is 2 April 2025, not 4 February
        val row = ZerodhaTradebookParser.parse(equityCsv).rows[0]
        assertEquals(Triple(2025, 4, 2), ymd(row.tradeDateMillis))
    }

    @Test
    fun tradeDateIsIstMidnight() {
        val row = ZerodhaTradebookParser.parse(equityCsv).rows[0]
        val c = Calendar.getInstance(ZerodhaTradebookParser.IST).apply { timeInMillis = row.tradeDateMillis }
        assertEquals(0, c.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, c.get(Calendar.MINUTE))
    }

    @Test
    fun parsesMfExportWithFractionalUnits() {
        val row = ZerodhaTradebookParser.parse(mfCsv).rows.single()
        assertEquals("MF", row.segment)
        assertEquals(12.345, row.quantity, 1e-9)
        assertEquals(101.2345, row.price, 1e-9)
        assertEquals(Triple(2025, 4, 2), ymd(row.tradeDateMillis))
    }

    @Test
    fun fallsBackToTwoDigitYearTradeDateWhenExecutionTimeBlank() {
        val csv = "$header\nACME,INE000A01011,15/01/24,NSE,EQ,EQ,buy,FALSE,1,10,1,1,"
        val row = ZerodhaTradebookParser.parse(csv).rows.single()
        assertEquals(Triple(2024, 1, 15), ymd(row.tradeDateMillis))
    }

    @Test
    fun handlesBomReorderedColumnsAndQuotedNames() {
        val csv = "﻿isin,price,quantity,trade_type,order_execution_time,symbol\r\n" +
            "INF000D01044,50.5,2,BUY,2024-12-31T00:00:00,\"FUND, GROWTH \"\"A\"\"\"\r\n"
        val row = ZerodhaTradebookParser.parse(csv).rows.single()
        assertEquals("FUND, GROWTH \"A\"", row.symbol)
        assertEquals("INF000D01044", row.isin)
        assertEquals(2.0, row.quantity, 0.0)
        assertEquals(Triple(2024, 12, 31), ymd(row.tradeDateMillis))
    }

    @Test
    fun rejectsFileWithoutRequiredColumns() {
        try {
            ZerodhaTradebookParser.parse("date,description,amount\n2024-01-01,foo,10")
            fail("expected TradebookFormatException")
        } catch (e: TradebookFormatException) {
            assertTrue(e.message!!.contains("Not a Zerodha tradebook"))
        }
    }

    @Test
    fun errorNamesEveryMissingColumnIncludingTheDate() {
        try {
            ZerodhaTradebookParser.parse("symbol,isin,trade_type,quantity\nACME,INE1,buy,1")
            fail("expected TradebookFormatException")
        } catch (e: TradebookFormatException) {
            assertTrue(e.message!!, e.message!!.contains("price") && e.message!!.contains("trade_date"))
        }
    }

    @Test
    fun badRowsAreReportedAsSkipped() {
        val csv = """
            $header
            ACME,INE000A01011,02/04/25,NSE,EQ,EQ,buy,FALSE,abc,10,1,1,2025-04-02T09:30:06
            ACME,INE000A01011,02/04/25,NSE,EQ,EQ,hold,FALSE,1,10,1,1,2025-04-02T09:30:06
            ACME,INE000A01011,,NSE,EQ,EQ,buy,FALSE,1,10,1,1,
            ACME,INE000A01011,02/04/25,NSE,EQ,EQ,buy,FALSE,1,10,1,1,2025-04-02T09:30:06
        """.trimIndent()
        val result = ZerodhaTradebookParser.parse(csv)
        assertEquals(1, result.rows.size)
        assertEquals(3, result.skippedLines.size)
    }

    @Test
    fun eachSkippedLineNamesTheFieldThatFailed() {
        val csv = """
            $header
            ACME,INE000A01011,02/04/25,NSE,EQ,EQ,buy,FALSE,abc,10,1,1,2025-04-02T09:30:06
            ACME,INE000A01011,02/04/25,NSE,EQ,EQ,hold,FALSE,1,10,1,1,2025-04-02T09:30:06
            ACME,INE000A01011,2-Apr-2019,NSE,EQ,EQ,buy,FALSE,1,10,1,1,
            ,INE000A01011,02/04/25,NSE,EQ,EQ,buy,FALSE,1,10,1,1,2025-04-02T09:30:06
            ACME,,02/04/25,NSE,EQ,EQ,buy,FALSE,1,x,1,1,2025-04-02T09:30:06
            ACME,INE000A01011,02/04/25,NSE,EQ,EQ,buy,FALSE,1,-5,1,1,2025-04-02T09:30:06
        """.trimIndent()
        val reasons = ZerodhaTradebookParser.parse(csv).skippedLines.map { it.skipReason }
        assertEquals(
            listOf(
                "quantity not a positive number",
                "trade type not buy/sell",
                "date not readable (execution time and trade date)",
                "symbol missing",
                "ISIN missing; price not a number",
                "price negative"
            ),
            reasons
        )
    }

    @Test
    fun skipReasonsNeverContainFieldValues() {
        val csv = "$header\nSECRETCO,INE999Z99999,99/99/99,NSE,EQ,EQ,hold,FALSE,123.45,-678.9,1,1,garbage"
        val line = ZerodhaTradebookParser.parse(csv).skippedLines.single()
        for (value in listOf("SECRETCO", "INE999Z99999", "99/99/99", "hold", "123.45", "678.9", "garbage")) {
            assertFalse(line.skipReason!!, line.skipReason!!.contains(value))
        }
        // The raw text is kept for the on-device export.
        assertEquals("hold", line.raw["trade_type"])
        assertEquals("99/99/99", line.raw["trade_date"])
    }

    @Test
    fun lineNumbersCountTheHeaderAndBlankLines_andPaddingIsNotListed() {
        val csv = "\n$header\n" +
            "ACME,INE000A01011,02/04/25,NSE,EQ,EQ,buy,FALSE,1,10,1,1,2025-04-02T09:30:06\n" +
            "\n" +
            ",,,,,,,,,,,,\n" +
            "ACME,INE000A01011,02/04/25,NSE,EQ,EQ,hold,FALSE,1,10,1,1,2025-04-02T09:30:06\n"
        val result = ZerodhaTradebookParser.parse(csv)
        assertEquals(listOf(3, 6), result.lines.map { it.lineNumber })
        assertEquals(3, result.rows.single().lineNumber)
        assertEquals(6, result.skippedLines.single().lineNumber)
    }
}
