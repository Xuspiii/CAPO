package com.capo.exec

import com.capo.config.ExecutionProperties
import com.capo.config.TwakProperties
import com.capo.domain.MarketSnapshot
import com.capo.domain.Position
import com.capo.domain.PortfolioState
import com.capo.domain.RebalanceLeg
import com.capo.domain.RebalancePlan
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Tests the parts of the (still-stubbed) TWAK mainnet adapter that are real and safety-critical:
 * the per-swap cap and credential validation. The swap REST body itself is not yet wired.
 */
class TwakMainnetExecutionAdapterTest {

    private fun adapter(maxSwap: String, accessId: String? = "id", secret: String? = "secret") =
        TwakMainnetExecutionAdapter(
            ExecutionProperties(
                maxSwapNotional = BigDecimal(maxSwap),
                twak = TwakProperties(accessId = accessId, hmacSecret = secret),
            ),
        )

    @Test
    fun `is not paper`() {
        assertEquals(false, adapter("5").isPaper)
    }

    @Test
    fun `cap clamps over-limit legs and leaves under-limit legs untouched`() {
        val legs = listOf(
            RebalanceLeg("USDT", "WBNB", BigDecimal("20"), "buy"),  // over €5 cap
            RebalanceLeg("USDT", "BTCB", BigDecimal("3"), "buy"),   // under cap
        )
        val capped = adapter("5").capLegs(legs).associateBy { it.toSymbol }
        assertEquals(0, BigDecimal("5").compareTo(capped["WBNB"]!!.notionalUsd))
        assertTrue(capped["WBNB"]!!.reason.contains("capped"))
        assertEquals(0, BigDecimal("3").compareTo(capped["BTCB"]!!.notionalUsd))
    }

    @Test
    fun `execute without credentials fails fast`() {
        val plan = RebalancePlan(emptyList(), emptyMap(), isNoOp = true)
        val state = PortfolioState(1, Instant.EPOCH, BigDecimal.ONE, BigDecimal.ONE, listOf(Position("USDT", BigDecimal.ONE, BigDecimal.ONE)), "USDT")
        assertFailsWith<IllegalArgumentException> {
            adapter("5", accessId = null, secret = null).execute(plan, state, MarketSnapshot(asOf = Instant.EPOCH))
        }
    }

    @Test
    fun `execute with credentials reaches the not-yet-wired swap path`() {
        val plan = RebalancePlan(emptyList(), emptyMap(), isNoOp = true)
        val state = PortfolioState(1, Instant.EPOCH, BigDecimal.ONE, BigDecimal.ONE, listOf(Position("USDT", BigDecimal.ONE, BigDecimal.ONE)), "USDT")
        assertFailsWith<NotImplementedError> {
            adapter("5").execute(plan, state, MarketSnapshot(asOf = Instant.EPOCH))
        }
    }
}
