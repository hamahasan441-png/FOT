#!/usr/bin/env python3
"""Build the FOT P1 requirements and traceability registers (documentation tooling only)."""
import csv, json, sys
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
TOOLS = Path(__file__).resolve().parent
sys.path.insert(0, str(TOOLS))

from req_data_1 import REQS_1
from req_data_2 import REQS_2
from req_data_3 import REQS_3

STATUSES = {"CONFIRMED", "RECOMMENDED", "UNDECIDED", "ASSUMPTION", "EXTERNAL DEPENDENCY", "BLOCKED"}
PREFIX_SUBSYSTEM = {
    "FND": "Foundation & Product Scope",
    "MDE": "Market Data Engine",
    "MIE": "Market Intelligence Engine",
    "CHT": "Chart & Visual Intelligence",
    "STR": "Strategy Intelligence Engine",
    "QRE": "Quant Research Engine",
    "AIC": "AI Cognitive System",
    "DIN": "Decision Intelligence Engine",
    "RSK": "Risk Intelligence Engine",
    "SIG": "Signal Provider System",
    "VTE": "Virtual Trading Engine",
    "BRK": "Broker Integration System",
    "MLA": "Memory, Learning & Audit",
    "UXS": "Workspace & UX",
    "PLT": "Platform & Architecture",
    "SRO": "Security, Reliability & Operations",
    "INT": "Integration Governance",
    "TST": "Testing & Acceptance",
    "DAT": "Data Architecture",
}

def load():
    rows = []
    for src in (REQS_1, REQS_2, REQS_3):
        for r in src:
            if len(r) != 9:
                raise ValueError(f"Bad row length: {r[0]}")
            rid, title, status, req, design, integrations, tests, phase, source = r
            prefix = rid.split("-")[0]
            if prefix not in PREFIX_SUBSYSTEM:
                raise ValueError(f"Unknown prefix: {rid}")
            if status not in STATUSES:
                raise ValueError(f"Bad status {status} in {rid}")
            for field_name, value in (("id", rid), ("title", title), ("requirement", req), ("design", design), ("tests", tests), ("phase", phase), ("source", source)):
                if not str(value).strip():
                    raise ValueError(f"Blank {field_name} in {rid}")
            rows.append({
                "id": rid,
                "subsystem_code": prefix,
                "subsystem": PREFIX_SUBSYSTEM[prefix],
                "title": title,
                "requirement": req,
                "status": status,
                "design_refs": design,
                "integrations": integrations,
                "test_refs": tests,
                "phase": phase,
                "source": source,
                "crosscheck": "MAPPED",
            })
    ids = [r["id"] for r in rows]
    dupes = [k for k, v in Counter(ids).items() if v > 1]
    if dupes:
        raise ValueError(f"Duplicate IDs: {dupes}")
    return rows

def main():
    rows = load()
    reg = ROOT / "registers"
    reg.mkdir(exist_ok=True)
    (reg / "requirements.json").write_text(json.dumps(rows, indent=2, ensure_ascii=False), encoding="utf-8")
    cols = ["id","subsystem_code","subsystem","title","requirement","status","design_refs","integrations","test_refs","phase","source","crosscheck"]
    with (reg / "requirements_register.csv").open("w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=cols)
        w.writeheader(); w.writerows(rows)
    with (reg / "traceability_matrix.csv").open("w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["Requirement ID", "Subsystem", "Status", "Design section(s)", "Integration(s)", "Test(s)", "Roadmap phase", "Cross-check"])
        for r in rows:
            w.writerow([r["id"], r["subsystem"], r["status"], r["design_refs"], r["integrations"] or "None", r["test_refs"], r["phase"], r["crosscheck"]])
    by_sub = Counter(r["subsystem"] for r in rows)
    by_status = Counter(r["status"] for r in rows)
    lines = ["# FOT P1 Register Summary", "", f"Total requirements: **{len(rows)}**", "", "## By subsystem", "", "| Subsystem | Requirements |", "|---|---:|"]
    for k, v in sorted(by_sub.items()):
        lines.append(f"| {k} | {v} |")
    lines += ["", "## By status", "", "| Status | Count |", "|---|---:|"]
    for k in ["CONFIRMED", "RECOMMENDED", "UNDECIDED", "ASSUMPTION", "EXTERNAL DEPENDENCY", "BLOCKED"]:
        lines.append(f"| {k} | {by_status.get(k, 0)} |")
    lines += ["", "Full machine-readable register: `requirements_register.csv` / `requirements.json`. Traceability: `traceability_matrix.csv`.", ""]
    (reg / "register_summary.md").write_text("\n".join(lines), encoding="utf-8")
    print(f"OK {len(rows)} requirements; status counts: {dict(by_status)}")

if __name__ == "__main__":
    main()
