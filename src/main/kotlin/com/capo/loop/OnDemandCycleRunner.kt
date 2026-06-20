package com.capo.loop

import com.capo.config.CapoProperties
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.ExitCodeGenerator
import org.springframework.boot.SpringApplication
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.stereotype.Component
import kotlin.system.exitProcess

/** Runs exactly one rebalance cycle at startup then shuts down, when `capo.run-once=true` or `--run-cycle` is set. */
@Component
class OnDemandCycleRunner(
    private val cycleService: CycleService,
    private val properties: CapoProperties,
    private val context: ConfigurableApplicationContext,
) : ApplicationRunner {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun run(args: ApplicationArguments) {
        val triggered = properties.runOnce || args.containsOption("run-cycle")
        if (!triggered) return

        log.info("On-demand trigger: running one rebalance cycle…")
        cycleService.runOneCycle()
        log.info("One-shot cycle finished; shutting down.")
        exitProcess(SpringApplication.exit(context, ExitCodeGenerator { 0 }))
    }
}
