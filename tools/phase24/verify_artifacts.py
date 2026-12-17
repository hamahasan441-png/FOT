#!/usr/bin/env python3
"""FOT Agent Intelligence V4 artifact/document verifier."""
from __future__ import annotations

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
REQUIRED_DOCS = [
    "00_DISCOVERY_AND_BASELINE.md",
    "01_ARCHITECTURE.md",
    "02_IMPLEMENTATION_MATRIX_W0_W15.md",
    "03_REASONING_MARKET_RESEARCH.md",
    "04_RISK_AND_SECURITY_AUDIT.md",
    "05_MEMORY_TOOLS_AI.md",
    "06_STRATEGY_EVOLUTION_AND_LOOP.md",
    "07_UI_VIEWS.md",
    "08_TEST_AND_REGRESSION_EVIDENCE.md",
    "09_LIMITATIONS_AND_UNVERIFIED.md",
    "10_FINAL_REPORT.md",
    "11_DELIVERY_RECORD.md",
]
STATUS_TERMS = ["IMPLEMENTED", "NOT_CONFIGURED", "NOT TESTED", "BLOCKED", "VERIFIED", "CONNECTED", "PRODUCTION VERIFIED"]
VERDICTS = ["VERIFIED_COMPLETE", "CONDITIONALLY_COMPLETE", "PARTIALLY_COMPLETE", "BLOCKED"]


def main() -> int:
    problems: list[str] = []
    combined = ""
    for name in REQUIRED_DOCS:
        path = ROOT / "fot-v4" / name
        minimum = 600 if name in {"10_FINAL_REPORT.md", "11_DELIVERY_RECORD.md"} else 400
        if not path.is_file() or path.stat().st_size < minimum:
            problems.append(f"missing or too small: fot-v4/{name}")
            continue
        combined += "\n" + path.read_text(errors="ignore")

    for term in STATUS_TERMS:
        if term not in combined:
            problems.append(f"docs do not mention status term: {term}")

    # W0..W15 matrix coverage.
    matrix = (ROOT / "fot-v4" / "02_IMPLEMENTATION_MATRIX_W0_W15.md").read_text(errors="ignore")
    for n in range(0, 16):
        if f"W{n}" not in matrix:
            problems.append(f"implementation matrix missing W{n}")

    # Final report sections A-H and exact verdict vocabulary.
    final = (ROOT / "fot-v4" / "10_FINAL_REPORT.md").read_text(errors="ignore")
    for section in ["## A.", "## B.", "## C.", "## D.", "## E.", "## F.", "## G.", "## H."]:
        if section not in final:
            problems.append(f"final report missing section {section}")
    found_verdicts = [v for v in VERDICTS if v in final]
    if len(found_verdicts) != 1:
        problems.append(f"final report must contain exactly one verdict token, found {found_verdicts}")
    if "NOT TESTED" not in final and "NOT TESTED" not in combined:
        problems.append("docs must state device/untested limitations")

    # Delivery record evidence.
    delivery = (ROOT / "fot-v4" / "11_DELIVERY_RECORD.md").read_text(errors="ignore")
    for token in ["Branch", "PR", "CI", "Rollback", "Commit"]:
        if token not in delivery:
            problems.append(f"delivery record missing token: {token}")

    # Preserved artifacts and tools.
    for rel in [
        "tools/phase24/scan_phase24.py", "tools/phase24/verify_artifacts.py",
        "fot-v4/00_DISCOVERY_AND_BASELINE.md",
        "fot-v3/18_FINAL_DELIVERY_RECORD.md",
        "fot-p2.3/12_DELIVERY_RECORD.md",
        "README.md",
    ]:
        if not (ROOT / rel).is_file():
            problems.append(f"missing preserved/required artifact: {rel}")

    for png in ["v4_command_center_desktop.png", "v4_command_center_phone.png"]:
        p = ROOT / "fot-v4" / "visual" / png
        if not p.is_file() or p.stat().st_size < 10_000:
            problems.append(f"missing visual screenshot: fot-v4/visual/{png}")

    # W0 baseline evidence tokens.
    w0 = (ROOT / "fot-v4" / "00_DISCOVERY_AND_BASELINE.md").read_text(errors="ignore")
    for token in ["f5a04fb", "tests", "core:p23"]:
        if token not in w0:
            problems.append(f"W0 discovery missing baseline token: {token}")

    if problems:
        for p in problems:
            print(f"FAIL  {p}")
        print(f"RESULT: FAIL ({len(problems)} problems)")
        return 1
    print(f"PASS  {len(REQUIRED_DOCS)} V4 docs, W0-W15 matrix, A-H final report, single verdict, delivery record, screenshots and preserved prior artifacts verified")
    print("RESULT: PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
