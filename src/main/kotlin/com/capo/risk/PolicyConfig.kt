package com.capo.risk

import com.capo.config.CapoProperties
import com.capo.domain.Regime
import com.capo.domain.Weight
import java.math.BigDecimal

/**
 * Pure, framework-free configuration for the [RiskPolicyEngine]. Constructed from
 * [CapoProperties] at wiring time via [from]; constructed directly in unit tests. Keeping this
 * separate from the Spring-bound properties lets the engine be tested with zero framework.
 *
 * All weights are fractions in [0, 1]. Defaults live in [CapoProperties]; this type only carries
 * resolved values.
 */
data class PolicyConfig(
    /** BEP-20 tokens the agent may hold (includes [stableSymbol]). Off-list weight is forced to 0. */
    val allowlist: Set<String>,
    /** The stablecoin that absorbs all redistributed / clamped weight. */
    val stableSymbol: String,
    val maxPositionWeight: Weight,
    val riskCapRiskOn: Weight,
    val riskCapNeutral: Weight,
    val riskCapRiskOff: Weight,
    val maxDrawdown: BigDecimal,
    val minRebalanceDelta: Weight,
) {
    /** The total non-stable ("risk") exposure cap for a given regime. */
    fun riskCapFor(regime: Regime): Weight = when (regime) {
        Regime.RISK_ON -> riskCapRiskOn
        Regime.NEUTRAL -> riskCapNeutral
        Regime.RISK_OFF -> riskCapRiskOff
    }

    companion object {
        /** Map the Spring-bound [CapoProperties] into the engine's pure config. */
        fun from(props: CapoProperties): PolicyConfig = PolicyConfig(
            allowlist = props.universe.toSet(),
            stableSymbol = props.stableSymbol,
            maxPositionWeight = props.policy.maxPositionWeight,
            riskCapRiskOn = props.policy.riskCapRiskOn,
            riskCapNeutral = props.policy.riskCapNeutral,
            riskCapRiskOff = props.policy.riskCapRiskOff,
            maxDrawdown = props.policy.maxDrawdown,
            minRebalanceDelta = props.policy.minRebalanceDelta,
        )
    }
}
