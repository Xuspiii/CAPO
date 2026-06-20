package com.capo.agent

import com.capo.domain.MarketSnapshot
import com.capo.domain.ProposedAllocation
import com.capo.domain.Regime
import com.capo.domain.RegimeAssessment
import com.capo.domain.Weight
import java.time.Instant

/**
 * The two "judgment" steps of the cycle, abstracted so the loop is independent of *how* judgment is
 * produced. The rule-based implementations below are both the offline test path and the fallback
 * that keeps a coherent agent if the LLM is unavailable.
 */
interface RegimeClassifier {
    fun classify(snapshot: MarketSnapshot): RegimeAssessment
}

interface AllocationProposer {
    fun propose(snapshot: MarketSnapshot, regime: Regime, currentWeights: Map<String, Weight>): ProposedAllocation
}

/**
 * Deterministic regime from the Fear & Greed Index: ≥60 greed → RISK_ON, ≤40 fear → RISK_OFF,
 * otherwise NEUTRAL. Missing data defaults to NEUTRAL. Intentionally simple — it is the safety
 * fallback, not the headline classifier.
 */
class RuleBasedRegimeClassifier : RegimeClassifier {
    override fun classify(snapshot: MarketSnapshot): RegimeAssessment {
        val fg = snapshot.fearGreed
        val regime = when {
            fg == null -> Regime.NEUTRAL
            fg >= 60 -> Regime.RISK_ON
            fg <= 40 -> Regime.RISK_OFF
            else -> Regime.NEUTRAL
        }
        return RegimeAssessment(regime, "rule-based: Fear&Greed=${fg ?: "n/a"} → $regime", snapshot.asOf)
    }
}

/**
 * Fixed per-regime risk budget, split equally across the risk tokens, remainder to the stable.
 * Deliberately proposes above the engine's caps so the deterministic risk engine still does the
 * governing (the proposal is honest intent; the engine disposes).
 */
class FixedWeightAllocationProposer(
    universe: List<String>,
    private val stableSymbol: String,
    private val riskBudgetRiskOn: Weight = java.math.BigDecimal("0.90"),
    private val riskBudgetNeutral: Weight = java.math.BigDecimal("0.50"),
    private val riskBudgetRiskOff: Weight = java.math.BigDecimal("0.10"),
) : AllocationProposer {

    private val riskTokens: List<String> = universe.filter { it != stableSymbol }

    override fun propose(
        snapshot: MarketSnapshot,
        regime: Regime,
        currentWeights: Map<String, Weight>,
    ): ProposedAllocation {
        val budget = when (regime) {
            Regime.RISK_ON -> riskBudgetRiskOn
            Regime.NEUTRAL -> riskBudgetNeutral
            Regime.RISK_OFF -> riskBudgetRiskOff
        }
        val weights = LinkedHashMap<String, Weight>()
        if (riskTokens.isNotEmpty()) {
            val per = budget.divide(java.math.BigDecimal(riskTokens.size), com.capo.domain.MONEY_MC)
            riskTokens.forEach { weights[it] = per }
        }
        val riskSum = weights.values.fold(java.math.BigDecimal.ZERO) { a, b -> a + b }
        weights[stableSymbol] = (java.math.BigDecimal.ONE - riskSum)
        return ProposedAllocation(weights, "rule-based fixed weights for $regime", regime)
    }
}
