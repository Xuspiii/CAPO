package com.capo.domain

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * Money / weight primitives for CAPO.
 *
 * Weights, NAV and prices are [BigDecimal], never [Double]: the risk engine compares them
 * exactly against caps and asserts "sums to 1.0", and `Double` accumulation drift
 * (0.1 + 0.2 != 0.3) would silently break those checks. Determinism and auditability are the
 * product, so all arithmetic flows through one shared [MONEY_MC] context
 * and one canonical [WEIGHT_SCALE].
 */

/** A portfolio weight: a fraction in [0, 1]. */
typealias Weight = BigDecimal

/** A value denominated in the stablecoin (used as the USD-equivalent unit for NAV). */
typealias Usd = BigDecimal

/** Decimal places every weight is rounded to, so a set of weights sums and compares exactly. */
const val WEIGHT_SCALE: Int = 8

/** Decimal places NAV / position values are rounded to, so scale doesn't grow across cycles. */
const val MONEY_SCALE: Int = 8

/** Shared rounding context for all weight/NAV arithmetic — deterministic by design. */
val MONEY_MC: MathContext = MathContext(34, RoundingMode.HALF_UP)

val ZERO_WEIGHT: Weight = BigDecimal.ZERO.setScale(WEIGHT_SCALE)
val ONE_WEIGHT: Weight = BigDecimal.ONE.setScale(WEIGHT_SCALE)

/** Round a weight to the canonical [WEIGHT_SCALE]. */
fun Weight.toWeightScale(): Weight = this.setScale(WEIGHT_SCALE, RoundingMode.HALF_UP)

/** Round a monetary value (NAV / position value) to the canonical [MONEY_SCALE]. */
fun Usd.toMoneyScale(): Usd = this.setScale(MONEY_SCALE, RoundingMode.HALF_UP)
