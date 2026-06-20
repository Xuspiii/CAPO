package com.capo.data.cmc

import com.capo.domain.MarketSnapshot
import com.capo.domain.TokenQuote
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Tests [CompositeCmcClient]'s merge of REST quotes with MCP enrichment, and — most importantly —
 * that MCP failure is **non-fatal**: a flaky MCP server must never break the rebalance cycle
 * (it just leaves the enrichment fields empty). The MCP client is mocked so no network is touched;
 * REST is a tiny in-memory fake.
 */
class CompositeCmcClientTest {

    private val universe = listOf("WBNB", "BTCB", "USDT")
    private val stable = "USDT"
    private val riskSymbols = listOf("WBNB", "BTCB") // what CompositeCmcClient derives & passes to MCP

    /** REST base: WBNB has RSI 55, BTCB has RSI 52 and no MACD, USDT is the stable. */
    private fun fakeRest() = object : CmcClient {
        override fun fetchSnapshot(universe: List<String>, stableSymbol: String) = MarketSnapshot(
            asOf = Instant.EPOCH,
            fearGreed = 50,
            quotes = mapOf(
                "WBNB" to TokenQuote("WBNB", BigDecimal("600"), rsi = BigDecimal("55")),
                "BTCB" to TokenQuote("BTCB", BigDecimal("65000"), rsi = BigDecimal("52")),
                "USDT" to TokenQuote("USDT", BigDecimal("1")),
            ),
        )
    }

    @Test
    fun `merges MCP technicals into REST quotes, keeping REST values where MCP lacks one`() {
        val mcp = Mockito.mock(CmcMcpClient::class.java)
        Mockito.`when`(mcp.enrich(riskSymbols)).thenReturn(
            CmcMcpClient.Enrichment(
                derivativesSummary = "Total OI 376 B",
                technicals = mapOf(
                    "WBNB" to CmcMcpClient.Technicals(rsi = BigDecimal("30"), macd = BigDecimal("1.5")),
                    "BTCB" to CmcMcpClient.Technicals(rsi = null, macd = null), // MCP has nothing → keep REST
                ),
            ),
        )

        val snapshot = CompositeCmcClient(fakeRest(), mcp).fetchSnapshot(universe, stable)

        // WBNB: MCP wins for both fields.
        assertEquals(0, snapshot.quotes.getValue("WBNB").rsi!!.compareTo(BigDecimal("30")))
        assertEquals(0, snapshot.quotes.getValue("WBNB").macd!!.compareTo(BigDecimal("1.5")))
        // BTCB: MCP null → REST RSI 52 retained, MACD stays null.
        assertEquals(0, snapshot.quotes.getValue("BTCB").rsi!!.compareTo(BigDecimal("52")))
        assertNull(snapshot.quotes.getValue("BTCB").macd)
        assertEquals("Total OI 376 B", snapshot.derivativesSummary)
    }

    @Test
    fun `empty enrichment leaves REST quotes untouched and summary null`() {
        val mcp = Mockito.mock(CmcMcpClient::class.java)
        Mockito.`when`(mcp.enrich(riskSymbols)).thenReturn(CmcMcpClient.Enrichment(null, emptyMap()))

        val snapshot = CompositeCmcClient(fakeRest(), mcp).fetchSnapshot(universe, stable)

        assertEquals(0, snapshot.quotes.getValue("WBNB").rsi!!.compareTo(BigDecimal("55")))
        assertNull(snapshot.derivativesSummary)
    }

    @Test
    fun `MCP failure is non-fatal — REST snapshot is still returned`() {
        val mcp = Mockito.mock(CmcMcpClient::class.java)
        Mockito.`when`(mcp.enrich(riskSymbols)).thenThrow(RuntimeException("MCP server down"))

        val snapshot = CompositeCmcClient(fakeRest(), mcp).fetchSnapshot(universe, stable)

        // The cycle survives: REST data intact, enrichment simply absent.
        assertEquals(0, snapshot.quotes.getValue("WBNB").rsi!!.compareTo(BigDecimal("55")))
        assertEquals(3, snapshot.quotes.size)
        assertNull(snapshot.derivativesSummary)
    }
}
