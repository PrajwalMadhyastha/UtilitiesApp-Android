package com.prajwal.utilities.tools.wealthtracker.data.network

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class YahooFinanceResponse(
    @Json(name = "chart") val chart: YahooChart? = null
)

@JsonClass(generateAdapter = true)
data class YahooChart(
    @Json(name = "result") val result: List<YahooResult>? = null
)

@JsonClass(generateAdapter = true)
data class YahooResult(
    @Json(name = "meta") val meta: YahooMeta? = null,
    @Json(name = "events") val events: YahooEvents? = null,
    // Present only when the request asks for history (period1/period2 or range).
    @Json(name = "timestamp") val timestamp: List<Long>? = null,
    @Json(name = "indicators") val indicators: YahooIndicators? = null
)

@JsonClass(generateAdapter = true)
data class YahooIndicators(
    @Json(name = "quote") val quote: List<YahooQuote>? = null
)

@JsonClass(generateAdapter = true)
data class YahooQuote(
    @Json(name = "close") val close: List<Double?>? = null
)

@JsonClass(generateAdapter = true)
data class YahooSplit(
    @Json(name = "date") val date: Long,
    @Json(name = "numerator") val numerator: Double,
    @Json(name = "denominator") val denominator: Double
)

@JsonClass(generateAdapter = true)
data class YahooEvents(
    @Json(name = "dividends") val dividends: Map<String, YahooDividend>? = null,
    @Json(name = "splits") val splits: Map<String, YahooSplit>? = null
)

@JsonClass(generateAdapter = true)
data class YahooDividend(
    @Json(name = "amount") val amount: Double,
    @Json(name = "date") val date: Long
)

@JsonClass(generateAdapter = true)
data class YahooMeta(
    @Json(name = "regularMarketPrice") val regularMarketPrice: Double? = null,
    @Json(name = "chartPreviousClose") val chartPreviousClose: Double? = null
)
