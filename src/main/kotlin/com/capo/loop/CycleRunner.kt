package com.capo.loop

import com.capo.agent.AllocationProposer
import com.capo.agent.RegimeClassifier
import com.capo.data.cmc.CmcClient
import com.capo.domain.ApprovedAllocation
import com.capo.domain.ExecutionReport
import com.capo.domain.MONEY_MC
import com.capo.domain.MarketSnapshot
import com.capo.domain.Position
import com.capo.domain.PortfolioState
import com.capo.domain.ProposedAllocation
import com.capo.domain.RebalancePlan
import com.capo.domain.Regime
import com.capo.domain.RegimeAssessment
import com.capo.domain.Usd
import com.capo.domain.Weight
import com.capo.domain.toMoneyScale
import com.capo.exec.ExecutionPort
import com.capo.exec.priceOrNull
import com.capo.rebalance.RebalancePlanner
import com.capo.risk.PolicyConfig
import com.capo.risk.RiskDecision
import com.capo.risk.RiskPolicyEngine
import com.capo.state.PortfolioStateStore
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.Instant

/** Everything one rebalance cycle produced — the new state plus the artifacts for logging. */
data class CycleResult(
    val state: PortfolioState,
    val decision: RiskDecision,
    val assessment: RegimeAssessment,
    val plan: RebalancePlan,
    val report: ExecutionReport,
)

