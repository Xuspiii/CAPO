package com.capo.data.cmc

import com.capo.exec.CommandRunner
import com.capo.exec.ProcessCommandRunner
import org.slf4j.LoggerFactory

/**
 * Pays for and fetches an x402-gated HTTP endpoint via the Trust Wallet `twak` CLI
 * (`twak x402 request <url>`), which reads the server's HTTP 402 payment options, signs an on-chain
 * payment authorization, and returns the response body. This is how CAPO self-funds its own market
 * data per request — the same shell-out + env-secrets pattern as the swap adapter, so no wallet key
 * ever touches the JVM.
 *
 * Payment is constrained to BSC USDC (`--prefer-network`/`--prefer-asset`) — the wallet already holds
 * it — capped at [maxPaymentAtomic] (`--max-payment`), auto-approved (`--yes` + one-time Permit2
 * `--auto-approve`).
 */
class X402Fetcher(
    private val accessId: String?,
    private val hmacSecret: String?,
    private val walletPassword: String?,
    private val preferNetwork: String,
    private val preferAsset: String,
    private val preferMethod: String,
    private val maxPaymentAtomic: String,
    private val runner: CommandRunner = ProcessCommandRunner(),
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** Pay (if required) and fetch [url]; returns the endpoint's response body. */
    fun request(url: String): String {
        require(!walletPassword.isNullOrBlank()) {
            "x402 needs the wallet password to sign payments: set TWAK_WALLET_PASSWORD."
        }
        val command = requestCommand(url)
        val result = runner.run(command, env())
        log.info("x402 request {} -> exit {}", url, result.exitCode)
        check(result.ok) {
            // twak often writes the failure reason to stdout (e.g. 404 / "no x402 offer"), not stderr,
            // so include both — otherwise a failed route logs an empty error and is undebuggable.
            val detail = listOf(result.stderr, result.stdout).firstOrNull { it.isNotBlank() }.orEmpty().take(300)
            "twak x402 request failed (exit ${result.exitCode}): $detail"
        }
        return extractBody(result.stdout)
    }

    /** `twak x402 request <url> --prefer-network bsc --prefer-asset <USDC contract> --prefer-method permit2-exact --max-payment N --yes --auto-approve --json`. */
    internal fun requestCommand(url: String): List<String> = listOf(
        "twak", "x402", "request", url,
        "--prefer-network", preferNetwork,
        "--prefer-asset", preferAsset,
        "--prefer-method", preferMethod,
        "--max-payment", maxPaymentAtomic,
        "--yes",          // auto-approve the payment up to --max-payment
        "--auto-approve", // one-time Permit2 approve (no-op once granted)
        "--json",
    )

    private fun env(): Map<String, String> = buildMap {
        accessId?.let { put("TWAK_ACCESS_ID", it) }
        hmacSecret?.let { put("TWAK_HMAC_SECRET", it) }
        walletPassword?.let { put("TWAK_WALLET_PASSWORD", it) }
    }

    /**
     * Pull the endpoint's JSON body out of twak's stdout: twak prints a few human `x402: …` preamble
     * lines (no braces) then the **raw** endpoint JSON — no payment envelope — so taking the first
     * `{` … last `}` yields the CMC body verbatim.
     */
    internal fun extractBody(stdout: String): String {
        val start = stdout.indexOf('{')
        val end = stdout.lastIndexOf('}')
        return if (start in 0 until end) stdout.substring(start, end + 1) else stdout
    }
}
