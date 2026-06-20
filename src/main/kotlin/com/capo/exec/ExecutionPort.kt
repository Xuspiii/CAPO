package com.capo.exec

import com.capo.domain.ExecutionReport
import com.capo.domain.MarketSnapshot
import com.capo.domain.Position
import com.capo.domain.PortfolioState
import com.capo.domain.RebalancePlan

/** The execution seam: paper and on-chain adapters are interchangeable by config behind this interface. */
interface ExecutionPort {
    /** True for simulated execution; false for real on-chain execution. */
    val isPaper: Boolean

    /** Execute [plan] against [state], returning the fills and resulting holdings. */
    fun execute(plan: RebalancePlan, state: PortfolioState, snapshot: MarketSnapshot): ExecutionReport

    /** First-cycle bootstrap: actual on-chain holdings restricted to [universe] ∪ [stableSymbol]; null for paper or on read failure. */
    fun chainHoldings(universe: List<String>, stableSymbol: String): List<Position>? = null
}
