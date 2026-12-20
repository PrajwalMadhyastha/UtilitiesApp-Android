package com.prajwal.utilities.tools.wealthtracker.data

import com.prajwal.utilities.tools.wealthtracker.data.XirrCalculator.CashFlow
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class XirrCalculatorTest {

    private val now = 1_800_000_000_000L
    private val day = 24 * 60 * 60 * 1000L
    private val year = (365.25 * day).toLong()

    /** Exact XNPV with the calculator's own day count, to check a returned rate really is a root. */
    private fun xnpv(rate: Double, flows: List<CashFlow>): Double {
        val t0 = flows.minOf { it.dateMillis }
        return flows.sumOf { it.amount / (1 + rate).pow((it.dateMillis - t0) / (365.25 * day)) }
    }

    @Test
    fun singleBuyOneYearUpTenPercent() {
        val rate = XirrCalculator.xirr(listOf(CashFlow(now - year, -10_000.0), CashFlow(now, 11_000.0)))
        assertEquals(0.10, rate!!, 0.001)
    }

    @Test
    fun monthlySipMatchesItsOwnRoot() {
        // 12 monthly ₹10,000 SIPs; at 12% a year, value today = Σ 10,000·1.12^(t_i)
        val flows = (0 until 12).map { CashFlow(now - (12 - it) * (year / 12), -10_000.0) }
        val terminal = flows.sumOf { -it.amount * 1.12.pow((now - it.dateMillis) / (365.25 * day)) }
        val rate = XirrCalculator.xirr(flows + CashFlow(now, terminal))
        assertEquals(0.12, rate!!, 0.0005)
    }

    @Test
    fun totalLossHasNoAnswer() {
        assertNull(XirrCalculator.xirr(listOf(CashFlow(now - year, -10_000.0), CashFlow(now, 0.0))))
    }

    @Test
    fun heavyLossStillConverges() {
        // -60% over a year; Newton from +10% tends to overshoot, bisection must catch it
        val flows = listOf(CashFlow(now - year, -10_000.0), CashFlow(now, 4_000.0))
        val rate = XirrCalculator.xirr(flows)
        assertNotNull(rate)
        assertEquals(-0.60, rate!!, 0.001)
    }

    @Test
    fun hugeShortTermGainIsARealRoot() {
        // 3x in two months annualises to a very large rate; whatever is returned must be a root
        val flows = listOf(CashFlow(now - 60 * day, -10_000.0), CashFlow(now, 30_000.0))
        val rate = XirrCalculator.xirr(flows)
        if (rate != null) assertEquals(0.0, xnpv(rate, flows), 1.0)
    }

    @Test
    fun sameSignFlowsHaveNoAnswer() {
        assertNull(XirrCalculator.xirr(listOf(CashFlow(now - year, -1_000.0), CashFlow(now, -1_000.0))))
        assertNull(XirrCalculator.xirr(listOf(CashFlow(now - year, 1_000.0), CashFlow(now, 1_000.0))))
    }

    @Test
    fun spanUnderADayHasNoAnswer() {
        assertNull(XirrCalculator.xirr(listOf(CashFlow(now - day / 2, -1_000.0), CashFlow(now, 1_100.0))))
    }

    @Test
    fun fewerThanTwoFlowsHasNoAnswer() {
        assertNull(XirrCalculator.xirr(emptyList()))
        assertNull(XirrCalculator.xirr(listOf(CashFlow(now, -1_000.0))))
    }

    @Test
    fun cashFlowsForMapsSignsAndDropsBonus() {
        val txs = listOf(
            TransactionEntity(holdingId = 1, timestamp = 1L, units = 10.0, pricePerUnit = 100.0, type = TransactionType.BUY),
            TransactionEntity(holdingId = 1, timestamp = 2L, units = 10.0, pricePerUnit = 0.0, type = TransactionType.BUY),
            TransactionEntity(holdingId = 1, timestamp = 3L, units = 5.0, pricePerUnit = 150.0, type = TransactionType.SELL)
        )
        assertEquals(listOf(CashFlow(1L, -1_000.0), CashFlow(3L, 750.0)), XirrCalculator.cashFlowsFor(txs))
    }

    @Test
    fun calculateXirrWrapperReturnsZeroWhenNoAnswer() {
        val buy = TransactionEntity(holdingId = 1, timestamp = now - year, units = 10.0, pricePerUnit = 100.0, type = TransactionType.BUY)
        assertEquals(0.0, XirrCalculator.calculateXirr(listOf(buy), 0.0, now), 0.0)
        assertEquals(0.0, XirrCalculator.calculateXirr(emptyList(), 1_000.0, now), 0.0)
        assertTrue(XirrCalculator.calculateXirr(listOf(buy), 1_100.0, now) > 0.09)
    }
}
