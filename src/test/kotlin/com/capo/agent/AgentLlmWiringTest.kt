package com.capo.agent

import com.capo.agent.llm.EmbabelAllocationProposer
import com.capo.agent.llm.EmbabelRegimeClassifier
import com.capo.loop.CycleRunner
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/**
 * Proves the opt-in LLM brain path wires and boots (capo.brain=llm) WITHOUT calling the LLM — the
 * Embabel brain beans construct against the injectable AiBuilder. Catches wiring regressions on the
 * path we cannot exercise live without an ANTHROPIC_API_KEY.
 */
@SpringBootTest(properties = ["capo.brain=llm"])
class AgentLlmWiringTest {

    @Autowired lateinit var regimeClassifier: RegimeClassifier
    @Autowired lateinit var allocationProposer: AllocationProposer
    @Autowired lateinit var cycleRunner: CycleRunner

    @Test
    fun `llm brain selects the Embabel classifier and proposer`() {
        assertIs<EmbabelRegimeClassifier>(regimeClassifier)
        assertIs<EmbabelAllocationProposer>(allocationProposer)
        assertNotNull(cycleRunner)
    }
}
