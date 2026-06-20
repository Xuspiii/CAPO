package com.capo.agent.llm

import com.capo.domain.Regime

/**
 * Typed targets for Embabel's `createObject(prompt, T)` — the LLM response is bound straight into
 * these (no manual JSON parsing). Defaults make them Jackson-instantiable. They are mapped to the
 * domain types in the Embabel brain; the deterministic risk engine then governs the result, so
 * these intentionally carry no caps/limits of their own.
 */
data class LlmRegimeResult(
    val regime: Regime,
    val rationale: String = "",
)

data class LlmAllocationResult(
    val weights: Map<String, Double> = emptyMap(),
    val rationale: String = "",
)
