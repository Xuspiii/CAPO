package com.capo.risk

import com.capo.domain.ApprovedAllocation
import java.math.BigDecimal

/**
 * The result of [RiskPolicyEngine.evaluate]. A **sealed** type on purpose: the caller (and the
 * Embabel `ComputeRebalancePlan` action) must handle [Halt] vs [Approved] exhaustively at compile
 * time. This is how the invariant — "the pipeline can never reach execution without
 * passing validation" — is made structurally impossible to skip rather than a convention.
 */
sealed interface RiskDecision {

    /** The proposal passed (possibly clamped). Carries the audit trail in [ApprovedAllocation.clampNotes]. */
    data class Approved(val allocation: ApprovedAllocation) : RiskDecision

    /**
     * The drawdown circuit breaker tripped (the most important rule). The agent
     * must liquidate all risk assets to the stablecoin ([liquidationTarget]) and HALT. The halt
     * latches into [com.capo.domain.PortfolioState.halted]; there is **no auto-resume** — only a
     * manual reset clears it.
     */
    data class Halt(
        val reason: HaltReason,
        val liquidationTarget: ApprovedAllocation,
        val drawdownAtHalt: BigDecimal,
    ) : RiskDecision
}

enum class HaltReason { DRAWDOWN_BREAKER }
