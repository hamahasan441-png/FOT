#!/usr/bin/env python3
"""Verifies that Phase 2 visual and documentation artifacts exist and match the canonical 25 screens."""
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
    screens = json.loads((ROOT / "fot-p1/registers/screens.json").read_text())
    ids = [s["id"] if isinstance(s, dict) and "id" in s else s.get("screen_id") for s in screens]
    phone_dir = ROOT / "fot-p2/visual/screens/phone"
    tablet_dir = ROOT / "fot-p2/visual/screens/tablet"
    boards_dir = ROOT / "fot-p2/visual/boards"
    brand_dir = ROOT / "fot-p2/visual/brand"

    phone_pngs = sorted(p.name for p in phone_dir.glob("*.png")) if phone_dir.exists() else []
    tablet_pngs = sorted(p.name for p in tablet_dir.glob("*.png")) if tablet_dir.exists() else []
    boards = sorted(p.name for p in boards_dir.glob("*.png")) if boards_dir.exists() else []
    brand = sorted(p.name for p in brand_dir.glob("*.png")) if brand_dir.exists() else []

    print(f"Canonical screens: {len(ids)}; phone PNGs: {len(phone_pngs)}; tablet PNGs: {len(tablet_pngs)}; boards: {len(boards)}; brand: {len(brand)}")

    for screen_id in ids:
        prefix = screen_id.lower().replace("-", "") + "_"
        matches = [n for n in phone_pngs if n.startswith(prefix)]
        check(len(matches) >= 1, f"phone screenshot for {screen_id} ({prefix}*.png)")
    check(len(phone_pngs) >= 27, f"phone screenshot set includes 25 screens + plan tab + More hub + shell (>=27, found {len(phone_pngs)})")
    # Tablet set covers the 10 high-fidelity screens (SCR-01..07, SCR-12, SCR-17; SCR-02 twice)
    # plus shell, SCR-08, SCR-22 and SCR-24 at representative large-screen viewport.
    tablet_expected = ["SCR-01", "SCR-02", "SCR-03", "SCR-04", "SCR-05", "SCR-06", "SCR-07", "SCR-08", "SCR-12", "SCR-17", "SCR-22", "SCR-24"]
    for screen_id in tablet_expected:
        prefix = screen_id.lower().replace("-", "") + "_"
        check(any(n.startswith(prefix) for n in tablet_pngs), f"tablet screenshot for {screen_id}")
    check(len(tablet_pngs) >= 14, f"tablet set includes shell, 10 high-fidelity screens, workspace tabs, SCR-08, SCR-22, SCR-24 (>=14, found {len(tablet_pngs)})")
    for board in ["board_brand_identity.png", "board_components.png", "board_states.png"]:
        check(board in boards, f"design board {board}")
    for icon in ["ic_launcher_512.png", "ic_launcher_round_512.png"]:
        check(icon in brand, f"brand icon master {icon}")

    required_docs = [
        "README.md",
        "01_P2_IMPLEMENTATION_REPORT.md",
        "02_DECISION_IMPACT_RECORDS.md",
        "03_ARCHITECTURE_AND_ADRS.md",
        "04_SECURITY_THREAT_MODEL.md",
        "05_INSTALL_IDENTITY_AND_REGISTRATION_CONTRACT.md",
        "06_DESIGN_SYSTEM_AND_SCREEN_INVENTORY.md",
        "07_CHART_RENDERER_SPIKE_REPORT.md",
        "08_TEST_AND_VERIFICATION_REPORT.md",
        "09_TRACEABILITY_MATRIX.md",
    ]
    for doc in required_docs:
        path = ROOT / "fot-p2" / doc
        check(path.exists() and path.stat().st_size > 400, f"document fot-p2/{doc} exists and is non-trivial")

    check((ROOT / ".github/workflows/android-ci.yml").exists(), "CI workflow .github/workflows/android-ci.yml exists")
    check((ROOT / "spike/chartbench/src/main/assets/lightweight-charts/lightweight-charts.standalone.production.js").exists(), "Lightweight Charts offline asset exists")

    print()
    print(f"RESULT: {'PASS' if not FAILURES else 'FAIL'} ({len(FAILURES)} failures)")
    return 0 if not FAILURES else 1


if __name__ == "__main__":
    sys.exit(main())
