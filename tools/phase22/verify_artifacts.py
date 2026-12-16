#!/usr/bin/env python3
"""Phase 2.2 artifact verifier: docs, screenshots, README and preserved P2.1 artifacts."""
from __future__ import annotations

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
REQUIRED_DOCS = [
    "fot-p2.2/00_DISCOVERY_REPORT.md",
    "fot-p2.2/01_ARCHITECTURE.md",
    "fot-p2.2/02_IMPLEMENTATION_REPORT.md",
    "fot-p2.2/03_BACKTEST_AND_WALK_FORWARD.md",
    "fot-p2.2/04_AI_LEARNING_AND_FAILURE_ANALYSIS.md",
    "fot-p2.2/05_TEMPLATE_INTELLIGENCE.md",
    "fot-p2.2/06_TEST_AND_VERIFICATION_REPORT.md",
    "fot-p2.2/07_TRACEABILITY_MATRIX.md",
    "fot-p2.2/08_KNOWN_LIMITATIONS.md",
    "fot-p2.2/09_DELIVERY_RECORD.md",
]
REQUIRED_SHOTS = [
    "p22_focus_live_chart_phone.png",
    "p22_ai_intelligence_phone.png",
    "p22_backtest_lab_phone.png",
    "p22_strategy_lab_phone.png",
    "p22_template_studio_phone.png",
    "p22_learning_center_phone.png",
    "p22_paper_trading_phone.png",
    "p22_history_reports_phone.png",
    "p22_settings_phone.png",
    "p22_ai_command_center_tablet.png",
    "p22_research_backtest_tablet.png",
    "p22_template_studio_tablet.png",
    "p22_paper_trading_tablet.png",
]


def main() -> int:
    problems: list[str] = []
    for rel in REQUIRED_DOCS:
        path = ROOT / rel
        if not path.is_file() or path.stat().st_size < 200:
            problems.append(f"missing or too small: {rel}")
    for name in REQUIRED_SHOTS:
        path = ROOT / "fot-p2.2/visual" / name
        if not path.is_file() or path.stat().st_size < 10_000:
            problems.append(f"missing or too small screenshot: {name}")
    readme = (ROOT / "README.md").read_text()
    if "Phase 2.2" not in readme:
        problems.append("README missing Phase 2.2 section")
    for rel in ["fot-p2.1/README.md", "fot-p2.1/08_DELIVERY_RECORD.md", "fot-p2/README.md", "fot-p1/registers/screens.json"]:
        if not (ROOT / rel).is_file():
            problems.append(f"missing preserved artifact: {rel}")
    if problems:
        for p in problems:
            print(f"FAIL  {p}")
        print(f"RESULT: FAIL ({len(problems)} problems)")
        return 1
    print(f"PASS  {len(REQUIRED_DOCS)} P2.2 docs, {len(REQUIRED_SHOTS)} screenshots, README section and preserved artifacts verified")
    print("RESULT: PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
