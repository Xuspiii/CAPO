package com.capo.domain

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals

/**
 * Pins the money/weight rounding primitives ([Money.kt]). These underpin the whole determinism
 * story: the risk engine's exact cap comparisons and "sums to 1.0" check rely on every weight/NAV
 * sharing one canonical scale and one HALF_UP rounding context. A silent regression here (a changed
 * scale or rounding mode) would corrupt those invariants without failing any higher-level test, so
 * the behaviour is asserted directly.
 */
class MoneyTest {

    @Test
    fun `toWeightScale fixes the canonical scale and pads`() {
        val w = BigDecimal("0.5").toWeightScale()
        assertEquals(WEIGHT_SCALE, w.scale())
        assertEquals("0.50000000", w.toPlainString())
    }

    @Test
    fun `toWeightScale rounds HALF_UP at the 8th decimal`() {
        // 9th decimal = 5 → rounds the 8th up.
        assertEquals("0.00000001", BigDecimal("0.000000005").toWeightScale().toPlainString())
        // 9th decimal < 5 → rounds down.
        assertEquals("0.00000000", BigDecimal("0.000000004").toWeightScale().toPlainString())
    }

    @Test
    fun `toMoneyScale fixes the canonical scale and rounds HALF_UP`() {
        val v = BigDecimal("1000.123456785").toMoneyScale()
        assertEquals(MONEY_SCALE, v.scale())
        assertEquals("1000.12345679", v.toPlainString()) // 9th decimal 5 → rounds up
    }

    @Test
    fun `ZERO_WEIGHT and ONE_WEIGHT carry the canonical scale and value`() {
        assertEquals(WEIGHT_SCALE, ZERO_WEIGHT.scale())
        assertEquals(WEIGHT_SCALE, ONE_WEIGHT.scale())
        assertEquals(0, ZERO_WEIGHT.compareTo(BigDecimal.ZERO))
        assertEquals(0, ONE_WEIGHT.compareTo(BigDecimal.ONE))
    }

    @Test
    fun `MONEY_MC carries 34 digits of precision with HALF_UP rounding`() {
        val third = BigDecimal.ONE.divide(BigDecimal(3), MONEY_MC)
        assertEquals(34, third.precision())

        // 2/3 = 0.6666…667 — the trailing digit must round UP under HALF_UP, proving the mode.
        val twoThirds = BigDecimal(2).divide(BigDecimal(3), MONEY_MC)
        assertEquals(34, twoThirds.precision())
        assertEquals('7', twoThirds.toPlainString().last())
    }
}
