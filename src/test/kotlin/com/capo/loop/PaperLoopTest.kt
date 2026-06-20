package com.capo.loop

import com.capo.agent.FixedWeightAllocationProposer
import com.capo.agent.RuleBasedRegimeClassifier
import com.capo.data.cmc.FixtureCmcClient
import com.capo.domain.MarketSnapshot
import com.capo.domain.Position
import com.capo.domain.PortfolioState
import com.capo.domain.TokenQuote
import com.capo.exec.PaperExecutionAdapter
import com.capo.rebalance.RebalancePlanner
import com.capo.risk.PolicyConfig
import com.capo.risk.RiskDecision
import com.capo.risk.RiskPolicyEngine
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The whole rebalance loop runs deterministically
 * from fixtures with the paper adapter — no network, no LLM — and the drawdown breaker halts and
 * liquidates on a crash, then stays halted.
 */
class PaperLoopTest {

    private val universe = listOf("WBNB", "BTCB", "ETH", "CAKE", "USDT")
    private val config = PolicyConfig(
        allowlist = universe.toSet(),
        stableSymbol = "USDT",
        maxPositionWeight = BigDecimal("0.25"),
        riskCapRiskOn = BigDecimal("0.80"),
        riskCapNeutral = BigDecimal("0.50"),
        riskCapRiskOff = BigDecimal("0.20"),
        maxDrawdown = BigDecimal("0.15"),
        minRebalanceDelta = BigDecimal("0.05"),
    )

    private fun runner(cmc: FixtureCmcClient) = CycleRunner(
        cmc = cmc,
        classifier = RuleBasedRegimeClassifier(),
        proposer = FixedWeightAllocationProposer(universe, "USDT"),
        engine = RiskPolicyEngine(config),
        planner = RebalancePlanner(config),
        executor = PaperExecutionAdapter(),
        config = config,
        universe = universe,
    )

    private fun snapshot(fearGreed: Int, priceMultiplier: String): MarketSnapshot {
        val m = BigDecimal(priceMultiplier)
        fun q(sym: String, base: String) = TokenQuote(sym, BigDecimal(base).multiply(m))
        return MarketSnapshot(
            asOf = Instant.EPOCH,
            fearGreed = fearGreed,
            quotes = mapOf(
                "WBNB" to q("WBNB", "600"),
                "BTCB" to q("BTCB", "65000"),
                "ETH" to q("ETH", "3200"),
                "CAKE" to q("CAKE", "2.5"),
                "USDT" to TokenQuote("USDT", BigDecimal.ONE),
            ),
        )
    }

    @Test
    fun `bootstrap then risk-on cycle allocates within caps and sums to one`() {
        val r = runner(FixtureCmcClient(snapshot(fearGreed = 70, priceMultiplier = "1.0"))) // greed → RISK_ON
        val state0 = r.bootstrap(BigDecimal("1000"))
        val c1 = r.runCycle(state0)

        assertIs<RiskDecision.Approved>(c1.decision)
        // NAV preserved (frictionless paper), within rounding
        assertTrue((c1.state.navUsd - BigDecimal("1000")).abs() < BigDecimal("0.01"))
        // total risk exposure (1 − stable) must respect the RISK_ON cap of 0.80
        val stableWeight = c1.state.currentWeights()["USDT"]!!
        val riskExposure = BigDecimal.ONE - stableWeight
        assertTrue(riskExposure <= BigDecimal("0.8001"), "risk exposure $riskExposure exceeds cap")
        // each risk position respects the per-position cap of 0.25
        c1.state.currentWeights().filterKeys { it != "USDT" }.values.forEach {
            assertTrue(it <= BigDecimal("0.2501"), "position weight $it exceeds per-position cap")
        }
        val sum = c1.state.currentWeights().values.fold(BigDecimal.ZERO) { a, b -> a + b }
        assertEquals(0, BigDecimal.ONE.compareTo(sum))
        assertEquals(1, c1.state.cycle)
    }

    @Test
    fun `revalue carries forward the last value for a held token missing from the snapshot`() {
        val r = runner(FixtureCmcClient(snapshot(50, "1.0")))
        // Hold LINK — a token NOT present in this snapshot's quotes — alongside priced holdings.
        val prev = PortfolioState(
            cycle = 1, asOf = Instant.EPOCH, navUsd = BigDecimal("150"), peakNavUsd = BigDecimal("150"),
            positions = listOf(
                Position("USDT", BigDecimal("100"), BigDecimal("100")),
                Position("LINK", BigDecimal("5"), BigDecimal("50")), // no LINK price in the snapshot
            ),
            stableSymbol = "USDT",
        )
        val revalued = r.revalue(prev, snapshot(50, "1.0")) // must NOT throw

        // LINK keeps its last value (50); NAV = 100 + 50.
        assertEquals(0, revalued.positions.first { it.symbol == "LINK" }.valueUsd.compareTo(BigDecimal("50")))
        assertEquals(0, revalued.navUsd.compareTo(BigDecimal("150")))
    }

    @Test
    fun `price crash trips the drawdown breaker, liquidates to stable, and latches halted`() {
        // Cycle 1: invest under RISK_ON at normal prices.
        val state0 = runner(FixtureCmcClient(snapshot(70, "1.0"))).bootstrap(BigDecimal("1000"))
        val c1 = runner(FixtureCmcClient(snapshot(70, "1.0"))).runCycle(state0)
        assertIs<RiskDecision.Approved>(c1.decision)

        // Cycle 2: prices crash 40% → marked-to-market NAV falls well past the 15% drawdown limit.
        val c2 = runner(FixtureCmcClient(snapshot(20, "0.60"))).runCycle(c1.state)

        assertIs<RiskDecision.Halt>(c2.decision)
        assertTrue(c2.state.halted, "breaker must latch halted")
        // liquidated: essentially everything is now in the stablecoin
        val stableWeight = c2.state.currentWeights()["USDT"]!!
        assertTrue(stableWeight > BigDecimal("0.99"), "expected ~all stable after liquidation, got $stableWeight")

        // Cycle 3: even if prices recover, the halt does not auto-resume.
        val c3 = runner(FixtureCmcClient(snapshot(80, "1.2"))).runCycle(c2.state)
        assertIs<RiskDecision.Halt>(c3.decision)
        assertTrue(c3.state.halted)
    }
}
