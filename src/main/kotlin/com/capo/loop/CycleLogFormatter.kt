package com.capo.loop

import com.capo.risk.RiskDecision

/** Renders a completed [CycleResult] into a per-cycle markdown decision log and a one-line CSV summary. */
object CycleLogFormatter {

    /** CSV columns match [com.capo.state.PortfolioStateStore.CSV_HEADER]. */
    fun csvRow(result: CycleResult): String {
        val state = result.state
        return listOf(
            state.cycle,
            state.asOf,
            state.navUsd.toPlainString(),
            state.peakNavUsd.toPlainString(),
            state.currentDrawdown().toPlainString(),
            state.lastRegime ?: "n/a",
            state.halted,
        ).joinToString(",")
    }

    fun markdown(result: CycleResult): String {
        val state = result.state
        val builder = StringBuilder()
        builder.appendLine("# Cycle ${state.cycle} — ${state.asOf}").appendLine()
        builder.appendLine("- **Regime:** ${result.assessment.regime} — ${result.assessment.rationale}")
        builder.appendLine(
            "- **NAV:** ${state.navUsd.toPlainString()}  |  **Peak:** ${state.peakNavUsd.toPlainString()}  " +
                "|  **Drawdown:** ${state.currentDrawdown().toPlainString()}  |  **Halted:** ${state.halted}",
        )

        val (decisionLine, clampNotes) = when (val decision = result.decision) {
            is RiskDecision.Approved -> "Approved" to decision.allocation.clampNotes
            is RiskDecision.Halt ->
                "HALT (${decision.reason}, drawdown ${decision.drawdownAtHalt.toPlainString()})" to
                    decision.liquidationTarget.clampNotes
        }
        builder.appendLine("- **Decision:** $decisionLine")

        if (clampNotes.isNotEmpty()) {
            builder.appendLine().appendLine("**Clamp notes:**")
            clampNotes.forEach { builder.appendLine("- $it") }
        }

        builder.appendLine().appendLine(
            "**Target weights:** " +
                result.plan.targetWeights.entries.joinToString(", ") { "${it.key}=${it.value.toPlainString()}" },
        )

        builder.appendLine().appendLine(
            "**Plan:** " + if (result.plan.isNoOp) "no-op (below rebalance threshold)" else "${result.plan.legs.size} leg(s)",
        )
        result.plan.legs.forEach {
            builder.appendLine("- ${it.fromSymbol} → ${it.toSymbol} ${it.notionalUsd.toPlainString()} (${it.reason})")
        }

        if (result.report.fills.isNotEmpty()) {
            builder.appendLine()
                .appendLine("**Fills:** ${result.report.fills.size} (${if (result.report.paper) "paper" else "on-chain"})")
        }
        return builder.toString()
    }
}
