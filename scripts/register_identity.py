# /// script
# requires-python = ">=3.10"
# dependencies = [
#   "bnbagent==0.3.6",
#   "python-dotenv>=1.0",
# ]
# ///
"""
register_identity.py — one-time ERC-8004 agent-identity registration for CAPO.

WHAT THIS DOES
--------------
Mints CAPO a unique on-chain agent identity (ERC-8004 / ERC-721 `agentId`) on **BSC testnet
(chain 97)** and stores a discoverable profile (name, description, endpoints) via the BNB AI
Agent SDK (`bnbagent` 0.3.6, repo `bnb-chain/bnbagent-sdk`). Gas-free on testnet through the
MegaFuel paymaster.

WHY IT IS A STANDALONE PYTHON SCRIPT
------------------------------------
This is a *setup step, not a runtime dependency* (CLAUDE.md §3, docs/INTEGRATIONS.md L3). The
JVM/Kotlin runtime NEVER imports Python. You run this ONCE, capture the returned `agentId`, and
paste it into config (`capo.agent-id` in application.yaml, or the CAPO_AGENT_ID env var). After
that the script is never touched again.

Identity registration ONLY — no APEX / ERC-8183 / Greenfield (those are explicit non-goals).

HOW TO RUN
----------
    uv run scripts/register_identity.py            # reads scripts/.env (see .env.example)
    uv run scripts/register_identity.py --dry-run  # build everything, do NOT broadcast
    uv run scripts/register_identity.py --yes       # skip the interactive confirmation

`uv` reads the inline PEP-723 metadata above and provisions bnbagent 0.3.6 + python-dotenv in an
ephemeral environment — no manual venv needed. See scripts/README.md for the full walkthrough.

VERIFIED vs. // VERIFY  (CLAUDE.md §2.8 — do not invent API surface)
--------------------------------------------------------------------
VERIFIED against the installed bnbagent 0.3.6 source (2026-06-20):
  EVMWalletProvider(password=..., private_key=...)
  -> ERC8004Agent(network=..., wallet_provider=...)
  -> sdk.generate_agent_uri(name=..., description=..., endpoints=[AgentEndpoint(...)])  # endpoints REQUIRED, >=1
  -> sdk.register_agent(agent_uri=...) -> dict{success, transactionHash, agentId(int), receipt, agentURI}
  AgentEndpoint(name: str, endpoint: str, version: str | None)   # field is `endpoint`, not `url`

# VERIFY still open (not exercised by this script):
#   - reloading an EXISTING keystore on a second run (this script targets a fresh first-run
#     registration; bnbagent also exposes get_local_agent_info(name) to detect a prior registration).
"""

from __future__ import annotations

import argparse
import json
import os
import sys
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
DEFAULT_OUTPUT = SCRIPT_DIR / "agent-identity.json"
DEFAULT_NETWORK = "bsc-testnet"  # chain id 97 (VERIFICATION_FINDINGS.md)
DEFAULT_NAME = "capo"
DEFAULT_DESCRIPTION = (
    "CAPO — an autonomous, regime-aware, policy-governed crypto portfolio manager running in a "
    "self-custodial wallet. An LLM proposes; a deterministic risk-policy engine disposes."
)
# `endpoints` is REQUIRED by generate_agent_uri (>=1). CAPO hosts no public agent endpoint, so we
# advertise a placeholder A2A agent-card URL by default. Override with --endpoint-url / AGENT_ENDPOINT_URL.
# `.invalid` is a reserved placeholder TLD (RFC 2606) — clearly not a live host.
DEFAULT_ENDPOINT_URL = "https://capo.invalid/.well-known/agent-card.json"
ENDPOINT_NAME = "A2A"
ENDPOINT_VERSION = "0.3.0"


def _load_env() -> None:
    """Load scripts/.env if present (optional — env vars also work)."""
    try:
        from dotenv import load_dotenv
    except ImportError:  # running without uv / deps not installed
        return
    load_dotenv(SCRIPT_DIR / ".env")


def _require(name: str) -> str:
    value = os.environ.get(name, "").strip()
    if not value:
        sys.exit(
            f"ERROR: required environment variable {name} is not set.\n"
            f"Copy scripts/.env.example to scripts/.env and fill it in, or export {name}."
        )
    return value


def _mask(secret: str) -> str:
    if len(secret) <= 8:
        return "*" * len(secret)
    return f"{secret[:4]}…{secret[-4:]} ({len(secret)} chars)"


def _parse_args() -> argparse.Namespace:
    p = argparse.ArgumentParser(
        description="One-time ERC-8004 identity registration for CAPO (BSC testnet)."
    )
    p.add_argument("--name", default=os.environ.get("AGENT_NAME", DEFAULT_NAME))
    p.add_argument(
        "--description",
        default=os.environ.get("AGENT_DESCRIPTION", DEFAULT_DESCRIPTION),
    )
    p.add_argument(
        "--endpoint-url",
        default=os.environ.get("AGENT_ENDPOINT_URL", "").strip(),
        help="Optional discoverable endpoint URL to advertise in the agent profile.",
    )
    p.add_argument("--network", default=os.environ.get("AGENT_NETWORK", DEFAULT_NETWORK))
    p.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    p.add_argument(
        "--dry-run",
        action="store_true",
        help="Build the wallet + agent URI but do NOT broadcast the registration.",
    )
    p.add_argument(
        "--yes",
        action="store_true",
        help="Skip the interactive confirmation before broadcasting.",
    )
    return p.parse_args()


