package com.capo.data.cmc

import com.capo.config.CmcProperties
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import io.modelcontextprotocol.client.McpClient
import io.modelcontextprotocol.client.McpSyncClient
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport
import io.modelcontextprotocol.spec.McpSchema
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.net.URI
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/** CMC MCP enrichment (derivatives + per-token RSI/MACD) over one short-lived MCP session per cycle. */
class CmcMcpClient(
    private val properties: CmcProperties,
    private val mapper: ObjectMapper = ObjectMapper(),
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val idCache = ConcurrentHashMap<String, Long>()

    data class Technicals(val rsi: BigDecimal?, val macd: BigDecimal?)
    data class Enrichment(val derivativesSummary: String?, val technicals: Map<String, Technicals>)

    /** Fetch derivatives + per-token RSI/MACD in one MCP session. Never throws to the caller's loop. */
    fun enrich(riskSymbols: List<String>): Enrichment {
        val key = properties.apiKey
        if (key.isNullOrBlank()) return Enrichment(null, emptyMap())
        val client = connect(key)
        try {
            val derivatives = runCatching { fetchDerivatives(client) }
                .getOrElse { log.warn("CMC MCP derivatives failed: {}", it.message); null }

            val technicals = LinkedHashMap<String, Technicals>()
            for (symbol in riskSymbols) {
                val id = runCatching { resolveId(client, symbol) }.getOrNull() ?: continue
                val ta = runCatching { fetchTechnical(client, id) }
                    .getOrElse { log.warn("CMC MCP TA failed for {}: {}", symbol, it.message); null } ?: continue
                technicals[symbol] = ta
            }
            return Enrichment(derivatives, technicals)
        } finally {
            runCatching { client.closeGracefully() }
        }
    }

    private fun fetchDerivatives(client: McpSyncClient): String? {
        val result = client.callTool(req("get_global_crypto_derivatives_metrics", emptyMap()))
        val text = textOf(result)
        if (result.isError == true || text == null) return null
        return summarizeDerivatives(text)
    }

    private fun fetchTechnical(client: McpSyncClient, id: Long): Technicals? {
        val result = client.callTool(req("get_crypto_technical_analysis", mapOf("id" to id.toString())))
        val text = textOf(result)
        if (result.isError == true || text == null) return null
        return parseTechnicals(text)
    }

    private fun resolveId(client: McpSyncClient, symbol: String): Long? {
        idCache[symbol.uppercase()]?.let { return it }
        val result = client.callTool(req("search_cryptos", mapOf("query" to symbol, "limit" to 5)))
        val id = parseSearchId(textOf(result), symbol) ?: return null
        idCache[symbol.uppercase()] = id
        return id
    }

    /** Pick the exact-symbol match (else the first) from a `search_cryptos` array, return its id. */
    internal fun parseSearchId(json: String?, symbol: String): Long? {
        if (json == null) return null
        val arr = mapper.readTree(json)
        if (!arr.isArray) return null
        val exact = arr.firstOrNull { it.path("symbol").asText("").equals(symbol, ignoreCase = true) }
        val pick = exact ?: arr.firstOrNull() ?: return null
        return pick.path("id").takeIf { it.isNumber }?.asLong()
    }

    /** RSI-14 and MACD line from the technical-analysis payload (values are comma-formatted strings). */
    internal fun parseTechnicals(json: String): Technicals {
        val root = mapper.readTree(json)
        return Technicals(
            rsi = number(root.path("rsi").path("rsi14")),
            macd = number(root.path("macd").path("macdLine")),
        )
    }

    /** One-line derivatives summary (values are pre-formatted strings like "388.88 B", "-3.3%"). */
    internal fun summarizeDerivatives(json: String): String? {
        val root = mapper.readTree(json)
        val parts = mutableListOf<String>()
        val oi = root.path("totalOpenInterest")
        text(oi.path("current"))?.let { current ->
            parts += "Total OI $current (24h ${oi.path("percentage_change_24h").asText("")}, 7d ${oi.path("percentage_change_7d").asText("")})"
        }
        text(root.path("totalVolume").path("total_usd_24h"))?.let { parts += "24h volume $it" }
        text(root.path("perpetuals").path("openInterest").path("current"))?.let { parts += "perp OI $it" }
        text(root.path("futures").path("openInterest").path("current"))?.let { parts += "futures OI $it" }
        return parts.joinToString("; ").ifBlank { null }
    }

    private fun text(node: JsonNode): String? = if (node.isValueNode && !node.isNull) node.asText() else null

    private fun number(node: JsonNode): BigDecimal? =
        text(node)?.let { runCatching { BigDecimal(it.replace(",", "").trim()) }.getOrNull() }

    private fun req(name: String, args: Map<String, Any>) =
        McpSchema.CallToolRequest.builder().name(name).arguments(args).build()

    private fun textOf(result: McpSchema.CallToolResult): String? =
        (result.content().firstOrNull() as? McpSchema.TextContent)?.text()

    private fun connect(key: String): McpSyncClient {
        val uri = URI.create(properties.mcpUrl)
        val base = "${uri.scheme}://${uri.host}" + if (uri.port != -1) ":${uri.port}" else ""
        val transport = HttpClientStreamableHttpTransport.builder(base)
            .endpoint(uri.rawPath)
            .connectTimeout(Duration.ofSeconds(20))
            .customizeRequest { it.header("X-CMC-MCP-API-KEY", key) }
            .build()
        return McpClient.sync(transport)
            .requestTimeout(Duration.ofSeconds(60))
            .initializationTimeout(Duration.ofSeconds(60))
            .build()
            .also { it.initialize() }
    }
}
