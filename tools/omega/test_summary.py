#!/usr/bin/env python3
"""Adds up the JUnit result files of all modules. Usage: test_summary.py [--since EPOCH_SECONDS]"""
import argparse
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def main() -> int:
    p = argparse.ArgumentParser()
    p.add_argument("--since", type=float, default=0.0, help="leave out result files that are older")
    since = p.parse_args().since
    total = [0, 0, 0, 0]
    old = 0
    for results in sorted(ROOT.glob("**/build/test-results/*")):
        row, seconds, bad = [0, 0, 0, 0], 0.0, []
        for f in results.glob("*.xml"):
            if f.stat().st_mtime < since:
                old += 1
                continue
            s = ET.parse(f).getroot()
            row = [a + int(s.get(k, 0)) for a, k in zip(row, ("tests", "failures", "errors", "skipped"))]
            seconds += float(s.get("time", 0))
            bad += [f"{c.get('classname')}.{c.get('name')}" for c in s.findall("testcase") if c.find("failure") is not None or c.find("error") is not None]
        if row[0]:
            print(f"{str(results.relative_to(ROOT)):70} tests {row[0]:5} failed {row[1] + row[2]:3} skipped {row[3]:3} {seconds:7.1f} s")
            for b in bad:
                print("   FAILED", b)
        total = [a + b for a, b in zip(total, row)]
    print(f"TOTAL tests {total[0]} failed {total[1] + total[2]} skipped {total[3]}" + (f"  ({old} older files left out)" if old else ""))
    return 1 if total[1] + total[2] else 0


if __name__ == "__main__":
    sys.exit(main())
