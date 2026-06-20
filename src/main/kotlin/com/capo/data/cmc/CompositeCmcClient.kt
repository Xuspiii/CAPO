package com.capo.data.cmc

import com.capo.domain.MarketSnapshot
import org.slf4j.LoggerFactory

/** Hybrid CMC ingest: the reliable REST core plus optional, non-fatal MCP enrichment. */
class CompositeCmcClient(
    private val rest: CmcClient,
    private val mcp: CmcMcpClient,
) : CmcClient {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun fetchSnapshot(universe: List<String>, stableSymbol: String): MarketSnapshot {
        val base = rest.fetchSnapshot(universe, stableSymbol)
        val riskSymbols = universe.filter { it != stableSymbol }
        val enrichment = try {
            mcp.enrich(riskSymbols)
        } catch (e: Exception) {
            log.warn("CMC MCP enrichment failed (non-fatal): {}", e.message)
            CmcMcpClient.Enrichment(null, emptyMap())
        }

        val quotes = if (enrichment.technicals.isEmpty()) {
            base.quotes
        } else {
            base.quotes.mapValues { (symbol, quote) ->
                enrichment.technicals[symbol]?.let {
                    quote.copy(rsi = it.rsi ?: quote.rsi, macd = it.macd ?: quote.macd)
                } ?: quote
            }
        }

        enrichment.derivativesSummary?.let { log.info("CMC MCP derivatives: {}", it) }
        if (enrichment.technicals.isNotEmpty()) log.info("CMC MCP technicals: RSI/MACD for {} tokens", enrichment.technicals.size)
        return base.copy(derivativesSummary = enrichment.derivativesSummary, quotes = quotes)
    }
}
