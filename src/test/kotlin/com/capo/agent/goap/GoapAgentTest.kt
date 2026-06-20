package com.capo.agent.goap

import com.capo.loop.CycleRunner
import com.embabel.agent.api.invocation.AgentInvocation
import com.embabel.agent.core.AgentPlatform
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Proves the Embabel GOAP agent ([CapoRebalanceAgent]) actually runs end-to-end through the
 * planner, and that the planner-driven path produces the **same** result as the plain
 * [CycleRunner.runCycle] for the same input — i.e. the agent adds an Embabel orchestration story
 * without changing behaviour. Boots with `capo.embabel-goap=true` and the default rule-based brain
 * + paper execution + fixture CMC data, so it is deterministic and needs no API key, network, or chain.
 */
// `capo.cmc.api-key=` blanks any key from secrets.properties (inlined test properties take
// precedence), so AgentConfig wires the offline FixtureCmcClient → the test is deterministic and
// network-free (no live CMC, no API key needed).
@SpringBootTest(properties = ["capo.embabel-goap=true", "capo.brain=rule-based", "capo.cmc.api-key="])
class GoapAgentTest {

    @Autowired lateinit var agentPlatform: AgentPlatform
    @Autowired lateinit var cycleRunner: CycleRunner

    @Test
    fun `GOAP agent runs the full cycle through the planner and matches CycleRunner`() {
        val previous = cycleRunner.bootstrap(BigDecimal("1000"))

        // Drive the cycle through Embabel's planner (CycleTrigger → … → CycleOutcome).
        val outcome = AgentInvocation.create(agentPlatform, CycleOutcome::class.java)
            .invoke(CycleTrigger(previous))
        val viaGoap = outcome.result

        // The plain, already-tested composition for the same input.
        val direct = cycleRunner.runCycle(previous)

        assertEquals(direct.assessment.regime, viaGoap.assessment.regime)
        assertEquals(direct.state.halted, viaGoap.state.halted)
        assertEquals(direct.plan.legs.size, viaGoap.plan.legs.size)
        assertEquals(direct.state.cycle, viaGoap.state.cycle)
        assertTrue(
            direct.state.navUsd.compareTo(viaGoap.state.navUsd) == 0,
            "NAV via GOAP (${viaGoap.state.navUsd}) should equal NAV via CycleRunner (${direct.state.navUsd})",
        )
    }
}
