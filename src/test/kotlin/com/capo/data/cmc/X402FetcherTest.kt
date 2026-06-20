package com.capo.data.cmc

import com.capo.exec.CommandResult
import com.capo.exec.CommandRunner
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The x402 shell-out: command shape, secrets via env (not cmdline), and defensive body extraction. */
class X402FetcherTest {

    private class FakeRunner(private val result: CommandResult) : CommandRunner {
        var lastCommand: List<String> = emptyList()
        var lastEnv: Map<String, String> = emptyMap()
        override fun run(command: List<String>, extraEnv: Map<String, String>): CommandResult {
            lastCommand = command; lastEnv = extraEnv; return result
        }
    }

    private fun fetcher(runner: CommandRunner) = X402Fetcher(
        accessId = "aid", hmacSecret = "sec", walletPassword = "pw",
        preferNetwork = "bsc", preferAsset = "0xUSDC", preferMethod = "permit2-exact",
        maxPaymentAtomic = "10000000000000000", runner = runner,
    )

    @Test
    fun `requestCommand restricts the route to BSC USDC and never leaks secrets on the command line`() {
        val cmd = fetcher(FakeRunner(CommandResult(0, "{}", ""))).requestCommand("https://x/q?symbol=ETH")
        assertEquals(
            listOf(
                "twak", "x402", "request", "https://x/q?symbol=ETH",
                "--prefer-network", "bsc", "--prefer-asset", "0xUSDC", "--prefer-method", "permit2-exact",
                "--max-payment", "10000000000000000", "--yes", "--auto-approve", "--json",
            ),
            cmd,
        )
        assertFalse(cmd.any { it == "pw" || it == "sec" })
    }

    @Test
    fun `request passes secrets via env and returns the body on success`() {
        val runner = FakeRunner(CommandResult(0, """{"data":{"ETH":{"quote":{"USD":{"price":3200}}}}}""", ""))
        val body = fetcher(runner).request("https://x/q?symbol=ETH")
        assertTrue(body.contains("\"ETH\""))
        assertEquals("pw", runner.lastEnv["TWAK_WALLET_PASSWORD"])
        assertEquals("aid", runner.lastEnv["TWAK_ACCESS_ID"])
    }

    @Test
    fun `request fails loudly when twak exits non-zero`() {
        val runner = FakeRunner(CommandResult(1, "", "payment exceeds max"))
        assertFailsWith<IllegalStateException> { fetcher(runner).request("https://x/q") }
    }

    @Test
    fun `extractBody pulls the JSON object out of any preamble`() {
        val f = fetcher(FakeRunner(CommandResult(0, "", "")))
        assertEquals("""{"a":1}""", f.extractBody("Paid 0.01 USDC on bsc\n{\"a\":1}"))
    }

    @Test
    fun `request requires a wallet password`() {
        val f = X402Fetcher(null, null, walletPassword = null, preferNetwork = "bsc", preferAsset = "0xUSDC",
            preferMethod = "permit2-exact", maxPaymentAtomic = "1", runner = FakeRunner(CommandResult(0, "{}", "")))
        assertFailsWith<IllegalArgumentException> { f.request("https://x/q") }
    }
}
