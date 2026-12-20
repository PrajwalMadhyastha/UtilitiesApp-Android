package com.prajwal.utilities.tools.wealthtracker.data.history

import com.prajwal.utilities.tools.wealthtracker.data.SyncStatusManager
import com.prajwal.utilities.tools.wealthtracker.data.db.HoldingEntity
import com.prajwal.utilities.tools.wealthtracker.data.network.MarketDataRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Loads price histories for holdings: fresh cache first, then the network, then a stale cache as a fallback. */
class PriceHistoryLoader(
    private val marketData: MarketDataRepository,
    private val cache: PriceHistoryCache,
    private val fetchTimeoutMs: Long = 20_000L
) {
    private val semaphore = Semaphore(4)

    /** Which source a holding's history comes from, and its cache key; null for holdings without history. */
    private fun keyFor(h: HoldingEntity): String? = when {
        h.isManual || h.assetClass == PortfolioHistory.RETIREMENT -> null
        isSgb(h) -> "yahoo_sgb_${h.identifier.uppercase()}"
        h.instrumentType == "MF" -> "mfapi_${h.identifier.trim().uppercase()}"
        else -> "yahoo_${h.identifier.uppercase()}_${h.exchange ?: "NSE"}"
    }

    private fun isSgb(h: HoldingEntity) =
        h.instrumentType == "SGB" || h.identifier.trim().startsWith("SGB", ignoreCase = true)

    /**
     * @param firstTradeAt holdingId → earliest transaction date (Yahoo is asked only from then on).
     * @return holdingId → series, for the holdings that have one.
     */
    suspend fun load(holdings: List<HoldingEntity>, firstTradeAt: Map<Int, Long>): Map<Int, PriceSeries> = coroutineScope {
        holdings.mapNotNull { h -> keyFor(h)?.let { h to it } }
            .map { (h, key) ->
                async {
                    semaphore.withPermit { h.id to loadOne(h, key, firstTradeAt[h.id]) }
                }
            }
            .awaitAll()
            .mapNotNull { (id, series) -> series?.let { id to it } }
            .toMap()
    }

    /** Whatever is cached, however old, without touching the network: lets the chart draw straight away. */
    fun cachedOnly(holdings: List<HoldingEntity>, firstTradeAt: Map<Int, Long>): Map<Int, PriceSeries> =
        holdings.mapNotNull { h ->
            val key = keyFor(h) ?: return@mapNotNull null
            val cached = cache.read(key, allowStale = true) ?: return@mapNotNull null
            if (covers(key, cached, firstTradeAt[h.id] ?: System.currentTimeMillis())) h.id to cached else null
        }.toMap()

    /** A Yahoo cache fetched for a later start date doesn't cover older trades. mfapi always has full history. */
    private fun covers(key: String, cached: PriceSeries, from: Long) =
        key.startsWith("mfapi_") || (cached.firstDate ?: Long.MAX_VALUE) <= from + 7 * PortfolioHistory.DAY_MS

    private suspend fun loadOne(h: HoldingEntity, key: String, firstTrade: Long?): PriceSeries? {
        val from = firstTrade ?: System.currentTimeMillis()
        cache.read(key)?.let { cached -> if (covers(key, cached, from)) return cached }
        val fetched = try {
            kotlinx.coroutines.withTimeoutOrNull(fetchTimeoutMs) {
                if (key.startsWith("mfapi_")) marketData.fetchMfNavHistory(h.identifier)
                else marketData.fetchYahooHistory(h.identifier, h.exchange, from, isSgb(h))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            SyncStatusManager.log("W", "History: '${h.name}' (${h.identifier}) fetch failed: ${e.message}")
            null
        }
        if (fetched != null) {
            cache.write(key, fetched)
            return fetched
        }
        val stale = cache.read(key, allowStale = true)?.takeIf { covers(key, it, from) }
        SyncStatusManager.log(
            "W",
            if (stale != null) "History: '${h.name}' (${h.identifier}) using cached prices; refresh failed"
            else "History: '${h.name}' (${h.identifier}) has no price history; valued at cost in the growth chart"
        )
        return stale
    }
}
