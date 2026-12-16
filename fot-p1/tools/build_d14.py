#!/usr/bin/env python3
"""Regenerate D14 (traceability matrix) from the canonical registers. Documentation tooling only."""
import csv, json, collections, re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
reg = ROOT / "registers"
reqs = json.loads((reg / "requirements.json").read_text())
tests = json.loads((reg / "test_scenarios.json").read_text())
mat = list(csv.DictReader((reg / "traceability_matrix.csv").open()))
reqmap = {r["id"]: r for r in reqs}
assert len(reqs) == len(mat) == 245
assert {m["Requirement ID"] for m in mat} == set(reqmap)


def esc(x):
    return str(x).replace("|", "\\|").replace("\n", " ")


status_counts = collections.Counter(r["status"] for r in reqs)
subsys_counts = collections.Counter(r["subsystem"] for r in reqs)
cc = collections.Counter(m["Cross-check"] for m in mat)
single = collections.Counter()
multi = 0
for r in reqs:
    m = re.fullmatch(r"Phase (\d+)(?: \(.*\))?", r["phase"])
    if m:
        single[int(m.group(1))] += 1
    else:
        multi += 1
assert sum(single.values()) + multi == 245

summary = ["### Status distribution", "", "| Status | Count |", "|---|---:|"]
summary += [f"| {k} | {v} |" for k, v in sorted(status_counts.items())]
summary += ["| **Total** | **245** |", "", "### Primary roadmap phase distribution", "",
            "Single-phase requirements are counted under their phase. Requirements registered against several phases (ranges or lists) are counted once under “Multi-phase / cross-phase”; the matrix column keeps the registered wording.", "",
            "| Phase | Requirements |", "|---|---:|"]
for n in range(1, 15):
    summary.append(f"| Phase {n} | {single.get(n, 0)} |")
summary += [f"| Multi-phase / cross-phase | {multi} |", "| **Total** | **245** |", "", "### Cross-check", "", "| Value | Count |", "|---|---:|"]
summary += [f"| {k} | {v} |" for k, v in cc.items()]
summary += ["", "### Requirements per subsystem", "", "| Subsystem | Count |", "|---|---:|"]
summary += [f"| {k} | {v} |" for k, v in sorted(subsys_counts.items())]
summary = "\n".join(summary)

rows = ["| ID | Requirement (short) | Status | Subsystem | Design section(s) | Integration(s) | Test(s) | Phase | Cross-check |",
        "|---|---|---|---|---|---|---|---|---|"]
for m in mat:
    rid = m["Requirement ID"]; q = reqmap[rid]
    rows.append("| " + " | ".join(esc(x) for x in [rid, q["title"], m["Status"], m["Subsystem"], m["Design section(s)"], m["Integration(s)"], m["Test(s)"], m["Roadmap phase"], m["Cross-check"]]) + " |")
table = "\n".join(rows)

bysubs = collections.defaultdict(list)
for m in mat:
    bysubs[m["Subsystem"]].append(m)
sc = ["| Subsystem | Requirements | IDs (first–last) | Primary tests | Phases (as registered) |", "|---|---:|---|---|---|"]
for subs, items in sorted(bysubs.items()):
    ids = [i["Requirement ID"] for i in items]
    testset = []
    for i in items:
        for t in re.split(r"[;,]\s*", i["Test(s)"]):
            t = t.strip()
            if t and t not in testset:
                testset.append(t)
    phases = []
    for i in items:
        if i["Roadmap phase"] not in phases:
            phases.append(i["Roadmap phase"])
    sc.append(f"| {esc(subs)} | {len(items)} | {esc(ids[0])}–{esc(ids[-1])} | {esc(', '.join(testset[:8]) + ('…' if len(testset) > 8 else ''))} | {esc(', '.join(phases))} |")
subcov = "\n".join(sc)

at = ["| Scenario | Name | Requirements (from D11 scenario register) |", "|---|---|---|"]
for t in tests:
    reqs_t = t.get("requirements", [])
    reqs_s = ", ".join(reqs_t) if isinstance(reqs_t, list) else str(reqs_t)
    at.append(f"| {t['id']} | {esc(t['name'])} | {esc(reqs_s)} |")
