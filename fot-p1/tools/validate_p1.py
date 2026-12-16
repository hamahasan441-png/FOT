#!/usr/bin/env python3
"""P1 closure validation. Documentation checks only; no runtime claims."""
import csv, json, re, sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REPO = ROOT.parent
fails, warns = [], []


def check(cond, msg):
    if cond:
        print(f"PASS  {msg}")
    else:
        fails.append(msg)
        print(f"FAIL  {msg}")


def read(p):
    return Path(p).read_text()


# 1. Files
for i in range(1, 16):
    matches = sorted(ROOT.glob(f"{i:02d}_D*.md"))
    check(len(matches) == 1, f"D{i:02d} file exists")
check((ROOT / "16_P1_HANDOFF_AND_INDEX.md").exists(), "P1 handoff file exists")
for f in ["registers/requirements.json", "registers/requirements_register.csv",
          "registers/traceability_matrix.csv", "registers/screens.json", "registers/chart_capabilities.json",
          "registers/entities.json", "registers/integration_inventory.json", "registers/test_scenarios.json",
          "registers/decision_register.json", "diagrams/README.md"]:
    check((ROOT / f).exists(), f"asset exists: {f}")

# 2. Registers
reqs = json.loads(read(ROOT / "registers/requirements.json"))
tests = json.loads(read(ROOT / "registers/test_scenarios.json"))
decs = json.loads(read(ROOT / "registers/decision_register.json"))
screens = json.loads(read(ROOT / "registers/screens.json"))
charts = json.loads(read(ROOT / "registers/chart_capabilities.json"))
ents = json.loads(read(ROOT / "registers/entities.json"))
ints = json.loads(read(ROOT / "registers/integration_inventory.json"))
check(len(reqs) == 245, "245 requirements")
check(len(tests) == 26, "26 acceptance scenarios")
check(len(decs) == 20, "20 decisions")
check(len(screens) == 25, "25 screens")
check(len(charts) == 36, "36 chart capabilities")
check(len(ents) == 32, "32 entities")
check(len(ints) == 33, "33 integrations")
check(all(d["status"] == "UNDECIDED" for d in decs), "all 20 decisions UNDECIDED")
check(len({d["id"] for d in decs}) == 20, "decision IDs unique")
check(len({s["id"] for s in screens}) == 25, "screen IDs unique")
check(len({c["id"] for c in charts}) == 36, "chart IDs unique")
check(len({e["name"] for e in ents}) == 32, "entity names unique")
check(len({i["id"] for i in ints}) == 33, "integration IDs unique")
check(all(len(i) >= 20 for i in ints), "each integration has at least 20 populated fields")
check(all(all(str(v).strip() for v in i.values()) for i in ints), "no empty integration field")

# 3. Document heading counts
d02 = read(ROOT / "02_D02_Requirements_Register.md")
d06 = read(ROOT / "06_D06_Institutional_Chart_Specification.md")
d07 = read(ROOT / "07_D07_UX_UI_Design_Specification.md")
d08 = read(ROOT / "08_D08_Integration_Master_Plan.md")
d09 = read(ROOT / "09_D09_Data_Architecture.md")
d11 = read(ROOT / "11_D11_Testing_and_Acceptance_Plan.md")
d12 = read(ROOT / "12_D12_Implementation_Roadmap.md")
d13 = read(ROOT / "13_D13_Unresolved_Decisions_Register.md")
d14 = read(ROOT / "14_D14_Traceability_Matrix.md")
d15 = read(ROOT / "15_D15_Independent_Completeness_Review.md")
d16 = read(ROOT / "16_P1_HANDOFF_AND_INDEX.md")
check(len(re.findall(r"^\| [A-Z]{3}-\d{3} \|", d02, flags=re.M)) == 245, "D02 has 245 requirement rows")
check(len(re.findall(r"^\| \d{1,2} \| \*\*", read(ROOT / "04_D04_AI_Cognitive_Architecture.md"), flags=re.M)) == 14, "D04 has 14 AI role rows")
check(len(re.findall(r"^### CHT-\d{3} —", d06, flags=re.M)) == 36, "D06 has 36 CHT headings")
check(len(re.findall(r"^### SCR-\d{2} —", d07, flags=re.M)) == 25, "D07 has 25 SCR headings")
check(len(re.findall(r"^#### INT-[A-Z]+-\d{2} —", d08, flags=re.M)) == 33, "D08 has 33 INT records")
check(len(re.findall(r"^#### [A-Z][A-Za-z]+$", d09, flags=re.M)) == 32, "D09 has 32 entity headings")
check(len(re.findall(r"^#### AT-\d{2} —", d11, flags=re.M)) == 26, "D11 has 26 AT headings")
check(len(re.findall(r"^### Phase \d+ —", d12, flags=re.M)) == 14, "D12 has 14 phase headings")
check(len(re.findall(r"^### D13-\d{2} —", d13, flags=re.M)) == 20, "D13 has 20 decision headings")
check(len(re.findall(r"^\| [A-Z]{3}-\d{3} \|", d14, flags=re.M)) == 245, "D14 has 245 requirement rows")
check(len(re.findall(r"^\| \d{1,2} \|", d15, flags=re.M)) >= 22, "D15 has 22 gate rows")

# 4. D08 20 fields: 18 numbered rows (3-20) per record + fields 1-2 in overview
records = re.split(r"^#### INT-[A-Z]+-\d{2} —", d08, flags=re.M)[1:]
check(len(records) == 33, "D08 record split count 33")
bad_fields = []
for rec in records:
    nums = [int(n) for n in re.findall(r"^\| (\d{1,2}) \|", rec, flags=re.M)]
    if nums != list(range(3, 21)):
        bad_fields.append(nums)
