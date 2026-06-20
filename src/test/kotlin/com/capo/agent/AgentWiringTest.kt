package com.capo.agent

import com.capo.exec.ExecutionPort
import com.capo.exec.PaperExecutionAdapter
import com.capo.loop.CycleRunner
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/**
 * Proves the full agent context boots with Embabel on the classpath and wires the default
 * (rule-based brain + paper execution) — no ANTHROPIC_API_KEY required.
 */
@SpringBootTest
class AgentWiringTest {

    @Autowired lateinit var regimeClassifier: RegimeClassifier
    @Autowired lateinit var allocationProposer: AllocationProposer
    @Autowired lateinit var executionPort: ExecutionPort
    @Autowired lateinit var cycleRunner: CycleRunner

    @Test
    fun `default wiring uses the rule-based brain and paper execution`() {
        assertIs<RuleBasedRegimeClassifier>(regimeClassifier)
        assertIs<FixedWeightAllocationProposer>(allocationProposer)
        assertIs<PaperExecutionAdapter>(executionPort)
        assertNotNull(cycleRunner)
    }
}
