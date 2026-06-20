package com.capo.risk

import com.capo.domain.Position
import com.capo.domain.PortfolioState
import com.capo.domain.ProposedAllocation
import com.capo.domain.Regime
import com.capo.domain.Weight
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertIs

/**
 * Exhaustive unit tests for the [RiskPolicyEngine] — each rule alone and combined.
 * Fixtures only, no network, no LLM. This is where the build budget is invested.
 */
class RiskEngineTest {

    private val config = PolicyConfig(
        allowlist = setOf("WBNB", "BTCB", "ETH", "CAKE", "USDT"),
        stableSymbol = "USDT",
        maxPositionWeight = BigDecimal("0.25"),
        riskCapRiskOn = BigDecimal("0.80"),
        riskCapNeutral = BigDecimal("0.50"),
        riskCapRiskOff = BigDecimal("0.20"),
        maxDrawdown = BigDecimal("0.15"),
        minRebalanceDelta = BigDecimal("0.05"),
    )
    private val engine = RiskPolicyEngine(config)

    // ── helpers ─────────────────────────────────────────────────────────────────────────────

    /** Healthy state (no drawdown, not halted) so rules 1–3 run. */
    private fun healthy(halted: Boolean = false) = PortfolioState(
        cycle = 1, asOf = Instant.EPOCH,
        navUsd = BigDecimal("100"), peakNavUsd = BigDecimal("100"),
        positions = listOf(Position("USDT", BigDecimal.ONE, BigDecimal("100"))),
        stableSymbol = "USDT", halted = halted,
    )

    /** State with a given NAV vs a peak of 100, to drive the drawdown breaker. */
    private fun withDrawdown(nav: String, halted: Boolean = false) = PortfolioState(
        cycle = 1, asOf = Instant.EPOCH,
        navUsd = BigDecimal(nav), peakNavUsd = BigDecimal("100"),
        positions = listOf(Position("USDT", BigDecimal.ONE, BigDecimal(nav))),
        stableSymbol = "USDT", halted = halted,
    )

    private fun proposal(regime: Regime, vararg w: Pair<String, String>) =
        ProposedAllocation(w.associate { it.first to BigDecimal(it.second) }, "test", regime)

    private fun approved(d: RiskDecision) = assertIs<RiskDecision.Approved>(d).allocation

    private fun sumOf(weights: Map<String, Weight>): BigDecimal =
        weights.values.fold(BigDecimal.ZERO) { acc, v -> acc + v }

    private fun assertSumsToOne(weights: Map<String, Weight>) =
        assertEquals(0, BigDecimal.ONE.compareTo(sumOf(weights)), "weights must sum to 1.0, got ${sumOf(weights)}")

    private fun assertClose(expected: String, actual: Weight?, tol: String = "0.000001") {
        requireNotNull(actual) { "expected ~$expected but weight was absent" }
        val diff = BigDecimal(expected).subtract(actual).abs()
        assertTrue(diff <= BigDecimal(tol), "expected ~$expected, got $actual (diff $diff)")
    }

    // ── Rule 1: allowlist ─────────────────────────────────────────────────────────────────

    @Test
    fun `T1 off-list token is zeroed and redistributed to stable`() {
        val d = engine.evaluate(proposal(Regime.RISK_ON, "DOGE" to "0.2", "WBNB" to "0.2", "USDT" to "0.6"), healthy())
        val a = approved(d)
        assertTrue(a.weights["DOGE"] == null, "off-list token must not appear")
        assertClose("0.2", a.weights["WBNB"])
        assertClose("0.8", a.weights["USDT"])
        assertSumsToOne(a.weights)
        assertTrue(a.clampNotes.any { it.contains("DOGE") })
    }

    // ── Rule 2: per-position cap ────────────────────────────────────────────────────────────

    @Test
    fun `T2 single over-cap position is clamped`() {
        val d = engine.evaluate(proposal(Regime.RISK_ON, "WBNB" to "0.40", "USDT" to "0.60"), healthy())
        val a = approved(d)
        assertClose("0.25", a.weights["WBNB"])
        assertClose("0.75", a.weights["USDT"])
        assertSumsToOne(a.weights)
        assertTrue(a.clampNotes.any { it.contains("Per-position cap") })
    }

    @Test
    fun `T3 multiple over-cap positions are each clamped`() {
        val d = engine.evaluate(proposal(Regime.RISK_ON, "WBNB" to "0.4", "BTCB" to "0.4", "USDT" to "0.2"), healthy())
        val a = approved(d)
        assertClose("0.25", a.weights["WBNB"])
        assertClose("0.25", a.weights["BTCB"])
        assertClose("0.5", a.weights["USDT"])
        assertSumsToOne(a.weights)
    }

    // ── Rule 3: regime exposure cap ─────────────────────────────────────────────────────────

    @Test
    fun `T4 risk-on regime cap scales risk down to 0_80`() {
        // risk sum 0.95 > 0.80 → scale proportionally; stable absorbs to 0.20
        val d = engine.evaluate(
            proposal(Regime.RISK_ON, "WBNB" to "0.25", "BTCB" to "0.25", "ETH" to "0.25", "CAKE" to "0.20"),
            healthy(),
        )
        val a = approved(d)
        val risk = BigDecimal.ONE - a.weights["USDT"]!!
        assertClose("0.80", risk)
        assertClose("0.20", a.weights["USDT"])
        assertSumsToOne(a.weights)
        assertTrue(a.clampNotes.any { it.contains("Regime cap") })
    }

