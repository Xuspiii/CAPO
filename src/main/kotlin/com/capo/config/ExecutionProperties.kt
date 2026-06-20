package com.capo.config

import java.math.BigDecimal

/** Execution backend, selected by `capo.execution.mode`; the matching [com.capo.exec.ExecutionPort] is wired in `ExecutionConfig`. */
enum class ExecutionMode {
    /** Deterministic simulated fills, no chain (default). */
    PAPER,

    /** Real spot swaps via TWAK on BSC mainnet with real funds; guarded by [ExecutionProperties.maxSwapNotional]. */
    TWAK_MAINNET,
}

data class ExecutionProperties(
    val mode: ExecutionMode = ExecutionMode.PAPER,
    /** Hard per-swap ceiling (stablecoin units ≈ USD), enforced in the adapter independent of the risk engine. */
    val maxSwapNotional: BigDecimal = BigDecimal("5"),
    val twak: TwakProperties = TwakProperties(),
)

/**
 * TWAK config. The `twak` CLI signs + broadcasts swaps locally with the non-custodial HD wallet
 * unlocked by [walletPassword]; [accessId]/[hmacSecret] only authenticate the CLI (they don't sign).
 * Secrets come from env vars, never committed.
 */
data class TwakProperties(
    val baseUrl: String = "https://tws.trustwallet.com",
    val accessId: String? = null,
    val hmacSecret: String? = null,
    val walletPassword: String? = null,
    val chain: String = "bsc",
    val walletAddress: String? = null,
    /** Symbol → BEP-20 contract for tokens twak can't resolve by symbol (e.g. CAKE/LINK on BSC). Case-insensitive. */
    val tokenContracts: Map<String, String> = emptyMap(),
    /** Slippage guardrail as a percent (1.0 = 1%), passed as `<slippageFlag> <value>`; ≤ 0 omits it. */
    val maxSlippagePct: BigDecimal = BigDecimal("1.0"),
    val slippageFlag: String = "--slippage",
)
