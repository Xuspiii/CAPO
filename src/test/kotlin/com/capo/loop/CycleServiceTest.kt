package com.capo.loop

import com.capo.agent.FixedWeightAllocationProposer
import com.capo.agent.RuleBasedRegimeClassifier
import com.capo.config.CapoProperties
import com.capo.config.ExecutionMode
import com.capo.config.ExecutionProperties
import com.capo.data.cmc.FixtureCmcClient
import com.capo.domain.ExecutionReport
import com.capo.domain.MarketSnapshot
import com.capo.domain.Position
import com.capo.domain.PortfolioState
import com.capo.domain.RebalancePlan
import com.capo.exec.ExecutionPort
import com.capo.exec.PaperExecutionAdapter
import java.math.BigDecimal
import com.capo.rebalance.RebalancePlanner
import com.capo.risk.PolicyConfig
import com.capo.risk.RiskPolicyEngine
import com.capo.state.PortfolioStateStore
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** End-to-end RecordCycle: run cycles, persist state, append the decision logs + the real-mode lock. */
class CycleServiceTest {

    @TempDir lateinit var tmp: Path

    private val universe = listOf("WBNB", "BTCB", "ETH", "CAKE", "USDT")

    /** An executor that always blows up, to simulate a mid-cycle real-execution failure. */
    private val explodingExecutor = object : ExecutionPort {
        override val isPaper = false
        override fun execute(plan: RebalancePlan, state: PortfolioState, snapshot: MarketSnapshot): ExecutionReport =
            throw RuntimeException("swap blew up mid-cycle")
        override fun chainHoldings(universe: List<String>, stableSymbol: String) = emptyList<Position>() // bootstrap succeeds; the swap is what fails
    }

    /** Paper fills but a successful *empty* chain read, so a real-mode bootstrap falls back to initial NAV. */
    private val paperRealExecutor = object : ExecutionPort {
        private val paper = PaperExecutionAdapter()
        override val isPaper = false
        override fun execute(plan: RebalancePlan, state: PortfolioState, snapshot: MarketSnapshot): ExecutionReport =
            paper.execute(plan, state, snapshot)
        override fun chainHoldings(universe: List<String>, stableSymbol: String) = emptyList<Position>()
    }

    private fun service(
        mode: ExecutionMode = ExecutionMode.PAPER,
        executor: ExecutionPort = PaperExecutionAdapter(),
    ): Pair<CycleService, PortfolioStateStore> {
        val properties = CapoProperties(universe = universe, stableSymbol = "USDT", execution = ExecutionProperties(mode = mode))
        val config = PolicyConfig.from(properties)
        val runner = CycleRunner(
            cmc = FixtureCmcClient.default(),
            classifier = RuleBasedRegimeClassifier(),
            proposer = FixedWeightAllocationProposer(universe, "USDT"),
            engine = RiskPolicyEngine(config),
            planner = RebalancePlanner(config),
            executor = executor,
            config = config,
            universe = universe,
        )
        val store = PortfolioStateStore(tmp)
        return CycleService(runner, store, properties) to store
    }

    @Test
    fun `first cycle bootstraps, persists state and writes the decision log`() {
        val (service, store) = service()
        val result = service.runOneCycle()

        assertEquals(1, result.state.cycle)
        assertTrue(Files.exists(tmp.resolve("state.json")))
        assertTrue(Files.exists(tmp.resolve("cycles/cycle-1.md")))
        val csv = Files.readAllLines(tmp.resolve("cycles.csv"))
        assertEquals(PortfolioStateStore.CSV_HEADER, csv[0])
        assertEquals(2, csv.size) // header + 1 row
        assertEquals(1, store.load()!!.cycle)
    }

    @Test
    fun `second cycle resumes from persisted state and appends`() {
        val (service, _) = service()
        service.runOneCycle()
        val second = service.runOneCycle()

        assertEquals(2, second.state.cycle)
        assertTrue(Files.exists(tmp.resolve("cycles/cycle-2.md")))
        assertEquals(3, Files.readAllLines(tmp.resolve("cycles.csv")).size) // header + 2 rows
    }

    @Test
    fun `real-execution cycle acquires then releases the lock on success`() {
        val (service, store) = service(mode = ExecutionMode.TWAK_MAINNET, executor = paperRealExecutor) // safe paper fills
        service.runOneCycle()
        assertFalse(store.cycleLockHeld(), "lock must be released after a clean, persisted cycle")
        assertEquals(1, store.load()!!.cycle)
    }

    @Test
    fun `real-execution refuses to run when a prior lock is held`() {
        val (service, store) = service(mode = ExecutionMode.TWAK_MAINNET)
        store.acquireCycleLock(99) // simulate a previous interrupted cycle
        assertFailsWith<IllegalStateException> { service.runOneCycle() }
    }

    @Test
    fun `paper mode ignores a stale lock`() {
        val (service, store) = service(mode = ExecutionMode.PAPER)
        store.acquireCycleLock(5) // a leftover from some prior real run must not block the safe paper path
        val result = service.runOneCycle()
        assertEquals(1, result.state.cycle)
    }

    @Test
    fun `real-execution first run seeds from on-chain holdings, not an all-stable balance`() {
        val chainExecutor = object : ExecutionPort {
            override val isPaper = false
            override fun execute(plan: RebalancePlan, state: PortfolioState, snapshot: MarketSnapshot): ExecutionReport =
                throw UnsupportedOperationException("not exercised by loadOrBootstrap")
            override fun chainHoldings(universe: List<String>, stableSymbol: String): List<Position> =
                listOf(Position("ETH", BigDecimal("0.001"), BigDecimal.ZERO), Position("USDT", BigDecimal("2"), BigDecimal.ZERO))
        }
        val (service, _) = service(mode = ExecutionMode.TWAK_MAINNET, executor = chainExecutor)
        val seed = service.loadOrBootstrap()

        assertEquals(0, seed.cycle)
        assertEquals(setOf("ETH", "USDT"), seed.positions.map { it.symbol }.toSet())
    }

    @Test
    fun `real-execution refuses to bootstrap when the chain balance read fails`() {
        // PaperExecutionAdapter.chainHoldings defaults to null = read failure → refuse, don't assume all-stable.
        val (service, _) = service(mode = ExecutionMode.TWAK_MAINNET)
        assertFailsWith<IllegalStateException> { service.loadOrBootstrap() }
    }

    @Test
    fun `real-execution falls back to initial NAV when the wallet holds nothing in-universe`() {
        // emptyList = a successful read of a wallet with no in-universe holdings → initial-NAV fallback.
        val (service, _) = service(mode = ExecutionMode.TWAK_MAINNET, executor = paperRealExecutor)
        val seed = service.loadOrBootstrap()

        assertEquals(listOf("USDT"), seed.positions.map { it.symbol })
    }

    @Test
    fun `lock is retained when a real cycle fails mid-execution`() {
        val (service, store) = service(mode = ExecutionMode.TWAK_MAINNET, executor = explodingExecutor)
        assertFailsWith<RuntimeException> { service.runOneCycle() }
        assertTrue(store.cycleLockHeld(), "a failure after swaps may have fired must leave the lock for manual reconcile")
    }
}
