package com.capo.config

/**
 * CoinMarketCap configuration, bound from `capo.cmc.*`. The same CMC Pro key works for both the
 * REST API (header `X-CMC_PRO_API_KEY`) and the MCP server. When [apiKey] is blank the agent falls
 * back to the offline `FixtureCmcClient`.
 */
data class CmcProperties(
    val apiKey: String? = null,
    /** REST base for the reliable core fields (quotes, global metrics, Fear & Greed). */
    val restBaseUrl: String = "https://pro-api.coinmarketcap.com",
    /** MCP endpoint for the richer enrichment tools (RSI/MACD, derivatives) — used later. */
    val mcpUrl: String = "https://mcp.coinmarketcap.com/mcp",
    /**
     * When true, the per-cycle **quotes** (price/NAV data) are fetched via CMC's **x402** pay-per-
     * request endpoint, paid on-chain through the `twak` CLI (~$0.01/cycle) — the agent self-funds
     * its own data as part of the trade loop (BNB Hack "native x402" criterion). Off by default;
     * Fear&Greed/dominance still come via the API-key REST (no x402 variant), MCP enriches as usual.
     */
    val x402Enabled: Boolean = false,
    /** Max auto-approved payment per request, atomic units. 0.01 USDC on BSC is 18dp → 1e16. */
    val x402MaxPaymentAtomic: String = "10000000000000000",
    /**
     * Restrict the x402 payment route. The wallet holds BSC USDC, whose token *name* is "USD Coin"
     * (so a "USDC" name-substring fails to match) — use the **exact contract** for an unambiguous
     * match. The BSC USDC route is offered as `permit2-exact` (one-time Permit2 approve), not eip3009.
     */
    val x402PreferNetwork: String = "bsc",
    val x402PreferAsset: String = "0x8AC76a51cc950d9822D68b83fE1Ad97B32Cd580d", // BSC USDC contract
    val x402PreferMethod: String = "permit2-exact",
)
