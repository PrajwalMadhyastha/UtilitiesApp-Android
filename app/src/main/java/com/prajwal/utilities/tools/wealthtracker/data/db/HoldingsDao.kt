package com.prajwal.utilities.tools.wealthtracker.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.prajwal.utilities.tools.wealthtracker.data.TransactionLedger
import kotlinx.coroutines.flow.Flow

@Dao
interface HoldingsDao {
    @Query("SELECT * FROM holdings")
    fun getAllHoldings(): Flow<List<HoldingEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHolding(holding: HoldingEntity): Long

    @Update
    suspend fun updateHolding(holding: HoldingEntity)

    @Delete
    suspend fun deleteHolding(holding: HoldingEntity)

    // FIX #3: Updated query now also writes previousClosePrice.
    // The original query omitted it, causing Daily P/L to always show ₹0
    // for any holding updated via this targeted query path.
    @Query("UPDATE holdings SET latestPrice = :price, previousClosePrice = :previousClosePrice, lastUpdatedAt = :timestamp WHERE id = :id")
    suspend fun updatePrice(id: Int, price: Double, previousClosePrice: Double, timestamp: Long = System.currentTimeMillis())

    @Query("UPDATE holdings SET expenseRatio = :expenseRatio WHERE id = :id")
    suspend fun updateExpenseRatio(id: Int, expenseRatio: Double)

    @Query("SELECT * FROM holdings WHERE id = :id LIMIT 1")
    suspend fun getHoldingById(id: Int): HoldingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTransaction(transaction: TransactionEntity)

    @Update
    suspend fun updateTransaction(transaction: TransactionEntity)

    @Delete
    suspend fun deleteTransaction(transaction: TransactionEntity)

    @Query("SELECT * FROM transactions WHERE holdingId = :holdingId ORDER BY timestamp ASC")
    fun getTransactionsForHolding(holdingId: Int): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE holdingId = :holdingId ORDER BY timestamp ASC")
    suspend fun getTransactionsForHoldingSync(holdingId: Int): List<TransactionEntity>

    @Query("SELECT * FROM transactions ORDER BY timestamp ASC")
    fun getAllTransactions(): Flow<List<TransactionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDividendEvents(events: List<DividendEventEntity>)

    @Query("SELECT * FROM dividend_events ORDER BY exDate DESC")
    fun getAllDividendEvents(): Flow<List<DividendEventEntity>>

    @Query("SELECT * FROM dividend_events WHERE symbol = :symbol ORDER BY exDate DESC")
    suspend fun getDividendEventsForSymbol(symbol: String): List<DividendEventEntity>

    @Query("DELETE FROM dividend_events WHERE symbol = :symbol")
    suspend fun deleteDividendEventsForSymbol(symbol: String)

    /**
     * Applies one holding's broker import atomically: drop the app entries the tradebook replaces,
     * add the imported trades, then recompute units and cost from the full ledger.
     * Either all of it lands or none of it does.
     */
    @Transaction
    suspend fun applyImportForHolding(
        holdingId: Int,
        removeTransactions: List<TransactionEntity>,
        newTransactions: List<TransactionEntity>
    ) {
        removeTransactions.forEach { deleteTransaction(it) }
        newTransactions.forEach { insertTransaction(it) }
        val holding = getHoldingById(holdingId) ?: return
        val totals = TransactionLedger.recalculate(getTransactionsForHoldingSync(holdingId))
        updateHolding(holding.copy(unitsHeld = totals.units, investedAmount = totals.invested))
    }
}
