package com.capo.agent

import com.capo.domain.MarketSnapshot
import com.capo.domain.Regime
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Direct tests for the rule-based brain (the default + fallback path). */
class BrainTest {

    private fun snapshot(fearGreed: Int?) = MarketSnapshot(asOf = Instant.EPOCH, fearGreed = fearGreed)

    // ── RuleBasedRegimeClassifier ───────────────────────────────────────────────────────────
    private val classifier = RuleBasedRegimeClassifier()

    @Test fun `greed at or above 60 is risk-on`() {
        assertEquals(Regime.RISK_ON, classifier.classify(snapshot(60)).regime)
        assertEquals(Regime.RISK_ON, classifier.classify(snapshot(85)).regime)
    }

    @Test fun `fear at or below 40 is risk-off`() {
        assertEquals(Regime.RISK_OFF, classifier.classify(snapshot(40)).regime)
        assertEquals(Regime.RISK_OFF, classifier.classify(snapshot(10)).regime)
    }

    @Test fun `mid range is neutral`() {
        assertEquals(Regime.NEUTRAL, classifier.classify(snapshot(50)).regime)
    }

    @Test fun `missing fear and greed defaults to neutral`() {
        assertEquals(Regime.NEUTRAL, classifier.classify(snapshot(null)).regime)
    }

    // ── FixedWeightAllocationProposer ───────────────────────────────────────────────────────
    private val universe = listOf("WBNB", "BTCB", "ETH", "CAKE", "USDT")
    private val proposer = FixedWeightAllocationProposer(universe, "USDT")

    private fun sum(weights: Map<String, BigDecimal>) = weights.values.fold(BigDecimal.ZERO) { a, b -> a + b }

    @Test fun `risk-on splits 0_90 budget across risk tokens, rest stable, sums to one`() {
        val p = proposer.propose(snapshot(70), Regime.RISK_ON, emptyMap())
        assertEquals(0, BigDecimal("0.225").compareTo(p.weights["WBNB"]))  // 0.90 / 4 risk tokens
        assertEquals(0, BigDecimal("0.10").compareTo(p.weights["USDT"]))
        assertEquals(0, BigDecimal.ONE.compareTo(sum(p.weights)))
    }

    @Test fun `neutral and risk-off use smaller risk budgets`() {
        assertEquals(0, BigDecimal("0.50").compareTo(proposer.propose(snapshot(50), Regime.NEUTRAL, emptyMap()).weights["USDT"]))
        assertEquals(0, BigDecimal("0.90").compareTo(proposer.propose(snapshot(20), Regime.RISK_OFF, emptyMap()).weights["USDT"]))
    }

    @Test fun `universe with only the stable proposes all stable`() {
        val p = FixedWeightAllocationProposer(listOf("USDT"), "USDT").propose(snapshot(70), Regime.RISK_ON, emptyMap())
        assertEquals(0, BigDecimal.ONE.compareTo(p.weights["USDT"]))
        assertTrue(p.weights.size == 1)
    }
}
