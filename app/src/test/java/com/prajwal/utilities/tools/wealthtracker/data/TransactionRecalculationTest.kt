package com.prajwal.utilities.tools.wealthtracker.data

import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TransactionRecalculationTest {

    // Uses the production ledger so this test can't drift from the app's logic.
    private fun recalculate(transactions: List<TransactionEntity>): Pair<Double, Double> =
        TransactionLedger.recalculate(transactions).let { it.units to it.invested }

    @Test
    fun testSingleBuyTransaction() {
        val txs = listOf(
            TransactionEntity(id = 1, holdingId = 1, timestamp = 1000L, units = 10.0, pricePerUnit = 100.0, type = TransactionType.BUY)
        )
        val (units, invested) = recalculate(txs)
        assertEquals(10.0, units, 0.0001)
        assertEquals(1000.0, invested, 0.0001)
    }

    @Test
    fun testMultipleBuyTransactions() {
        val txs = listOf(
            TransactionEntity(id = 1, holdingId = 1, timestamp = 1000L, units = 10.0, pricePerUnit = 100.0, type = TransactionType.BUY),
            TransactionEntity(id = 2, holdingId = 1, timestamp = 2000L, units = 10.0, pricePerUnit = 200.0, type = TransactionType.BUY)
        )
        val (units, invested) = recalculate(txs)
        assertEquals(20.0, units, 0.0001)
        assertEquals(3000.0, invested, 0.0001)
    }

    @Test
    fun testPartialSellMaintainsAverageCost() {
        // Buy 20 units for ₹3,000 (average buy price = ₹150)
        // Sell 5 units @ ₹250
        // Remaining units = 15
        // Cost basis reduced by 5 * 150 = 750 -> remaining invested = 2,250 (avg buy price remains ₹150)
        val txs = listOf(
            TransactionEntity(id = 1, holdingId = 1, timestamp = 1000L, units = 10.0, pricePerUnit = 100.0, type = TransactionType.BUY),
            TransactionEntity(id = 2, holdingId = 1, timestamp = 2000L, units = 10.0, pricePerUnit = 200.0, type = TransactionType.BUY),
            TransactionEntity(id = 3, holdingId = 1, timestamp = 3000L, units = 5.0, pricePerUnit = 250.0, type = TransactionType.SELL)
        )
        val (units, invested) = recalculate(txs)
        assertEquals(15.0, units, 0.0001)
        assertEquals(2250.0, invested, 0.0001)
        assertEquals(150.0, invested / units, 0.0001)
    }

    @Test
    fun testFullSellClearsUnitsAndInvested() {
        val txs = listOf(
            TransactionEntity(id = 1, holdingId = 1, timestamp = 1000L, units = 10.0, pricePerUnit = 100.0, type = TransactionType.BUY),
            TransactionEntity(id = 2, holdingId = 1, timestamp = 2000L, units = 10.0, pricePerUnit = 150.0, type = TransactionType.SELL)
        )
        val (units, invested) = recalculate(txs)
        assertEquals(0.0, units, 0.0001)
        assertEquals(0.0, invested, 0.0001)
    }

    @Test
    fun testXirrCalculation() {
        val now = System.currentTimeMillis()
        val oneYearAgo = now - (365L * 24 * 60 * 60 * 1000L)
        // Invested ₹10,000 one year ago, now worth ₹12,000 -> return should be approx 20%
        val txs = listOf(
            TransactionEntity(id = 1, holdingId = 1, timestamp = oneYearAgo, units = 100.0, pricePerUnit = 100.0, type = TransactionType.BUY)
        )
        val xirr = XirrCalculator.calculateXirr(txs, 12000.0)
        assertTrue("XIRR should be around 20%", abs(xirr - 0.20) < 0.02)
    }

    @Test
    fun testZeroCostBuyActsAsBonusOrSplit() {
        // 10 @ ₹100, then a 1:1 bonus → 20 units, cost unchanged, average cost halves
        val txs = listOf(
            TransactionEntity(id = 1, holdingId = 1, timestamp = 1000L, units = 10.0, pricePerUnit = 100.0, type = TransactionType.BUY),
            TransactionEntity(id = 2, holdingId = 1, timestamp = 2000L, units = 10.0, pricePerUnit = 0.0, type = TransactionType.BUY)
        )
        val (units, invested) = recalculate(txs)
        assertEquals(20.0, units, 0.0001)
        assertEquals(1000.0, invested, 0.0001)
        assertEquals(50.0, invested / units, 0.0001)
        assertTrue(TransactionLedger.isBonusOrSplit(txs[1]))
    }

    @Test
    fun testZeroCostBuyDoesNotChangeXirr() {
        val now = System.currentTimeMillis()
        val day = 24 * 60 * 60 * 1000L
        val buy = TransactionEntity(id = 1, holdingId = 1, timestamp = now - 400 * day, units = 100.0, pricePerUnit = 100.0, type = TransactionType.BUY)
        val bonus = TransactionEntity(id = 2, holdingId = 1, timestamp = now - 100 * day, units = 100.0, pricePerUnit = 0.0, type = TransactionType.BUY)
        val without = XirrCalculator.calculateXirr(listOf(buy), 13000.0)
        val with = XirrCalculator.calculateXirr(listOf(buy, bonus), 13000.0)
        assertEquals(without, with, 1e-9)
    }

    @Test
    fun testXirrWithMultipleDatedBuys() {
        // ₹10,000 two years ago and ₹10,000 one year ago, worth ₹23,100 today:
        // at r = 10%, 10000·1.1² + 10000·1.1 = 23,100 → XIRR ≈ 10%
        val now = System.currentTimeMillis()
        val year = (365.25 * 24 * 60 * 60 * 1000L).toLong()
        val txs = listOf(
            TransactionEntity(id = 1, holdingId = 1, timestamp = now - 2 * year, units = 100.0, pricePerUnit = 100.0, type = TransactionType.BUY),
            TransactionEntity(id = 2, holdingId = 1, timestamp = now - year, units = 100.0, pricePerUnit = 100.0, type = TransactionType.BUY)
        )
        val xirr = XirrCalculator.calculateXirr(txs, 23100.0)
        assertEquals(0.10, xirr, 0.001)
    }
}
