package com.capo.agent

import com.capo.agent.llm.EmbabelAllocationProposer
import com.capo.agent.llm.EmbabelRegimeClassifier
import com.capo.agent.llm.PromptLoader
import com.capo.config.CapoProperties
import com.capo.data.cmc.CmcClient
import com.capo.data.cmc.CmcMcpClient
import com.capo.data.cmc.CmcRestClient
import com.capo.data.cmc.CompositeCmcClient
import com.capo.data.cmc.FixtureCmcClient
import com.capo.data.cmc.X402CmcClient
import com.capo.data.cmc.X402Fetcher
import com.capo.exec.ExecutionPort
import com.capo.loop.CycleRunner
import com.capo.rebalance.RebalancePlanner
import com.capo.risk.PolicyConfig
import com.capo.risk.RiskPolicyEngine
import com.capo.state.PortfolioStateStore
import com.embabel.agent.api.common.AiBuilder
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.nio.file.Path

/**
 * Assembles the agent from the spine components. All wiring lives here so the spine classes stay
 * framework-free. The judgment **brain** is swappable by `capo.brain`: `rule-based` (default,
 * deterministic, offline) or `llm` (Embabel + Claude). The execution backend is wired separately in
 * `ExecutionConfig` (`capo.execution.mode`).
 *
 * No trigger is registered here on purpose — a `CycleRunner` bean is ready to invoke, but
 * auto-running a cycle at startup would write to `data/` on every boot/test.
 */
@Configuration
class AgentConfig {

    private val log = LoggerFactory.getLogger(javaClass)

    @Bean
    fun policyConfig(props: CapoProperties): PolicyConfig = PolicyConfig.from(props)

    @Bean
    fun riskPolicyEngine(policyConfig: PolicyConfig): RiskPolicyEngine = RiskPolicyEngine(policyConfig)

    @Bean
    fun rebalancePlanner(policyConfig: PolicyConfig): RebalancePlanner = RebalancePlanner(policyConfig)

    /**
     * Real CMC data (REST + MCP enrichment, optionally x402-paid quotes) when a key is configured
     * (`capo.cmc.api-key`); otherwise the offline fixture.
     */
    @Bean
    @ConditionalOnMissingBean(CmcClient::class)
    fun cmcClient(props: CapoProperties): CmcClient {
        if (props.cmc.apiKey.isNullOrBlank()) {
            log.info("CMC: no api-key set — using offline FixtureCmcClient.")
            return FixtureCmcClient.default()
        }
        val rest = CmcRestClient(props.cmc)
        val base: CmcClient = if (props.cmc.x402Enabled) {
            log.info("CMC: x402 enabled — quotes paid per request via twak; Fear&Greed/dominance via REST.")
            val twak = props.execution.twak
            val fetcher = X402Fetcher(
                accessId = twak.accessId,
                hmacSecret = twak.hmacSecret,
                walletPassword = twak.walletPassword,
                preferNetwork = props.cmc.x402PreferNetwork,
                preferAsset = props.cmc.x402PreferAsset,
                preferMethod = props.cmc.x402PreferMethod,
                maxPaymentAtomic = props.cmc.x402MaxPaymentAtomic,
            )
            X402CmcClient(props.cmc, fetcher, rest)
        } else {
            log.info("CMC: api-key present — using live CmcRestClient + MCP enrichment.")
            rest
        }
        return CompositeCmcClient(base, CmcMcpClient(props.cmc))
    }

    @Bean
    fun portfolioStateStore(): PortfolioStateStore = PortfolioStateStore(Path.of("data"))

    @Bean
    fun promptLoader(): PromptLoader = PromptLoader()

    // ── Brain: rule-based (default) ─────────────────────────────────────────────────────────
    @Bean
    @ConditionalOnProperty(name = ["capo.brain"], havingValue = "rule-based", matchIfMissing = true)
    fun ruleBasedRegimeClassifier(): RegimeClassifier = RuleBasedRegimeClassifier()

    @Bean
    @ConditionalOnProperty(name = ["capo.brain"], havingValue = "rule-based", matchIfMissing = true)
    fun ruleBasedAllocationProposer(props: CapoProperties): AllocationProposer =
        FixedWeightAllocationProposer(props.universe, props.stableSymbol)

    // ── Brain: LLM via Embabel (opt-in, needs ANTHROPIC_API_KEY) ────────────────────────────
    @Bean
    @ConditionalOnProperty(name = ["capo.brain"], havingValue = "llm")
    fun embabelRegimeClassifier(
        aiBuilder: AiBuilder,
        props: CapoProperties,
        promptLoader: PromptLoader,
    ): RegimeClassifier = EmbabelRegimeClassifier(
        aiBuilder = aiBuilder,
        temperature = props.llmTemperature,
        promptLoader = promptLoader,
    )

    @Bean
    @ConditionalOnProperty(name = ["capo.brain"], havingValue = "llm")
    fun embabelAllocationProposer(
        aiBuilder: AiBuilder,
        props: CapoProperties,
        promptLoader: PromptLoader,
    ): AllocationProposer = EmbabelAllocationProposer(
        aiBuilder = aiBuilder,
        universe = props.universe,
        stableSymbol = props.stableSymbol,
        temperature = props.llmTemperature,
        promptLoader = promptLoader,
    )

    // ── The orchestrator ────────────────────────────────────────────────────────────────────
    @Bean
    fun cycleRunner(
        cmcClient: CmcClient,
        regimeClassifier: RegimeClassifier,
        allocationProposer: AllocationProposer,
        riskPolicyEngine: RiskPolicyEngine,
        rebalancePlanner: RebalancePlanner,
        executionPort: ExecutionPort,
        policyConfig: PolicyConfig,
        props: CapoProperties,
    ): CycleRunner = CycleRunner(
        cmc = cmcClient,
        classifier = regimeClassifier,
        proposer = allocationProposer,
        engine = riskPolicyEngine,
        planner = rebalancePlanner,
        executor = executionPort,
        config = policyConfig,
        universe = props.universe,
    )
}
