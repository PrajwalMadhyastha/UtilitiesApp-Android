package com.prajwal.utilities.tools.wealthtracker.data

import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionType
import kotlin.math.abs
import kotlin.math.pow

object XirrCalculator {
    private const val MAX_ITERATIONS = 100
    private const val MAX_BISECTION_ITERATIONS = 200
    private const val TOLERANCE = 0.0000001
    private const val DAYS_IN_YEAR = 365.25
    private const val MS_PER_YEAR = 1000.0 * 60 * 60 * 24 * DAYS_IN_YEAR

    // Search range for the annual rate: just above -100% up to +1000%.
    private const val MIN_RATE = -0.9999
    private const val MAX_RATE = 10.0

    data class CashFlow(val dateMillis: Long, val amount: Double)

    /**
     * BUY → outflow (negative), SELL → inflow (positive). ₹0 flows (bonus/split BUYs) are dropped:
     * they don't move money and would only add noise.
     */
    fun cashFlowsFor(transactions: List<TransactionEntity>): List<CashFlow> =
        transactions.mapNotNull {
            val amount = it.units * it.pricePerUnit
            if (amount == 0.0) return@mapNotNull null
            CashFlow(
                dateMillis = it.timestamp,
                amount = if (it.type == TransactionType.BUY) -amount else amount
            )
        }

    /**
     * Calculates the Extended Internal Rate of Return (XIRR) of a holding.
     * @param transactions The list of transactions (BUY/SELL)
     * @param currentValue The current live value of the holding
     * @return XIRR as a decimal (e.g., 0.15 for 15%). Returns 0.0 if it cannot be calculated.
     */
    fun calculateXirr(
        transactions: List<TransactionEntity>,
        currentValue: Double,
        nowMillis: Long = System.currentTimeMillis()
    ): Double {
        if (transactions.isEmpty()) return 0.0
        val flows = cashFlowsFor(transactions) + CashFlow(nowMillis, currentValue)
        return xirr(flows) ?: 0.0
    }

    /**
     * XIRR of arbitrary dated cash flows (negative = money in, positive = money out).
     * Returns null when there is no meaningful answer: fewer than two non-zero flows, a span under a day,
     * flows that are all the same sign, or no root in (-99.99%, +1000%).
     */
    fun xirr(cashFlows: List<CashFlow>): Double? {
        val flows = cashFlows.filter { it.amount != 0.0 }.sortedBy { it.dateMillis }
        if (flows.size < 2) return null
        if (flows.none { it.amount < 0 } || flows.none { it.amount > 0 }) return null

        val t0 = flows.first().dateMillis
        val fractions = flows.map { (it.dateMillis - t0) / MS_PER_YEAR }
        // If the duration is less than 1 day, an annualised rate is meaningless and explodes.
        if (fractions.last() < 1.0 / DAYS_IN_YEAR) return null

        val amounts = flows.map { it.amount }
        val scale = amounts.sumOf { abs(it) }

        newton(amounts, fractions)?.let { rate ->
            if (abs(xnpv(rate, amounts, fractions)) <= scale * 1e-6) return rate
        }
        return bisection(amounts, fractions, scale)
    }

    private fun newton(amounts: List<Double>, fractions: List<Double>): Double? {
        var rate = 0.10
        repeat(MAX_ITERATIONS) {
            val f = xnpv(rate, amounts, fractions)
            val df = dxnpv(rate, amounts, fractions)
            if (abs(df) < TOLERANCE || df.isNaN()) return null
            val newRate = rate - f / df
            if (newRate.isNaN() || newRate.isInfinite() || newRate <= MIN_RATE || newRate >= MAX_RATE) return null
            if (abs(newRate - rate) < TOLERANCE) return newRate
            rate = newRate
        }
        return null
    }

    private fun bisection(amounts: List<Double>, fractions: List<Double>, scale: Double): Double? {
        var lo = MIN_RATE
        var hi = MAX_RATE
        var fLo = xnpv(lo, amounts, fractions)
        val fHi = xnpv(hi, amounts, fractions)
        // Opposite-sign infinities still bracket a root; same-sign ends (finite or not) don't.
        if (fLo.isNaN() || fHi.isNaN()) return null
        if (fLo.sign == fHi.sign) return null

        repeat(MAX_BISECTION_ITERATIONS) {
            val mid = (lo + hi) / 2
            val fMid = xnpv(mid, amounts, fractions)
            if (abs(fMid) <= scale * 1e-9 || (hi - lo) / 2 < TOLERANCE) return mid
            if (fMid.sign == fLo.sign) {
                lo = mid
                fLo = fMid
            } else {
                hi = mid
            }
        }
        return (lo + hi) / 2
    }

    private val Double.sign: Int get() = if (this > 0) 1 else if (this < 0) -1 else 0

    private fun xnpv(rate: Double, amounts: List<Double>, fractions: List<Double>): Double {
        var sum = 0.0
        for (i in amounts.indices) {
            sum += amounts[i] / (1.0 + rate).pow(fractions[i])
        }
        return sum
    }

    private fun dxnpv(rate: Double, amounts: List<Double>, fractions: List<Double>): Double {
        var sum = 0.0
        for (i in amounts.indices) {
            if (fractions[i] > 0.0) {
                sum -= fractions[i] * amounts[i] / (1.0 + rate).pow(fractions[i] + 1.0)
            }
        }
        return sum
    }
}
