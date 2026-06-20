package com.capo.config

import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Asserts the `capo:` block in application.yaml binds correctly into [CapoProperties]. */
@SpringBootTest
class CapoPropertiesTest {

    @Autowired
    lateinit var props: CapoProperties

    @Test
    fun `risk policy defaults bind from yaml`() {
        // compareTo (not equals) so 0.80 vs 0.8 scale differences don't fail the test.
        assertEquals(0, BigDecimal("0.25").compareTo(props.policy.maxPositionWeight))
        assertEquals(0, BigDecimal("0.80").compareTo(props.policy.riskCapRiskOn))
        assertEquals(0, BigDecimal("0.50").compareTo(props.policy.riskCapNeutral))
        assertEquals(0, BigDecimal("0.20").compareTo(props.policy.riskCapRiskOff))
        assertEquals(0, BigDecimal("0.15").compareTo(props.policy.maxDrawdown))
        assertEquals(0, BigDecimal("0.05").compareTo(props.policy.minRebalanceDelta))
    }

    @Test
    fun `universe, stable and cadence bind from yaml`() {
        assertEquals("USDC", props.stableSymbol)
        assertEquals("daily", props.cadence)
        assertTrue(props.universe.contains("USDC"), "stable must be in the universe/allowlist")
        assertTrue(props.universe.size >= 2, "expected a small multi-token universe")
    }

    @Test
    fun `execution defaults to PAPER with the real-money safety cap`() {
        assertEquals(ExecutionMode.PAPER, props.execution.mode)
        assertEquals(0, BigDecimal("5").compareTo(props.execution.maxSwapNotional))
        assertEquals("https://tws.trustwallet.com", props.execution.twak.baseUrl)
        assertEquals("bsc", props.execution.twak.chain)
    }
}
