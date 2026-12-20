package com.prajwal.utilities.tools.wealthtracker.data.history

/** Dated closing prices for one instrument, sorted by date. */
class PriceSeries private constructor(val dates: LongArray, val closes: DoubleArray) {

    val isEmpty: Boolean get() = dates.isEmpty()
    val firstDate: Long? get() = dates.firstOrNull()

    /** The close on [t], or the latest close before it; null if [t] is before the first known date. */
    fun closeOnOrBefore(t: Long): Double? {
        var lo = 0
        var hi = dates.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (dates[mid] <= t) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return if (found >= 0) closes[found] else null
    }

    /** Every close multiplied by [factor]. */
    fun scaled(factor: Double): PriceSeries = PriceSeries(dates, DoubleArray(closes.size) { closes[it] * factor })

    companion object {
        /** Sorts by date, drops non-positive or non-finite closes and keeps the last close for duplicate dates. */
        fun of(points: List<Pair<Long, Double>>): PriceSeries {
            val clean = points
                .filter { it.second > 0.0 && it.second.isFinite() }
                .associate { it.first to it.second } // later duplicates win
                .toSortedMap()
            return PriceSeries(clean.keys.toLongArray(), clean.values.toDoubleArray())
        }
    }
}