def _build_endpoints(endpoint_url: str):
    """Build the (required, >=1) endpoints list using the verified AgentEndpoint signature.

    AgentEndpoint(name, endpoint, version) — confirmed against bnbagent 0.3.6 source. `endpoints`
    must contain at least one entry (generate_agent_uri raises otherwise), so we always advertise
    at least the placeholder URL.
    """
    from bnbagent import AgentEndpoint

    url = endpoint_url or DEFAULT_ENDPOINT_URL
    if not endpoint_url:
        print(
            f"NOTE: no --endpoint-url given; advertising the placeholder {DEFAULT_ENDPOINT_URL}\n"
            "      (endpoints are required). Pass --endpoint-url / AGENT_ENDPOINT_URL for a real one.",
            file=sys.stderr,
        )
    return [AgentEndpoint(name=ENDPOINT_NAME, endpoint=url, version=ENDPOINT_VERSION)]


def _extract(result, *keys):
    """Read a field from register_agent's result, whether it's a dict or an object."""
    for key in keys:
        if isinstance(result, dict) and key in result:
            return result[key]
        if hasattr(result, key):
            return getattr(result, key)
    return None


def main() -> None:
    _load_env()
    args = _parse_args()

    private_key = _require("AGENT_PRIVATE_KEY")
    keystore_password = _require("KEYSTORE_PASSWORD")

    print("=" * 72)
    print("CAPO — ERC-8004 identity registration (one-time setup)")
    print("=" * 72)
    print(f"  network        : {args.network}   (testnet = chain 97, gas-free via MegaFuel)")
    print(f"  agent name     : {args.name}")
    print(f"  description    : {args.description[:60]}…")
    print(f"  endpoint url   : {args.endpoint_url or DEFAULT_ENDPOINT_URL + '  (placeholder)'}")
    print(f"  private key    : {_mask(private_key)}   (loaded, never logged in full)")
    print(f"  keystore pass  : {_mask(keystore_password)}")
    print(f"  output record  : {args.output}")
    print("-" * 72)

    if "testnet" not in args.network.lower():
        # Identity registration is a testnet-only setup step (CLAUDE.md §2.4). Guard against a
        # mainnet typo — this script must never touch mainnet.
        sys.exit(
            f"ERROR: refusing to run against non-testnet network '{args.network}'. "
            "Identity registration is testnet-only (CLAUDE.md §2.4)."
        )

    # Import the SDK lazily so --help and arg errors work even before deps are provisioned.
    try:
        from bnbagent import ERC8004Agent, EVMWalletProvider
    except ImportError as e:
        sys.exit(
            f"ERROR: could not import bnbagent ({e}).\n"
            "Run via `uv run scripts/register_identity.py` so the pinned deps are installed,\n"
            "or `pip install bnbagent==0.3.6` in your environment."
        )

    # 1) Wallet provider — encrypts the key into a Keystore V3 file (scrypt + AES-128-CTR).
    wallet = EVMWalletProvider(password=keystore_password, private_key=private_key)

    # 2) The ERC-8004 agent bound to that wallet on the chosen network.
    sdk = ERC8004Agent(network=args.network, wallet_provider=wallet)

    # 3) Build the discoverable agent profile URI.
    endpoints = _build_endpoints(args.endpoint_url)
    agent_uri = sdk.generate_agent_uri(
        name=args.name,
        description=args.description,
        endpoints=endpoints,
    )
    print(f"  generated agent URI:\n    {agent_uri}")
    print("-" * 72)

    if args.dry_run:
        print("--dry-run: built wallet + agent URI, NOT broadcasting. Done.")
        return

    if not args.yes:
        reply = input("Broadcast the on-chain registration now? [y/N] ").strip().lower()
        if reply not in ("y", "yes"):
            print("Aborted — nothing was broadcast.")
            return

    # 4) Register on-chain → {'agentId': ..., 'transactionHash': ...}
    print("Broadcasting registration…")
    result = sdk.register_agent(agent_uri=agent_uri)

    agent_id = _extract(result, "agentId", "agent_id", "id")
    tx_hash = _extract(result, "transactionHash", "transaction_hash", "txHash", "tx_hash")

    if agent_id is None:
        print(
            "WARNING: registration returned, but no agentId field was found in the result.\n"
            f"         Raw result: {result!r}",
            file=sys.stderr,
        )

    record = {
        "agentId": agent_id,
        "transactionHash": tx_hash,
        "network": args.network,
        "name": args.name,
        "agentUri": agent_uri,
        "rawResult": result if isinstance(result, (dict, list, str, int, float, bool)) else repr(result),
    }
    args.output.write_text(json.dumps(record, indent=2, default=str), encoding="utf-8")

    print("=" * 72)
    print("✅ Registration complete.")
    print(f"   agentId         : {agent_id}")
    print(f"   transactionHash : {tx_hash}")
    print(f"   record written  : {args.output}")
    print("-" * 72)
    print("NEXT: wire this agentId into CAPO config — either")
    print(f"   • application.yaml →  capo.agent-id: \"{agent_id}\"")
    print(f"   • or export        →  CAPO_AGENT_ID={agent_id}")
    print("=" * 72)


if __name__ == "__main__":
    main()
