package com.capo.data.cmc

import com.capo.domain.MarketSnapshot

/** Source of one cycle's market reading. */
interface CmcClient {
    fun fetchSnapshot(universe: List<String>, stableSymbol: String): MarketSnapshot
}
