# CAPO — a governed, self-custody crypto portfolio agent

> **An LLM proposes. A deterministic risk engine disposes.**
> CAPO is an autonomous, regime-aware portfolio manager that lives inside a **self-custodial
> wallet** on **BNB Smart Chain**. Its differentiator is **trust, not alpha**: an AI supplies
> judgment, and a hard-coded Kotlin risk-policy engine supplies the guarantee that the AI can
> never cross your limits.

Submission for **BNB Hack: AI Trading Agent Edition** (CoinMarketCap × Trust Wallet × BNB Chain).

- **Stack:** JVM / Kotlin 2.1 / [Embabel](https://github.com/embabel) agent framework / Spring Boot 3.5 / Maven.
- **Agent wallet (BSC mainnet):** `0x17398a1174E613a4Dd05f34B42C1aEd1301DE6FB`
- **ERC-8004 identity:** `agentId = 1459` (registered on BSC testnet via the BNB AI Agent SDK).
- **Build status:** `./mvnw test` → **135 tests green**.

---

## 1. The thesis: trust, not alpha

People don't refuse to let a bot manage their money because bots can't trade. They refuse out of
**fear of blow-ups and rugs**, and out of **fear of handing over their keys** (FTX, Celsius taught
that lesson the hard way).

CAPO's product is therefore not returns — which are modest by design, because the edge is
*discipline*, not prediction. The product is **governed autonomy**: the combination of *"acts on
its own"* with *"structurally cannot betray your limits"*, all while **your keys never leave your
control**.

The **deterministic risk-policy engine is the core deliverable**, because it is the trust layer.
The AI integrates ambiguous, conflicting market signals into a stance (judgment). The hard-coded
policy clamps, rejects, or halts that stance (the guarantee). It is **HODL with brakes and a brain,
that's still yours.**

---

## 2. Architecture — one rebalance cycle

CAPO runs one **rebalance cycle** per tick (daily by default). Steps 2–3 are LLM *judgment*;
everything else is *deterministic code*.

```
setup (once):  ERC-8004 identity registered via BNB AI Agent SDK → agentId=1459

per cycle:
  1. INGEST             (CMC: REST + MCP + x402)   global metrics, derivatives, Fear&Greed, RSI/MACD
  2. CLASSIFY REGIME    (LLM judgment)             risk-on | neutral | risk-off  (+ rationale)
  3. PROPOSE ALLOCATION (LLM, constrained)         target weights as strict JSON (sums to 1.0)
  4. VALIDATE POLICY    (deterministic RISK ENGINE)clamp / reject / HALT          ◄── the trust gate
  5. COMPUTE REBALANCE  (deterministic)            delta vs current; anti-churn min-threshold
  6. EXECUTE            (TWAK CLI, local signing)  spot swaps on PancakeSwap / BSC
  7. RECORD             (deterministic)            decisions + rationale → flat files
  ↺  next cycle (state: NAV, peak NAV, positions, regime history)
```

### The invariant is structural, not a convention

The pipeline **cannot reach step 6 without passing step 4.** This is enforced by the type system,
not by discipline: the engine returns a **sealed `RiskDecision`** that is either `Approved` (a
clamped, policy-checked allocation) or `Halt`. Downstream planning and execution accept *only* a
`RiskDecision` — they can never see raw LLM output. The Kotlin compiler enforces exhaustive
handling, so "skip the risk engine" is not an expressible state.

### The risk engine (pure Kotlin, zero LLM calls, exhaustively unit-tested)

Applied in order to every proposed allocation (all thresholds are tunable defaults in
`application.yaml`, **not** investment advice):

1. **Allowlist** — token off the BEP-20 allowlist → weight forced to 0, redistributed to stable.
2. **Per-position cap** — no single non-stable asset above `max-position-weight` (default **25%**).
3. **Regime exposure cap** — total risk exposure capped by regime: risk-on ≤ **80%**, neutral ≤
   **50%**, risk-off ≤ **20%**; over-cap weights scaled down proportionally, remainder → stable.
4. **Drawdown circuit breaker** *(evaluated first; short-circuits the rest)* — if
   `(peakNAV − NAV) / peakNAV ≥ max-drawdown` (default **15%**): **liquidate all risk assets to
   stablecoin and HALT.** The halt is a latched state persisted to disk — **no auto-resume**.
   *This is the most important rule.*
5. **Minimum rebalance threshold** — emit a swap only if a token's weight moves more than
   `min-rebalance-delta` (default **5%**). Prevents fee churn.

See `src/main/kotlin/.../risk/RiskPolicyEngine.kt` for the engine and
`src/test/kotlin/.../risk/RiskEngineTest.kt` for the 14 tests covering each rule alone and combined
(over-cap, regime breach, drawdown trip→halt→liquidate→latch, sub-threshold no-op, disallowed token).

### Code layout

```
src/main/kotlin/com/capo/
  domain/      Model.kt, Money.kt          domain types; BigDecimal money math (determinism)
  risk/        RiskPolicyEngine.kt         the §6 engine; sealed RiskDecision
  rebalance/   RebalancePlanner.kt         target vs current → swap legs (anti-churn threshold)
  data/cmc/    Cmc*Client, X402*           CMC ingest: REST + MCP + x402, merged behind CmcClient
  agent/       Brain.kt                    RegimeClassifier/AllocationProposer interfaces
  agent/llm/   Embabel*                    LLM brain (Embabel typed output, low temperature)
  agent/goap/  CapoRebalanceAgent          optional Embabel GOAP @Agent showcase
  exec/        ExecutionPort, Twak*, Paper execution backends behind one domain interface
  loop/        CycleRunner, CycleService   orchestration + state I/O + idempotency lock
  state/       PortfolioStateStore         flat-file persistence (JSON/CSV/Markdown)
```

---

## 3. Integrations — with real on-chain proof

All three hackathon SDKs are integrated **where they fit**, and the on-chain pieces are real, not
cosmetic. Every transaction below is verifiable on BSC for agent wallet
`0x17398a1174E613a4Dd05f34B42C1aEd1301DE6FB`.

### 🔐 Trust Wallet Agent Kit (TWAK) — execution + self-custody + x402

TWAK is CAPO's **sole execution layer**, and the agent leans on more than one TWAK surface.

- **Local signing, self-custody all the way.** The `twak` CLI **signs and broadcasts swaps
  locally** with the HD wallet + password — there is no hosted endpoint that signs on the agent's
  behalf. `TwakCliExecutionAdapter` shells out to `twak swap <from> <to> --usd <n> --chain bsc
  --json`; secrets reach the subprocess via **environment**, never the command line. Keys and
  signing authority stay with the user through the entire trade loop.
- **Autonomous execution inside hard guardrails:**
  - the **deterministic risk engine** (drawdown breaker, regime caps, per-position cap, allowlist),
  - **slippage protection** — every swap carries `--slippage` (default 1%), confirmed on-chain
    (`minReceived = output × 0.99`); the swap reverts rather than fill at a worse rate,
  - a hard **per-swap notional cap (~€5)** enforced in the adapter, *independent* of the risk
    engine (`capo.execution.max-swap-notional`),
  - a **fail-closed idempotency lock** (`data/.cycle-lock`) bracketing every real cycle: acquired
    before swaps, released only after state persists. A crash after a swap fires leaves the lock,
    so the next run **refuses** and asks a human to reconcile rather than blindly re-submitting.
- **Native x402.** The agent pays *per request* for its CMC market-data quotes via `twak x402 request`,
  on BSC in USDC (Permit2). Self-funded data is part of the trade loop, not a README mention.
- **Real-wallet grounding.** The first real cycle **bootstraps NAV/positions from the on-chain
  wallet**, and after every cycle the adapter **re-reads on-chain balances** for `positionsAfter` —
  so state tracks the chain, never simulated fills. Tokens twak can't route by symbol (CAKE, LINK)
  are swapped by their **BEP-20 contract address** via a configurable map.

**On-chain proof (BSC mainnet).** All verifiable at `https://bscscan.com/tx/<hash>` (and all activity
at [`/address/0x17398a…6FB`](https://bscscan.com/address/0x17398a1174E613a4Dd05f34B42C1aEd1301DE6FB)):

| What it proves | Tx hash |
|---|---|
| **Autonomous multi-token rebalance** — one cycle swapped all 4 risk tokens; CAKE | `0x5787ea9177869094d510da8d14cd841cbbcfc56be586e29d6abe1dd05e7daed3` |
| …ETH | `0x9f84f46a5bd23326ce65289405c8b6378f8793968d0d7e59d06c5f8cf8056b01` |
| …**LINK** (resolved **by contract address** — twak can't route it by symbol) | `0x09c5380824c3fff9bf5cde4253771e81e233468df622f8ded4d03517fd7f249d` |
| …TWT | `0x1fb9dd0efedeefb6961cecfe7ef7f9bdbd80f66c5ef7a74c6ffbe70076958eb3` |
| **Slippage protection enforced** (`--slippage 1` → `minReceived = output × 0.99`), USDC→ETH | `0x28c161ceb549a229223a110191a5c41b1ce1df472e1d99868cc17ad7f91a13de` |
| …USDC→TWT | `0x85db37264cd93290f3b21c5ca24ea571beb1b52660ae0fcfdb5ea55131953490` |
| **Native x402** — agent self-funds CMC data per request (Permit2, BSC USDC) | `0x47d77ea12738a91b9b532e4d7bf28f6a577efcb57eadb64ea241ce1ae9de536c` |
| **ERC-8004 identity** registration (BNB AI Agent SDK, `agentId=1459`, BSC testnet) | `0x2851869c2800d7f05401b8db7c19d177bf8cf4ac65412b8422a96ac61148687a` |

In one live cycle CAPO ran the full pipeline end to end — CMC → regime+allocation → engine clamp →
planner → four `twak` CLI swaps (two of them, CAKE/LINK, routed by contract address) → on-chain
balance re-read — every swap carrying the 1% slippage floor, governed start to finish by the risk
engine. NAV, weights and drawdown are seeded from the **real wallet** on the first cycle (chain
bootstrap), not an assumed balance.

#### How CAPO maps to the *Best Use of Trust Wallet Agent Kit* rubric

| Criterion (weight) | How CAPO addresses it |
|---|---|
| **TWAK integration depth (30)** | TWAK is the *sole* execution layer across multiple surfaces — local swap **signing** (incl. by-contract routing + on-chain balance reads for grounding) **and** native **x402** — with the real trade logic (regime/allocation/risk) in CAPO, not bolted onto an LLM. |
| **Self-custody integrity (25)** | Fully self-custodial: the `twak` CLI signs + broadcasts **locally** with the user's HD wallet; CAPO never holds keys or co-signs. Local signing runs the entire trade loop. |
| **Autonomous execution & guardrails (20)** | Genuinely hands-off cycle, governed by the deterministic risk engine (drawdown cap, token allowlist, regime/per-position caps), **slippage protection** (1% floor, enforced on-chain), a hard per-swap cap, and a fail-closed idempotency lock. |
| **Native x402 usage (10)** | The agent pays per request for CMC data via `twak x402 request` on BSC — confirmed on-chain (Permit2 tx above). |
| **Originality & real-world relevance (10)** | "Governed autonomy" — an agent a self-custody holder would actually let run unattended *because* it structurally cannot blow past their limits. Clear user, plausible adoption path (see Roadmap). |
| **Demo & presentation (5)** | The self-custody + autonomous-signing loop is demonstrable end to end, backed by the on-chain tx hashes above. |

### 🧠 CoinMarketCap AI Agent Hub — data

CAPO sources market data through a **hybrid client** (`CompositeCmcClient`), so each signal comes
from the best surface and MCP failures are non-fatal:

- **REST** (`CmcRestClient`) — quotes / NAV / 24h %, BTC dominance, **Fear & Greed**.
- **MCP** (`CmcMcpClient`) — **global derivatives metrics** (open interest, volume) and per-token
  **RSI-14 + MACD** technical analysis (symbol→id resolved via `search_cryptos`, cached).
- **x402** (`X402CmcClient`) — per-cycle quotes **paid on-chain per request** (see TWAK above),
  for agents that self-fund their data rather than carry an API key.

These feed the regime prompt: Fear & Greed, BTC-dominance trend, derivatives positioning, and an
aggregate RSI/MACD posture are exactly the kind of *conflicting* signals that justify an LLM
integrating them into one stance. (A live run produced regime rationales citing real numbers —
e.g. "ETH RSI 38.6 … oversold", "7-day OI +3.03%".)

### 🛠️ BNB AI Agent SDK — on-chain identity

`scripts/register_identity.py` (run once, outside the runtime path) registers CAPO's **ERC-8004
identity** using the `bnbagent` SDK — gas-free via MegaFuel on BSC testnet:

- **`agentId = 1459`**, tx
  `0x2851869c2800d7f05401b8db7c19d177bf8cf4ac65412b8422a96ac61148687a`.

On-chain identity is the second pillar of trust: an agent whose identity and decision history live
on-chain is **auditable**, and a verifiable track record of disciplined drawdown control becomes a
moat that compounds and that nobody can copy.

---

## 4. How to run

**Prerequisites:** JDK 21. Real-money / x402 paths additionally need the `twak` CLI installed and a
funded BSC wallet; the LLM brain needs an `ANTHROPIC_API_KEY`.

```powershell
# Build & test (no keys, no network, no chain required — the default brain is rule-based,
# execution is PAPER, and CMC falls back to an offline fixture):
.\mvnw.cmd test                                                          # 135 tests
.\mvnw.cmd clean package

# Run ONE rebalance cycle in PAPER mode (the safe default demo) → writes to data/:
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--run-cycle"

# Same cycle driven through Embabel's GOAP planner (the @Agent showcase):
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--run-goap --capo.embabel-goap=true"
```

(On Bash/Linux/macOS use `./mvnw` instead of `.\mvnw.cmd`.)

### Runtime flags

| Flag / property | Default | Effect |
|---|---|---|
| `--run-cycle` | — | Run one cycle then exit (on-demand trigger). |
| `--capo.brain=llm` | `rule-based` | Use the Embabel + Claude (Haiku) brain. Needs `ANTHROPIC_API_KEY`. |
| `--capo.execution.mode=TWAK_MAINNET` | `PAPER` | **Real** spot swaps on BSC mainnet via the `twak` CLI (real funds; ~€5/swap cap). |
| `--capo.cmc.x402-enabled=true` | `false` | Pay per request for CMC quotes via x402 on BSC. |
| `--run-goap` (with `--capo.embabel-goap=true`) | off | Run the cycle through Embabel's GOAP planner. |

### Secrets

Real integrations read from a **gitignored `secrets.properties`** at the project root (Spring loads
it automatically — no env vars needed):

```properties
ANTHROPIC_API_KEY=sk-ant-...      # LLM brain
CMC_API_KEY=...                   # CMC REST/MCP (omit to use the offline fixture)
TWAK_ACCESS_ID=...                # authenticates the twak CLI to TWAK's backend
TWAK_HMAC_SECRET=...
TWAK_WALLET_PASSWORD=...          # unlocks the local HD wallet for signing
TWAK_WALLET_ADDRESS=0x...         # optional, for logging
```

> ⚠️ **`TWAK_MAINNET` spends real funds.** It is an owner-approved exception to the project's
> testnet-only rule, for small real-money validation. The ~€5 per-swap cap is the hard safety net.
> Before any live run, reset `data/state.json` if the universe changed and consolidate the wallet to
> in-scope assets.

### Universe & defaults

Stable = **USDC**. Universe = **ETH, CAKE, LINK, TWT, USDC** — every token is in the hackathon's
eligible BEP-20 list (CAKE & TWT are BSC-native and thematic; all liquid on PancakeSwap). Risk
parameters live in `application.yaml` under `capo.policy` and are fully tunable.

---

## 5. An honest note on behaviour

**A RISK_OFF no-op is the *correct* behaviour of the engine, not a bug.** In a fearful market the
regime caps and the 5% anti-churn threshold often leave the target allocation within a few points
of the current one, so the engine emits **no trades** — which is exactly what "trust, not alpha"
means: the agent declines to churn your capital when conditions don't warrant it.

To *show* swaps in a live demo we temporarily lowered `--capo.policy.min-rebalance-delta` to `0.02`
(the default stays `0.05`). The two agent-executed swaps above were produced this way. We chose not
to manufacture artificial daily trades to chase a P&L placement: with ~€5 of capital and a
defensive posture, our realistic target is the **discretionary special prizes** (Best Use of TWAK /
CMC / BNB SDK), where self-custody, guardrails, multi-surface TWAK usage, and rich CMC data score
well — and where doing the *disciplined* thing is the point.

---

## 6. Roadmap (not built — MVP ≠ roadmap)

CAPO's MVP proves the agent *manages well* under self-custody. The future monetization path is an
**on-chain commerce layer (APEX / x402)** through which the agent would charge a management or
performance fee trustlessly — *how it charges* to manage at scale. It is deliberately **out of
scope** for this submission (it would also break the JVM-only stack). Other near-term extensions:
volatility-scaled position sizing, and a continuously-scheduled unattended loop. (A second x402
*surface* was investigated and dropped — CMC currently monetizes only its quotes endpoint via x402;
first-cycle chain bootstrapping, once a roadmap item, is now built.)

---

*Built for BNB Hack: AI Trading Agent Edition (CoinMarketCap × Trust Wallet × BNB Chain),
build window closing 2026-06-21.*
