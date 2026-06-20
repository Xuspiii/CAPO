package com.capo.exec

import com.capo.config.ExecutionMode
import com.capo.config.ExecutionProperties
import com.capo.config.TwakProperties
import com.capo.domain.MarketSnapshot
import com.capo.domain.Position
import com.capo.domain.PortfolioState
import com.capo.domain.RebalanceLeg
import com.capo.domain.RebalancePlan
import com.capo.domain.TokenQuote
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests the verifiable seams of [TwakCliExecutionAdapter] without the `twak` CLI installed: the
 * per-swap cap, the exact CLI invocation, that secrets go via env (not the command line), and the
 * success/failure mapping — pinned to the real twak payloads confirmed on-chain.
 */
class TwakCliExecutionAdapterTest {

    /** Records the last invocation and returns a canned result. */
    private class FakeRunner(private val result: CommandResult) : CommandRunner {
        var lastCommand: List<String> = emptyList()
        var lastEnv: Map<String, String> = emptyMap()
        override fun run(command: List<String>, extraEnv: Map<String, String>): CommandResult {
            lastCommand = command
            lastEnv = extraEnv
            return result
        }
    }

    /** Dispatches by sub-command: `twak wallet balance …` → [balance], anything else → [swap]. */
    private class ScriptedRunner(val swap: CommandResult, val balance: CommandResult) : CommandRunner {
        override fun run(command: List<String>, extraEnv: Map<String, String>): CommandResult =
            if (command.contains("balance")) balance else swap
    }

    private fun props() = ExecutionProperties(
        mode = ExecutionMode.TWAK_MAINNET,
        maxSwapNotional = BigDecimal("5"),
        twak = TwakProperties(accessId = "aid", hmacSecret = "sec", walletPassword = "pw", chain = "bsc"),
    )

    private val snapshot = MarketSnapshot(
        asOf = Instant.EPOCH,
        quotes = mapOf(
            "WBNB" to TokenQuote("WBNB", BigDecimal("600")),
            "USDT" to TokenQuote("USDT", BigDecimal("1")),
        ),
    )

    private fun allStable(usd: String) = PortfolioState(
        cycle = 1, asOf = Instant.EPOCH, navUsd = BigDecimal(usd), peakNavUsd = BigDecimal(usd),
        positions = listOf(Position("USDT", BigDecimal(usd), BigDecimal(usd))), stableSymbol = "USDT",
    )

    private fun buyWbnb(notional: String) = RebalancePlan(
        legs = listOf(RebalanceLeg("USDT", "WBNB", BigDecimal(notional), "buy WBNB")),
        targetWeights = mapOf("WBNB" to BigDecimal("0.005"), "USDT" to BigDecimal("0.995")),
        isNoOp = false,
    )

    @Test
    fun `swapCommand builds the documented twak invocation with slippage protection and never includes secrets`() {
        val adapter = TwakCliExecutionAdapter(props(), FakeRunner(CommandResult(0, "{}", "")))
        val cmd = adapter.swapCommand(RebalanceLeg("USDT", "WBNB", BigDecimal("5"), "buy"))
        // default maxSlippagePct=1.0 → guardrail flag appended before --json
        assertEquals(
            listOf("twak", "swap", "USDT", "WBNB", "--usd", "5", "--chain", "bsc", "--slippage", "1", "--json"),
            cmd,
        )
        assertFalse(cmd.any { it == "pw" || it == "sec" }, "secrets must not appear on the command line")
    }

    @Test
    fun `swapCommand substitutes the contract address for symbols twak cannot resolve`() {
        val mapped = props().copy(
            twak = props().twak.copy(tokenContracts = mapOf("CAKE" to "0xCAKE", "LINK" to "0xLINK")),
        )
        val adapter = TwakCliExecutionAdapter(mapped, FakeRunner(CommandResult(0, "{}", "")))
        // CAKE is mapped → contract; USDC is not → stays a symbol. Lookup is case-insensitive.
        val cmd = adapter.swapCommand(RebalanceLeg("USDC", "cake", BigDecimal("5"), "buy"))
        assertEquals(
            listOf("twak", "swap", "USDC", "0xCAKE", "--usd", "5", "--chain", "bsc", "--slippage", "1", "--json"),
            cmd,
        )
    }

