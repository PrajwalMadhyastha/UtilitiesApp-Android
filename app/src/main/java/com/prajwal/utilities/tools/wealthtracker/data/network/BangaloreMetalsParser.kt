package com.prajwal.utilities.tools.wealthtracker.data.network

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory

data class BangaloreMetalPrices(
    val gold22KPerGram: AssetPrices? = null,
    val gold24KPerGram: AssetPrices? = null,
    val silverPerGram: AssetPrices? = null
) {
    val hasAnyPrice: Boolean
        get() = (gold22KPerGram?.latestPrice ?: 0.0) > 0.0 ||
            (gold24KPerGram?.latestPrice ?: 0.0) > 0.0 ||
            (silverPerGram?.latestPrice ?: 0.0) > 0.0
}

/**
 * Pure parser for Bangalore retail gold (22K / 24K) and silver rates from Groww (__NEXT_DATA__)
 * and BankBazaar fallback HTML payloads.
 */
internal object BangaloreMetalsParser {

    private val moshi: Moshi by lazy {
        Moshi.Builder()
            .add(KotlinJsonAdapterFactory())
            .build()
    }

    private val nextDataRegex = Regex(
        """<script[^>]*id=["']__NEXT_DATA__["'][^>]*>(.*?)</script>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )

    private val bankBazaarGoldRegex = Regex(
        """"GOLD_RATE"\s*:\s*\{[^{}]*"date"\s*:\s*"([^"]+)"[^{}]*"prices"\s*:\s*\{([^}]+)\}"""
    )

    private val bankBazaarSilverRegex = Regex(
        """"SILVER_RATE"\s*:\s*\{[^{}]*"date"\s*:\s*"([^"]+)"[^{}]*"prices"\s*:\s*\{([^}]+)\}"""
    )

    private data class GrowwGoldNextData(val props: GrowwGoldProps? = null)
    private data class GrowwGoldProps(val pageProps: GrowwGoldPageProps? = null)
    private data class GrowwGoldPageProps(val goldRateData: GrowwGoldRateData? = null)
    private data class GrowwGoldRateData(val physicalGoldRate: Map<String, GrowwCityGoldRate>? = null)
    private data class GrowwCityGoldRate(
        val date: String? = null,
        val percentageChange: GrowwGoldBreakdown? = null,
        val price: GrowwGoldBreakdown? = null
    )
    private data class GrowwGoldBreakdown(
        val TWENTY_FOUR: Double? = null,
        val TWENTY_TWO: Double? = null,
        val EIGHTEEN: Double? = null
    )

    private data class GrowwSilverNextData(val props: GrowwSilverProps? = null)
    private data class GrowwSilverProps(val pageProps: GrowwSilverPageProps? = null)
    private data class GrowwSilverPageProps(
        val cityRates: List<GrowwCitySilverRate>? = null,
        val snapshotDate: String? = null
    )
    private data class GrowwCitySilverRate(
        val city: String? = null,
        val slug: String? = null,
        val todayPrice: Double? = null,
        val yesterdayPrice: Double? = null
    )

    fun extractNextDataJson(html: String): String? =
        nextDataRegex.find(html)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }

    fun parseGrowwGoldBangalore(html: String): Pair<AssetPrices?, AssetPrices?> {
        val json = extractNextDataJson(html) ?: return Pair(null, null)
        val parsed = runCatching {
            moshi.adapter(GrowwGoldNextData::class.java).fromJson(json)
        }.getOrNull() ?: return Pair(null, null)

        val ratesMap = parsed.props?.pageProps?.goldRateData?.physicalGoldRate ?: return Pair(null, null)
        val bangalore = ratesMap.entries
            .firstOrNull { it.key.equals("bangalore", ignoreCase = true) }
            ?.value ?: return Pair(null, null)

        val gold22 = buildGrowwGoldAssetPrice(
            todayPrice = bangalore.price?.TWENTY_TWO,
            pctChange = bangalore.percentageChange?.TWENTY_TWO,
            asOfDate = bangalore.date
        )
        val gold24 = buildGrowwGoldAssetPrice(
            todayPrice = bangalore.price?.TWENTY_FOUR,
            pctChange = bangalore.percentageChange?.TWENTY_FOUR,
            asOfDate = bangalore.date
        )
        return Pair(gold22, gold24)
    }

    fun parseGrowwSilverBangalore(html: String): AssetPrices? {
        val json = extractNextDataJson(html) ?: return null
        val parsed = runCatching {
            moshi.adapter(GrowwSilverNextData::class.java).fromJson(json)
        }.getOrNull() ?: return null

        val pageProps = parsed.props?.pageProps ?: return null
        val bangalore = pageProps.cityRates?.firstOrNull {
            it.slug.equals("bangalore", ignoreCase = true) ||
                it.city.equals("bangalore", ignoreCase = true)
        } ?: return null

        val today = bangalore.todayPrice?.takeIf { it > 0.0 } ?: return null
        val yesterday = bangalore.yesterdayPrice?.takeIf { it > 0.0 } ?: today
        return AssetPrices(
            latestPrice = today,
            previousClosePrice = yesterday,
            asOfDate = pageProps.snapshotDate,
            source = "Groww (Bangalore)"
        )
    }

    fun parseBankBazaarBangalore(html: String): BangaloreMetalPrices {
        val goldMatch = bankBazaarGoldRegex.find(html)
        val goldDate = goldMatch?.groupValues?.getOrNull(1)
        val goldPricesBlock = goldMatch?.groupValues?.getOrNull(2).orEmpty()

        val g22 = extractNumericField(goldPricesBlock, "22K_1G")?.let { price ->
            AssetPrices(price, price, asOfDate = goldDate, source = "BankBazaar (Bangalore)")
        }
        val g24 = extractNumericField(goldPricesBlock, "24K_1G")?.let { price ->
            AssetPrices(price, price, asOfDate = goldDate, source = "BankBazaar (Bangalore)")
        }

        val silverMatch = bankBazaarSilverRegex.find(html)
        val silverDate = silverMatch?.groupValues?.getOrNull(1)
        val silverPricesBlock = silverMatch?.groupValues?.getOrNull(2).orEmpty()
        val silver = extractNumericField(silverPricesBlock, "1G")?.let { price ->
            AssetPrices(price, price, asOfDate = silverDate, source = "BankBazaar (Bangalore)")
        }

        return BangaloreMetalPrices(
            gold22KPerGram = g22,
            gold24KPerGram = g24,
            silverPerGram = silver
        )
    }

    private fun buildGrowwGoldAssetPrice(
        todayPrice: Double?,
        pctChange: Double?,
        asOfDate: String?
    ): AssetPrices? {
        val today = todayPrice?.takeIf { it > 0.0 } ?: return null
        val factor = if (pctChange != null) 1.0 + (pctChange / 100.0) else 1.0
        val prevClose = if (pctChange != null && factor > 0.0) today / factor else today
        return AssetPrices(
            latestPrice = today,
            previousClosePrice = prevClose,
            asOfDate = asOfDate,
            source = "Groww (Bangalore)"
        )
    }

    private fun extractNumericField(jsonBlock: String, key: String): Double? {
        val match = Regex(""""${Regex.escape(key)}"\s*:\s*([0-9]+(?:\.[0-9]+)?)""").find(jsonBlock)
        return match?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.takeIf { it > 0.0 }
    }
}
