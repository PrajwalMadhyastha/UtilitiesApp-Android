package com.prajwal.utilities.tools.wealthtracker.components.reports

import org.junit.Assert.assertEquals
import org.junit.Test

class NiceScaleTest {
    @Test
    fun picksRoundStepsWithAtMostFiveSteps() {
        assertEquals(6_00_000.0 to 3, niceScale(5_03_000.0)) // 0, 2L, 4L, 6L
        assertEquals(5_00_000.0 to 5, niceScale(5_00_000.0)) // exact fit
        assertEquals(1_00_00_000.0 to 5, niceScale(87_00_000.0)) // 0, 20L … 1Cr
        assertEquals(100.0 to 5, niceScale(100.0))
        assertEquals(1.0 to 1, niceScale(0.0))
    }
}
