package com.capo.risk

import com.capo.domain.ApprovedAllocation
import com.capo.domain.ONE_WEIGHT
import com.capo.domain.PortfolioState
import com.capo.domain.ProposedAllocation
import com.capo.domain.Regime
import com.capo.domain.Weight
import com.capo.domain.MONEY_MC
import com.capo.domain.toWeightScale
import java.math.BigDecimal

/**
 * Deterministic risk-policy engine: clamps an LLM [ProposedAllocation] to policy, or returns a
 * [RiskDecision.Halt]. Pure Kotlin (no LLM/network) — the trust layer the LLM cannot bypass.
 */
class RiskPolicyEngine(private val config: PolicyConfig) {

    fun evaluate(proposed: ProposedAllocation, state: PortfolioState): RiskDecision {
        // Rule 0: drawdown breaker — first, so we never clamp a portfolio about to be liquidated.
        val drawdown = state.currentDrawdown()
        if (state.halted || drawdown >= config.maxDrawdown) {
            val note = if (state.halted) {
                "Drawdown breaker: portfolio already HALTED (manual reset required); holding all in ${config.stableSymbol}."
            } else {
                "Drawdown breaker: drawdown ${drawdown.toPlainString()} ≥ maxDrawdown " +
                    "${config.maxDrawdown.toPlainString()} — liquidating all risk to ${config.stableSymbol} and HALTING."
            }
            val liquidation = ApprovedAllocation(
                weights = mapOf(config.stableSymbol to ONE_WEIGHT),
                regime = proposed.regime,
                clampNotes = listOf(note),
            )
            return RiskDecision.Halt(HaltReason.DRAWDOWN_BREAKER, liquidation, drawdown)
        }

        val notes = mutableListOf<String>()

        // Stable is the derived remainder (1 − Σ risk), recomputed at the end.
        val risk = LinkedHashMap<String, Weight>()
        for ((symbol, rawWeight) in proposed.weights) {
            if (symbol == config.stableSymbol) continue
            val weight = rawWeight.toWeightScale()
            // Rule 1: allowlist.
            if (symbol !in config.allowlist) {
                if (weight.signum() > 0) {
                    notes += "Allowlist: '$symbol' not on allowlist; weight ${weight.toPlainString()} → 0 (to ${config.stableSymbol})."
                }
                continue
            }
            risk[symbol] = weight
        }

        // Rule 2: per-position cap.
        for ((symbol, weight) in risk) {
            if (weight > config.maxPositionWeight) {
                notes += "Per-position cap: '$symbol' ${weight.toPlainString()} > ${config.maxPositionWeight.toPlainString()}; " +
                    "clamped to ${config.maxPositionWeight.toPlainString()} (excess to ${config.stableSymbol})."
                risk[symbol] = config.maxPositionWeight.toWeightScale()
            }
        }

        // Rule 3: regime exposure cap.
        val riskSum = risk.values.sumWeights()
        val regimeCap = config.riskCapFor(proposed.regime)
        if (riskSum > regimeCap) {
            val factor = regimeCap.divide(riskSum, MONEY_MC)
            notes += "Regime cap (${proposed.regime}): risk exposure ${riskSum.toPlainString()} > ${regimeCap.toPlainString()}; " +
                "scaling risk weights ×${factor.toWeightScale().toPlainString()} (remainder to ${config.stableSymbol})."
            for ((symbol, weight) in risk) {
                risk[symbol] = weight.multiply(factor, MONEY_MC).toWeightScale()
            }
        }

        // Stable absorbs the remainder so the total is exactly 1.0.
        val finalRisk = risk.mapValues { it.value.toWeightScale() }.filterValues { it.signum() > 0 }
        val finalRiskSum = finalRisk.values.sumWeights()
        val stableWeight = (ONE_WEIGHT - finalRiskSum).toWeightScale()

        val weights = LinkedHashMap<String, Weight>(finalRisk)
        weights[config.stableSymbol] = stableWeight

        return RiskDecision.Approved(ApprovedAllocation(weights, proposed.regime, notes))
    }

    private fun Collection<Weight>.sumWeights(): Weight =
        fold(BigDecimal.ZERO) { acc, w -> acc + w }.toWeightScale()
}
