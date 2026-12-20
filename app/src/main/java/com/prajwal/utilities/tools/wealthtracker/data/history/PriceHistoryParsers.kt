package com.prajwal.utilities.tools.wealthtracker.data.history

import com.prajwal.utilities.tools.wealthtracker.data.network.MfNavData
import com.prajwal.utilities.tools.wealthtracker.data.network.YahooResult
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object PriceHistoryParsers {

    private val IST: ZoneId = ZoneId.of("Asia/Kolkata")
    private val MFAPI_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd-MM-yyyy")

    /** mf.captnemo.in history rows: `["yyyy-MM-dd", nav]`. Dated at IST midnight. */
    fun fromCaptnemo(rows: List<List<Any?>>): PriceSeries =
        PriceSeries.of(
            rows.mapNotNull { row ->
                val date = (row.getOrNull(0) as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    ?: return@mapNotNull null
                val nav = when (val v = row.getOrNull(1)) {
                    is Number -> v.toDouble()
                    is String -> v.toDoubleOrNull()
                    else -> null
                } ?: return@mapNotNull null
                date.atStartOfDay(IST).toInstant().toEpochMilli() to nav
            }
        )

    /** mfapi.in history: `[{date: "dd-MM-yyyy", nav: "123.45"}, …]`, newest first. Dated at IST midnight. */
    fun fromMfApi(data: List<MfNavData>): PriceSeries =
        PriceSeries.of(
            data.mapNotNull { row ->
                val nav = row.nav?.toDoubleOrNull() ?: return@mapNotNull null
                val date = row.date?.let { runCatching { LocalDate.parse(it, MFAPI_DATE) }.getOrNull() }
                    ?: return@mapNotNull null
                date.atStartOfDay(IST).toInstant().toEpochMilli() to nav
            }
        )

    /**
     * Yahoo chart history. Yahoo's `close` is adjusted for splits and bonuses, while the ledger holds the
     * units actually owned on each date (a bonus is a ₹0 BUY on its date), so closes are un-adjusted:
     * a close before a 2-for-1 split is doubled. Pass [unadjustSplits] = false to keep Yahoo's continuous
     * (adjusted) series, e.g. for a proxy that is only used for its shape.
     */
    fun fromYahoo(result: YahooResult, unadjustSplits: Boolean = true): PriceSeries {
        val timestamps = result.timestamp.orEmpty()
        val closes = result.indicators?.quote?.firstOrNull()?.close.orEmpty()
        val splits = if (!unadjustSplits) emptyList() else result.events?.splits?.values.orEmpty()
            .filter { it.numerator > 0 && it.denominator > 0 }
            .map { it.date * 1000 to it.numerator / it.denominator }
        return PriceSeries.of(
            timestamps.indices.mapNotNull { i ->
                val close = closes.getOrNull(i) ?: return@mapNotNull null
                val t = timestamps[i] * 1000
                val factor = splits.filter { (splitAt, _) -> splitAt > t }.fold(1.0) { acc, (_, r) -> acc * r }
                t to close * factor
            }
        )
    }
}
