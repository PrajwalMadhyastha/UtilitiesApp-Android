package com.prajwal.utilities.tools.wealthtracker.data.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BangaloreMetalsParserTest {

    @Test
    fun `parses Groww Bangalore gold 22K and 24K with previous close`() {
        val html = """
            <html><head></head><body>
            <script id="__NEXT_DATA__" type="application/json">{
              "props": {
                "pageProps": {
                  "goldRateData": {
                    "physicalGoldRate": {
                      "delhi": {
                        "date": "2026-12-07",
                        "percentageChange": {"TWENTY_FOUR": -0.5, "TWENTY_TWO": -0.5, "EIGHTEEN": -0.5},
                        "price": {"TWENTY_FOUR": 13101, "TWENTY_TWO": 12009, "EIGHTEEN": 9826}
                      },
                      "bangalore": {
                        "date": "2026-12-07",
                        "percentageChange": {
                          "TWENTY_FOUR": -0.8636363636363636,
                          "TWENTY_TWO": -0.859504132231405,
                          "EIGHTEEN": -0.8585858585858586
                        },
                        "price": {"TWENTY_FOUR": 13086, "TWENTY_TWO": 11996, "EIGHTEEN": 9815}
                      }
                    }
                  }
                }
              }
            }</script>
            </body></html>
        """.trimIndent()

        val (gold22, gold24) = BangaloreMetalsParser.parseGrowwGoldBangalore(html)

        assertNotNull(gold22)
        assertEquals(11996.0, gold22!!.latestPrice, 0.001)
        assertEquals(12100.0, gold22.previousClosePrice, 0.05)
        assertEquals("2026-12-07", gold22.asOfDate)

        assertNotNull(gold24)
        assertEquals(13086.0, gold24!!.latestPrice, 0.001)
        assertEquals(13200.0, gold24.previousClosePrice, 0.05)
    }

    @Test
    fun `parses Groww Bangalore silver rate with yesterday price`() {
        val html = """
            <html><body>
            <script id="__NEXT_DATA__" type="application/json">{
              "props": {
                "pageProps": {
                  "snapshotDate": "2026-12-07",
                  "cityRates": [
                    {"city": "Delhi", "todayPrice": 176, "yesterdayPrice": 175, "slug": "delhi"},
                    {"city": "Bangalore", "todayPrice": 175, "yesterdayPrice": 172, "slug": "bangalore"}
                  ]
                }
              }
            }</script>
            </body></html>
        """.trimIndent()

        val silver = BangaloreMetalsParser.parseGrowwSilverBangalore(html)
        assertNotNull(silver)
        assertEquals(175.0, silver!!.latestPrice, 0.001)
        assertEquals(172.0, silver.previousClosePrice, 0.001)
        assertEquals("2026-12-07", silver.asOfDate)
    }

    @Test
    fun `parses BankBazaar fallback JSON for gold and silver`() {
        val html = """
            <script>window.__DATA__={"category":"SILVER_RATE","GOLD_RATE":{"cityId":26,"date":"2026-12-07","prices":{"22K_1G":12105,"24K_1G":12710,"18K_1G":9904}},"SILVER_RATE":{"cityId":26,"date":"2026-12-07","prices":{"1G":175}}};</script>
        """.trimIndent()

        val result = BangaloreMetalsParser.parseBankBazaarBangalore(html)
        assertTrue(result.hasAnyPrice)
        assertEquals(12105.0, result.gold22KPerGram!!.latestPrice, 0.001)
        assertEquals(12710.0, result.gold24KPerGram!!.latestPrice, 0.001)
        assertEquals(175.0, result.silverPerGram!!.latestPrice, 0.001)
        assertEquals("2026-12-07", result.silverPerGram?.asOfDate)
    }

    @Test
    fun `returns nulls gracefully on malformed html`() {
        val (g22, g24) = BangaloreMetalsParser.parseGrowwGoldBangalore("<html>no script</html>")
        assertNull(g22)
        assertNull(g24)
        assertNull(BangaloreMetalsParser.parseGrowwSilverBangalore("<html>bad</html>"))
    }
}
