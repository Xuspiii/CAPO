package com.capo.agent.parse

import com.capo.domain.Regime
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Strict-parse behaviour for the LLM allocation response. */
class AllocationParserTest {

    private val parser = AllocationParser(
        ObjectMapper().registerKotlinModule(),
        allowlist = setOf("WBNB", "BTCB", "USDT"),
    )

    @Test
    fun `valid allocation parses to typed object`() {
        val json = """{"weights":{"WBNB":0.3,"BTCB":0.2,"USDT":0.5},"rationale":"ok"}"""
        val a = parser.parse(json, Regime.RISK_ON)
        assertEquals(Regime.RISK_ON, a.regime)
        assertEquals(0, BigDecimal("0.3").compareTo(a.weights["WBNB"]))
        assertEquals("ok", a.rationale)
    }

    @Test
    fun `malformed JSON is rejected`() {
        assertFailsWith<AllocationParseException> { parser.parse("{not json", Regime.NEUTRAL) }
    }

    @Test
    fun `sum not equal to one is rejected`() {
        val json = """{"weights":{"WBNB":0.3,"USDT":0.2}}"""  // sums to 0.5
        assertFailsWith<AllocationParseException> { parser.parse(json, Regime.NEUTRAL) }
    }

    @Test
    fun `unknown token is rejected`() {
        val json = """{"weights":{"DOGE":0.5,"USDT":0.5}}"""
        assertFailsWith<AllocationParseException> { parser.parse(json, Regime.NEUTRAL) }
    }

    @Test
    fun `negative weight is rejected`() {
        val json = """{"weights":{"WBNB":-0.1,"USDT":1.1}}"""
        assertFailsWith<AllocationParseException> { parser.parse(json, Regime.NEUTRAL) }
    }

    @Test
    fun `tiny rounding within tolerance is accepted`() {
        val json = """{"weights":{"WBNB":0.333,"BTCB":0.333,"USDT":0.334}}"""  // 1.000
        val a = parser.parse(json, Regime.RISK_ON)
        assertEquals(3, a.weights.size)
    }
}
