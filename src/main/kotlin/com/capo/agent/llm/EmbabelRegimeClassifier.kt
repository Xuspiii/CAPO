package com.capo.agent.llm

import com.capo.agent.RegimeClassifier
import com.capo.domain.MarketSnapshot
import com.capo.domain.RegimeAssessment
import com.embabel.agent.api.common.AiBuilder

/**
 * LLM-backed regime classifier using Embabel's model platform. Calls the configured Claude model with
 * a strict-JSON prompt and binds the reply into [LlmRegimeResult] via Embabel's typed `createObject`
 * (no manual parsing). Active only when `capo.brain=llm`; otherwise the rule-based classifier is the
 * fallback.
 */
class EmbabelRegimeClassifier(
    private val aiBuilder: AiBuilder,
    temperature: Double = 0.0,
    private val promptLoader: PromptLoader = PromptLoader(),
) : RegimeClassifier {

    private val llmOptions = LlmOptionsFactory.defaultModel(temperature)

    override fun classify(snapshot: MarketSnapshot): RegimeAssessment {
        val prompt = promptLoader.load(
            "prompts/classify_regime.txt",
            mapOf(
                "fearGreed" to snapshot.fearGreed,
                "btcDominance" to snapshot.btcDominance,
                "altcoinSeasonIndex" to snapshot.altcoinSeasonIndex,
                "derivatives" to snapshot.derivativesSummary,
                "trendingNarratives" to snapshot.trendingNarratives.joinToString(", ").ifEmpty { "n/a" },
                "tokenSignals" to tokenSignals(snapshot),
            ),
        )
        val result = aiBuilder.ai().withLlm(llmOptions).createObject(prompt, LlmRegimeResult::class.java)
        return RegimeAssessment(result.regime, result.rationale, snapshot.asOf)
    }

    private fun tokenSignals(snapshot: MarketSnapshot): String =
        snapshot.quotes.values.joinToString("; ") { quote ->
            "${quote.symbol}: price=${quote.priceUsd} 24h=${quote.pctChange24h ?: "n/a"} rsi=${quote.rsi ?: "n/a"} macd=${quote.macd ?: "n/a"}"
        }.ifEmpty { "n/a" }
}
