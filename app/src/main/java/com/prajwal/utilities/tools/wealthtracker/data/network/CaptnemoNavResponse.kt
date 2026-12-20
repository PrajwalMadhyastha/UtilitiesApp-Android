package com.prajwal.utilities.tools.wealthtracker.data.network

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

/** `{"ISIN": "...", "historical_nav": [["2013-01-02", 37.404], ...]}` */
@JsonClass(generateAdapter = true)
data class CaptnemoNavResponse(
    @Json(name = "ISIN") val isin: String? = null,
    @Json(name = "historical_nav") val historicalNav: List<List<Any?>>? = null
)
