package com.capo.agent.goap

import com.capo.domain.ApprovedAllocation
import com.capo.domain.ExecutionReport
import com.capo.domain.MarketSnapshot
import com.capo.domain.PortfolioState
import com.capo.domain.ProposedAllocation
import com.capo.domain.RebalancePlan
import com.capo.domain.RegimeAssessment
import com.capo.loop.CycleResult
import com.capo.risk.RiskDecision

/**
 * Typed blackboard objects for the Embabel GOAP agent ([CapoRebalanceAgent]).
 *
 * Embabel's planner chains `@Action`s by type: an action's parameter types are its preconditions
 * and its return type is its effect. So each cycle step gets a **distinct** wrapper type, and each
 * wrapper carries forward exactly what later steps need. This keeps every action to a single input
 * type (a clean linear plan: [CycleTrigger] → … → [CycleOutcome]) and avoids two values of the same
 * domain type colliding on the blackboard (e.g. the pre- and post-revaluation [PortfolioState]).
 *
 * These are plain carriers — all real work is delegated to the tested spine via `CycleRunner`.
 */

/** The input that kicks off a cycle. Carries the prior state so the agent stays free of I/O. */
data class CycleTrigger(val previous: PortfolioState)

/** market ingested and holdings marked to market. */
data class IngestedMarket(
    val previous: PortfolioState,
    val revalued: PortfolioState,
    val snapshot: MarketSnapshot,
)

/** regime classified (LLM or rule-based). */
data class ClassifiedMarket(
    val market: IngestedMarket,
    val assessment: RegimeAssessment,
)

/** allocation proposed (honest intent, not yet risk-clamped). */
data class ProposedPlan(
    val classified: ClassifiedMarket,
    val proposed: ProposedAllocation,
)

/** the risk engine's verdict: clamped target or a halt liquidation. */
data class ValidatedAllocation(
    val proposed: ProposedPlan,
    val decision: RiskDecision,
    val target: ApprovedAllocation,
    val isHalt: Boolean,
)

/** concrete swaps to reach the approved target. */
data class PlannedRebalance(
    val validated: ValidatedAllocation,
    val plan: RebalancePlan,
)

/** swaps executed (paper or on-chain). */
data class ExecutedRebalance(
    val planned: PlannedRebalance,
    val report: ExecutionReport,
)

/** the goal output: the full cycle result (assembled, not yet persisted). */
data class CycleOutcome(val result: CycleResult)
