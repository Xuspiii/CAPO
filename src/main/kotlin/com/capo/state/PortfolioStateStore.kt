package com.capo.state

import com.capo.domain.PortfolioState
import com.capo.domain.Usd
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * Flat-file persistence for portfolio state — no database. Holds three
 * artifacts under [baseDir] (gitignored at runtime):
 *  - `state.json`        — the single source of truth reloaded between cycles.
 *  - `cycles/cycle-N.md` — per-cycle human-readable decision log (rationale + clamp notes + plan).
 *  - `cycles.csv`        — append-only one-row-per-cycle summary for charts/audit.
 *
 * A fresh process resumes from `state.json`; if [PortfolioState.halted] was true it stays halted
 * (the breaker has no auto-resume).
 */
class PortfolioStateStore(
    private val baseDir: Path,
    private val mapper: ObjectMapper = defaultMapper(),
) {
    private val stateFile: Path = baseDir.resolve("state.json")
    private val cyclesDir: Path = baseDir.resolve("cycles")
    private val csvFile: Path = baseDir.resolve("cycles.csv")
    private val lockFile: Path = baseDir.resolve(".cycle-lock")

    // ── Cycle lock (real-money crash guard) ──────────────────────────────────────────────────
    // A fail-closed marker bracketing a real-execution cycle. Acquired before the cycle, released
    // only after state is persisted. A leftover lock (crash or exception after some swaps fired,
    // before persist) means the recorded state may not match the chain — the next run must refuse
    // and let a human reconcile rather than blindly re-submit swaps.

    /** True if a prior real-execution cycle did not complete cleanly. */
    fun cycleLockHeld(): Boolean = Files.exists(lockFile)

    /** The lock's human-readable note, or null if no lock is held. */
    fun cycleLockInfo(): String? = if (Files.exists(lockFile)) Files.readString(lockFile) else null

    fun acquireCycleLock(cycle: Long) {
        Files.createDirectories(baseDir)
        val note = "cycle=$cycle in progress (real execution). On-chain swaps may have fired; " +
            "delete this file only after reconciling the wallet against state.json."
        Files.write(lockFile, note.toByteArray())
    }

    fun releaseCycleLock() {
        Files.deleteIfExists(lockFile)
    }

    /** The persisted state, or null on first run (no file yet). */
    fun load(): PortfolioState? {
        if (!Files.exists(stateFile)) return null
        return mapper.readValue(Files.readAllBytes(stateFile), PortfolioState::class.java)
    }

    /** Persist the latest state (pretty-printed for auditability). */
    fun save(state: PortfolioState) {
        Files.createDirectories(baseDir)
        Files.write(stateFile, mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(state))
    }

    /** Write the per-cycle markdown log and append the CSV summary row. */
    fun appendCycleLog(cycle: Long, markdown: String, csvRow: String) {
        Files.createDirectories(cyclesDir)
        Files.write(cyclesDir.resolve("cycle-$cycle.md"), markdown.toByteArray())
        if (!Files.exists(csvFile)) {
            Files.write(csvFile, (CSV_HEADER + System.lineSeparator()).toByteArray())
        }
        Files.write(csvFile, (csvRow + System.lineSeparator()).toByteArray(), StandardOpenOption.APPEND)
    }

    companion object {
        const val CSV_HEADER = "cycle,asOf,nav,peakNav,drawdown,regime,halted"

        /** Peak NAV tracking: the running maximum NAV across cycles. */
        fun peakAfter(previousPeak: Usd, nav: Usd): Usd = previousPeak.max(nav)

        fun defaultMapper(): ObjectMapper = ObjectMapper()
            .registerKotlinModule()
            .registerModule(JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
    }
}
