package com.capo.agent.goap

import com.capo.loop.CycleResult
import com.capo.loop.CycleRunner
import com.embabel.agent.api.annotation.AchievesGoal
import com.embabel.agent.api.annotation.Action
import com.embabel.agent.api.annotation.Agent
import com.embabel.agent.api.annotation.Condition
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty

/**
 * Embabel **GOAP showcase** for the CAPO rebalance cycle. This is an *alternative*
 * driver to the plain [CycleRunner.runCycle]: instead of hand-composing the steps, it exposes each
 * cycle step as an `@Action` and lets Embabel's planner chain them by type
 * ([CycleTrigger] → [IngestedMarket] → … → [CycleOutcome]).
 *
 * **No logic is duplicated.** Every action delegates to the same tested spine components via
 * [CycleRunner]'s step methods, so the planner-driven path and the plain path are guaranteed to
 * produce identical results (asserted by `GoapAgentTest`). The invariant still holds
 * structurally: [validateAndClampAllocation] returns the engine's sealed [com.capo.risk.RiskDecision]
 * verdict, and only [ValidatedAllocation.target] (clamped target or halt liquidation) flows onward —
 * execution can never see a raw LLM proposal.
 *
 * Opt-in via `capo.embabel-goap=true` so the default path stays framework-light and the existing
 * tests are unaffected. Trigger a run with `--run-goap` (see `GoapCycleRunner`).
 */
@Agent(
    description = "Maintain a portfolio aligned with the current market regime, within risk policy: " +
        "ingest market data, classify regime, propose an allocation, validate it against the " +
        "deterministic risk engine, compute and execute the rebalance, and record the cycle.",
)
@ConditionalOnProperty(name = ["capo.embabel-goap"], havingValue = "true")
class CapoRebalanceAgent(private val cycle: CycleRunner) {

    private val log = LoggerFactory.getLogger(javaClass)

    // Actions (one per cycle step; the planner chains them by input/output type).

    @Action(description = "Ingest CMC market data and mark holdings to market")
    fun ingestMarketData(trigger: CycleTrigger): IngestedMarket {
        val snapshot = cycle.fetchSnapshot()
        val revalued = cycle.revalue(trigger.previous, snapshot)
        return IngestedMarket(trigger.previous, revalued, snapshot)
    }

    @Action(description = "Classify the market regime (LLM or rule-based)")
    fun classifyRegime(market: IngestedMarket): ClassifiedMarket {
        val assessment = cycle.classify(market.snapshot)
        return ClassifiedMarket(market, assessment)
    }

    @Action(description = "Propose target weights for the regime (honest intent, not yet clamped)")
    fun proposeAllocation(classified: ClassifiedMarket): ProposedPlan {
        val proposed = cycle.propose(
            classified.market.snapshot,
            classified.assessment.regime,
            classified.market.revalued.currentWeights(),
        )
        return ProposedPlan(classified, proposed)
    }

    @Action(description = "THE gate — validate/clamp via the deterministic risk engine (or halt)")
    fun validateAndClampAllocation(proposed: ProposedPlan): ValidatedAllocation {
        val decision = cycle.evaluate(proposed.proposed, proposed.classified.market.revalued)
        val target = cycle.targetOf(decision)
        val isHalt = decision is com.capo.risk.RiskDecision.Halt
        return ValidatedAllocation(proposed, decision, target, isHalt)
    }

    @Action(description = "Compute the rebalance plan (forced on a halt so liquidation runs)")
    fun computeRebalancePlan(validated: ValidatedAllocation): PlannedRebalance {
        val revalued = validated.proposed.classified.market.revalued
        val plan = cycle.computePlan(validated.target, revalued, validated.isHalt)
        return PlannedRebalance(validated, plan)
    }

    @Action(description = "Execute the swaps (paper or on-chain), unless it's a sub-threshold no-op")
    fun executeRebalance(planned: PlannedRebalance): ExecutedRebalance {
        val revalued = planned.validated.proposed.classified.market.revalued
        val snapshot = planned.validated.proposed.classified.market.snapshot
        val report = cycle.executeOrNoop(planned.plan, revalued, snapshot)
        return ExecutedRebalance(planned, report)
    }

    @Action(description = "Assemble the recorded cycle (persistence is done by the trigger)")
    @AchievesGoal(description = "A rebalance cycle has been run and recorded within risk policy")
    fun recordCycle(executed: ExecutedRebalance): CycleOutcome {
        val planned = executed.planned
        val validated = planned.validated
        val classified = validated.proposed.classified
        val newState = cycle.nextState(
            classified.market.previous,
            classified.market.snapshot,
            classified.assessment,
            executed.report,
            validated.isHalt,
        )
        val result = CycleResult(
            state = newState,
            decision = validated.decision,
            assessment = classified.assessment,
            plan = planned.plan,
            report = executed.report,
        )
        log.info(
            "GOAP cycle planned by Embabel: regime={} halted={} legs={} nav={}",
            result.assessment.regime,
            result.state.halted,
            result.plan.legs.size,
            result.state.navUsd.toPlainString(),
        )
        return CycleOutcome(result)
    }

    // Conditions.
    // Exposed as Embabel @Conditions for world-state observability and to model the decision
    // points. Parameters are nullable so the planner can evaluate them before the producing action
    // has run (absent input ⇒ false). In a richer graph these would gate branches (e.g. a dedicated
    // halt path); here the halt/threshold semantics are already enforced deterministically inside
    // the delegated steps, so they serve as the documented, queryable condition surface.

    @Condition(name = "circuitBreakerTripped")
    fun circuitBreakerTripped(validated: ValidatedAllocation?): Boolean = validated?.isHalt == true

    @Condition(name = "rebalanceThresholdMet")
    fun rebalanceThresholdMet(planned: PlannedRebalance?): Boolean = planned?.plan?.isNoOp == false

    @Condition(name = "regimeChanged")
    fun regimeChanged(classified: ClassifiedMarket?): Boolean {
        val c = classified ?: return false
        val previousRegime = c.market.previous.lastRegime ?: return true // first cycle: treat as changed
        return c.assessment.regime != previousRegime
    }
}
