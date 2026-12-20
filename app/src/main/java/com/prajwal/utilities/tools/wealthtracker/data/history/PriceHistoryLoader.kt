package com.prajwal.utilities.tools.wealthtracker.data.history

import com.prajwal.utilities.tools.wealthtracker.data.SyncStatusManager
import com.prajwal.utilities.tools.wealthtracker.data.db.HoldingEntity
import com.prajwal.utilities.tools.wealthtracker.data.network.MarketDataRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Price histories for the growth chart, and which of them are estimates or couldn't be loaded. */
data class LoadedPrices(
    val series: Map<Int, PriceSeries>,
    /** Holdings (SGBs) whose history is estimated from the gold price, scaled to their live price. */
    val estimated: Set<Int> = emptySet(),
    /** Holdings that should have a history but got none this time; retried on a later load. */
    val failed: Set<Int> = emptySet()
)

/** Loads price histories for holdings: fresh cache first, then the network, then a stale cache as a fallback. */
class PriceHistoryLoader(
    private val marketData: MarketDataRepository,
    private val cache: PriceHistoryCache,
    private val fetchTimeoutMs: Long = 30_000L
) {
    private val semaphore = Semaphore(4)

    private sealed interface Source {
        data class Mf(val key: String) : Source
        data class Yahoo(val key: String) : Source
        /** SGBs: Yahoo rarely lists them, so fall back to the gold proxy. */
        data class Sgb(val key: String) : Source
    }

    private fun sourceFor(h: HoldingEntity): Source? = when {
        h.isManual || h.assetClass == PortfolioHistory.RETIREMENT -> null
        isSgb(h) -> Source.Sgb("yahoo_sgb_${h.identifier.uppercase()}")
        h.instrumentType == "MF" -> Source.Mf("mfapi_${h.identifier.trim().uppercase()}")
        else -> Source.Yahoo("yahoo_${h.identifier.uppercase()}_${h.exchange ?: "NSE"}")
    }

    private fun isSgb(h: HoldingEntity) =
        h.instrumentType == "SGB" || h.identifier.trim().startsWith("SGB", ignoreCase = true)

    private data class One(val series: PriceSeries?, val estimated: Boolean = false)

    /**
     * @param firstTradeAt holdingId → earliest transaction date (Yahoo is asked only from then on).
     */
    suspend fun load(holdings: List<HoldingEntity>, firstTradeAt: Map<Int, Long>): LoadedPrices = coroutineScope {
        val results = holdings.mapNotNull { h -> sourceFor(h)?.let { h to it } }
            .map { (h, source) ->
                async { semaphore.withPermit { h.id to loadOne(h, source, firstTradeAt[h.id]) } }
            }
            .awaitAll()
        LoadedPrices(
            series = results.mapNotNull { (id, one) -> one.series?.let { id to it } }.toMap(),
            estimated = results.filter { it.second.series != null && it.second.estimated }.map { it.first }.toSet(),
            failed = results.filter { it.second.series == null }.map { it.first }.toSet()
        )
    }

    /** Whatever is cached, however old, without touching the network: lets the chart draw straight away. */
    fun cachedOnly(holdings: List<HoldingEntity>, firstTradeAt: Map<Int, Long>): LoadedPrices {
        val series = mutableMapOf<Int, PriceSeries>()
        val estimated = mutableSetOf<Int>()
        for (h in holdings) {
            val source = sourceFor(h) ?: continue
            val from = firstTradeAt[h.id] ?: System.currentTimeMillis()
            val key = keyOf(source)
            val cached = cache.read(key, allowStale = true)?.takeIf { covers(key, it, from) }
            if (cached != null) {
                series[h.id] = cached
            } else if (source is Source.Sgb) {
                cache.read(GOLD_PROXY_KEY, allowStale = true)?.takeIf { covers(GOLD_PROXY_KEY, it, from) }
                    ?.let { anchored(it, h) }
                    ?.let { series[h.id] = it; estimated += h.id }
            }
        }
        return LoadedPrices(series, estimated)
    }

    private fun keyOf(source: Source) = when (source) {
        is Source.Mf -> source.key
        is Source.Yahoo -> source.key
        is Source.Sgb -> source.key
    }

    /** A Yahoo cache fetched for a later start date doesn't cover older trades. mfapi always has full history. */
    private fun covers(key: String, cached: PriceSeries, from: Long) =
        key.startsWith("mfapi_") || (cached.firstDate ?: Long.MAX_VALUE) <= from + 7 * PortfolioHistory.DAY_MS

    /**
     * The gold proxy scaled so it ends exactly at the SGB's live price: right today, and moving with gold
     * before that. Null if the SGB has no live price to anchor to.
     */
    private fun anchored(proxy: PriceSeries, h: HoldingEntity): PriceSeries? {
        val last = proxy.closeOnOrBefore(System.currentTimeMillis()) ?: return null
        if (h.latestPrice <= 0.0 || last <= 0.0) return null
        return proxy.scaled(h.latestPrice / last)
    }

    private suspend fun loadOne(h: HoldingEntity, source: Source, firstTrade: Long?): One {
        val from = firstTrade ?: System.currentTimeMillis()
        val key = keyOf(source)
        fetchCached(key, from, "'${h.name}' (${h.identifier})") {
            when (source) {
                is Source.Mf -> marketData.fetchMfNavHistory(h.identifier)
                is Source.Yahoo -> marketData.fetchYahooHistory(h.identifier, h.exchange, from, isSgb = false)
                is Source.Sgb -> marketData.fetchYahooHistory(h.identifier, h.exchange, from, isSgb = true)
            }
        }?.let { return One(it) }

        if (source is Source.Sgb) {
            val proxy = fetchCached(GOLD_PROXY_KEY, from, "gold price (GOLDBEES)") {
                marketData.fetchYahooHistory("GOLDBEES", "NSE", from, isSgb = false, unadjustSplits = false)
            }
            proxy?.let { anchored(it, h) }?.let { return One(it, estimated = true) }
        }
        SyncStatusManager.log("W", "History: '${h.name}' (${h.identifier}) has no price history; valued at cost in the growth chart")
        return One(null)
    }

    /** Fresh cache → network (with a time limit) → stale cache. Logs failures to Sync Status. */
    private suspend fun fetchCached(key: String, from: Long, label: String, fetch: suspend () -> PriceSeries?): PriceSeries? {
        cache.read(key)?.let { cached -> if (covers(key, cached, from)) return cached }
        val fetched = try {
            kotlinx.coroutines.withTimeoutOrNull(fetchTimeoutMs) { fetch() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            SyncStatusManager.log("W", "History: $label fetch failed: ${e.message}")
            null
        }
        if (fetched != null) {
            cache.write(key, fetched)
            return fetched
        }
        val stale = cache.read(key, allowStale = true)?.takeIf { covers(key, it, from) }
        if (stale != null) SyncStatusManager.log("W", "History: $label using cached prices; refresh failed")
        return stale
    }

    companion object {
        const val GOLD_PROXY_KEY = "proxy_GOLDBEES"
    }
}
