#!/usr/bin/env python3
"""Checks docs/OMEGA_TRACEABILITY.md: legal states, unique IDs, and that every named class and test exists.

A row can be VERIFIED only when it names a test. This says nothing about whether the tests pass.
"""
import re
import subprocess
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
STATES = {"VERIFIED", "IMPLEMENTED", "PARTIAL", "BLOCKED", "NOT STARTED"}


def tracked() -> tuple[set[str], set[str]]:
    listed = subprocess.run(["git", "ls-files", "-co", "--exclude-standard", "*.kt", "*.py"], cwd=ROOT, capture_output=True, text=True, check=True).stdout
    main, test = set(), set()
    for line in listed.splitlines():
        path = Path(line)
        if (ROOT / path).exists():
            (test if "/src/test/" in line or "/src/androidTest/" in line or path.name.startswith("test_") else main).add(path.stem)
    return main, test


def names(cell: str) -> list[str]:
    return [n.strip() for n in cell.split(",") if n.strip() not in ("", "-")]


def problems(text: str, main: set[str], test: set[str]) -> tuple[list[str], Counter]:
    out, seen, states = [], set(), Counter()
    for line in text.splitlines():
        if not re.match(r"^\| \d+\.\d+ \|", line):
            continue
        cells = [c.strip() for c in line.strip().strip("|").split("|")]
        if len(cells) != 6:
            out.append(f"{cells[0]}: {len(cells)} columns, expected 6")
            continue
        rid, _, state, code, tests, note = cells
        if rid in seen:
            out.append(f"{rid}: the ID stands twice")
        seen.add(rid)
        states[state] += 1
        if state not in STATES:
            out.append(f"{rid}: unknown state {state!r}")
        out += [f"{rid}: no main file {n}" for n in names(code) if n not in main]
        out += [f"{rid}: no test file {n}" for n in names(tests) if n not in test]
        if state == "VERIFIED" and not names(tests):
            out.append(f"{rid}: VERIFIED without a test")
        if state in ("BLOCKED", "PARTIAL") and not (note or names(code)):
            out.append(f"{rid}: {state} without a reason")
    if not seen:
        out.append("no requirement rows found")
    return out, states


def main() -> int:
    found, states = problems((ROOT / "docs/OMEGA_TRACEABILITY.md").read_text(encoding="utf-8"), *tracked())
    for p in found:
        print("FAIL", p)
    print("rows", sum(states.values()), dict(sorted(states.items())))
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
