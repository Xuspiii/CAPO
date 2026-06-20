package com.capo.agent.llm

import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PromptLoaderTest {

    private val loader = PromptLoader()

    @Test
    fun `loads classify prompt and substitutes placeholders`() {
        val text = loader.load(
            "prompts/classify_regime.txt",
            mapOf("fearGreed" to 72, "btcDominance" to "54.1"),
        )
        assertTrue(text.contains("72"), "fearGreed value should be substituted")
        assertTrue(text.contains("54.1"), "btcDominance value should be substituted")
        assertFalse(text.contains("{fearGreed}"), "no placeholder should remain for provided keys")
        assertTrue(text.contains("RISK_ON"), "template content should be present")
    }

    @Test
    fun `missing values render as n a`() {
        val text = loader.load("prompts/classify_regime.txt", mapOf("fearGreed" to null))
        assertFalse(text.contains("{fearGreed}"))
        assertTrue(text.contains("n/a"))
    }

    @Test
    fun `loads allocation prompt`() {
        val text = loader.load("prompts/propose_allocation.txt", mapOf("stableSymbol" to "USDT"))
        assertTrue(text.contains("USDT"))
        assertTrue(text.contains("weights"))
    }
}
