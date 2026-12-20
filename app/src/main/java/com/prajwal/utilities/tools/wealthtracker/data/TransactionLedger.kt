package com.prajwal.utilities.tools.wealthtracker.data

import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionEntity
import com.prajwal.utilities.tools.wealthtracker.data.db.TransactionType
import kotlin.math.max
import kotlin.math.min

/**
 * Derives a holding's units and cost basis from its transactions (average-cost method).
 * A BUY with pricePerUnit == 0 is a bonus/split: it adds units without adding cost.
 */
object TransactionLedger {

    data class Totals(val units: Double, val invested: Double)

    fun recalculate(transactions: List<TransactionEntity>): Totals =
        transactions.sortedBy { it.timestamp }.fold(Totals(0.0, 0.0), ::apply)

    /** Applies one transaction to running totals (average-cost method). */
    fun apply(totals: Totals, tx: TransactionEntity): Totals {
        var units = totals.units
        var invested = totals.invested
        if (tx.type == TransactionType.BUY) {
            units += tx.units
            invested += tx.units * tx.pricePerUnit
        } else if (tx.type == TransactionType.SELL) {
            if (units > 0) {
                val avgCostPerUnit = invested / units
                val unitsSold = min(tx.units, units)
                invested = max(0.0, invested - unitsSold * avgCostPerUnit)
                units = max(0.0, units - unitsSold)
            }
        }
        return Totals(units, invested)
    }

    fun isBonusOrSplit(tx: TransactionEntity): Boolean =
        tx.type == TransactionType.BUY && tx.pricePerUnit == 0.0
}
