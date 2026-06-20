package com.capo.rebalance

import com.capo.domain.ApprovedAllocation
import com.capo.domain.MONEY_MC
import com.capo.domain.PortfolioState
import com.capo.domain.RebalanceLeg
import com.capo.domain.RebalancePlan
import com.capo.domain.Usd
import com.capo.domain.Weight
import com.capo.domain.toMoneyScale
import com.capo.risk.PolicyConfig
import java.math.BigDecimal

/**
 * Deterministic computation of the swaps needed to move the portfolio from its current weights to
 * an approved target. This is where the **min-rebalance threshold**
 * lives — the one rule the engine deliberately leaves out, because it compares the target
 * against *current* weights rather than acting on the allocation alone.
 *
 * Anti-churn: a token leg is emitted only when its absolute weight deviation exceeds
 * [PolicyConfig.minRebalanceDelta]. If no token clears the bar, the plan is a no-op. All legs are
 * routed through the stablecoin (sell risk → stable, buy risk ← stable), so the stable position is
 * the residual and never gets its own leg.
 *
 * On a drawdown halt, the caller passes the all-stable liquidation target with [forceExecute] =
 * true: liquidation must happen regardless of the threshold.
 */
class RebalancePlanner(private val config: PolicyConfig) {

    fun plan(target: ApprovedAllocation, state: PortfolioState, forceExecute: Boolean = false): RebalancePlan {
        val nav: Usd = state.navUsd
        val current = state.currentWeights()
        val symbols = (target.weights.keys + current.keys).filter { it != config.stableSymbol }.toSortedSet()

        val legs = mutableListOf<RebalanceLeg>()
        for (symbol in symbols) {
            val targetWeight = target.weights[symbol] ?: BigDecimal.ZERO
            val currentWeight = current[symbol] ?: BigDecimal.ZERO
            val deviation: Weight = targetWeight - currentWeight
            val absoluteDeviation = deviation.abs()
            if (!forceExecute && absoluteDeviation <= config.minRebalanceDelta) continue // below anti-churn threshold
            if (absoluteDeviation.signum() == 0) continue
            val notional = absoluteDeviation.multiply(nav, MONEY_MC).toMoneyScale()
            legs += if (deviation.signum() > 0) {
                RebalanceLeg(config.stableSymbol, symbol, notional, "buy $symbol to reach target ${targetWeight.toPlainString()}")
            } else {
                RebalanceLeg(symbol, config.stableSymbol, notional, "sell $symbol to reach target ${targetWeight.toPlainString()}")
            }
        }

        return RebalancePlan(legs = legs, targetWeights = target.weights, isNoOp = legs.isEmpty())
    }
}
