#!/usr/bin/env python3
"""Verifies that Phase 2.1 documentation and visual artifacts exist."""
from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
FAILURES: list[str] = []


def check(cond: bool, message: str) -> None:
    if cond:
        print(f"PASS  {message}")
    else:
        FAILURES.append(message)
        print(f"FAIL  {message}")


def main() -> int:
    visual = ROOT / "fot-p2.1/visual"
    pngs = sorted(p.name for p in visual.glob("p21_*.png")) if visual.exists() else []
    print(f"P2.1 rendered screenshots: {len(pngs)}")
    expected = [
        "p21_focus_phone.png",
        "p21_workspace_phone.png",
        "p21_focus_ai_panel_phone.png",
        "p21_drawing_tools_phone.png",
        "p21_replay_phone.png",
        "p21_table_phone.png",
        "p21_templates_phone.png",
        "p21_strategy_builder_phone.png",
        "p21_workspace_tablet.png",
        "p21_multichart_tablet.png",
        "p21_templates_tablet.png",
        "p21_strategy_builder_tablet.png",
    ]
    for name in expected:
        check(name in pngs, f"screenshot fot-p2.1/visual/{name}")

    required_docs = [
        "README.md",
        "01_P21_IMPLEMENTATION_REPORT.md",
        "02_ARCHITECTURE_AND_ADRS.md",
        "03_INDICATORS_AND_STRATEGIES_REPORT.md",
        "04_CHART_AI_MARKETDATA_TEMPLATES_REPORT.md",
        "05_TEST_AND_VERIFICATION_REPORT.md",
        "06_TRACEABILITY_MATRIX.md",
        "07_KNOWN_LIMITATIONS_AND_DECISIONS.md",
        "08_DELIVERY_RECORD.md",
    ]
    for doc in required_docs:
        path = ROOT / "fot-p2.1" / doc
        check(path.exists() and path.stat().st_size > 400, f"document fot-p2.1/{doc} exists and is non-trivial")

    check((ROOT / "tools/phase21/scan_phase21.py").is_file(), "guard script tools/phase21/scan_phase21.py exists")
    check((ROOT / ".github/workflows/android-ci.yml").is_file(), "CI workflow .github/workflows/android-ci.yml exists")

    # P2 baseline artifacts preserved.
    for rel in [
        "fot-p2/visual/screens/phone/scr03_chart.png",
        "fot-p2/visual/screens/tablet/scr03_chart.png",
        "fot-p1/tools/validate_p1.py",
    ]:
        check((ROOT / rel).is_file(), f"preserved artifact {rel}")

    screens = json.loads((ROOT / "fot-p1/registers/screens.json").read_text())
    check(len(screens) == 25, "25 canonical screens still in the P1 register")

    print()
    print(f"RESULT: {'PASS' if not FAILURES else 'FAIL'} ({len(FAILURES)} failures)")
    return 0 if not FAILURES else 1


if __name__ == "__main__":
    sys.exit(main())
