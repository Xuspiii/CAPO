package com.capo.exec

import com.capo.domain.ExecutionReport
import com.capo.domain.Fill
import com.capo.domain.MONEY_MC
import com.capo.domain.MarketSnapshot
import com.capo.domain.Position
import com.capo.domain.PortfolioState
import com.capo.domain.RebalancePlan
import com.capo.domain.Usd
import com.capo.domain.Weight
import com.capo.domain.toMoneyScale
import com.capo.domain.toWeightScale
import java.math.BigDecimal

/** Deterministic simulated execution — the demo path. No network, fully reproducible. */
class PaperExecutionAdapter(
    /** Cost in basis points applied to each leg's received value (default 0 = frictionless). */
    private val slippageBps: Int = 0,
) : ExecutionPort {

    override val isPaper: Boolean = true

    override fun execute(plan: RebalancePlan, state: PortfolioState, snapshot: MarketSnapshot): ExecutionReport {
        val stable = state.stableSymbol
        val valueBySymbol = LinkedHashMap<String, Usd>()
        state.positions.forEach { valueBySymbol[it.symbol] = it.valueUsd }

        val keepFactor = BigDecimal.ONE - BigDecimal(slippageBps).divide(BigDecimal(10_000), MONEY_MC)
        val fills = ArrayList<Fill>(plan.legs.size)

        for (leg in plan.legs) {
            val outNotional = leg.notionalUsd
            val received = outNotional.multiply(keepFactor, MONEY_MC)
            valueBySymbol[leg.fromSymbol] = (valueBySymbol[leg.fromSymbol] ?: BigDecimal.ZERO) - outNotional
            valueBySymbol[leg.toSymbol] = (valueBySymbol[leg.toSymbol] ?: BigDecimal.ZERO) + received
            fills += Fill(
                leg = leg,
                executedNotionalUsd = outNotional,
                price = priceOf(leg.toSymbol, stable, snapshot),
                success = true,
                txRef = "paper",
            )
        }

        val dust = BigDecimal("0.0000001")
        val positionsAfter = valueBySymbol
            .filter { (symbol, value) -> symbol == stable || value.abs() > dust }
            .map { (symbol, value) ->
                val price = priceOf(symbol, stable, snapshot)
                val quantity = if (price.signum() > 0) value.divide(price, MONEY_MC) else BigDecimal.ZERO
                Position(symbol, quantity, value.toMoneyScale())
            }

        val nav = positionsAfter.fold(BigDecimal.ZERO) { acc, position -> acc + position.valueUsd }
        val weights: Map<String, Weight> =
            if (nav.signum() > 0) positionsAfter.associate { it.symbol to it.valueUsd.divide(nav, MONEY_MC).toWeightScale() }
            else emptyMap()

        return ExecutionReport(state.cycle, fills, weights, positionsAfter, paper = true)
    }
}
