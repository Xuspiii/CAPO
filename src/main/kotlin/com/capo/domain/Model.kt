package com.capo.domain

import java.math.BigDecimal
import java.time.Instant

/**
 * CAPO domain model. Plain Kotlin, no framework imports — this is the testable
 * spine. The flow per cycle: [MarketSnapshot] → [RegimeAssessment] → [ProposedAllocation] (LLM)
 * → [ApprovedAllocation] (risk engine) → [RebalancePlan] → [ExecutionReport] → [PortfolioState].
 */

/** Market regime. The LLM classifies into one of these; the engine caps risk exposure per regime. */
enum class Regime { RISK_ON, NEUTRAL, RISK_OFF }

/**
 * Live data for one universe token. Technical-analysis fields are nullable: testnet data is
 * sparse and an absent indicator must not be faked.
 */
data class TokenQuote(
    val symbol: String,
    val priceUsd: Usd,
    val pctChange24h: BigDecimal? = null,
    val rsi: BigDecimal? = null,
    val macd: BigDecimal? = null,
)

/**
 * One cycle's market reading (CMC). Global signals feed regime classification; [quotes] feed
 * allocation sizing and NAV valuation. Optional fields tolerate missing testnet data.
 */
data class MarketSnapshot(
    val asOf: Instant,
    val fearGreed: Int? = null,
    val btcDominance: BigDecimal? = null,
    val altcoinSeasonIndex: Int? = null,
    val funding: BigDecimal? = null,
    val openInterest: BigDecimal? = null,
    /** Compact human-readable derivatives snapshot from CMC MCP (OI, volume, futures/perps). */
    val derivativesSummary: String? = null,
    val trendingNarratives: List<String> = emptyList(),
    val quotes: Map<String, TokenQuote> = emptyMap(),
)

/** LLM regime classification with a short rationale kept for the decision log. */
data class RegimeAssessment(
    val regime: Regime,
    val rationale: String,
    val asOf: Instant,
)

/**
 * LLM allocation proposal: target weights that should sum to 1.0. Already JSON-validated, but
 * **not yet risk-clamped** — the engine may still reject or clamp it.
 */
data class ProposedAllocation(
    val weights: Map<String, Weight>,
    val rationale: String,
    val regime: Regime,
)

/**
 * Engine output: clamped weights that sum to 1.0 with the stablecoin absorbing any remainder.
 * [clampNotes] is the human-readable audit trail of every rule that fired (the trust story).
 */
data class ApprovedAllocation(
    val weights: Map<String, Weight>,
    val regime: Regime,
    val clampNotes: List<String> = emptyList(),
)

/** A single holding. [valueUsd] is the position's stablecoin-denominated value at snapshot time. */
data class Position(
    val symbol: String,
    val qty: BigDecimal,
    val valueUsd: Usd,
)

/**
 * Persisted portfolio state carried across cycles. [peakNavUsd] drives the drawdown breaker;
 * [halted] is a latch the breaker sets and only a manual reset clears (no auto-resume).
 */
data class PortfolioState(
    val cycle: Long,
    val asOf: Instant,
    val navUsd: Usd,
    val peakNavUsd: Usd,
    val positions: List<Position>,
    val stableSymbol: String,
    val lastRegime: Regime? = null,
    val regimeHistory: List<RegimeAssessment> = emptyList(),
    val halted: Boolean = false,
) {
    /** Current weight of each holding (valueUsd / NAV), at the canonical scale. Empty if NAV ≤ 0. */
    fun currentWeights(): Map<String, Weight> {
        if (navUsd.signum() <= 0) return emptyMap()
        return positions.associate { it.symbol to it.valueUsd.divide(navUsd, MONEY_MC).toWeightScale() }
    }

    /** `(peak − NAV) / peak`, floored at 0 (NAV above peak ⇒ no drawdown). 0 if peak ≤ 0. */
    fun currentDrawdown(): BigDecimal {
        if (peakNavUsd.signum() <= 0) return BigDecimal.ZERO
        val dd = (peakNavUsd - navUsd).divide(peakNavUsd, MONEY_MC)
        return if (dd.signum() < 0) BigDecimal.ZERO else dd
    }
}

/** One swap to move [notionalUsd] of value from one symbol to another. [reason] is for the log. */
data class RebalanceLeg(
    val fromSymbol: String,
    val toSymbol: String,
    val notionalUsd: Usd,
    val reason: String,
)

/**
 * The set of swaps to reach [targetWeights]. [isNoOp] is true when every per-token deviation is
 * below the min-rebalance threshold (anti-churn) — execution is skipped.
 */
data class RebalancePlan(
    val legs: List<RebalanceLeg>,
    val targetWeights: Map<String, Weight>,
    val isNoOp: Boolean,
)

/** Result of executing one [RebalanceLeg] (real or simulated). */
data class Fill(
    val leg: RebalanceLeg,
    val executedNotionalUsd: Usd,
    val price: Usd,
    val success: Boolean,
    val txRef: String? = null,
    val error: String? = null,
)

/**
 * Outcome of executing a [RebalancePlan]. [positionsAfter] are the resulting holdings (for paper,
 * computed deterministically from the fills; for a real adapter, re-fetched balances).
 * [paper] distinguishes simulated from on-chain fills.
 */
data class ExecutionReport(
    val cycle: Long,
    val fills: List<Fill>,
    val realizedWeightsAfter: Map<String, Weight>,
    val positionsAfter: List<Position>,
    val paper: Boolean,
)
