package com.capo.loop

import com.capo.domain.ApprovedAllocation
import com.capo.domain.ExecutionReport
import com.capo.domain.Position
import com.capo.domain.PortfolioState
import com.capo.domain.RebalanceLeg
import com.capo.domain.RebalancePlan
import com.capo.domain.Regime
import com.capo.domain.RegimeAssessment
import com.capo.risk.RiskDecision
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CycleLogFormatterTest {

    private fun result(): CycleResult {
        val weights = mapOf("WBNB" to BigDecimal("0.2"), "USDT" to BigDecimal("0.8"))
        val state = PortfolioState(
            cycle = 1, asOf = Instant.parse("2026-06-19T00:00:00Z"),
            navUsd = BigDecimal("1000"), peakNavUsd = BigDecimal("1000"),
            positions = listOf(Position("USDT", BigDecimal("1000"), BigDecimal("1000"))),
            stableSymbol = "USDT", lastRegime = Regime.RISK_ON,
        )
        return CycleResult(
            state = state,
            decision = RiskDecision.Approved(ApprovedAllocation(weights, Regime.RISK_ON, listOf("Per-position cap: 'WBNB' clamped"))),
            assessment = RegimeAssessment(Regime.RISK_ON, "greed high", state.asOf),
            plan = RebalancePlan(listOf(RebalanceLeg("USDT", "WBNB", BigDecimal("200"), "buy WBNB")), weights, isNoOp = false),
            report = ExecutionReport(1, emptyList(), weights, state.positions, paper = true),
        )
    }

    @Test
    fun `markdown contains the key cycle facts`() {
        val md = CycleLogFormatter.markdown(result())
        assertTrue(md.contains("# Cycle 1"))
        assertTrue(md.contains("RISK_ON"))
        assertTrue(md.contains("greed high"))
        assertTrue(md.contains("Approved"))
        assertTrue(md.contains("Per-position cap"))
        assertTrue(md.contains("USDT → WBNB"))
    }

    @Test
    fun `csv row has the seven summary columns starting with the cycle number`() {
        val row = CycleLogFormatter.csvRow(result())
        assertEquals(7, row.split(",").size)
        assertTrue(row.startsWith("1,"))
        assertTrue(row.contains("RISK_ON"))
    }
}
