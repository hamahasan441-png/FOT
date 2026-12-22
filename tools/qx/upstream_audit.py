#!/usr/bin/env python3
"""Phase 02 upstream metadata audit for the FOT QX integration work.

Verifies only facts that can be checked without cloning: repository existence, visibility,
archival flag, licence as reported by GitHub, default branch, and the pinned HEAD commit SHA
from `git ls-remote`. It does NOT read source files or datasets and therefore never claims
what a repository contains. Every entry is marked METADATA_ONLY_NOT_INSPECTED so the
decision column stays DEFER until a source/dataset/licence review is done.

Usage: python3 tools/qx/upstream_audit.py [--out PATH]
"""
from __future__ import annotations

import argparse
import json
import subprocess
import sys
import urllib.error
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]

REPOS = [
    ("HKUDS/Vibe-Trading", "skills, Alpha Zoo, research desk, memory, portfolio, shadow workflows"),
    ("microsoft/qlib", "factor operators, normalization, evaluation, model comparisons"),
    ("microsoft/RD-Agent", "iterative hypothesis/factor/model discovery workflow"),
    ("TradeMaster-NTU/TradeMaster", "market dynamics, execution and evaluation"),
    ("TradeMaster-NTU/FinWorld", "market dynamics, execution and evaluation"),
    ("AI4Finance-Foundation/FinGPT", "financial reasoning and sentiment examples"),
    ("czyssrs/FinQA", "financial reasoning examples"),
    ("nautechsystems/nautilus_trader", "deterministic event replay, fills, sequencing, fixtures"),
    ("AI4Finance-Foundation/FinRL", "evaluation/reward patterns"),
    ("Zdong104/FNSPID_Financial_News_Dataset", "timestamped news"),
    ("quantskills/skill-factor-alpha191-alpha101", "factor formulas (existence/licence/overlap to verify)"),
    ("binance/binance-public-data", "public trade/aggregate data"),
    ("knusul/dukascopy-tools", "Dukascopy helpers"),
    ("yllvar/fx-historical-data", "FX historical data"),
    ("Touhid-HZ/xauusd-tick-data-2024", "XAUUSD tick data"),
]


def api(url: str) -> dict:
    req = urllib.request.Request(url, headers={"Accept": "application/vnd.github+json", "User-Agent": "fot-qx-audit"})
    with urllib.request.urlopen(req, timeout=20) as resp:
        return json.loads(resp.read().decode("utf-8"))


def ls_remote(url: str, branch: str) -> str | None:
    try:
        out = subprocess.run(["git", "ls-remote", url, f"refs/heads/{branch}"], capture_output=True, text=True, timeout=30).stdout.strip()
        return out.split()[0] if out else None
    except Exception:
        return None


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default="fot-qx/integration/PHASE02_UPSTREAM_METADATA.json")
    args = ap.parse_args()
    entries = []
    for slug, planned_use in REPOS:
        url = f"https://github.com/{slug}"
        entry = {"repo": slug, "url": url, "planned_use": planned_use}
        try:
            meta = api(f"https://api.github.com/repos/{slug}")
            branch = meta.get("default_branch") or "main"
            lic = meta.get("license") or {}
            entry.update({
                "exists": True,
                "archived": bool(meta.get("archived")),
                "default_branch": branch,
                "head_sha": ls_remote(url + ".git", branch),
                "license_spdx": lic.get("spdx_id"),
                "license_name": lic.get("name"),
                "pushed_at": meta.get("pushed_at"),
                "size_kb": meta.get("size"),
                "inspection_status": "METADATA_ONLY_NOT_INSPECTED",
                "decision": "DEFER",
                "decision_reason": "Source files, APIs, tests, data and licence terms were not inspected in this run; no reuse is claimed.",
            })
        except urllib.error.HTTPError as e:
            entry.update({"exists": False, "http_status": e.code, "inspection_status": "NOT_FOUND_OR_INACCESSIBLE", "decision": "REJECT" if e.code == 404 else "DEFER",
                          "decision_reason": f"GitHub API returned HTTP {e.code}."})
        except Exception as e:  # network failure is recorded, not hidden
            entry.update({"exists": None, "error": f"{type(e).__name__}: {e}", "inspection_status": "UNREACHABLE", "decision": "DEFER",
                          "decision_reason": "Repository metadata could not be retrieved in this environment."})
        entries.append(entry)
    out = ROOT / args.out
    out.parent.mkdir(parents=True, exist_ok=True)
    payload = {
        "schema": "fot-qx-upstream-audit-v1",
        "generated_by": "tools/qx/upstream_audit.py",
        "generated_at_utc": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "scope_note": "Metadata only. No upstream code or dataset is redistributed. A DEFER decision means no integration work may start before source, API, test and licence inspection.",
        "repositories": entries,
    }
    out.write_text(json.dumps(payload, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
    ok = sum(1 for e in entries if e.get("exists"))
    print(f"wrote {out.relative_to(ROOT)} repos={len(entries)} reachable={ok}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
