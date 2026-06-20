package com.capo.agent.parse

import com.capo.domain.Regime
import com.capo.domain.RegimeAssessment
import com.fasterxml.jackson.databind.ObjectMapper
import java.time.Instant

/** Thrown when an LLM regime response is malformed or names an unknown regime. */
class RegimeParseException(message: String) : RuntimeException(message)

/**
 * Strict parser for the LLM regime JSON → typed [RegimeAssessment]. Reject, never coerce.
 * Accepts `RISK_ON`/`risk-on`/`risk on` spellings, case-insensitively.
 */
class RegimeParser(private val mapper: ObjectMapper) {
    fun parse(json: String, asOf: Instant): RegimeAssessment {
        val root = try {
            mapper.readTree(json)
        } catch (e: Exception) {
            throw RegimeParseException("invalid JSON: ${e.message}")
        }
        val raw = root.get("regime")?.asText()
            ?: throw RegimeParseException("missing 'regime'")
        val regime = try {
            Regime.valueOf(raw.trim().uppercase().replace('-', '_').replace(' ', '_'))
        } catch (e: IllegalArgumentException) {
            throw RegimeParseException("unknown regime '$raw'")
        }
        val rationale = root.get("rationale")?.asText().orEmpty()
        return RegimeAssessment(regime, rationale, asOf)
    }
}
