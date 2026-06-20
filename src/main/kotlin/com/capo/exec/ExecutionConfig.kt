package com.capo.exec

import com.capo.config.CapoProperties
import com.capo.config.ExecutionMode
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Selects the active [ExecutionPort] from `capo.execution.mode`. This is the single switch that
 * turns the agent from a safe paper demo into a real-money executor — flipping one config value,
 * with no change to the engine, planner, or loop.
 */
@Configuration
class ExecutionConfig {

    private val log = LoggerFactory.getLogger(javaClass)

    @Bean
    fun executionPort(props: CapoProperties): ExecutionPort {
        val exec = props.execution
        return when (exec.mode) {
            ExecutionMode.PAPER -> {
                log.info("Execution mode = PAPER (simulated fills, no chain).")
                PaperExecutionAdapter()
            }
            ExecutionMode.TWAK_MAINNET -> {
                log.warn(
                    "Execution mode = TWAK_MAINNET — REAL funds on BSC mainnet via the twak CLI, " +
                        "per-swap cap {}.",
                    exec.maxSwapNotional,
                )
                TwakCliExecutionAdapter(exec)
            }
        }
    }
}
