package com.capo.data.cmc

import com.capo.domain.MarketSnapshot
import com.capo.domain.TokenQuote
import java.math.BigDecimal
import java.time.Instant

/** Deterministic [CmcClient] backed by an in-memory [MarketSnapshot] for offline/paper runs. */
class FixtureCmcClient(private val snapshot: MarketSnapshot) : CmcClient {

    override fun fetchSnapshot(universe: List<String>, stableSymbol: String): MarketSnapshot = snapshot

    companion object {
        /** A neutral fixture: a few priced tokens, stable at $1, mid Fear & Greed. */
        fun default(asOf: Instant = Instant.EPOCH): FixtureCmcClient {
            val quotes = mapOf(
                // Current in-scope universe (application.yaml): ETH, CAKE, LINK, TWT + USDC stable.
                "ETH" to TokenQuote("ETH", BigDecimal("3200.00"), pctChange24h = BigDecimal("-0.5"), rsi = BigDecimal("48")),
                "CAKE" to TokenQuote("CAKE", BigDecimal("2.50"), pctChange24h = BigDecimal("2.1"), rsi = BigDecimal("60")),
                "LINK" to TokenQuote("LINK", BigDecimal("18.00"), pctChange24h = BigDecimal("1.2"), rsi = BigDecimal("53")),
                "TWT" to TokenQuote("TWT", BigDecimal("1.20"), pctChange24h = BigDecimal("0.9"), rsi = BigDecimal("50")),
                "USDC" to TokenQuote("USDC", BigDecimal("1.00")),
                // Kept so tests that exercise other universes (WBNB/BTCB/USDT) still resolve prices.
                "WBNB" to TokenQuote("WBNB", BigDecimal("600.00"), pctChange24h = BigDecimal("1.5"), rsi = BigDecimal("55")),
                "BTCB" to TokenQuote("BTCB", BigDecimal("65000.00"), pctChange24h = BigDecimal("0.8"), rsi = BigDecimal("52")),
                "USDT" to TokenQuote("USDT", BigDecimal("1.00")),
            )
            return FixtureCmcClient(
                MarketSnapshot(
                    asOf = asOf,
                    fearGreed = 50,
                    btcDominance = BigDecimal("54.0"),
                    altcoinSeasonIndex = 45,
                    trendingNarratives = listOf("AI", "RWA"),
                    quotes = quotes,
                ),
            )
        }
    }
}
