package com.capo.rebalance

import com.capo.domain.ApprovedAllocation
import com.capo.domain.Position
import com.capo.domain.PortfolioState
import com.capo.domain.Regime
import com.capo.domain.Weight
import com.capo.risk.PolicyConfig
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Tests the min-rebalance threshold, normal legs, and halt liquidation. */
class RebalancePlannerTest {

    private val config = PolicyConfig(
        allowlist = setOf("WBNB", "BTCB", "USDT"),
        stableSymbol = "USDT",
        maxPositionWeight = BigDecimal("0.25"),
        riskCapRiskOn = BigDecimal("0.80"),
        riskCapNeutral = BigDecimal("0.50"),
        riskCapRiskOff = BigDecimal("0.20"),
        maxDrawdown = BigDecimal("0.15"),
        minRebalanceDelta = BigDecimal("0.05"),
    )
    private val planner = RebalancePlanner(config)

    /** Build a state at NAV 100 from explicit per-symbol USD values. */
    private fun stateFrom(vararg pos: Pair<String, String>): PortfolioState {
        val positions = pos.map { Position(it.first, BigDecimal.ONE, BigDecimal(it.second)) }
        val nav = positions.fold(BigDecimal.ZERO) { a, p -> a + p.valueUsd }
        return PortfolioState(
            cycle = 1, asOf = Instant.EPOCH, navUsd = nav, peakNavUsd = nav,
            positions = positions, stableSymbol = "USDT",
        )
    }

    private fun target(vararg w: Pair<String, String>) =
        ApprovedAllocation(w.associate { it.first to (BigDecimal(it.second) as Weight) }, Regime.NEUTRAL)

    @Test
    fun `sub-threshold deviation produces a no-op`() {
        val state = stateFrom("WBNB" to "20", "USDT" to "80")          // current WBNB 0.20
        val plan = planner.plan(target("WBNB" to "0.22", "USDT" to "0.78"), state) // dev 0.02 < 0.05
        assertTrue(plan.isNoOp)
        assertTrue(plan.legs.isEmpty())
    }

    @Test
    fun `over-threshold deviation emits a buy leg routed from stable`() {
        val state = stateFrom("WBNB" to "20", "USDT" to "80")          // current WBNB 0.20
        val plan = planner.plan(target("WBNB" to "0.30", "USDT" to "0.70"), state) // dev +0.10
        assertTrue(!plan.isNoOp)
        assertEquals(1, plan.legs.size)
        val leg = plan.legs.single()
        assertEquals("USDT", leg.fromSymbol)
        assertEquals("WBNB", leg.toSymbol)
        // 0.10 of NAV 100 = 10 USD
        assertEquals(0, BigDecimal("10").compareTo(leg.notionalUsd))
    }

    @Test
    fun `over-threshold reduction emits a sell leg to stable`() {
        val state = stateFrom("WBNB" to "40", "USDT" to "60")          // current WBNB 0.40
        val plan = planner.plan(target("WBNB" to "0.25", "USDT" to "0.75"), state) // dev -0.15
        val leg = plan.legs.single()
        assertEquals("WBNB", leg.fromSymbol)
        assertEquals("USDT", leg.toSymbol)
        assertEquals(0, BigDecimal("15").compareTo(leg.notionalUsd))
    }

    @Test
    fun `halt liquidation forces all risk to stable ignoring threshold`() {
        val state = stateFrom("WBNB" to "3", "BTCB" to "2", "USDT" to "95") // tiny risk, below threshold
        // halt target is 100% stable; forceExecute bypasses the anti-churn threshold
        val plan = planner.plan(target("USDT" to "1.0"), state, forceExecute = true)
        assertTrue(!plan.isNoOp)
        assertEquals(setOf("WBNB", "BTCB"), plan.legs.map { it.fromSymbol }.toSet())
        assertTrue(plan.legs.all { it.toSymbol == "USDT" })
    }
}
