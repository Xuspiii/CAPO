package com.capo.data.cmc

import com.capo.config.CmcProperties
import com.capo.domain.MarketSnapshot
import com.capo.domain.TokenQuote
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.Instant

/**
 * CMC market data where the per-cycle **quotes** (price + NAV data the agent trades on) are fetched
 * through CMC's **x402** pay-per-request endpoint, paid on-chain via [X402Fetcher]/`twak` — so the
 * agent self-funds its own market data each cycle. Fear&Greed and BTC dominance come from the API-key
 * REST ([globalsSource]): CMC monetizes only `cryptocurrency/quotes/latest` via x402
 * (global-metrics/fear-and-greed have no x402 route). MCP enrichment (RSI/MACD, derivatives) is merged
 * on top by [CompositeCmcClient].
 */
class X402CmcClient(
    private val properties: CmcProperties,
    private val x402: X402Fetcher,
    private val globalsSource: CmcRestClient,
    private val mapper: ObjectMapper = ObjectMapper(),
) : CmcClient {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun fetchSnapshot(universe: List<String>, stableSymbol: String): MarketSnapshot {
        val url = properties.restBaseUrl +
            "/x402/v3/cryptocurrency/quotes/latest?symbol=${universe.joinToString(",")}&convert=USD"
        val quotes = parseQuotes(x402.request(url))
        val (fearGreed, btcDominance) = globalsSource.fetchGlobals()
        log.info("CMC via x402: {} quotes (paid per request), Fear&Greed={}", quotes.size, fearGreed)
        return MarketSnapshot(
            asOf = Instant.now(),
            fearGreed = fearGreed,
            btcDominance = btcDominance,
            quotes = quotes,
        )
    }

    /**
     * Parse a CMC quotes payload into [TokenQuote]s. In the x402 v3 body, `data` is an **array of
     * coins**, each `quote` is an **array** whose USD entry carries the price (not a `quote.USD`
     * object — that's the v2 REST shape). CMC also returns **duplicate symbols** (the canonical coin
     * first with a price, then dead/scam tokens with `price: null`) — we keep the first priced match
     * per symbol and skip the rest. Also tolerates the v2 shapes (`data` keyed by symbol; `quote` an
     * object) so the same parser fits either endpoint.
     */
    internal fun parseQuotes(json: String): Map<String, TokenQuote> {
        val data = mapper.readTree(json).path("data")
        val result = LinkedHashMap<String, TokenQuote>()

        fun usdQuote(coin: JsonNode): JsonNode? {
            val quote = coin.path("quote")
            return when {
                quote.isArray -> quote.firstOrNull { it.path("symbol").asText("") == "USD" } ?: quote.firstOrNull()
                quote.isObject -> quote.path("USD").takeIf { !it.isMissingNode }
                else -> null
            }
        }
        fun addCoin(symbolHint: String?, coin: JsonNode) {
            val symbol = symbolHint ?: coin.path("symbol").takeIf { it.isTextual }?.asText() ?: return
            if (result.containsKey(symbol)) return // keep the first (canonical) match; skip dead duplicates
            val usd = usdQuote(coin) ?: return
            val price = usd.path("price").takeIf { it.isNumber }?.let { BigDecimal(it.asText()) } ?: return
            val pct = usd.path("percent_change_24h").takeIf { it.isNumber }?.let { BigDecimal(it.asText()) }
            result[symbol] = TokenQuote(symbol, price, pctChange24h = pct)
        }

        when {
            data.isArray -> data.forEach { addCoin(null, it) }
            data.isObject -> data.properties().forEach { (symbol, node) ->
                val coin = if (node.isArray) node.firstOrNull() else node
                if (coin != null) addCoin(symbol, coin)
            }
        }
        return result
    }
}
