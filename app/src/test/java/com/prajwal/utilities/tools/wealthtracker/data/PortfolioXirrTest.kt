package com.prajwal.utilities.tools.wealthtracker.data

import com.prajwal.utilities.tools.wealthtracker.data.XirrCalculator.CashFlow
import com.prajwal.utilities.tools.wealthtracker.data.db.HoldingEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PortfolioXirrTest {

    private val now = 1_800_000_000_000L
    private val day = 24 * 60 * 60 * 1000L
    private val year = (365.25 * day).toLong()

    private fun holding(id: Int, assetClass: String, units: Double, price: Double, invested: Double = 0.0) =
        HoldingEntity(
            id = id, assetClass = assetClass, instrumentType = "MF", name = "H$id", identifier = "$id",
            exchange = null, unitsHeld = units, investedAmount = invested, latestPrice = price
        )

    private fun buy(holdingId: Int, at: Long, units: Double, price: Double) =
        TransactionEntity(holdingId = holdingId, timestamp = at, units = units, pricePerUnit = price, type = TransactionType.BUY)

    private fun sell(holdingId: Int, at: Long, units: Double, price: Double) =
        TransactionEntity(holdingId = holdingId, timestamp = at, units = units, pricePerUnit = price, type = TransactionType.SELL)

    @Test
    fun portfolioXirrEqualsXirrOfCombinedFlows() {
        val holdings = listOf(holding(1, "Equity", 100.0, 130.0), holding(2, "Debt", 50.0, 110.0))
        val txs = listOf(
            buy(1, now - 2 * year, 50.0, 100.0),
            buy(2, now - 18 * 30 * day, 50.0, 100.0),
            buy(1, now - year, 50.0, 110.0)
        )
        val expected = XirrCalculator.xirr(
            listOf(
                CashFlow(now - 2 * year, -5_000.0),
                CashFlow(now - 18 * 30 * day, -5_000.0),
                CashFlow(now - year, -5_500.0),
                CashFlow(now, 100 * 130.0 + 50 * 110.0)
            )
        )!!
        val result = PortfolioXirr.calculate(holdings, txs, includeRetirement = true, nowMillis = now)
        assertEquals(expected, result.xirr!!, 1e-9)
        assertEquals(2, result.holdingsIncluded)
        assertEquals(now - 2 * year, result.firstFlowAt)
    }

    @Test
    fun fullySoldHoldingCountsItsSellAndAddsNoValue() {
        // Sold holding: ₹10,000 in, ₹11,000 out a year later. Live holding: ₹10,000 in, worth ₹11,000 now.
        val holdings = listOf(holding(1, "Equity", 0.0, 500.0), holding(2, "Equity", 100.0, 110.0))
        val txs = listOf(
            buy(1, now - 2 * year, 100.0, 100.0),
            sell(1, now - year, 100.0, 110.0),
            buy(2, now - year, 100.0, 100.0)
        )
        val result = PortfolioXirr.calculate(holdings, txs, includeRetirement = true, nowMillis = now)
        assertEquals(0.10, result.xirr!!, 0.001)
    }

    @Test
    fun retirementToggleIncludesOrLeavesOutRetirement() {
        val holdings = listOf(holding(1, "Equity", 100.0, 120.0), holding(2, "Retirement", 100.0, 108.0))
        val txs = listOf(buy(1, now - year, 100.0, 100.0), buy(2, now - year, 100.0, 100.0))

        val without = PortfolioXirr.calculate(holdings, txs, includeRetirement = false, nowMillis = now)
        assertEquals(0.20, without.xirr!!, 0.001)
        assertEquals(listOf("Equity"), without.byAssetClass.keys.toList())

        val with = PortfolioXirr.calculate(holdings, txs, includeRetirement = true, nowMillis = now)
        assertEquals(0.14, with.xirr!!, 0.001)
        assertEquals(listOf("Equity", "Retirement"), with.byAssetClass.keys.toList())
    }

    @Test
    fun byAssetClassSplitsInDisplayOrder() {
        val holdings = listOf(
            holding(1, "Gold", 10.0, 1_150.0),
            holding(2, "Equity", 100.0, 120.0),
            holding(3, "Debt", 7.0, 0.0) // only a bonus, no money in → no answer
        )
        val txs = listOf(
            buy(1, now - year, 10.0, 1_000.0),
            buy(2, now - year, 100.0, 100.0),
            buy(3, now - year, 7.0, 0.0)
        )
        val result = PortfolioXirr.calculate(holdings, txs, includeRetirement = true, nowMillis = now)
        assertEquals(listOf("Equity", "Gold", "Debt"), result.byAssetClass.keys.toList())
        assertEquals(0.20, result.byAssetClass["Equity"]!!, 0.001)
        assertEquals(0.15, result.byAssetClass["Gold"]!!, 0.001)
        assertNull(result.byAssetClass["Debt"])
    }

    @Test
    fun noHoldingsGivesNoAnswer() {
        val result = PortfolioXirr.calculate(emptyList(), emptyList(), includeRetirement = true, nowMillis = now)
        assertNull(result.xirr)
        assertEquals(0, result.holdingsIncluded)
        assertNull(result.firstFlowAt)
        assertEquals(emptyMap<String, Double?>(), result.byAssetClass)
    }

    @Test
    fun liveAssetClassesSumHoldings() {
        val holdings = listOf(
            holding(1, "Equity", 10.0, 120.0, invested = 1_000.0),
            holding(2, "Equity", 5.0, 200.0, invested = 900.0),
            holding(3, "Retirement", 1.0, 5_000.0, invested = 4_000.0)
        )
        val withRetirement = holdings.toAssetClasses(includeRetirement = true)
        val equity = withRetirement.first { it.name == "Equity" }
        assertEquals(1_900.0, equity.invested, 1e-9)
        assertEquals(2_200.0, equity.current, 1e-9)
        assertEquals(4_000.0, withRetirement.first { it.name == "Retirement" }.invested, 1e-9)
        assertEquals(null, holdings.toAssetClasses(includeRetirement = false).firstOrNull { it.name == "Retirement" })
    }
}
