package com.capo.data.cmc

import com.capo.config.CmcProperties
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Parses CMC REST JSON shapes without network (the HTTP layer is exercised live). */
class CmcRestClientParsingTest {

    private val client = CmcRestClient(CmcProperties(apiKey = "test"))

    @Test
    fun `parseQuotes reads price and 24h change, taking the first coin per symbol`() {
        val json = """
            {"data":{
              "ETH":[{"symbol":"ETH","quote":{"USD":{"price":3200.5,"percent_change_24h":-0.5}}}],
              "USDT":[{"symbol":"USDT","quote":{"USD":{"price":1.0,"percent_change_24h":0.01}}}]
            }}
        """.trimIndent()
        val quotes = client.parseQuotes(json)
        assertEquals(2, quotes.size)
        assertEquals(0, BigDecimal("3200.5").compareTo(quotes["ETH"]!!.priceUsd))
        assertEquals(0, BigDecimal("-0.5").compareTo(quotes["ETH"]!!.pctChange24h))
        assertEquals(0, BigDecimal.ONE.compareTo(quotes["USDT"]!!.priceUsd))
    }

    @Test
    fun `parseQuotes skips symbols missing a USD quote`() {
        val json = """{"data":{"FOO":[{"symbol":"FOO","quote":{}}]}}"""
        assertTrue(client.parseQuotes(json).isEmpty())
    }

    @Test
    fun `parseBtcDominance reads the global metric`() {
        assertEquals(0, BigDecimal("54.3").compareTo(client.parseBtcDominance("""{"data":{"btc_dominance":54.3}}""")!!))
        assertNull(client.parseBtcDominance("""{"data":{}}"""))
    }

    @Test
    fun `parseFearGreed reads the index value`() {
        assertEquals(50, client.parseFearGreed("""{"data":{"value":50,"value_classification":"Neutral"}}"""))
        assertNull(client.parseFearGreed("""{"data":{}}"""))
    }
}