check(not bad_fields, "each D08 record has fields 3-20 in order (fields 1-2 in overview)")
overview = d08[d08.find("### 8.12.1 Overview"):d08.find("### 8.12.2")]
check(len(re.findall(r"^\| INT-[A-Z]+-\d{2} \|", overview, flags=re.M)) == 33, "D08 overview has 33 rows")

# 5. D11 scenario fields
scenario_blocks = re.split(r"^#### AT-\d{2} —", d11, flags=re.M)[1:]
required = ["Preconditions", "Test input", "Expected behavior", "Failure behavior", "Evidence", "Pass/fail"]
bad_scen = []
for i, b in enumerate(scenario_blocks, 1):
    missing = [r for r in required if r.lower() not in b.lower()]
    if missing:
        bad_scen.append((i, missing))
check(not bad_scen, "all 26 AT scenarios have the six required fields")

# 6. Section refs
docs = {}
for f in sorted(ROOT.glob("[0-9][0-9]_D*.md")):
    num = int(f.name[:2])
    docs[f"D{num:02d}"] = set(re.findall(r"^#{2,4} (\d+(?:\.\d+)*)\b", f.read_text(), flags=re.M))
pat = re.compile(r"(D\d{2})\s+§(\d+(?:\.\d+)*)")
bad_refs = []
for r in reqs:
    for d, sec in pat.findall(r["design_refs"]):
        if d not in docs or sec not in docs[d]:
            bad_refs.append((r["id"], d, sec))
check(not bad_refs, f"all requirement design refs resolve (bad: {bad_refs[:5]})")

# 7. Test taxonomy
used = set()
for r in reqs:
    used |= set(re.findall(r"T-[A-Z]+", r["test_refs"]))
d11_sec = d11[d11.find("## 11.2"):d11.find("## 11.3")]
defined = set(re.findall(r"T-[A-Z]+", d11_sec))
check(used <= defined, f"all used T-* categories defined in D11 §11.2 (missing: {sorted(used - defined)})")
check(len(defined) == 25, f"D11 §11.2 defines 25 test categories (found {len(defined)})")

# 8. Screen IDs
valid_screens = {s["id"] for s in screens}
bad_screens = []
for f in list(ROOT.glob("*.md")) + list((ROOT / "diagrams").glob("*.mmd")):
    for sid in set(re.findall(r"SCR-\d{2}", f.read_text())):
        if sid not in valid_screens:
            bad_screens.append((f.name, sid))
check(not bad_screens, f"no invalid screen IDs (bad: {bad_screens[:5]})")

# 9. D14 summary normalized
summary = d14[d14.find("### Primary roadmap phase distribution"):d14.find("### Cross-check")]
phase_rows = re.findall(r"^\| (Phase \d+|Multi-phase / cross-phase) \| (\d+) \|", summary, flags=re.M)
check(len(phase_rows) == 15, "D14 summary has 14 phases + multi-phase bucket")
check(sum(int(n) for _, n in phase_rows) == 245, "D14 phase summary totals 245")
check("Post-P1" not in d14, "D14 has no Post-P1 label")

# 10. Placeholders / fences
all_md = list(ROOT.glob("*.md")) + [REPO / "README.md"]
for f in all_md:
    s = f.read_text()
    check("{{" not in s and "TODO" not in s and "TBD" not in s, f"no placeholders in {f.name}")
    check(s.count("```") % 2 == 0, f"balanced code fences in {f.name}")

# 11. Local links
for f in [REPO / "README.md", ROOT / "16_P1_HANDOFF_AND_INDEX.md"]:
    s = f.read_text()
    links = re.findall(r"\]\(([^)#]+)(?:#[^)]*)?\)", s)
    missing = []
    for link in links:
        if link.startswith(("http", "/", "#", "mailto:")):
            continue
        target = (f.parent / link).resolve()
        if not target.exists():
            missing.append(link)
    check(not missing, f"local links resolve in {f.name} (missing: {missing[:5]})")

# 12. D15 gate answers
gate = d15[d15.find("## 15.6 Final quality gate"):d15.find("## 15.7")]
gate_rows = re.findall(r"^\| (\d{1,2}) \|.*?\| \*\*(YES[^|]*)\*\* \|", gate, flags=re.M)
check(len(gate_rows) == 22, f"D15 has 22 answered gate rows (found {len(gate_rows)})")
check([int(n) for n, _ in gate_rows] == list(range(1, 23)), "D15 gate rows numbered 1-22")

# 13. Handoff completeness
for token in ["D01", "D02", "D03", "D04", "D05", "D06", "D07", "D08", "D09", "D10", "D11", "D12", "D13", "D14", "D15"]:
    check(token in d16, f"handoff references {token}")
check("Phase 2" in d16 and "not authorized" in d16.lower(), "handoff states Phase 2 is not authorized")
check("not verified" in d16.lower(), "handoff lists unverified items")

# 14. Recommendation discipline
check("recommended baseline" in read(ROOT / "01_D01_Product_Vision_and_Scope.md"), "D01 qualifies Kotlin/Compose as recommended")
check("UNDECIDED" in read(ROOT / "13_D13_Unresolved_Decisions_Register.md"), "D13 keeps UNDECIDED status")
check("not approved" in d15.lower(), "D15 says recommendations are not approved")

print("\nRESULT:", "PASS" if not fails else f"FAIL ({len(fails)} failures)")
if fails:
    print("\n".join(f"- {x}" for x in fails))
    sys.exit(1)
