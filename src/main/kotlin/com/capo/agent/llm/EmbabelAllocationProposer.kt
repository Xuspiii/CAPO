package com.capo.agent.llm

import com.capo.agent.AllocationProposer
import com.capo.domain.MarketSnapshot
import com.capo.domain.ProposedAllocation
import com.capo.domain.Regime
import com.capo.domain.Weight
import com.capo.domain.toWeightScale
import com.embabel.agent.api.common.AiBuilder
import java.math.BigDecimal

/**
 * LLM-backed allocation proposer using Embabel's typed output. Produces a
 * [ProposedAllocation] from the model; it carries no enforcement of its own because the
 * deterministic risk engine clamps/rejects it downstream. Active only when `capo.brain=llm`.
 *
 * Weights are converted Double→BigDecimal via the string form to avoid binary-float noise; the
 * engine renormalizes so the final approved weights sum to exactly 1.0.
 */
class EmbabelAllocationProposer(
    private val aiBuilder: AiBuilder,
    private val universe: List<String>,
    private val stableSymbol: String,
    temperature: Double = 0.0,
    private val promptLoader: PromptLoader = PromptLoader(),
) : AllocationProposer {

    private val llmOptions = LlmOptionsFactory.defaultModel(temperature)

    override fun propose(
        snapshot: MarketSnapshot,
        regime: Regime,
        currentWeights: Map<String, Weight>,
    ): ProposedAllocation {
        val prompt = promptLoader.load(
            "prompts/propose_allocation.txt",
            mapOf(
                "regime" to regime,
                "universe" to universe.joinToString(", "),
                "stableSymbol" to stableSymbol,
                "currentWeights" to currentWeights.entries.joinToString(", ") { "${it.key}=${it.value.toPlainString()}" }
                    .ifEmpty { "none (bootstrap)" },
                "tokenSignals" to tokenSignals(snapshot),
            ),
        )
        val result = aiBuilder.ai().withLlm(llmOptions).createObject(prompt, LlmAllocationResult::class.java)
        val weights: Map<String, Weight> = result.weights.mapValues { (_, weight) -> BigDecimal(weight.toString()).toWeightScale() }
        return ProposedAllocation(weights, result.rationale, regime)
    }

    private fun tokenSignals(snapshot: MarketSnapshot): String =
        snapshot.quotes.values.joinToString("; ") { quote ->
            "${quote.symbol}: price=${quote.priceUsd} 24h=${quote.pctChange24h ?: "n/a"} rsi=${quote.rsi ?: "n/a"} macd=${quote.macd ?: "n/a"}"
        }.ifEmpty { "n/a" }
}
