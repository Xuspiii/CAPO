package com.capo.agent.llm

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** Confirms the low-temperature wiring without needing a live LLM. */
class LlmOptionsFactoryTest {

    @Test
    fun `temperature is set on the default-model options`() {
        assertEquals(0.0, LlmOptionsFactory.defaultModel(0.0).temperature)
        assertEquals(0.2, LlmOptionsFactory.defaultModel(0.2).temperature)
    }
}
