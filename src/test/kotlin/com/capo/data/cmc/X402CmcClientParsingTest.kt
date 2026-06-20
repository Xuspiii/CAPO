package com.capo.data.cmc

import com.capo.config.CmcProperties
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals

/**
 * Pins [X402CmcClient.parseQuotes] across both CMC payload shapes (no network, no payment): `data`
 * keyed by symbol (v2 — object or one-element array) and `data` as an array of coins (v3, the real
 * paid shape confirmed on-chain); this proves the parser tolerates both.
 */
class X402CmcClientParsingTest {

    // X402Fetcher / CmcRestClient are only used by fetchSnapshot; parseQuotes is pure, so nulls are fine here.
    private val client = X402CmcClient(CmcProperties(), x402 = unusedFetcher(), globalsSource = CmcRestClient(CmcProperties()))

    private fun unusedFetcher() = X402Fetcher(null, null, "pw", "bsc", "0xUSDC", "permit2-exact", "1")

    @Test
    fun `parses v2 symbol-keyed object form`() {
        val json = """{"data":{"ETH":{"quote":{"USD":{"price":3200.5,"percent_change_24h":-0.5}}},
            "CAKE":{"quote":{"USD":{"price":2.5}}}}}"""
        val quotes = client.parseQuotes(json)
        assertEquals(0, quotes.getValue("ETH").priceUsd.compareTo(BigDecimal("3200.5")))
        assertEquals(0, quotes.getValue("ETH").pctChange24h!!.compareTo(BigDecimal("-0.5")))
        assertEquals(0, quotes.getValue("CAKE").priceUsd.compareTo(BigDecimal("2.5")))
    }

    @Test
    fun `parses v2 symbol-keyed array form (first element)`() {
        val json = """{"data":{"ETH":[{"quote":{"USD":{"price":3201}}}]}}"""
        assertEquals(0, client.parseQuotes(json).getValue("ETH").priceUsd.compareTo(BigDecimal("3201")))
    }

    @Test
    fun `parses the real x402 v3 shape (data array, quote array) keeping the canonical coin per symbol`() {
        // Verbatim shape from a real x402 body: quote is an ARRAY, and CMC returns duplicate symbols
        // (canonical coin first with a price, then dead tokens with price:null).
        val json = """{"data":[
            {"symbol":"ETH","quote":[{"symbol":"USD","price":1726.21,"percent_change_24h":2.12}]},
            {"symbol":"CAKE","quote":[{"symbol":"USD","price":1.3825}]},
            {"symbol":"TWT","quote":[{"symbol":"USD","price":0.3866}]},
            {"symbol":"CAKE","quote":[{"symbol":"USD","price":null}]},
            {"symbol":"ETH","quote":[{"symbol":"USD","price":null}]}
        ]}"""
        val quotes = client.parseQuotes(json)

        assertEquals(setOf("ETH", "CAKE", "TWT"), quotes.keys)
        assertEquals(0, quotes.getValue("ETH").priceUsd.compareTo(BigDecimal("1726.21")))  // canonical, not the null dup
        assertEquals(0, quotes.getValue("ETH").pctChange24h!!.compareTo(BigDecimal("2.12")))
        assertEquals(0, quotes.getValue("CAKE").priceUsd.compareTo(BigDecimal("1.3825")))
        assertEquals(0, quotes.getValue("TWT").priceUsd.compareTo(BigDecimal("0.3866")))
    }

    @Test
    fun `skips coins without a price`() {
        val json = """{"data":[{"symbol":"ETH","quote":[{"symbol":"USD","price":null}]},
            {"symbol":"CAKE","quote":[{"symbol":"USD","price":2.5}]}]}"""
        assertEquals(setOf("CAKE"), client.parseQuotes(json).keys)
    }
}