    @Test
    fun `resolveToken returns the symbol when no contract is mapped`() {
        val adapter = TwakCliExecutionAdapter(props(), FakeRunner(CommandResult(0, "{}", "")))
        assertEquals("ETH", adapter.resolveToken("ETH")) // default props map empty → pass through
    }

    @Test
    fun `swapCommand omits the slippage flag when slippage protection is disabled`() {
        val noSlip = props().copy(twak = props().twak.copy(maxSlippagePct = BigDecimal.ZERO))
        val adapter = TwakCliExecutionAdapter(noSlip, FakeRunner(CommandResult(0, "{}", "")))
        val cmd = adapter.swapCommand(RebalanceLeg("USDT", "WBNB", BigDecimal("5"), "buy"))
        assertEquals(listOf("twak", "swap", "USDT", "WBNB", "--usd", "5", "--chain", "bsc", "--json"), cmd)
        assertFalse(cmd.contains("--slippage"))
    }

    @Test
    fun `capLegs clamps a leg above the per-swap ceiling`() {
        val adapter = TwakCliExecutionAdapter(props(), FakeRunner(CommandResult(0, "{}", "")))
        val capped = adapter.capLegs(listOf(RebalanceLeg("USDT", "WBNB", BigDecimal("50"), "buy")))
        assertEquals(0, capped.single().notionalUsd.compareTo(BigDecimal("5")))
        assertTrue(capped.single().reason.contains("capped"))
    }

    @Test
    fun `execute refuses to run without credentials or wallet password`() {
        val noPw = props().copy(twak = props().twak.copy(walletPassword = null))
        assertFailsWith<IllegalArgumentException> {
            TwakCliExecutionAdapter(noPw, FakeRunner(CommandResult(0, "{}", ""))).execute(buyWbnb("5"), allStable("1000"), snapshot)
        }
        val noCreds = props().copy(twak = props().twak.copy(accessId = null))
        assertFailsWith<IllegalArgumentException> {
            TwakCliExecutionAdapter(noCreds, FakeRunner(CommandResult(0, "{}", ""))).execute(buyWbnb("5"), allStable("1000"), snapshot)
        }
    }

    @Test
    fun `a successful swap is parsed into a confirmed fill, moves value, and passes secrets via env`() {
        val runner = FakeRunner(CommandResult(0, """{"status":"success","transactionHash":"0xabc","executedUsd":"5"}""", ""))
        val report = TwakCliExecutionAdapter(props(), runner).execute(buyWbnb("5"), allStable("1000"), snapshot)

        assertFalse(report.paper)
        val fill = report.fills.single()
        assertTrue(fill.success)
        assertEquals("0xabc", fill.txRef)
        assertEquals(0, fill.executedNotionalUsd.compareTo(BigDecimal("5")))
        // value moved: USDT 1000→995, WBNB 0→5
        assertEquals(0, report.positionsAfter.first { it.symbol == "USDT" }.valueUsd.compareTo(BigDecimal("995")))
        assertEquals(0, report.positionsAfter.first { it.symbol == "WBNB" }.valueUsd.compareTo(BigDecimal("5")))
        // secrets reach the subprocess via env, not the command line
        assertEquals("pw", runner.lastEnv["TWAK_WALLET_PASSWORD"])
        assertEquals("aid", runner.lastEnv["TWAK_ACCESS_ID"])
    }

