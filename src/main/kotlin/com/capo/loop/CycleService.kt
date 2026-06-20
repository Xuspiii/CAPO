package com.capo.loop

import com.capo.config.CapoProperties
import com.capo.config.ExecutionMode
import com.capo.domain.PortfolioState
import com.capo.state.PortfolioStateStore
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/** Runs one rebalance cycle and persists it: load (or bootstrap) → [CycleRunner] → save state + decision log. */
@Service
class CycleService(
    private val cycleRunner: CycleRunner,
    private val store: PortfolioStateStore,
    private val properties: CapoProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun runOneCycle(): CycleResult {
        // A leftover lock means a prior real cycle may have fired swaps without recording them — refuse
        // until reconciled. PAPER is exempt.
        val realExecution = properties.execution.mode != ExecutionMode.PAPER
        if (realExecution && store.cycleLockHeld()) {
            throw IllegalStateException(
                "Refusing to run: a previous real-execution cycle did not complete " +
                    "(${store.cycleLockInfo()}). On-chain swaps may have executed without being recorded — " +
                    "reconcile the wallet against data/state.json, then delete data/.cycle-lock to resume.",
            )
        }

        val previous = loadOrBootstrap()
        if (realExecution) store.acquireCycleLock(previous.cycle + 1)
        val result = cycleRunner.runCycle(previous) // a crash here intentionally retains the lock
        persist(result)
        if (realExecution) store.releaseCycleLock() // released only after a clean, persisted cycle
        return result
    }

    fun loadOrBootstrap(): PortfolioState {
        store.load()?.let { return it }
        if (properties.execution.mode != ExecutionMode.PAPER) {
            // null = balance read FAILED (≠ empty wallet) → refuse rather than assume an all-stable wallet.
            val holdings = cycleRunner.chainHoldings()
                ?: throw IllegalStateException(
                    "Refusing to bootstrap a real run: could not read on-chain balances. Check the " +
                        "twak CLI / credentials and retry (assuming an all-stable wallet could mis-size swaps).",
                )
            if (holdings.isNotEmpty()) {
                log.info("Bootstrapping from on-chain wallet: {} in-universe position(s).", holdings.size)
                return cycleRunner.bootstrapFrom(holdings)
            }
            log.warn("On-chain wallet holds nothing in-universe — using capo.initial-nav-usd={}.", properties.initialNavUsd)
        }
        return cycleRunner.bootstrap(properties.initialNavUsd)
    }

    fun persist(result: CycleResult) {
        store.save(result.state)
        store.appendCycleLog(result.state.cycle, CycleLogFormatter.markdown(result), CycleLogFormatter.csvRow(result))
        log.info(
            "Cycle {} complete: regime={} nav={} drawdown={} halted={}",
            result.state.cycle,
            result.assessment.regime,
            result.state.navUsd.toPlainString(),
            result.state.currentDrawdown().toPlainString(),
            result.state.halted,
        )
    }
}
