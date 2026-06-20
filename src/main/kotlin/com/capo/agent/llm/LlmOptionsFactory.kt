package com.capo.agent.llm

import com.embabel.common.ai.model.LlmOptions

/**
 * Builds the [LlmOptions] for CAPO's judgment calls: the platform default model (set via
 * `embabel.models.default-llm`) with an explicit **low temperature** for reproducible, conservative
 * decisions. Separated out so the temperature wiring is unit-testable without an LLM.
 */
object LlmOptionsFactory {
    fun defaultModel(temperature: Double): LlmOptions =
        LlmOptions.withDefaultLlm().withTemperature(temperature)
}