    @Test
    fun `a failed swap (non-zero exit) yields a failed fill and leaves value unmoved`() {
        val runner = FakeRunner(CommandResult(1, "", "insufficient funds"))
        val report = TwakCliExecutionAdapter(props(), runner).execute(buyWbnb("5"), allStable("1000"), snapshot)

        val fill = report.fills.single()
        assertFalse(fill.success)
        assertTrue(fill.error!!.contains("insufficient"))
        assertNull(fill.txRef)
        // nothing moved: still 1000 USDT, no WBNB position
        assertEquals(0, report.positionsAfter.single().valueUsd.compareTo(BigDecimal("1000")))
        assertFalse(report.positionsAfter.any { it.symbol == "WBNB" })
    }

    @Test
    fun `parses the real twak quote payload (preamble + amounts) and stays unconfirmed without a tx hash`() {
        val adapter = TwakCliExecutionAdapter(props(), FakeRunner(CommandResult(0, "", "")))
        // Verbatim shape from a real `twak swap … --quote-only --json`: a human preamble line, then JSON.
        val stdout = """
            ${'$'}5 USD ≈ 5.004721966410006218 USDT (@ ${'$'}0.9990564977551804)
            {"input":"5.004721966410006218 USDT","output":"0.008439727054708696 WBNB","minReceived":"0.008355329784161609 WBNB","provider":"LiquidMesh","priceImpact":"0"}
        """.trimIndent()
        val leg = RebalanceLeg("USDT", "WBNB", BigDecimal("5"), "buy")
        val fill = adapter.parseSwapResult(stdout, leg, snapshot, "USDT")

        // USD moved = the stablecoin side ("input", USDT) parsed from the real payload.
        assertEquals(0, fill.executedNotionalUsd.compareTo(BigDecimal("5.004721966410006218")))
        // A quote carries no tx hash / status → conservatively NOT confirmed (never a false success).
        assertFalse(fill.success)
        assertNull(fill.txRef)
    }

    @Test
    fun `parseSwapResult treats a reverted status as failure`() {
        val adapter = TwakCliExecutionAdapter(props(), FakeRunner(CommandResult(0, "{}", "")))
        val leg = RebalanceLeg("USDT", "WBNB", BigDecimal("5"), "buy")
        val fill = adapter.parseSwapResult("""{"status":"failed"}""", leg, snapshot, "USDT")
        assertFalse(fill.success)
    }

    @Test
    fun `parseSwapResult treats a merely-submitted swap as not confirmed`() {
        // A broadcast/submitted tx can still revert — only mined success counts.
        val adapter = TwakCliExecutionAdapter(props(), FakeRunner(CommandResult(0, "{}", "")))
        val leg = RebalanceLeg("USDT", "WBNB", BigDecimal("5"), "buy")
        val fill = adapter.parseSwapResult("""{"status":"submitted","hash":"0xabc"}""", leg, snapshot, "USDT")
        assertFalse(fill.success)
    }

    @Test
    fun `parses a real executed-swap payload (multi-line preamble + hash) as a confirmed fill`() {
        val adapter = TwakCliExecutionAdapter(props(), FakeRunner(CommandResult(0, "", "")))
        // Verbatim shape from a real executed `twak swap … --json`: several preamble lines, then JSON.
        val stdout = """
            ${'$'}1 USD ≈ 1.000172115593827682 USDC (@ ${'$'}0.999827914024852)
            Swapping 1.000172115593827682 USDC -> 0.001693212738099236 WBNB via LiquidMesh
            Sending token approval...
            Swap executed!
            {"input":"1.000172115593827682 USDC","output":"0.001693212305485181 WBNB","minReceived":"0.001676280182430329 WBNB","provider":"LiquidMesh","priceImpact":"0","hash":"0xbdaf724f019805f9fcd80dfc931f7cd8fc3d5c139821ae6829c8e20137f4a4fd","fromChain":"bsc","toChain":"bsc"}
        """.trimIndent()
        val leg = RebalanceLeg("USDC", "WBNB", BigDecimal("1"), "buy")
        val fill = adapter.parseSwapResult(stdout, leg, snapshot, "USDC")

        assertTrue(fill.success) // executed swap carries a tx `hash`
        assertEquals("0xbdaf724f019805f9fcd80dfc931f7cd8fc3d5c139821ae6829c8e20137f4a4fd", fill.txRef)
        assertEquals(0, fill.executedNotionalUsd.compareTo(BigDecimal("1.000172115593827682")))
    }

