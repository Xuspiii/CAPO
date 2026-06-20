package com.capo.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.math.BigDecimal

/**
 * Root configuration for CAPO, bound from the `capo:` block in `application.yaml`.
 *
 * Constructor-bound (Spring Boot 3 binds Kotlin data classes via their primary constructor;
 * the defaults below double as the in-code source of truth if a property is absent).
 *
 * Everything under [policy] is a **tunable** default — not investment advice; change it in config,
 * not in code.
 */
@ConfigurationProperties(prefix = "capo")
data class CapoProperties(
    /** ERC-8004 agent identity, captured once from `scripts/register_identity.py`. */
    val agentId: String? = null,
    /** Rebalance cadence; default daily (configurable). */
    val cadence: String = "daily",
    /**
     * Which judgment brain to use: `rule-based` (deterministic, offline, the default fallback) or
     * `llm` (Embabel + Claude). `llm` requires an `ANTHROPIC_API_KEY`.
     */
    val brain: String = "rule-based",
    /**
     * Sampling temperature for the LLM judgment calls. Low (≈0) → reproducible, conservative
     * decisions. Only used when [brain] = `llm`.
     */
    val llmTemperature: Double = 0.0,
    /** Stablecoin symbol that absorbs all redistributed / clamped weight. */
    val stableSymbol: String = "USDT",
    /**
     * Curated BEP-20 allowlist / universe (the risk tokens **plus** the stable). The risk
     * engine treats this as the allowlist: any proposed token not in here is forced to 0.
     */
    val universe: List<String> = emptyList(),
    /** Deterministic risk-policy parameters. */
    val policy: PolicyProperties = PolicyProperties(),
    /** Execution backend selection + real-money guards (see [ExecutionProperties]). */
    val execution: ExecutionProperties = ExecutionProperties(),
    /** CoinMarketCap data source (REST + MCP). Blank key → offline fixture. */
    val cmc: CmcProperties = CmcProperties(),
    /** Starting NAV (stablecoin units) used to seed the portfolio on the very first run. */
    val initialNavUsd: BigDecimal = BigDecimal("1000"),
    /** When true, an on-startup runner executes exactly one rebalance cycle then exits. */
    val runOnce: Boolean = false,
    /**
     * When true, registers the Embabel GOAP `@Agent` (`CapoRebalanceAgent`) so the rebalance cycle
     * can be driven by Embabel's planner (`--run-goap`) instead of the plain `CycleRunner`. Off by
     * default: the planner showcase is opt-in and the default path stays framework-light.
     */
    val embabelGoap: Boolean = false,
    /** Scheduled (autonomous) trigger settings. */
    val scheduled: ScheduledProperties = ScheduledProperties(),
)

/** Settings for the optional scheduled (autonomous) rebalance trigger. */
data class ScheduledProperties(
    /** When true, a cron-driven trigger runs the cycle on [cron]. Off by default. */
    val enabled: Boolean = false,
    /** Spring cron expression; default daily at midnight. */
    val cron: String = "0 0 0 * * *",
)

/**
 * Risk-policy parameters. Mapped into the engine's pure [com.capo.risk.PolicyConfig] so the engine
 * itself stays framework-free and unit-testable. Weights are fractions in [0, 1].
 */
data class PolicyProperties(
    /** Max weight for any single non-stable asset (default 25%). */
    val maxPositionWeight: BigDecimal = BigDecimal("0.25"),
    /** Max total non-stable ("risk") exposure when regime is risk-on (default 80%). */
    val riskCapRiskOn: BigDecimal = BigDecimal("0.80"),
    /** Max total risk exposure when regime is neutral (default 50%). */
    val riskCapNeutral: BigDecimal = BigDecimal("0.50"),
    /** Max total risk exposure when regime is risk-off (default 20%). */
    val riskCapRiskOff: BigDecimal = BigDecimal("0.20"),
    /**
     * Drawdown that trips the circuit breaker → liquidate all risk to stable + HALT
     * (default 15%). The single most important rule.
     */
    val maxDrawdown: BigDecimal = BigDecimal("0.15"),
    /** Minimum per-token absolute weight deviation required to emit a swap (anti-churn, default 5%). */
    val minRebalanceDelta: BigDecimal = BigDecimal("0.05"),
)
