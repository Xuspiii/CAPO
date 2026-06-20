package com.capo.state

import com.capo.domain.Position
import com.capo.domain.PortfolioState
import com.capo.domain.Regime
import com.capo.domain.RegimeAssessment
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PortfolioStateStoreTest {

    @TempDir
    lateinit var tmp: Path

    private fun sampleState() = PortfolioState(
        cycle = 3,
        asOf = Instant.parse("2026-06-09T00:00:00Z"),
        navUsd = BigDecimal("123.45"),
        peakNavUsd = BigDecimal("130.00"),
        positions = listOf(Position("WBNB", BigDecimal("0.1"), BigDecimal("60")), Position("USDT", BigDecimal("63.45"), BigDecimal("63.45"))),
        stableSymbol = "USDT",
        lastRegime = Regime.NEUTRAL,
        regimeHistory = listOf(RegimeAssessment(Regime.RISK_ON, "earlier", Instant.EPOCH)),
        halted = true,
    )

    @Test
    fun `load returns null when no state file exists`() {
        assertNull(PortfolioStateStore(tmp).load())
    }

    @Test
    fun `state round-trips through json preserving halted latch and regime`() {
        val store = PortfolioStateStore(tmp)
        val original = sampleState()
        store.save(original)
        val loaded = store.load()!!
        assertEquals(original.cycle, loaded.cycle)
        assertEquals(original.asOf, loaded.asOf)
        assertEquals(0, original.navUsd.compareTo(loaded.navUsd))
        assertTrue(loaded.halted, "halted latch must survive reload")
        assertEquals(Regime.NEUTRAL, loaded.lastRegime)
        assertEquals(1, loaded.regimeHistory.size)
    }

    @Test
    fun `cycle log writes markdown and appends csv with header`() {
        val store = PortfolioStateStore(tmp)
        store.appendCycleLog(1, "# cycle 1", "1,2026-06-09,100,100,0.0,NEUTRAL,false")
        store.appendCycleLog(2, "# cycle 2", "2,2026-06-09,99,100,0.01,RISK_OFF,false")
        val csv = Files.readAllLines(tmp.resolve("cycles.csv"))
        assertEquals(PortfolioStateStore.CSV_HEADER, csv[0])
        assertEquals(3, csv.size) // header + 2 rows
        assertTrue(Files.exists(tmp.resolve("cycles/cycle-1.md")))
        assertTrue(Files.exists(tmp.resolve("cycles/cycle-2.md")))
    }

    @Test
    fun `cycle lock acquires, reports info, and releases`() {
        val store = PortfolioStateStore(tmp)
        assertFalse(store.cycleLockHeld())
        assertNull(store.cycleLockInfo())

        store.acquireCycleLock(7)
        assertTrue(store.cycleLockHeld())
        assertTrue(store.cycleLockInfo()!!.contains("cycle=7"))

        store.releaseCycleLock()
        assertFalse(store.cycleLockHeld())
        store.releaseCycleLock() // idempotent: releasing when absent is a no-op
    }

    @Test
    fun `peakAfter tracks the running maximum`() {
        assertEquals(0, BigDecimal("130").compareTo(PortfolioStateStore.peakAfter(BigDecimal("130"), BigDecimal("120"))))
        assertEquals(0, BigDecimal("140").compareTo(PortfolioStateStore.peakAfter(BigDecimal("130"), BigDecimal("140"))))
    }
}
