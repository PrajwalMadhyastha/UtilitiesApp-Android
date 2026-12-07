package com.prajwal.utilities.tools.wealthtracker.tabs

import com.prajwal.utilities.tools.wealthtracker.data.db.HoldingEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HoldingsFilterTest {

    private fun holding(
        id: Int,
        assetClass: String,
        instrumentType: String,
        name: String
    ) = HoldingEntity(
        id = id,
        assetClass = assetClass,
        instrumentType = instrumentType,
        name = name,
        identifier = name,
        exchange = null,
        unitsHeld = 1.0,
        investedAmount = 1000.0,
        latestPrice = 1100.0
    )

    private val sampleHoldings = listOf(
        holding(1, "Equity", "Stock", "TCS"),
        holding(2, "Equity", "MF", "Nifty 50 Index"),
        holding(3, "Gold", "SGB", "SGBAUG28"),
        holding(4, "Retirement", "NPS", "NPS Tier 1"),
        holding(5, "Retirement", "PF", "EPF Account"),
        holding(6, "Retirement", "EPF", "Legacy EPF"),
        holding(7, "Retirement", "PPF", "PPF Account"),
        holding(8, "Retirement", "Other", "Superannuation")
    )

    @Test
    fun `filter lists include Retirement, NPS, and PF`() {
        assertTrue("Retirement" in ASSET_CLASS_FILTERS)
        assertTrue("NPS" in INSTRUMENT_TYPE_FILTERS)
        assertTrue("PF" in INSTRUMENT_TYPE_FILTERS)
    }

    @Test
    fun `filters only NPS holdings when NPS instrument filter selected`() {
        val result = filterHoldings(sampleHoldings, selectedAssetClass = "All", selectedInstrument = "NPS")
        assertEquals(listOf(4), result.map { it.id })
    }

    @Test
    fun `filters PF and EPF and PPF holdings when PF instrument filter selected`() {
        val result = filterHoldings(sampleHoldings, selectedAssetClass = "All", selectedInstrument = "PF")
        assertEquals(listOf(5, 6, 7), result.map { it.id })
    }

    @Test
    fun `filters all retirement holdings when Retirement asset class selected`() {
        val result = filterHoldings(sampleHoldings, selectedAssetClass = "Retirement", selectedInstrument = "All")
        assertEquals(listOf(4, 5, 6, 7, 8), result.map { it.id })
    }

    @Test
    fun `combines Retirement asset class with NPS instrument filter`() {
        val result = filterHoldings(sampleHoldings, selectedAssetClass = "Retirement", selectedInstrument = "NPS")
        assertEquals(listOf(4), result.map { it.id })
    }

    @Test
    fun `existing Stock, MF, and SGB filters continue to work`() {
        assertEquals(listOf(1), filterHoldings(sampleHoldings, "All", "Stocks").map { it.id })
        assertEquals(listOf(2), filterHoldings(sampleHoldings, "All", "Mutual Funds").map { it.id })
        assertEquals(listOf(3), filterHoldings(sampleHoldings, "All", "SGBs").map { it.id })
    }
}