atcov = "\n".join(at)

treat = {
    "CONFIRMED": "Implemented as confirmed scope; no owner decision needed to treat as requirement.",
    "RECOMMENDED": "Architectural recommendation; requirement is satisfied by following the recommendation unless owner rejects it. Record rejection/change in D13/log.",
    "UNDECIDED": "Maps to a D13 decision ID. Feature remains abstained/disabled until owner records decision.",
    "ASSUMPTION": "Must be validated in the named phase; if falsified, record decision/requirement change before relying on it.",
    "EXTERNAL DEPENDENCY": "Depends on third party (provider/broker/Play/licence); fallback/unavailability behavior required; validate at procurement.",
    "BLOCKED": "Cannot be designed/implemented without user-supplied definitions (e.g., ICT Adventure/Madness D13-15).",
}
st = ["| Status | Count | Treatment in blueprint |", "|---|---:|---|"]
for k, v in sorted(status_counts.items()):
    st.append(f"| {k} | {v} | {treat.get(k, 'Review required')} |")
st += ["", "Unresolved/blocked/assumption register items remain visible in D02, D13, and D15; none are converted to approved by this matrix."]
streat = "\n".join(st)

doc = f"""# D14 — Traceability Matrix

| Field | Value |
|---|---|
| Deliverable | D14 — Traceability Matrix |
| Date | 2026-12-15 |
| Canonical machine-readable matrix | `registers/traceability_matrix.csv` |
| Requirements register | `registers/requirements_register.csv` (245 requirements) |
| Cross-check result | **245 / 245 mapped**; **0 unresolved design-section references** at P1 closure (validated mechanically against D01–D15 headings) |

> **Meaning of MAPPED:** The requirement has a named design section, subsystem owner, integration entry (or explicit `None`), test mapping, and roadmap phase. MAPPED means the blueprint addresses it; it does **not** mean software is implemented or tested. Every row maps to a design document; the two D15 references (FND-008 → §15.1, MIE-015 → §15.3) resolve in the D15 completeness review.

## 14.1 Coverage summary

{summary}

### 14.1.1 How to read the mappings

| Column | Meaning |
|---|---|
| Requirement ID | Stable ID in D02/D14 (`FND-001`…). Subsystem prefixes: FND Foundation, MDE Market Data Engine, MIE Market Intelligence Engine, CHT Chart & Visual Intelligence, STR Strategy Intelligence Engine, QRE Quant Research Engine, AIC AI Cognitive System, DIN Decision Intelligence Engine, RSK Risk Intelligence Engine, SIG Signal Provider System, VTE Virtual Trading Engine, BRK Broker Integration System, MLA Memory/Learning/Audit, UXS UX & Product Flows, PLT Platform/Android, SRO Security/Reliability/Operations, INT Integration, TST Testing, DAT Data Architecture. |
| Status | Requirement classification from D02: CONFIRMED, RECOMMENDED, UNDECIDED, ASSUMPTION, EXTERNAL DEPENDENCY, BLOCKED. Undecided items map to D13 decisions; blocked items map to the blockage record. |
| Design section(s) | Deliverable section(s) that address the requirement (D01–D15). `D06 §6.2` refers to the 36 capability entries `CHT-001..CHT-036`; the matching CHT requirement names the exact capability. `D15 §15.1` covers classification discipline and `D15 §15.3` records the blocked user-specific ICT labels. |
| Integration(s) | INT IDs from D08 that support the requirement, or `None` when no external integration is needed. |
| Test(s) | Test category (T-*) and mandatory acceptance scenario (AT-*) IDs from D11. All 25 test categories used by the matrix (including T-SYNC, T-OBS, T-PROD) are defined in D11 §11.2. |
| Roadmap phase | First phase where the requirement is built/tested, as registered. Values can name multiple phases, ranges, or `(blocked)`/`(pending)` notes; the summary groups these under “Multi-phase / cross-phase”. |
| Cross-check | `MAPPED` if a design owner and test exist; unresolved items remain flagged in their status and D13. |

## 14.2 Requirement-to-design-to-test-to-phase matrix

{table}

## 14.3 Reverse coverage checks

### 14.3.1 Subsystems → requirements

{subcov}

### 14.3.2 Mandatory acceptance scenarios → requirements

Every AT-01..AT-26 is defined in D11 with preconditions, input, expected behavior, failure behavior, evidence, and pass/fail criteria. The scenario index in D11 §11.3 lists primary requirement groups; the table below carries the full scenario→requirement references from the canonical register.

{atcov}

### 14.3.3 Design sections → requirements

- D01 addresses FND scope/boundaries; D02 owns all requirement text; D03 addresses subsystem boundaries/contracts (FND/PLT/SRO/INT/DAT); D04 addresses AIC/DIN/MLA/Router; D05 addresses MIE/STR/QRE/RSK/SIG/VTE/DIN including the TradePlan contract in §5.5.5; D06 addresses all CHT-001..036; D07 addresses all 25 SCR screens and UX requirements; D08 addresses all 33 INT records; D09 addresses DAT/32 entities; D10 addresses SRO; D11 addresses TST/AT-01..26; D12 addresses implementation phases/exit gates; D13 addresses undecided/blocked decisions; D14 is this matrix; D15 reviews completeness.
- `registers/register_summary.md` and `tools/build_all_registers.py` output are the source for counts (245 requirements, 26 tests, 20 decisions, 25 screens, 36 chart capabilities, 32 entities, 33 integrations).
- The prompt §8.3 `TradePlan` fields are defined in D05 §5.5.5 and traced by DIN-002, UXS-010, and VTE-001. Prompt §8.1/8.2 workspace and lifecycle requirements are traced by UXS-001/002/010 and D07 §7.4.

### 14.3.4 Requirement status treatment

{streat}

## 14.4 Known traceability limitations and review actions

| Limitation | Effect | Action before/at Phase 2 kickoff |
|---|---|---|
| Section references are document-level, not line anchors | A ref like D05 §5.5.5 identifies the subsection; semantic fit still needs human reading | Spot-check high-risk mappings (no-live boundary, risk veto, replay, broker, TradePlan) at phase kickoff; stable heading IDs can be added if docs convert to HTML |
| Test references are category/scenario-level for many requirements | Individual test case IDs do not exist yet | Expand each requirement into concrete test cases in Phase 2+ test plans; keep CSV updated |
| No implementation/evidence exists in P1 | `MAPPED` ≠ verified code | Create evidence links per requirement during implementation; D11/D12 phase gates require evidence |
| Blocked and undecided items cannot be fully designed | FOT-ICT Adventure/Madness (blocked), N-pattern definition, broker mode, chart renderer, etc. | Owner resolves D13/blocked definitions; only then close traceability items |
| Requirements discovered during implementation | Register gaps | Change-control process: add requirement IDs, classify, trace, test; never silently add scope |
| D12 phase labels may change | Roadmap references drift | Regenerate matrix (tools/build_registers.py, tools/build_d14.py) when D12 or requirement data changes; review in phase planning |
| D06/D07 renderer-neutral contracts may evolve after chart/UI phases | Design refs stay valid at section level but details change | Update D06/D07/register together and re-run section-reference check |

## 14.5 P1 acceptance criteria for D14

- All 245 requirements appear with design, subsystem, integration, test, and phase mappings.
- Unresolved/blocked/assumption items are visibly marked and linked to D13 or explicit dependency notes.
- Every mandatory acceptance scenario traces to requirements.
- Reverse checks by subsystem, test scenario, and status are present.
- The distinction between “mapped” and “implemented/tested” is explicit, and the phase summary counts single-phase vs multi-phase requirements without unnormalised labels.
"""
(ROOT / "14_D14_Traceability_Matrix.md").write_text(doc)
print("D14 regenerated; words", len(doc.split()), "multi-phase", multi)
