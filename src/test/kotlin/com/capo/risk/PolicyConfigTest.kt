package com.capo.risk

import com.capo.config.CapoProperties
import com.capo.config.PolicyProperties
import com.capo.domain.Regime
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PolicyConfigTest {

    @Test
    fun `from maps properties and derives the allowlist from the universe`() {
        val props = CapoProperties(
            stableSymbol = "USDT",
            universe = listOf("WBNB", "BTCB", "USDT"),
            policy = PolicyProperties(maxPositionWeight = BigDecimal("0.30"), maxDrawdown = BigDecimal("0.12")),
        )
        val config = PolicyConfig.from(props)
        assertEquals(setOf("WBNB", "BTCB", "USDT"), config.allowlist)
        assertEquals("USDT", config.stableSymbol)
        assertEquals(0, BigDecimal("0.30").compareTo(config.maxPositionWeight))
        assertEquals(0, BigDecimal("0.12").compareTo(config.maxDrawdown))
        assertTrue("USDT" in config.allowlist)
    }

    @Test
    fun `riskCapFor returns the per-regime cap`() {
        val config = PolicyConfig.from(CapoProperties(universe = listOf("USDT")))
        assertEquals(0, BigDecimal("0.80").compareTo(config.riskCapFor(Regime.RISK_ON)))
        assertEquals(0, BigDecimal("0.50").compareTo(config.riskCapFor(Regime.NEUTRAL)))
        assertEquals(0, BigDecimal("0.20").compareTo(config.riskCapFor(Regime.RISK_OFF)))
    }
}
