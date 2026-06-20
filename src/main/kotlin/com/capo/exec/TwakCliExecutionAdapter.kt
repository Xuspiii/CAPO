package com.capo.exec

import com.capo.config.ExecutionProperties
import com.capo.domain.ExecutionReport
import com.capo.domain.Fill
import com.capo.domain.MONEY_MC
import com.capo.domain.MarketSnapshot
import com.capo.domain.Position
import com.capo.domain.PortfolioState
import com.capo.domain.RebalanceLeg
import com.capo.domain.RebalancePlan
import com.capo.domain.Usd
import com.capo.domain.Weight
import com.capo.domain.toMoneyScale
import com.capo.domain.toWeightScale
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import java.math.BigDecimal

/**
 * Real spot-swap execution on BSC mainnet via the Trust Wallet `twak` CLI: the CLI signs + broadcasts
 * locally with the HD wallet (secrets passed via env, never the command line). Per leg it runs
 * `twak swap <from> <to> --usd <n> --chain <chain> [--slippage] --json`, caps each leg at
 * [ExecutionProperties.maxSwapNotional], and re-reads on-chain balances for the resulting holdings.
 *
 * Not idempotent: re-running a cycle re-submits swaps — one cycle per invocation (the cycle lock guards real runs).
 */
class TwakCliExecutionAdapter(
    private val execution: ExecutionProperties,
    private val runner: CommandRunner = ProcessCommandRunner(),
    private val mapper: ObjectMapper = ObjectMapper(),
) : ExecutionPort {

    private val log = LoggerFactory.getLogger(javaClass)

    override val isPaper: Boolean = false

    override fun execute(plan: RebalancePlan, state: PortfolioState, snapshot: MarketSnapshot): ExecutionReport {
        val twak = execution.twak
        require(!twak.accessId.isNullOrBlank() && !twak.hmacSecret.isNullOrBlank()) {
            "TWAK credentials missing: set TWAK_ACCESS_ID and TWAK_HMAC_SECRET before using TWAK_MAINNET mode."
        }
        require(!twak.walletPassword.isNullOrBlank()) {
            "TWAK wallet password missing: set TWAK_WALLET_PASSWORD (the `twak` CLI signs locally)."
        }

        val stable = state.stableSymbol
        val cappedLegs = capLegs(plan.legs)
        val valueBySymbol = LinkedHashMap<String, Usd>()
        state.positions.forEach { valueBySymbol[it.symbol] = it.valueUsd }

        val fills = ArrayList<Fill>(cappedLegs.size)
        for (leg in cappedLegs) {
            val fill = executeLeg(leg, snapshot, stable)
            fills += fill
            if (fill.success) {
                val moved = fill.executedNotionalUsd
                valueBySymbol[leg.fromSymbol] = (valueBySymbol[leg.fromSymbol] ?: BigDecimal.ZERO) - moved
                valueBySymbol[leg.toSymbol] = (valueBySymbol[leg.toSymbol] ?: BigDecimal.ZERO) + moved
            } else {
                log.error("TWAK swap failed for leg {}→{}: {}", leg.fromSymbol, leg.toSymbol, fill.error)
            }
        }

        // Authoritative post-swap holdings come from an on-chain balance re-read; fall back to the
        // value derived from fills if the read is unavailable (so the report is always produced).
        val positionsAfter = readChainPositions(stable, snapshot) ?: deriveFromFills(valueBySymbol, stable, snapshot)
        val nav = positionsAfter.fold(BigDecimal.ZERO) { acc, p -> acc + p.valueUsd }
        val weights: Map<String, Weight> =
            if (nav.signum() > 0) positionsAfter.associate { it.symbol to it.valueUsd.divide(nav, MONEY_MC).toWeightScale() }
            else emptyMap()

        return ExecutionReport(state.cycle, fills, weights, positionsAfter, paper = false)
    }

    /** Run one swap leg through the CLI and map the result to a [Fill]. */
    private fun executeLeg(leg: RebalanceLeg, snapshot: MarketSnapshot, stable: String): Fill {
        val command = swapCommand(leg)
        log.info("TWAK swap: {} {}→{} (${leg.notionalUsd} USD)", execution.twak.chain, leg.fromSymbol, leg.toSymbol)
        val result = runner.run(command, swapEnv())
        // Log the raw payload as an audit trail of the executed swap.
        log.info("twak swap raw output: {}", result.stdout.trim())
        if (!result.ok) {
            return Fill(leg, BigDecimal.ZERO, priceOf(leg.toSymbol, stable, snapshot), success = false,
                error = result.stderr.ifBlank { "twak exited ${result.exitCode}" })
        }
        return parseSwapResult(result.stdout, leg, snapshot, stable)
    }

    /**
     * `twak swap <from> <to> --usd <notional> --chain <chain> [--slippage <pct>] --json`
     * (`--usd` matches our notional). The **slippage-protection** flag (a self-custody guardrail) is
     * appended when [TwakProperties.maxSlippagePct] > 0. Both the flag name and the percent unit are
     * configurable, so a change there is a config fix, not a rebuild.
     */
    internal fun swapCommand(leg: RebalanceLeg): List<String> = buildList {
        addAll(
            listOf(
                "twak", "swap", resolveToken(leg.fromSymbol), resolveToken(leg.toSymbol),
                "--usd", leg.notionalUsd.toPlainString(),
                "--chain", execution.twak.chain,
            ),
        )
        val slippage = execution.twak.maxSlippagePct
        if (slippage.signum() > 0 && execution.twak.slippageFlag.isNotBlank()) {
            add(execution.twak.slippageFlag)
            add(slippage.stripTrailingZeros().toPlainString())
        }
        add("--json")
    }

    /**
     * Map a token symbol to the value `twak swap` should receive: its configured contract address if
     * the CLI can't resolve the symbol (e.g. CAKE/LINK on BSC), else the symbol itself. Case-insensitive.
     */
    internal fun resolveToken(symbol: String): String =
        execution.twak.tokenContracts.entries.firstOrNull { it.key.equals(symbol, ignoreCase = true) }?.value
            ?: symbol

    /** Secrets passed to the subprocess environment (never on the command line). */
    private fun swapEnv(): Map<String, String> = buildMap {
        execution.twak.accessId?.let { put("TWAK_ACCESS_ID", it) }
        execution.twak.hmacSecret?.let { put("TWAK_HMAC_SECRET", it) }
        execution.twak.walletPassword?.let { put("TWAK_WALLET_PASSWORD", it) }
    }

    /** `twak wallet balance --chain <chain> --json` — the authoritative post-swap holdings. */
    internal fun balanceCommand(): List<String> =
        listOf("twak", "wallet", "balance", "--chain", execution.twak.chain, "--json")

    /**
     * First-cycle bootstrap from the real wallet: read on-chain balances as (symbol, qty), keep only
     * [universe] ∪ [stableSymbol] (native gas + off-universe dust excluded — CAPO can't price/trade
     * those), `valueUsd` left at 0 (the cycle's `revalue` marks them to market). Null if the read or
     * parse fails, so the caller falls back to the configured initial NAV.
     */
    override fun chainHoldings(universe: List<String>, stableSymbol: String): List<Position>? {
        val result = runCatching { runner.run(balanceCommand(), swapEnv()) }.getOrNull() ?: return null
        if (!result.ok) {
            log.warn("twak balance read for bootstrap failed (exit {}): {}", result.exitCode, result.stderr.take(200))
            return null
        }
        return parseChainHoldings(result.stdout, universe, stableSymbol)
    }

    /** Parse `twak wallet balance --json` into (symbol, qty) [Position]s for [universe] ∪ [stable] only. */
    internal fun parseChainHoldings(stdout: String, universe: List<String>, stable: String): List<Position>? {
        val json = extractJsonObject(stdout) ?: return null
        val root = runCatching { mapper.readTree(json) }.getOrNull() ?: return null
        val tokens = root.path("tokens")
        if (!tokens.isArray) return null
        val allowed = (universe + stable).toHashSet()
        val positions = ArrayList<Position>()
        for (token in tokens) {
            val symbol = token.path("symbol").asText("")
            if (symbol !in allowed) continue // off-universe / un-priceable holding — ignore for bootstrap
            val qty = amountOf(token.path("balance").asText()) ?: continue
            if (qty.signum() <= 0) continue
            positions += Position(symbol, qty, BigDecimal.ZERO) // valued by the cycle's revalue
        }
        return positions
    }

    /** Re-read on-chain balances into [Position]s; null if the read fails (caller falls back). */
    private fun readChainPositions(stable: String, snapshot: MarketSnapshot): List<Position>? {
        val result = runCatching { runner.run(balanceCommand(), swapEnv()) }.getOrNull() ?: return null
        if (!result.ok) {
            log.warn("twak balance re-read failed (exit {}): {}", result.exitCode, result.stderr.take(200))
            return null
        }
        return parseBalances(result.stdout, stable, snapshot)
    }

    /**
     * Parse `twak wallet balance --json` into [Position]s. The payload is a top-level native
     * `{symbol, available}` (BNB — the gas reserve, **excluded** as it is not a tradable position)
     * plus a `tokens` array of `{symbol, contract, balance}`. Each token is valued via the snapshot
     * (stable → 1); tokens with no snapshot price are skipped. Null if the payload is unusable.
     */
    internal fun parseBalances(stdout: String, stable: String, snapshot: MarketSnapshot): List<Position>? {
        val json = extractJsonObject(stdout) ?: return null
        val root = runCatching { mapper.readTree(json) }.getOrNull() ?: return null
        val tokens = root.path("tokens")
        if (!tokens.isArray) return null

        val positions = ArrayList<Position>()
        for (token in tokens) {
            val symbol = token.path("symbol").asText("")
            val balance = amountOf(token.path("balance").asText()) ?: continue
            val price = when {
                symbol == stable -> java.math.BigDecimal.ONE
                snapshot.quotes.containsKey(symbol) -> snapshot.quotes.getValue(symbol).priceUsd
                else -> continue // unknown/un-priced token (e.g. dust) — skip
            }
            positions += Position(symbol, balance, balance.multiply(price, MONEY_MC).toMoneyScale())
        }
        return positions
    }

    /** Fallback when the balance re-read is unavailable: derive holdings from the executed fills. */
    private fun deriveFromFills(valueBySymbol: Map<String, Usd>, stable: String, snapshot: MarketSnapshot): List<Position> {
        val dust = BigDecimal("0.0000001")
        return valueBySymbol
            .filter { (symbol, value) -> symbol == stable || value.abs() > dust }
            .map { (symbol, value) ->
                val price = priceOf(symbol, stable, snapshot)
                val qty = if (price.signum() > 0) value.divide(price, MONEY_MC) else BigDecimal.ZERO
                Position(symbol, qty, value.toMoneyScale())
            }
    }

    /**
     * Map a `twak swap … --json` payload to a [Fill].
     *
     * stdout has human-readable preamble line(s) before the JSON object, so we extract the object
     * first. The USD notional moved is the **stablecoin side** of the trade (`input` when spending the
     * stable, else `output`). An **executed** swap carries `hash` (the tx hash) and no `status` field,
     * so success = a tx hash is present; a quote (no `hash`) is conservatively treated as unconfirmed.
     * Field reads stay defensive (several candidates) so a status field is also honoured.
     */
    internal fun parseSwapResult(stdout: String, leg: RebalanceLeg, snapshot: MarketSnapshot, stable: String): Fill {
        val price = priceOf(leg.toSymbol, stable, snapshot)
        val json = extractJsonObject(stdout)
            ?: return Fill(leg, BigDecimal.ZERO, price, success = false, error = "no JSON object in twak output: ${stdout.take(200)}")
        val root = runCatching { mapper.readTree(json) }.getOrNull()
            ?: return Fill(leg, BigDecimal.ZERO, price, success = false, error = "unparseable twak JSON: ${json.take(200)}")

        // USD value moved = the stablecoin side ("input" if we're spending stable, else "output").
        val inputAmt = amountOf(firstText(root, "input"))
        val outputAmt = amountOf(firstText(root, "output"))
        val executed = when (stable) {
            leg.fromSymbol -> inputAmt
            leg.toSymbol -> outputAmt
            else -> null
        } ?: leg.notionalUsd

        val txRef = firstText(root, "transactionHash", "txHash", "hash", "tx", "transaction")
        val statusText = firstText(root, "status", "state")?.lowercase()
        val explicitOk = root.path("success").takeIf { it.isBoolean }?.asBoolean()
        // Only mined-success statuses count. "broadcast"/"submitted"/"pending" are NOT confirmed — a
        // broadcast tx can still revert; the post-swap balance re-read is the source of truth.
        val success = explicitOk ?: when (statusText) {
            "success", "confirmed", "completed", "done" -> true
            "failed", "error", "reverted", "broadcast", "submitted", "pending" -> false
            else -> txRef != null // an executed swap returns a tx hash and no status field
        }
        if (!success) {
            log.warn("twak swap not confirmed: no tx hash or success status in the output.")
        }
        return Fill(
            leg = leg,
            executedNotionalUsd = executed,
            price = price,
            success = success,
            txRef = txRef,
            error = if (success) null else "twak result not confirmed (status=${statusText ?: "n/a"}, no tx hash)",
        )
    }

    /** Extract the first JSON object from stdout, ignoring any human-readable preamble line. */
    private fun extractJsonObject(s: String): String? {
        val start = s.indexOf('{')
        val end = s.lastIndexOf('}')
        return if (start in 0 until end) s.substring(start, end + 1) else null
    }

    /** First numeric token of a value like "5.004721966410006218 USDT". */
    private fun amountOf(text: String?): BigDecimal? =
        text?.trim()?.substringBefore(' ')?.let { runCatching { BigDecimal(it.replace(",", "")) }.getOrNull() }

    /** Clamp each leg to the per-swap real-money ceiling (independent of the risk engine). */
    internal fun capLegs(legs: List<RebalanceLeg>): List<RebalanceLeg> {
        val cap = execution.maxSwapNotional
        return legs.map { leg ->
            if (leg.notionalUsd > cap) {
                log.warn(
                    "Leg {}→{} notional {} exceeds the per-swap cap {} — capping; the target may not be " +
                        "reached this cycle and the remainder carries to the next.",
                    leg.fromSymbol, leg.toSymbol, leg.notionalUsd, cap,
                )
                leg.copy(notionalUsd = cap, reason = "${leg.reason} [capped to $cap per-swap real-money safety limit]")
            } else {
                leg
            }
        }
    }

    private fun firstText(root: JsonNode, vararg names: String): String? =
        names.asSequence()
            .map { root.path(it) }
            .firstOrNull { it.isValueNode && !it.isNull && it.asText().isNotBlank() }
            ?.asText()
}