    @Test
    fun `parseBalances values tokens via the snapshot and excludes native gas`() {
        val adapter = TwakCliExecutionAdapter(props(), FakeRunner(CommandResult(0, "", "")))
        // Real shape: native BNB at top level (gas, excluded) + a tokens array.
        val json = """{"chain":"bsc","address":"0x17","symbol":"BNB","available":"0.0199","total":"0.0199","totalUsd":11.71,"tokens":[{"symbol":"USDC","contract":"0x8AC7","balance":"4"},{"symbol":"WBNB","contract":"0xbb","balance":"0.00169"}]}"""
        val positions = adapter.parseBalances(json, "USDC", snapshot)!!

        assertFalse(positions.any { it.symbol == "BNB" }, "native gas must not be a position")
        assertEquals(0, positions.first { it.symbol == "USDC" }.valueUsd.compareTo(BigDecimal("4")))
        assertEquals(0, positions.first { it.symbol == "WBNB" }.valueUsd.compareTo(BigDecimal("1.014"))) // 0.00169 * 600
    }

    @Test
    fun `parseChainHoldings keeps only universe plus stable as quantities, excluding gas and dust`() {
        val adapter = TwakCliExecutionAdapter(props(), FakeRunner(CommandResult(0, "", "")))
        val json = """{"symbol":"BNB","available":"0.02","tokens":[
            {"symbol":"USDC","balance":"3"},
            {"symbol":"ETH","balance":"0.001"},
            {"symbol":"DOGE","balance":"100"},
            {"symbol":"TWT","balance":"0"}
        ]}"""
        val holdings = adapter.parseChainHoldings(json, listOf("ETH", "TWT"), "USDC")!!

        // BNB = native gas (not in tokens filter), DOGE = off-universe, TWT = zero-qty → all excluded.
        assertEquals(setOf("USDC", "ETH"), holdings.map { it.symbol }.toSet())
        assertEquals(0, holdings.first { it.symbol == "ETH" }.qty.compareTo(BigDecimal("0.001")))
        // valueUsd is a placeholder (0) — the cycle's revalue marks it to market.
        assertEquals(0, holdings.first { it.symbol == "ETH" }.valueUsd.compareTo(BigDecimal.ZERO))
    }

    @Test
    fun `execute uses the on-chain balance re-read for positionsAfter`() {
        val swap = CommandResult(0, """{"input":"1 USDC","output":"0.00169 WBNB","hash":"0xabc"}""", "")
        val balance = CommandResult(0, """{"chain":"bsc","symbol":"BNB","available":"0.02","tokens":[{"symbol":"USDC","balance":"4"},{"symbol":"WBNB","balance":"0.00169"}]}""", "")
        val state = PortfolioState(
            cycle = 1, asOf = Instant.EPOCH, navUsd = BigDecimal("5"), peakNavUsd = BigDecimal("5"),
            positions = listOf(Position("USDC", BigDecimal("5"), BigDecimal("5"))), stableSymbol = "USDC",
        )
        val plan = RebalancePlan(
            legs = listOf(RebalanceLeg("USDC", "WBNB", BigDecimal("1"), "buy")),
            targetWeights = mapOf("WBNB" to BigDecimal("0.2"), "USDC" to BigDecimal("0.8")), isNoOp = false,
        )
        val report = TwakCliExecutionAdapter(props(), ScriptedRunner(swap, balance)).execute(plan, state, snapshot)

        assertTrue(report.fills.single().success)
        // positionsAfter reflects the chain re-read (USDC 4 + WBNB), not the fills-derived estimate.
        assertEquals(0, report.positionsAfter.first { it.symbol == "USDC" }.valueUsd.compareTo(BigDecimal("4")))
        assertTrue(report.positionsAfter.any { it.symbol == "WBNB" })
    }
}
