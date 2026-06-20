package com.capo.exec

import com.capo.domain.MarketSnapshot
import com.capo.domain.Position
import com.capo.domain.PortfolioState
import com.capo.domain.RebalanceLeg
import com.capo.domain.RebalancePlan
import com.capo.domain.TokenQuote
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Direct tests for the deterministic paper execution engine (only covered via the loop before). */
class PaperExecutionAdapterTest {

    private val snapshot = MarketSnapshot(
        asOf = Instant.EPOCH,
        quotes = mapOf(
            "WBNB" to TokenQuote("WBNB", BigDecimal("600")),
            "USDT" to TokenQuote("USDT", BigDecimal.ONE),
        ),
    )

    private fun state(vararg pos: Pair<String, String>): PortfolioState {
        val positions = pos.map { Position(it.first, BigDecimal.ONE, BigDecimal(it.second)) }
        val nav = positions.fold(BigDecimal.ZERO) { a, p -> a + p.valueUsd }
        return PortfolioState(1, Instant.EPOCH, nav, nav, positions, "USDT")
    }

    private fun plan(vararg legs: RebalanceLeg) =
        RebalancePlan(legs.toList(), emptyMap(), isNoOp = legs.isEmpty())

    @Test
    fun `buy leg moves value from stable and recomputes quantity from price`() {
        val report = PaperExecutionAdapter().execute(
            plan(RebalanceLeg("USDT", "WBNB", BigDecimal("30"), "buy")),
            state("USDT" to "100"),
            snapshot,
        )
        assertTrue(report.paper)
        val bySymbol = report.positionsAfter.associateBy { it.symbol }
        assertEquals(0, BigDecimal("70").compareTo(bySymbol["USDT"]!!.valueUsd))
        assertEquals(0, BigDecimal("30").compareTo(bySymbol["WBNB"]!!.valueUsd))
        assertEquals(0, BigDecimal("0.05").compareTo(bySymbol["WBNB"]!!.qty)) // 30 / 600
        assertEquals(0, BigDecimal("0.3").compareTo(report.realizedWeightsAfter["WBNB"]))
    }

    @Test
    fun `slippage is applied to the received side and reduces NAV`() {
        val report = PaperExecutionAdapter(slippageBps = 100).execute( // 1%
            plan(RebalanceLeg("USDT", "WBNB", BigDecimal("30"), "buy")),
            state("USDT" to "100"),
            snapshot,
        )
        val wbnb = report.positionsAfter.first { it.symbol == "WBNB" }
        assertEquals(0, BigDecimal("29.7").compareTo(wbnb.valueUsd)) // 30 * 0.99
        val nav = report.positionsAfter.fold(BigDecimal.ZERO) { a, p -> a + p.valueUsd }
        assertEquals(0, BigDecimal("99.7").compareTo(nav))
    }

    @Test
    fun `dust positions are dropped but the stable is kept`() {
        // Sell essentially all WBNB back to stable; WBNB should drop out.
        val report = PaperExecutionAdapter().execute(
            plan(RebalanceLeg("WBNB", "USDT", BigDecimal("30"), "sell")),
            state("WBNB" to "30", "USDT" to "70"),
            snapshot,
        )
        assertNull(report.positionsAfter.firstOrNull { it.symbol == "WBNB" }, "zeroed WBNB should be dropped")
        assertTrue(report.positionsAfter.any { it.symbol == "USDT" })
    }

    @Test
    fun `execute is a pure function of inputs (idempotent for the same cycle)`() {
        val adapter = PaperExecutionAdapter()
        val p = plan(RebalanceLeg("USDT", "WBNB", BigDecimal("30"), "buy"))
        val s = state("USDT" to "100")
        assertEquals(adapter.execute(p, s, snapshot).positionsAfter, adapter.execute(p, s, snapshot).positionsAfter)
    }
}
