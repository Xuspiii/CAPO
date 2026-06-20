package com.capo.data.cmc

import com.capo.config.CmcProperties
import com.capo.domain.MarketSnapshot
import com.capo.domain.TokenQuote
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant

/**
 * Real market data via the CoinMarketCap REST API — the reliable core of the snapshot: live quotes
 * (NAV valuation + price/24h), BTC dominance, and the Fear & Greed Index. The richer signals
 * (RSI/MACD, derivatives) come from the MCP enrichment client and are merged on top; this client
 * deliberately leaves them null.
 *
 * Auth header `X-CMC_PRO_API_KEY`. JSON paths follow CMC's documented v1/v2/v3 shapes; parsing is
 * defensive — a missing field is skipped, not fatal.
 */
class CmcRestClient(
    private val properties: CmcProperties,
    private val httpClient: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(),
    private val mapper: ObjectMapper = ObjectMapper(),
) : CmcClient {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun fetchSnapshot(universe: List<String>, stableSymbol: String): MarketSnapshot {
        val quotes = parseQuotes(get("/v2/cryptocurrency/quotes/latest?symbol=${universe.joinToString(",")}&convert=USD"))
        val btcDominance = parseBtcDominance(get("/v1/global-metrics/quotes/latest?convert=USD"))
        val fearGreed = parseFearGreed(get("/v3/fear-and-greed/latest"))

        log.info("CMC REST: {} quotes, Fear&Greed={}, BTC dominance={}", quotes.size, fearGreed, btcDominance)
        return MarketSnapshot(
            asOf = Instant.now(),
            fearGreed = fearGreed,
            btcDominance = btcDominance,
            quotes = quotes,
        )
    }

    /**
     * Fetch only the global signals (Fear & Greed, BTC dominance) via the API key. Used by
     * [X402CmcClient] when quotes are sourced through x402 (CMC monetizes only `cryptocurrency/
     * quotes/latest` via x402 — global-metrics/fear-and-greed have no x402 route).
     */
    internal fun fetchGlobals(): Pair<Int?, BigDecimal?> {
        val dominance = parseBtcDominance(get("/v1/global-metrics/quotes/latest?convert=USD"))
        val fearGreed = parseFearGreed(get("/v3/fear-and-greed/latest"))
        return fearGreed to dominance
    }

    private fun get(path: String): String {
        val key = properties.apiKey ?: error("CMC api key missing")
        val request = HttpRequest.newBuilder(URI.create(properties.restBaseUrl + path))
            .header("X-CMC_PRO_API_KEY", key)
            .header("Accept", "application/json")
            .timeout(Duration.ofSeconds(20))
            .GET()
            .build()
        val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
        check(response.statusCode() in 200..299) { "CMC $path -> HTTP ${response.statusCode()}: ${response.body()}" }
        return response.body()
    }

    /** v2 quotes: `data` is keyed by symbol, each an array of matching coins — take the first. */
    internal fun parseQuotes(json: String): Map<String, TokenQuote> {
        val data = mapper.readTree(json).get("data") ?: return emptyMap()
        val result = LinkedHashMap<String, TokenQuote>()
        for ((symbol, node) in data.properties()) {
            val coin = if (node.isArray) node.firstOrNull() else node
            val usd = coin?.get("quote")?.get("USD") ?: continue
            val price = usd.get("price")?.takeIf { it.isNumber }?.let { BigDecimal(it.asText()) } ?: continue
            val pct = usd.get("percent_change_24h")?.takeIf { it.isNumber }?.let { BigDecimal(it.asText()) }
            result[symbol] = TokenQuote(symbol, price, pctChange24h = pct)
        }
        return result
    }

    /** v1 global-metrics: `data.btc_dominance`. */
    internal fun parseBtcDominance(json: String): BigDecimal? {
        val data = mapper.readTree(json).get("data") ?: return null
        return data.get("btc_dominance")?.takeIf { it.isNumber }?.let { BigDecimal(it.asText()) }
    }

    /** v3 fear-and-greed: `data.value` (0–100). */
    internal fun parseFearGreed(json: String): Int? {
        val data = mapper.readTree(json).get("data") ?: return null
        return data.get("value")?.takeIf { it.isNumber }?.asInt()
    }
}
