package com.capo.agent.parse

import com.capo.domain.ProposedAllocation
import com.capo.domain.Regime
import com.capo.domain.Weight
import com.fasterxml.jackson.databind.ObjectMapper
import java.math.BigDecimal

/** Thrown when an LLM allocation response is malformed or violates the contract. */
class AllocationParseException(message: String) : RuntimeException(message)

/**
 * Strict parser for the LLM allocation JSON → typed [ProposedAllocation]. The
 * policy is **reject, never best-effort coerce**: the caller retries the LLM on failure. The
 * downstream risk engine still clamps the result, but invalid structure / unknown tokens /
 * wrong sum are rejected here so a broken response never reaches it.
 */
class AllocationParser(
    private val mapper: ObjectMapper,
    private val allowlist: Set<String>,
    /** How far the weights may sum from 1.0 before rejection (LLMs round; the engine renormalizes). */
    private val sumTolerance: BigDecimal = BigDecimal("0.01"),
) {
    fun parse(json: String, regime: Regime): ProposedAllocation {
        val root = try {
            mapper.readTree(json)
        } catch (e: Exception) {
            throw AllocationParseException("invalid JSON: ${e.message}")
        }
        val weightsNode = root.get("weights")
            ?: throw AllocationParseException("missing 'weights' object")
        if (!weightsNode.isObject) throw AllocationParseException("'weights' must be a JSON object")

        val weights = LinkedHashMap<String, Weight>()
        for ((symbol, valueNode) in weightsNode.properties()) {
            val weight = valueNode.asText().toBigDecimalOrNull()
                ?: throw AllocationParseException("non-numeric weight for '$symbol'")
            if (weight.signum() < 0) throw AllocationParseException("negative weight for '$symbol'")
            if (symbol !in allowlist) throw AllocationParseException("unknown token '$symbol' not on allowlist")
            weights[symbol] = weight
        }
        if (weights.isEmpty()) throw AllocationParseException("'weights' is empty")

        val sum = weights.values.fold(BigDecimal.ZERO) { acc, w -> acc + w }
        if ((sum - BigDecimal.ONE).abs() > sumTolerance) {
            throw AllocationParseException("weights sum to ${sum.toPlainString()}, expected ~1.0")
        }

        val rationale = root.get("rationale")?.asText().orEmpty()
        return ProposedAllocation(weights, rationale, regime)
    }
}
