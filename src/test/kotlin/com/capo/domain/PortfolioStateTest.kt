package com.capo.domain

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Math invariants for [PortfolioState.currentWeights] and [PortfolioState.currentDrawdown]. */
class PortfolioStateTest {

    private fun state(
        nav: String,
        peak: String,
        positions: List<Position>,
    ) = PortfolioState(
        cycle = 1,
        asOf = Instant.EPOCH,
        navUsd = BigDecimal(nav),
        peakNavUsd = BigDecimal(peak),
        positions = positions,
        stableSymbol = "USDT",
    )

    private fun pos(symbol: String, value: String) =
        Position(symbol, qty = BigDecimal.ONE, valueUsd = BigDecimal(value))

    @Test
    fun `currentWeights divides position value by NAV and sums to one`() {
        val s = state("100", "100", listOf(pos("USDT", "50"), pos("WBNB", "50")))
        val w = s.currentWeights()
        assertEquals(0, BigDecimal("0.5").compareTo(w["USDT"]))
        assertEquals(0, BigDecimal("0.5").compareTo(w["WBNB"]))
        val sum = w.values.fold(BigDecimal.ZERO) { acc, v -> acc + v }
        assertEquals(0, BigDecimal.ONE.compareTo(sum))
    }

    @Test
    fun `currentWeights is empty when NAV is zero`() {
        val s = state("0", "0", listOf(pos("USDT", "0")))
        assertTrue(s.currentWeights().isEmpty())
    }

    @Test
    fun `drawdown is peak minus nav over peak`() {
        val s = state("85", "100", listOf(pos("USDT", "85")))
        assertEquals(0, BigDecimal("0.15").compareTo(s.currentDrawdown()))
    }

    @Test
    fun `drawdown floors at zero when nav above peak`() {
        val s = state("120", "100", listOf(pos("USDT", "120")))
        assertEquals(0, BigDecimal.ZERO.compareTo(s.currentDrawdown()))
    }

    @Test
    fun `drawdown is zero when peak is zero`() {
        val s = state("0", "0", emptyList())
        assertEquals(0, BigDecimal.ZERO.compareTo(s.currentDrawdown()))
    }
}
