#!/usr/bin/env python3
"""V5 G03 — summarise Android lint results for every module.

Reads ``<module>/build/reports/lint-results-debug.xml`` (written by ``./gradlew lintDebug``), prints
errors, warnings and hints per module, and fails when any module reports an Error or Fatal issue or
when no report exists. Reads files only; no network.

Usage: python3 tools/v5/lint_summary.py [--root DIR]
"""
from __future__ import annotations

import argparse
import collections
import sys
import xml.etree.ElementTree as ET
from pathlib import Path


def summarise(root: Path) -> tuple[dict[str, collections.Counter], list[str]]:
    per_module: dict[str, collections.Counter] = {}
    errors: list[str] = []
    for report in sorted(root.glob("**/build/reports/lint-results-debug.xml")):
        rel = report.relative_to(root).as_posix()
        if "/intermediates/" in rel:
            continue
        module = ":" + rel.split("/build/")[0].replace("/", ":")
        counts: collections.Counter = collections.Counter()
        for issue in ET.parse(report).getroot().iter("issue"):
            severity = issue.get("severity", "Warning")
            counts[severity] += 1
            if severity in ("Error", "Fatal"):
                loc = issue.find("location")
                where = f"{loc.get('file', '')}:{loc.get('line', '')}" if loc is not None else ""
                errors.append(f"{module} {issue.get('id')} {where} {issue.get('message', '')}")
        per_module[module] = counts
    return per_module, errors


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[2])
    args = ap.parse_args(argv)
    per_module, errors = summarise(args.root)
    if not per_module:
        print("RESULT: FAIL — no lint reports found (run ./gradlew lintDebug first)")
        return 1
    total: collections.Counter = collections.Counter()
    print("V5 G03 lint summary (debug variant)")
    for module, counts in per_module.items():
        total.update(counts)
        print(f"  {module:28s} errors={counts['Error'] + counts['Fatal']:3d} warnings={counts['Warning']:3d} hints={counts['Hint'] + counts['Information']:3d}")
    print(f"  {'TOTAL':28s} errors={total['Error'] + total['Fatal']:3d} warnings={total['Warning']:3d} hints={total['Hint'] + total['Information']:3d} ({len(per_module)} modules)")
    for line in errors:
        print("  ERROR " + line)
    if errors:
        print("RESULT: FAIL")
        return 1
    print("RESULT: PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
