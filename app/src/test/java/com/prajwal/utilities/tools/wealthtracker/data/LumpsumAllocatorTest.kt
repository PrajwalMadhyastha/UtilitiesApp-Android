package com.prajwal.utilities.tools.wealthtracker.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LumpsumAllocatorTest {

    private fun target(key: String, percent: Double) = AllocationTarget(key = key, label = key, percent = percent)

    private fun amountsOf(result: AllocationResult): Map<String, Double> =
        result.lines.associate { it.key to it.amount }

    @Test
    fun allocate_requestExample_splitsFiftyThousandByPercent() {
        val result = LumpsumAllocator.allocate(
            50_000.0,
            listOf(target("Equity", 82.0), target("Gold", 10.0), target("Silver", 4.0), target("REITs", 4.0))
        )

        assertEquals(
            mapOf("Equity" to 41_000.0, "Gold" to 5_000.0, "Silver" to 2_000.0, "REITs" to 2_000.0),
            amountsOf(result)
        )
        assertEquals(100.0, result.totalPercent, 1e-9)
        assertEquals(50_000.0, result.allocatedAmount, 0.0)
        assertEquals(0.0, result.unallocatedAmount, 0.0)
        assertFalse(result.isOverAllocated)
    }

    @Test
    fun allocate_roundsToWholeRupeesAndGivesRemainderToLargestLine() {
        val result = LumpsumAllocator.allocate(
            1_000.0,
            listOf(target("A", 33.33), target("B", 33.33), target("C", 33.34))
        )

        // 333.3 / 333.3 / 333.4 round to 333 each (999); the missing rupee goes to the largest line, C.
        assertEquals(mapOf("A" to 333.0, "B" to 333.0, "C" to 334.0), amountsOf(result))
        assertEquals(1_000.0, result.lines.sumOf { it.amount }, 0.0)
        assertEquals(1_000.0, result.allocatedAmount, 0.0)
    }

    @Test
    fun allocate_underHundredPercent_reportsUnallocatedRemainder() {
        val result = LumpsumAllocator.allocate(1_000.0, listOf(target("A", 50.0), target("B", 30.0)))

        assertEquals(mapOf("A" to 500.0, "B" to 300.0), amountsOf(result))
        assertEquals(80.0, result.totalPercent, 1e-9)
        assertEquals(800.0, result.allocatedAmount, 0.0)
        assertEquals(200.0, result.unallocatedAmount, 0.0)
        assertFalse(result.isOverAllocated)
    }

    @Test
    fun allocate_overHundredPercent_flagsErrorAndAllocatesNothing() {
        val result = LumpsumAllocator.allocate(1_000.0, listOf(target("A", 70.0), target("B", 40.0)))

        assertTrue(result.isOverAllocated)
        assertEquals(110.0, result.totalPercent, 1e-9)
        assertTrue(result.lines.isEmpty())
        assertEquals(0.0, result.allocatedAmount, 0.0)
    }

    @Test
    fun allocate_dropsZeroAndNegativePercents() {
        val result = LumpsumAllocator.allocate(
            1_000.0,
            listOf(target("A", 60.0), target("B", 0.0), target("C", -10.0), target("D", 40.0))
        )

        assertEquals(listOf("A", "D"), result.lines.map { it.key })
        assertEquals(100.0, result.totalPercent, 1e-9)
    }

    @Test
    fun allocate_zeroOrNegativeAmount_givesEmptyResult() {
        listOf(0.0, -500.0).forEach { amount ->
            val result = LumpsumAllocator.allocate(amount, listOf(target("A", 100.0)))
            assertTrue(result.lines.isEmpty())
            assertEquals(0.0, result.allocatedAmount, 0.0)
            assertEquals(0.0, result.unallocatedAmount, 0.0)
            assertFalse(result.isOverAllocated)
        }
    }

    @Test
    fun splitEqually_sumsExactlyAndGivesExtraRupeesToFirstKeys() {
        val parts = LumpsumAllocator.splitEqually(41_000.0, listOf("h1", "h2", "h3"))

        assertEquals(mapOf("h1" to 13_667.0, "h2" to 13_667.0, "h3" to 13_666.0), parts)
        assertEquals(41_000.0, parts.values.sum(), 0.0)
    }

    @Test
    fun splitEqually_singleKeyGetsEverything_andEmptyKeysGiveEmptyMap() {
        assertEquals(mapOf("only" to 5_000.0), LumpsumAllocator.splitEqually(5_000.0, listOf("only")))
        assertTrue(LumpsumAllocator.splitEqually(5_000.0, emptyList()).isEmpty())
    }

    @Test
    fun encodeAndDecodePercents_roundTrip() {
        val percents = mapOf("Equity" to 82.0, "Gold" to 10.0, "Silver" to 4.0, "REITs" to 4.0)

        assertEquals(percents, LumpsumAllocator.decodePercents(LumpsumAllocator.encodePercents(percents)))
    }

    @Test
    fun decodePercents_missingOrMalformedInput_isEmptyOrSkipped() {
        assertTrue(LumpsumAllocator.decodePercents(null).isEmpty())
        assertTrue(LumpsumAllocator.decodePercents("").isEmpty())
        assertTrue(LumpsumAllocator.decodePercents("garbage").isEmpty())
        // Bad entries are skipped; good ones survive.
        assertEquals(
            mapOf("Gold" to 10.0),
            LumpsumAllocator.decodePercents("Equity=abc;Gold=10.0;=5;Silver=-3")
        )
    }
}
