package com.capo.agent.goap

import com.capo.loop.CycleService
import com.embabel.agent.api.invocation.AgentInvocation
import com.embabel.agent.core.AgentPlatform
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.ExitCodeGenerator
import org.springframework.boot.SpringApplication
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.stereotype.Component
import kotlin.system.exitProcess

/**
 * On-demand trigger for the Embabel **GOAP** path: when started with `--run-goap`, runs exactly one
 * rebalance cycle *through Embabel's planner* ([CapoRebalanceAgent]) and then exits.
 *
 * Mirrors `OnDemandCycleRunner` but routes the decision through the agent. State I/O stays here (not
 * in the agent): we load/bootstrap the prior state, hand it to the planner as a [CycleTrigger], and
 * persist the resulting [CycleOutcome] via the same [CycleService.persist] the plain loop uses — so
 * both paths write `data/` identically. Only loaded when `capo.embabel-goap=true`.
 */
@Component
@ConditionalOnProperty(name = ["capo.embabel-goap"], havingValue = "true")
class GoapCycleRunner(
    private val agentPlatform: AgentPlatform,
    private val cycleService: CycleService,
    private val context: ConfigurableApplicationContext,
) : ApplicationRunner {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun run(args: ApplicationArguments) {
        if (!args.containsOption("run-goap")) return

        log.info("GOAP trigger: running one rebalance cycle through Embabel's planner…")
        val previous = cycleService.loadOrBootstrap()

        val outcome = AgentInvocation.create(agentPlatform, CycleOutcome::class.java)
            .invoke(CycleTrigger(previous))

        cycleService.persist(outcome.result)
        log.info("GOAP one-shot cycle finished; shutting down.")
        exitProcess(SpringApplication.exit(context, ExitCodeGenerator { 0 }))
    }
}
