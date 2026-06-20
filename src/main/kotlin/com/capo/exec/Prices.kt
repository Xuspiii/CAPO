package com.capo.exec

import com.capo.domain.MarketSnapshot
import com.capo.domain.Usd
import java.math.BigDecimal

/** Price of [symbol] in stablecoin terms from a [MarketSnapshot]; throws if a non-stable token is absent. */
fun priceOf(symbol: String, stableSymbol: String, snapshot: MarketSnapshot): Usd {
    if (symbol == stableSymbol) return BigDecimal.ONE
    return snapshot.quotes[symbol]?.priceUsd
        ?: error("no price for '$symbol' in snapshot; cannot value position")
}

/** Like [priceOf] but null (instead of throwing) when a non-stable token is absent, so a caller can degrade. */
fun priceOrNull(symbol: String, stableSymbol: String, snapshot: MarketSnapshot): Usd? =
    if (symbol == stableSymbol) BigDecimal.ONE else snapshot.quotes[symbol]?.priceUsd
