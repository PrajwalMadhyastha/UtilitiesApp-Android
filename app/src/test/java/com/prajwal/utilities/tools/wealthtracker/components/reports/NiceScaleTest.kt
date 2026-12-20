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

    @Test
    fun zoomedRangeHugsTheData() {
        assertEquals(AxisRange(4_40_000.0, 5_00_000.0, 3), niceRange(4_42_000.0, 4_99_500.0)) // 4.4L … 5.0L by 20k
        assertEquals(AxisRange(0.0, 6_00_000.0, 3), niceRange(0.0, 5_03_000.0)) // same as niceScale from 0
        assertEquals(AxisRange(0.0, 50.0, 5), niceRange(-5.0, 47.0)) // never below ₹0
        val flat = niceRange(1_00_000.0, 1_00_000.0) // a flat line still gets a band
        assertEquals(true, flat.min <= 1_00_000.0 && flat.max >= 1_00_000.0 && flat.max > flat.min)
    }
}
