package com.capo.agent.parse

import com.capo.domain.Regime
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RegimeParserTest {

    private val parser = RegimeParser(ObjectMapper().registerKotlinModule())

    @Test
    fun `valid regime parses`() {
        val a = parser.parse("""{"regime":"RISK_ON","rationale":"greed high"}""", Instant.EPOCH)
        assertEquals(Regime.RISK_ON, a.regime)
        assertEquals("greed high", a.rationale)
    }

    @Test
    fun `hyphenated and lowercase spellings are accepted`() {
        assertEquals(Regime.RISK_OFF, parser.parse("""{"regime":"risk-off"}""", Instant.EPOCH).regime)
    }

    @Test
    fun `unknown regime is rejected`() {
        assertFailsWith<RegimeParseException> { parser.parse("""{"regime":"MOON"}""", Instant.EPOCH) }
    }

    @Test
    fun `missing regime is rejected`() {
        assertFailsWith<RegimeParseException> { parser.parse("""{"rationale":"x"}""", Instant.EPOCH) }
    }
}
