package com.capo.exec

import com.capo.config.ExecutionProperties
import com.capo.domain.ExecutionReport
import com.capo.domain.MarketSnapshot
import com.capo.domain.PortfolioState
import com.capo.domain.RebalanceLeg
import com.capo.domain.RebalancePlan
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * Superseded — not wired. This adapter assumed a hosted REST endpoint that signs swaps from API
 * credentials; in practice the `twak` CLI signs and broadcasts locally with the wallet password, so
 * `TWAK_MAINNET` wires [TwakCliExecutionAdapter] instead. Kept only so its tests document the original
 * assumption.
 *
 * The real-money **per-swap hard cap** ([ExecutionProperties.maxSwapNotional]), credential validation,
 * and HMAC-SHA256 request signing ([TwakRequestSigner]) are implemented; the swap REST send itself is
 * not wired and [execute] throws.
 *
 * @see TwakRequestSigner
 */
class TwakMainnetExecutionAdapter(
    private val execution: ExecutionProperties,
) : ExecutionPort {

    override val isPaper: Boolean = false

    override fun execute(plan: RebalancePlan, state: PortfolioState, snapshot: MarketSnapshot): ExecutionReport {
        val twak = execution.twak
        require(!twak.accessId.isNullOrBlank() && !twak.hmacSecret.isNullOrBlank()) {
            "TWAK credentials missing: set TWAK_ACCESS_ID and TWAK_HMAC_SECRET before using TWAK_MAINNET mode."
        }

        // Real-money safety net: clamp every leg to the per-swap ceiling, regardless of what the
        // engine/LLM proposed. Belt-and-suspenders below the deterministic risk engine.
        val cappedLegs = capLegs(plan.legs)

        val signer = TwakRequestSigner(twak.accessId, twak.hmacSecret)
        // Demonstrates the signed-request shape; sending is not wired.
        @Suppress("UNUSED_VARIABLE")
        val exampleHeaders = signer.headers(
            method = "POST",
            path = "/v1/swap",
            sortedQuery = "",
            nonce = UUID.randomUUID().toString(),
            date = ZonedDateTime.now(ZoneOffset.UTC).format(DateTimeFormatter.RFC_1123_DATE_TIME),
        )

        throw NotImplementedError(
            "TWAK mainnet swap REST flow not wired (${cappedLegs.size} capped leg(s) ready). " +
                "Use the CLI-backed TwakCliExecutionAdapter (TWAK_MAINNET) or ExecutionMode.PAPER instead.",
        )
    }

    /**
     * Clamp each leg's notional to the configured per-swap ceiling, annotating the reason. The
     * real-money safety net (internal so it is unit-tested independently of the unfinished REST send).
     */
    internal fun capLegs(legs: List<RebalanceLeg>): List<RebalanceLeg> {
        val cap = execution.maxSwapNotional
        return legs.map { leg ->
            if (leg.notionalUsd > cap) {
                leg.copy(
                    notionalUsd = cap,
                    reason = "${leg.reason} [capped to $cap per-swap real-money safety limit]",
                )
            } else {
                leg
            }
        }
    }
}
