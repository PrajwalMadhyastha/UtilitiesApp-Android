package com.prajwal.utilities.tools.wealthtracker.data.history

import com.prajwal.utilities.tools.wealthtracker.data.network.CaptnemoNavResponse
import com.prajwal.utilities.tools.wealthtracker.data.network.MfNavData
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import com.prajwal.utilities.tools.wealthtracker.data.network.YahooEvents
import com.prajwal.utilities.tools.wealthtracker.data.network.YahooIndicators
import com.prajwal.utilities.tools.wealthtracker.data.network.YahooQuote
import com.prajwal.utilities.tools.wealthtracker.data.network.YahooResult
import com.prajwal.utilities.tools.wealthtracker.data.network.YahooSplit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.ZoneId

class PriceHistoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun closeOnOrBefore() {
        val s = PriceSeries.of(listOf(30L to 3.0, 10L to 1.0, 20L to 2.0))
        assertNull(s.closeOnOrBefore(9L))
        assertEquals(1.0, s.closeOnOrBefore(10L)!!, 0.0)
        assertEquals(1.0, s.closeOnOrBefore(19L)!!, 0.0)
        assertEquals(2.0, s.closeOnOrBefore(20L)!!, 0.0)
        assertEquals(3.0, s.closeOnOrBefore(1_000L)!!, 0.0)
        assertNull(PriceSeries.of(emptyList()).closeOnOrBefore(10L))
    }

    @Test
    fun seriesDropsBadClosesAndKeepsLastDuplicate() {
        val s = PriceSeries.of(listOf(10L to 0.0, 20L to Double.NaN, 30L to 5.0, 30L to 6.0, 40L to -1.0))
        assertArrayEquals(longArrayOf(30L), s.dates)
        assertEquals(6.0, s.closes[0], 0.0)
    }

    @Test
    fun parsesMfApiHistory() {
        val s = PriceHistoryParsers.fromMfApi(
            listOf(
                MfNavData(date = "19-12-2026", nav = "112.50"),
                MfNavData(date = "18-12-2026", nav = "111.00"),
                MfNavData(date = "bad", nav = "1.0"),
                MfNavData(date = "17-12-2026", nav = null)
            )
        )
        val ist = ZoneId.of("Asia/Kolkata")
        val d18 = LocalDate.of(2026, 12, 18).atStartOfDay(ist).toInstant().toEpochMilli()
        assertArrayEquals(longArrayOf(d18, d18 + 86_400_000L), s.dates)
        assertEquals(111.0, s.closes[0], 0.0)
        assertEquals(112.5, s.closes[1], 0.0)
    }

    @Test
    fun parsesYahooAndUndoesSplitAdjustment() {
        // 2-for-1 split at t=200 s: Yahoo shows the pre-split close of 200 as 100.
        val result = YahooResult(
            timestamp = listOf(100L, 150L, 250L),
            indicators = YahooIndicators(listOf(YahooQuote(listOf(100.0, null, 105.0)))),
            events = YahooEvents(splits = mapOf("200" to YahooSplit(date = 200L, numerator = 2.0, denominator = 1.0)))
        )
        val s = PriceHistoryParsers.fromYahoo(result)
        assertArrayEquals(longArrayOf(100_000L, 250_000L), s.dates)
        assertEquals(200.0, s.closes[0], 1e-9)
        assertEquals(105.0, s.closes[1], 1e-9)
    }

    @Test
    fun cacheRoundTripsAndExpires() {
        val dir = tmp.newFolder("price_history")
        val cache = PriceHistoryCache(dir, maxAgeMs = 1_000L)
        val s = PriceSeries.of(listOf(10L to 1.5, 20L to 2.25))
        cache.write("mfapi_INF/123", s)

        val file = dir.listFiles()!!.single()
        val read = cache.read("mfapi_INF/123", nowMillis = file.lastModified())!!
        assertArrayEquals(s.dates, read.dates)
        assertArrayEquals(s.closes, read.closes, 0.0)

        assertNull(cache.read("mfapi_INF/123", nowMillis = file.lastModified() + 5_000L))
        assertEquals(2, cache.read("mfapi_INF/123", nowMillis = file.lastModified() + 5_000L, allowStale = true)!!.dates.size)
        assertNull(cache.read("missing"))
    }

    @Test
    fun parsesCaptnemoResponseThroughMoshi() {
        val json = """{"ISIN":"INF789F01XA0","name":"UTI Nifty 50","nav":181.24,"date":"2026-12-18",
            "historical_nav":[["2013-01-02",37.404],["2013-01-03","37.5088"],["bad",1.0],["2013-01-04",null]]}"""
        val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
        val response = moshi.adapter(CaptnemoNavResponse::class.java).fromJson(json)!!
        assertEquals("INF789F01XA0", response.isin)
        val s = PriceHistoryParsers.fromCaptnemo(response.historicalNav!!)
        val ist = ZoneId.of("Asia/Kolkata")
        val jan2 = LocalDate.of(2013, 1, 2).atStartOfDay(ist).toInstant().toEpochMilli()
        assertArrayEquals(longArrayOf(jan2, jan2 + 86_400_000L), s.dates)
        assertEquals(37.404, s.closes[0], 1e-9)
        assertEquals(37.5088, s.closes[1], 1e-9)
    }

    @Test
    fun yahooProxyKeepsAdjustedSeries() {
        val result = YahooResult(
            timestamp = listOf(100L, 250L),
            indicators = YahooIndicators(listOf(YahooQuote(listOf(100.0, 105.0)))),
            events = YahooEvents(splits = mapOf("200" to YahooSplit(date = 200L, numerator = 2.0, denominator = 1.0)))
        )
        assertEquals(100.0, PriceHistoryParsers.fromYahoo(result, unadjustSplits = false).closes[0], 1e-9)
    }

    @Test
    fun scaledMultipliesEveryClose() {
        val s = PriceSeries.of(listOf(10L to 2.0, 20L to 4.0)).scaled(1.5)
        assertArrayEquals(doubleArrayOf(3.0, 6.0), s.closes, 1e-9)
        assertArrayEquals(longArrayOf(10L, 20L), s.dates)
    }
}