/** Plain-Kotlin orchestrator for one rebalance cycle: ingest → mark-to-market → classify → propose → validate → plan → execute → next state. */
class CycleRunner(
    private val cmc: CmcClient,
    private val classifier: RegimeClassifier,
    private val proposer: AllocationProposer,
    private val engine: RiskPolicyEngine,
    private val planner: RebalancePlanner,
    private val executor: ExecutionPort,
    private val config: PolicyConfig,
    private val universe: List<String>,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** Initial all-stable portfolio (cycle 0) to seed the first run. */
    fun bootstrap(initialStableUsd: Usd, asOf: Instant = Instant.EPOCH): PortfolioState {
        val seed = initialStableUsd.toMoneyScale()
        return PortfolioState(
            cycle = 0,
            asOf = asOf,
            navUsd = seed,
            peakNavUsd = seed,
            positions = listOf(Position(config.stableSymbol, seed, seed)),
            stableSymbol = config.stableSymbol,
        )
    }

    /** Real on-chain holdings to seed cycle 0 from the actual wallet; null if the backend has no chain. */
    fun chainHoldings(): List<Position>? = executor.chainHoldings(universe, config.stableSymbol)

    /** Seed cycle 0 from real on-chain [positions] (quantities); NAV/peak start at 0 and the cycle revalues to market. */
    fun bootstrapFrom(positions: List<Position>, asOf: Instant = Instant.EPOCH): PortfolioState =
        PortfolioState(
            cycle = 0,
            asOf = asOf,
            navUsd = BigDecimal.ZERO,
            peakNavUsd = BigDecimal.ZERO,
            positions = positions,
            stableSymbol = config.stableSymbol,
        )

    fun runCycle(prev: PortfolioState): CycleResult {
        val snapshot = fetchSnapshot()

        // Mark holdings to market at this cycle's prices, so NAV (and thus drawdown) reflects moves.
        val revalued = revalue(prev, snapshot)

        val assessment = classify(snapshot)
        val proposed = propose(snapshot, assessment.regime, revalued.currentWeights())

        // THE gate: the engine clamps or halts. Plan/execute can only see the result of this.
        val decision = evaluate(proposed, revalued)
        val isHalt = decision is RiskDecision.Halt
        val target = targetOf(decision)

        val plan = computePlan(target, revalued, isHalt)
        val report = executeOrNoop(plan, revalued, snapshot)
        val newState = nextState(prev, snapshot, assessment, report, isHalt)

        return CycleResult(newState, decision, assessment, plan, report)
    }

    // Cycle steps, also driven individually by the Embabel GOAP agent.

    /** ingest one cycle's market reading. */
    fun fetchSnapshot(): MarketSnapshot = cmc.fetchSnapshot(universe, config.stableSymbol)

    /** classify the regime (LLM or rule-based, per `capo.brain`). */
    fun classify(snapshot: MarketSnapshot): RegimeAssessment = classifier.classify(snapshot)

    /** propose target weights (honest intent; the engine still disposes). */
    fun propose(snapshot: MarketSnapshot, regime: Regime, currentWeights: Map<String, Weight>): ProposedAllocation =
        proposer.propose(snapshot, regime, currentWeights)

    /** THE gate. The engine clamps or halts; downstream sees only its result. */
    fun evaluate(proposed: ProposedAllocation, revalued: PortfolioState): RiskDecision =
        engine.evaluate(proposed, revalued)

    /** The approved target to act on, whether clamped or a halt liquidation. */
    fun targetOf(decision: RiskDecision): ApprovedAllocation = when (decision) {
        is RiskDecision.Approved -> decision.allocation
        is RiskDecision.Halt -> decision.liquidationTarget
    }

    /** compute the rebalance plan (forced on a halt so liquidation always runs). */
    fun computePlan(target: ApprovedAllocation, revalued: PortfolioState, isHalt: Boolean): RebalancePlan =
        planner.plan(target, revalued, forceExecute = isHalt)

    /** execute, unless the plan is a sub-threshold no-op. */
    fun executeOrNoop(plan: RebalancePlan, revalued: PortfolioState, snapshot: MarketSnapshot): ExecutionReport =
        if (plan.isNoOp) {
            ExecutionReport(revalued.cycle, emptyList(), revalued.currentWeights(), revalued.positions, executor.isPaper)
        } else {
            executor.execute(plan, revalued, snapshot)
        }

    /** assemble the next persisted state; the breaker latch never resumes. */
    fun nextState(
        prev: PortfolioState,
        snapshot: MarketSnapshot,
        assessment: RegimeAssessment,
        report: ExecutionReport,
        isHalt: Boolean,
    ): PortfolioState {
        val newPositions = report.positionsAfter
        val navAfter = newPositions.fold(BigDecimal.ZERO) { acc, position -> acc + position.valueUsd }
        val newPeak = PortfolioStateStore.peakAfter(prev.peakNavUsd, navAfter)
        return PortfolioState(
            cycle = prev.cycle + 1,
            asOf = snapshot.asOf,
            navUsd = navAfter,
            peakNavUsd = newPeak,
            positions = newPositions,
            stableSymbol = config.stableSymbol,
            lastRegime = assessment.regime,
            regimeHistory = (prev.regimeHistory + assessment).takeLast(MAX_REGIME_HISTORY),
            halted = prev.halted || isHalt, // breaker latches; no auto-resume
        )
    }

    /**
     * mark holdings to market so NAV/drawdown reflect price moves. A held
     * token the snapshot can't price (e.g. CMC dropped it, or a chain-bootstrapped holding) keeps its
     * last value with a warning instead of aborting the whole cycle and latching the real-money lock.
     */
    fun revalue(prev: PortfolioState, snapshot: MarketSnapshot): PortfolioState {
        val positions = prev.positions.map { position ->
            val price = priceOrNull(position.symbol, config.stableSymbol, snapshot)
            if (price == null) {
                log.warn("No price for '{}' in snapshot — carrying forward last value {}.", position.symbol, position.valueUsd)
                position
            } else {
                Position(position.symbol, position.qty, position.qty.multiply(price, MONEY_MC).toMoneyScale())
            }
        }
        val nav = positions.fold(BigDecimal.ZERO) { acc, position -> acc + position.valueUsd }
        return prev.copy(positions = positions, navUsd = nav) // peak updated after execution
    }

    private companion object {
        const val MAX_REGIME_HISTORY = 50
    }
}