    @Test
    fun `T5 neutral and risk-off regime caps enforced`() {
        val neutral = approved(engine.evaluate(
            proposal(Regime.NEUTRAL, "WBNB" to "0.25", "BTCB" to "0.25", "ETH" to "0.25"), healthy()))
        assertClose("0.5", neutral.weights["USDT"])
        assertSumsToOne(neutral.weights)

        val riskOff = approved(engine.evaluate(
            proposal(Regime.RISK_OFF, "WBNB" to "0.25", "BTCB" to "0.25", "ETH" to "0.25"), healthy()))
        assertClose("0.8", riskOff.weights["USDT"])
        assertSumsToOne(riskOff.weights)
    }

    // ── Rule 0: drawdown breaker ────────────────────────────────────────────────────────────

    @Test
    fun `T6 drawdown over threshold halts and liquidates to stable`() {
        val d = engine.evaluate(proposal(Regime.RISK_ON, "WBNB" to "0.5", "USDT" to "0.5"), withDrawdown("84"))
        val h = assertIs<RiskDecision.Halt>(d)
        assertEquals(HaltReason.DRAWDOWN_BREAKER, h.reason)
        assertClose("1.0", h.liquidationTarget.weights["USDT"])
        assertEquals(1, h.liquidationTarget.weights.size)
        assertClose("0.16", h.drawdownAtHalt)
    }

    @Test
    fun `T7 drawdown exactly at threshold trips the breaker`() {
        val d = engine.evaluate(proposal(Regime.RISK_ON, "WBNB" to "0.5", "USDT" to "0.5"), withDrawdown("85"))
        assertIs<RiskDecision.Halt>(d)
    }

    @Test
    fun `T8 drawdown just below threshold does not trip`() {
        val d = engine.evaluate(proposal(Regime.RISK_ON, "WBNB" to "0.2", "USDT" to "0.8"), withDrawdown("85.01"))
        assertIs<RiskDecision.Approved>(d)
    }

    @Test
    fun `T9 already-halted stays halted even after drawdown recovers`() {
        val d = engine.evaluate(proposal(Regime.RISK_ON, "WBNB" to "0.2", "USDT" to "0.8"), healthy(halted = true))
        assertIs<RiskDecision.Halt>(d)
    }

    // ── Combined & invariants ───────────────────────────────────────────────────────────────

    @Test
    fun `T10 combined off-list plus over-cap plus regime cap apply in order`() {
        // RISK_OFF cap 0.20. DOGE off-list; WBNB/BTCB over per-position cap.
        val d = engine.evaluate(
            proposal(Regime.RISK_OFF, "DOGE" to "0.3", "WBNB" to "0.4", "BTCB" to "0.3"), healthy())
        val a = approved(d)
        // After: DOGE→0; WBNB,BTCB→0.25 each (sum 0.5); regime scale ×0.4 → 0.10 each; stable 0.80.
        assertClose("0.10", a.weights["WBNB"])
        assertClose("0.10", a.weights["BTCB"])
        assertClose("0.80", a.weights["USDT"])
        assertSumsToOne(a.weights)
        assertTrue(a.clampNotes.size >= 3)
    }

    @Test
    fun `T11 already-compliant proposal is unchanged with no notes`() {
        val d = engine.evaluate(proposal(Regime.RISK_ON, "WBNB" to "0.2", "BTCB" to "0.2", "USDT" to "0.6"), healthy())
        val a = approved(d)
        assertClose("0.2", a.weights["WBNB"])
        assertClose("0.2", a.weights["BTCB"])
        assertClose("0.6", a.weights["USDT"])
        assertTrue(a.clampNotes.isEmpty(), "compliant proposal should produce no clamp notes")
        assertSumsToOne(a.weights)
    }

    @Test
    fun `T12 all-stable proposal is untouched`() {
        val d = engine.evaluate(proposal(Regime.RISK_OFF, "USDT" to "1.0"), healthy())
        val a = approved(d)
        assertClose("1.0", a.weights["USDT"])
        assertTrue(a.clampNotes.isEmpty())
        assertSumsToOne(a.weights)
    }

    @Test
    fun `T13 property - random valid proposals always sum to one after clamping`() {
        val rng = Random(42)
        val tokens = listOf("WBNB", "BTCB", "ETH", "CAKE", "USDT", "DOGE") // includes one off-list
        val regimes = Regime.entries
        repeat(500) {
            val raw = tokens.associateWith { BigDecimal(rng.nextDouble(0.0, 1.0)) }
            val total = raw.values.fold(BigDecimal.ZERO) { a, b -> a + b }
            val normalized = raw.mapValues { (it.value.divide(total, com.capo.domain.MONEY_MC)) }
            val d = engine.evaluate(ProposedAllocation(normalized, "rand", regimes[rng.nextInt(regimes.size)]), healthy())
            assertSumsToOne(approved(d).weights)
        }
    }

    @Test
    fun `T14 per-position and regime caps both hold simultaneously`() {
        val d = engine.evaluate(proposal(Regime.RISK_ON, "WBNB" to "0.5", "BTCB" to "0.5"), healthy())
        val a = approved(d)
        // each clamped to 0.25 (sum 0.5 ≤ 0.80 cap, so no regime scaling); stable 0.5
        assertClose("0.25", a.weights["WBNB"])
        assertClose("0.25", a.weights["BTCB"])
        assertClose("0.5", a.weights["USDT"])
        a.weights.filterKeys { it != "USDT" }.values.forEach {
            assertTrue(it <= BigDecimal("0.25"), "no risk weight may exceed maxPositionWeight")
        }
        assertSumsToOne(a.weights)
    }
}
