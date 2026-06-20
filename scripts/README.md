# `scripts/` — one-time ERC-8004 identity registration

This directory holds a **single, run-once setup script** that mints CAPO an on-chain agent
identity. It is **not** part of the runtime: the Kotlin/JVM app never imports Python
(CLAUDE.md §2.1, §3; docs/INTEGRATIONS.md L3). You run `register_identity.py` once, copy the
returned `agentId` into config, and never touch it again.

| File | Purpose |
|---|---|
| `register_identity.py` | Registers the ERC-8004 identity on **BSC testnet** via `bnbagent` 0.3.6. |
| `.env.example` | Template for the secrets/config the script reads. Copy to `.env`. |
| `agent-identity.json` | **Output** — written by the script with the `agentId` + tx hash (gitignored). |

---

## What it does

Mints a unique ERC-8004 / ERC-721 `agentId` to a wallet on **BSC testnet (chain 97)** and stores a
discoverable profile (name, description, optional endpoints). **Gas-free on testnet** via the
MegaFuel paymaster. Identity registration **only** — no APEX / ERC-8183 / Greenfield (explicit
non-goals, CLAUDE.md §3).

The trust story: this cleanly earns the "Best Use of BNB SDK" angle without contaminating the
JVM stack — Python runs once, out of the runtime path.

---

## Prerequisites

1. **[`uv`](https://docs.astral.sh/uv/)** installed (the script declares its own deps inline via
   PEP 723, so `uv run` provisions `bnbagent==0.3.6` + `python-dotenv` automatically — no venv).
   - Windows: `winget install astral-sh.uv` (or see the uv docs).
2. A **BSC-testnet wallet** you control: its **private key** (0x-hex) and a **passphrase** to
   encrypt the local keystore. Use a **throwaway testnet key**, never a mainnet key with real funds.
3. **tBNB** in that wallet for safety (registration is gas-free via MegaFuel, but a faucet top-up
   avoids surprises): https://www.bnbchain.org/en/testnet-faucet

---

## Setup & run

```bash
# from the project root
cp scripts/.env.example scripts/.env        # then edit scripts/.env with your testnet key + passphrase
#   (Windows PowerShell: Copy-Item scripts/.env.example scripts/.env)

# dry run first — builds the wallet + agent URI but does NOT broadcast
uv run scripts/register_identity.py --dry-run

# real registration (prompts for confirmation before broadcasting)
uv run scripts/register_identity.py
```

Useful flags: `--yes` (skip the confirmation prompt), `--name`, `--description`,
`--endpoint-url`, `--network` (default `bsc-testnet`; anything non-testnet is refused),
`--output` (where to write the record).

On success you'll see:

```
✅ Registration complete.
   agentId         : <the minted id>
   transactionHash : 0x…
   record written  : scripts/agent-identity.json
```

---

## Capture the `agentId` into CAPO config

Wire the returned id into the app **one** of two ways:

- **`application.yaml`** — set `capo.agent-id: "<agentId>"` (the field defaults to the
  `CAPO_AGENT_ID` env var, see `src/main/resources/application.yaml`), **or**
- **env var** — `CAPO_AGENT_ID=<agentId>` before running the agent.

That's it — the JVM runtime reads it as plain config. `scripts/agent-identity.json` keeps a local
record of the registration (gitignored).

---

## Security notes

- **`scripts/.env` and `scripts/agent-identity.json` are gitignored — never commit them.** The
  script masks the private key in its output and never logs it in full.
- The private key is encrypted at rest as a **Keystore V3** file (scrypt + AES-128-CTR,
  MetaMask/Geth-compatible) — *not* the "AES-256-GCM" an earlier spec wrongly claimed.
- **Testnet only.** The script refuses any network whose name isn't a testnet (CLAUDE.md §2.4).

---

## Verified vs. unverified API surface

Verified against the **installed bnbagent 0.3.6 source** (2026-06-20):

- `EVMWalletProvider(password=…, private_key=…)` → `ERC8004Agent(network=…, wallet_provider=…)`;
- `generate_agent_uri(name, description, endpoints=[…])` — **`endpoints` is required (≥1)**;
- `AgentEndpoint(name, endpoint, version)` — the field is **`endpoint`**, not `url`;
- `register_agent(agent_uri=…)` → `dict{success, transactionHash, agentId(int), receipt, agentURI}`.

Because CAPO hosts no public agent endpoint, the script advertises a **placeholder A2A agent-card
URL** (`https://capo.invalid/.well-known/agent-card.json`, RFC-2606 reserved TLD) unless you pass
`--endpoint-url`. Still `# VERIFY` (not exercised here): reloading an *existing* keystore on a
second run — this script targets a fresh first-run (`bnbagent` exposes `get_local_agent_info(name)`
to detect a prior registration). If any call differs, the script prints the actual error and stops.

---

## Troubleshooting

- **`could not import bnbagent`** — you ran it with bare `python` instead of `uv run` (which
  installs the pinned deps). Use `uv run scripts/register_identity.py`, or
  `pip install bnbagent==0.3.6`.
- **`required environment variable … is not set`** — copy `.env.example` to `.env` and fill it in,
  or export the vars in your shell.
- **Faucet / RPC hiccups** — retry; the testnet faucet and MegaFuel can be flaky. Confirm chain 97
  reachability before re-running.
