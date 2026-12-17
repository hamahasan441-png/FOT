#!/usr/bin/env python3
"""Phase 2.3 artifact verifier: docs, README, service docs and preserved prior artifacts."""
from __future__ import annotations

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
REQUIRED_DOCS = [
    "fot-p2.3/00_CANONICAL_STATE.md",
    "fot-p2.3/01_INTEGRATION_ARCHITECTURE.md",
    "fot-p2.3/02_VIBE_TRADING_ARCHITECTURE_REVIEW.md",
    "fot-p2.3/03_VECTORBT_RESEARCH_ADAPTER.md",
    "fot-p2.3/04_BITFINEX_GO_ADAPTER.md",
    "fot-p2.3/05_OPENROUTER_GATEWAY.md",
    "fot-p2.3/06_DUKASCOPY_INTEGRATION.md",
    "fot-p2.3/07_SHARED_MARKET_DATA_CONTRACT.md",
    "fot-p2.3/08_AGENT_TOOL_AND_SKILL_REGISTRY.md",
    "fot-p2.3/09_SECURITY_AND_INTEGRITY.md",
    "fot-p2.3/10_TEST_AND_ACCEPTANCE_EVIDENCE.md",
    "fot-p2.3/11_LIMITATIONS_AND_NOT_CONFIGURED.md",
    "fot-p2.3/12_DELIVERY_RECORD.md",
]
STATUS_TERMS = ["VERIFIED", "IMPLEMENTED", "CONFIGURED", "CONNECTED", "NOT CONFIGURED", "NOT TESTED", "BLOCKED", "ACCEPTED LIMITATION"]


def main() -> int:
    problems: list[str] = []
    combined = ""
    for rel in REQUIRED_DOCS:
        path = ROOT / rel
        minimum = 500 if rel.endswith("12_DELIVERY_RECORD.md") else 900
        if not path.is_file() or path.stat().st_size < minimum:
            problems.append(f"missing or too small: {rel}")
            continue
        combined += "\n" + path.read_text(errors="ignore")
    for term in STATUS_TERMS:
        if term not in combined:
            problems.append(f"docs do not mention status term: {term}")
    readme = (ROOT / "README.md").read_text()
    if "Phase 2.3" not in readme:
        problems.append("README missing Phase 2.3 section")
    if "fot-p2.3/12_DELIVERY_RECORD.md" not in readme:
        problems.append("README missing link to P2.3 delivery record")
    for tool in ["tools/phase23/scan_phase23.py", "tools/phase23/verify_artifacts.py"]:
        if not (ROOT / tool).is_file():
            problems.append(f"missing tool: {tool}")
    delivery = ROOT / "fot-p2.3/12_DELIVERY_RECORD.md"
    if delivery.is_file():
        text = delivery.read_text(errors="ignore")
        for token in ["Rollback", "Branch", "PR", "CI"]:
            if token not in text:
                problems.append(f"delivery record missing section/token: {token}")
    for rel in [
        "fot-p2.2/09_DELIVERY_RECORD.md",
        "fot-p2.2.1/00_AUDIT_AND_HARDENING_REPORT.md",
        "fot-p2.2.2/10_FINAL_READINESS_REPORT.md",
        "fot-p2.2.2.1/10_FINAL_ACCEPTANCE_REPORT.md",
        "fot-p2.1/README.md",
        "fot-p2/README.md",
        "fot-p1/registers/screens.json",
        "services/dukascopy_ingestor/README.md",
        "services/bitfinex_adapter/README.md",
    ]:
        if not (ROOT / rel).is_file():
            problems.append(f"missing preserved artifact: {rel}")
    if problems:
        for p in problems:
            print(f"FAIL  {p}")
        print(f"RESULT: FAIL ({len(problems)} problems)")
        return 1
    print(f"PASS  {len(REQUIRED_DOCS)} P2.3 docs, README section, tools, preserved prior artifacts and service docs verified")
    print("RESULT: PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
