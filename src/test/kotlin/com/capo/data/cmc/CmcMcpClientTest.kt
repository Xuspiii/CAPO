package com.capo.data.cmc

import com.capo.config.CmcProperties
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Summarises the real CMC derivatives JSON shape (captured live) without network. */
class CmcMcpClientTest {

    private val client = CmcMcpClient(CmcProperties())

    @Test
    fun `summarizeDerivatives extracts OI, volume and futures or perp breakdown`() {
        val json = """
            {"totalOpenInterest":{"current":"388.88 B","percentage_change_24h":"-3.3%","percentage_change_7d":"+3.03%"},
             "totalVolume":{"total_usd_24h":"230.42 T"},
             "futures":{"openInterest":{"current":"2.78 B"}},
             "perpetuals":{"openInterest":{"current":"386.1 B"}}}
        """.trimIndent()
        val summary = client.summarizeDerivatives(json)!!
        assertTrue(summary.contains("388.88 B"))
        assertTrue(summary.contains("-3.3%"))
        assertTrue(summary.contains("230.42 T"))
        assertTrue(summary.contains("perp OI 386.1 B"))
        assertTrue(summary.contains("futures OI 2.78 B"))
    }

    @Test
    fun `summarizeDerivatives returns null for empty payload`() {
        assertNull(client.summarizeDerivatives("{}"))
    }

    @Test
    fun `parseSearchId prefers the exact-symbol match and reads its id`() {
        val json = """[{"id":7192,"name":"Wrapped BNB","symbol":"WBNB","slug":"wbnb"},
                       {"id":99,"name":"Other","symbol":"WBNBX","slug":"x"}]""".trimIndent()
        assertEquals(7192L, client.parseSearchId(json, "WBNB"))
        assertNull(client.parseSearchId("[]", "WBNB"))
        assertNull(client.parseSearchId(null, "WBNB"))
    }

    @Test
    fun `parseTechnicals reads RSI-14 and MACD line, stripping commas`() {
        val json = """
            {"macd":{"macdLine":"-2,437.15","signalLine":"-2,930.79","histogram":"493.63"},
             "rsi":{"rsi7":"35.29","rsi14":"34.82","rsi21":"35.93"}}
        """.trimIndent()
        val ta = client.parseTechnicals(json)
        assertEquals(0, BigDecimal("34.82").compareTo(ta.rsi))
        assertEquals(0, BigDecimal("-2437.15").compareTo(ta.macd))
    }
}
