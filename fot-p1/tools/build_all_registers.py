#!/usr/bin/env python3
"""Validate all FOT P1 register datasets and render CSV + Markdown appendices."""
import csv, json, re, sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REG = ROOT / "registers"

def load(name):
    return json.loads((REG / name).read_text(encoding="utf-8"))

def write_csv(path, rows, cols):
    with path.open("w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=cols, extrasaction="ignore")
        w.writeheader()
        for r in rows: w.writerow(r)

def md_table(headers, rows):
    out = ["| " + " | ".join(headers) + " |", "|" + "|".join(["---"] * len(headers)) + "|"]
    for r in rows:
        out.append("| " + " | ".join(str(x).replace("|", "\\|").replace("\n", " ") for x in r) + " |")
    return "\n".join(out)

reqs = load("requirements.json")
tests = load("test_scenarios.json")
decs = load("decision_register.json")
screens = load("screens.json")
charts = load("chart_capabilities.json")
ents = load("entities.json")
ints = load("integration_inventory.json")

assert len(tests) == 26, len(tests)
assert len(decs) == 20, len(decs)
assert len(screens) == 25, len(screens)
assert len(charts) == 36, len(charts)
assert len(ents) == 32, len(ents)

# IDs / required keys
test_ids = {t["id"] for t in tests}
int_ids = {i["id"] for i in ints}
chart_ids = {c["id"] for c in charts}
screen_ids = {s["id"] for s in screens}
dec_ids = {d["id"] for d in decs}
assert test_ids == {f"AT-{n:02d}" for n in range(1, 27)}
assert screen_ids == {f"SCR-{n:02d}" for n in range(1, 26)}
assert chart_ids == {f"CHT-{n:03d}" for n in range(1, 37)}
assert dec_ids == {f"D13-{n:02d}" for n in range(1, 21)}
assert len(int_ids) == len(ints), "duplicate integration id"
assert len(ents) == len({e["name"] for e in ents}), "duplicate entity"

int_fields = ["id","name","category","purpose","provider","capability","protocol","data_received","data_sent","auth","permissions","rate_limits","cost_model","licensing","android","backend","failure_behavior","fallback","security_risks","testing","acceptance"]
for i in ints:
    missing = [f for f in int_fields if not str(i.get(f, "")).strip()]
    if missing: raise AssertionError(f"{i.get('id')} missing {missing}")

# Check requirement refs to tests and exact integration IDs
unknown_tests, unknown_ints, unknown_dec = [], [], []
for r in reqs:
    for tok in re.split(r"[;,\s]+", r["test_refs"]):
        if ".." in tok or "*" in tok: continue
        if tok.startswith("AT-") and tok not in test_ids: unknown_tests.append((r["id"], tok))
    for tok in re.split(r"[;,\s]+", r["integrations"]):
        if ".." in tok or "*" in tok: continue
        if tok.startswith("INT-") and tok not in int_ids: unknown_ints.append((r["id"], tok))
    for tok in re.findall(r"D13-\d+", r["design_refs"]):
        if tok not in dec_ids: unknown_dec.append((r["id"], tok))
if unknown_tests or unknown_ints or unknown_dec:
    raise AssertionError({"unknown_tests": unknown_tests[:10], "unknown_ints": unknown_ints[:10], "unknown_dec": unknown_dec[:10]})

# CSV exports
write_csv(REG/"test_scenarios.csv", tests, ["id","name","requirements","preconditions","input","expected","failure_behavior","evidence","pass_fail"])
write_csv(REG/"decision_register.csv", decs, ["id","title","status","why","options","pros","cons","dependencies","cost","recommendation","must_confirm"])
write_csv(REG/"screens.csv", screens, ["id","name","purpose","layout","components","navigation","empty","loading","error","offline","warning","accessibility"])
write_csv(REG/"chart_capabilities.csv", charts, ["id","group","name","purpose","data","ui","processing","dependencies","persistence","failure","acceptance"])
write_csv(REG/"entities.csv", ents, ["name","purpose","pk","fields","relationships","indexing","retention","immutability","versioning"])
write_csv(REG/"integration_inventory.csv", ints, int_fields)

# Markdown appendices
def build_md():
    out = []
    # Test scenarios
    out.append("# Appendix — Mandatory Acceptance Scenarios (AT-01 to AT-26)\n")
    for t in tests:
        out.append(f"## {t['id']} — {t['name']}\n")
        out.append(f"**Traces to:** {t['requirements']}\n")
        for k, label in [("preconditions","Preconditions"),("input","Test input"),("expected","Expected behavior"),("failure_behavior","Failure behavior"),("evidence","Evidence to collect"),("pass_fail","Pass/fail criteria")]:
            out.append(f"- **{label}:** {t[k]}")
        out.append("")
    (REG/"test_scenarios.md").write_text("\n".join(out), encoding="utf-8")

    out = ["# Appendix — Unresolved Decision Register (D13-01 to D13-20)\n", "> Status: all items are **UNDECIDED**. Recommendations are proposals, not approvals.\n"]
    for d in decs:
        out.append(f"## {d['id']} — {d['title']} ({d['status']})\n")
        for k, label in [("why","Why it matters"),("options","Options"),("pros","Advantages"),("cons","Disadvantages"),("dependencies","Technical dependencies"),("cost","Cost implications"),("recommendation","Recommended option (not approved)"),("must_confirm","What the user must confirm")]:
            out.append(f"- **{label}:** {d[k]}")
        out.append("")
    (REG/"decision_register.md").write_text("\n".join(out), encoding="utf-8")

    out = ["# Appendix — Screen Specifications (SCR-01 to SCR-25)\n"]
    for s in screens:
        out.append(f"## {s['id']} — {s['name']}\n")
        for k, label in [("purpose","Purpose"),("layout","Layout"),("components","Primary components"),("navigation","Navigation"),("empty","Empty state"),("loading","Loading state"),("error","Error state"),("offline","Offline state"),("warning","Warning state"),("accessibility","Accessibility behavior")]:
            val = ", ".join(s[k]) if isinstance(s[k], list) else s[k]
            out.append(f"- **{label}:** {val}")
        out.append("")
    (REG/"screens.md").write_text("\n".join(out), encoding="utf-8")

    out = ["# Appendix — Institutional Chart Capability Register (36 items)\n"]
    for c in charts:
        out.append(f"## {c['id']} — {c['name']} ({c['group']})\n")
        for k, label in [("purpose","Purpose"),("data","Data requirements"),("ui","UI representation"),("processing","Processing responsibility"),("dependencies","Dependencies"),("persistence","Persistence requirements"),("failure","Failure behavior"),("acceptance","Acceptance criteria")]:
            out.append(f"- **{label}:** {c[k]}")
        out.append("")
    (REG/"chart_capabilities.md").write_text("\n".join(out), encoding="utf-8")

    out = ["# Appendix — Entity Catalogue (32 required entities)\n"]
    for e in ents:
        out.append(f"## {e['name']}\n")
        for k, label in [("purpose","Purpose"),("pk","Primary key"),("fields","Important fields"),("relationships","Relationships"),("indexing","Indexing considerations"),("retention","Retention"),("immutability","Immutability requirements"),("versioning","Versioning")]:
            out.append(f"- **{label}:** {e[k]}")
        out.append("")
    (REG/"entities.md").write_text("\n".join(out), encoding="utf-8")

    out = ["# Appendix — Integration Inventory (20 fields per integration)\n"]
    for i in ints:
        out.append(f"## {i['id']} — {i['name']} ({i['category']})\n")
        labels = [("purpose","Purpose"),("provider","External provider or library"),("capability","Required capability"),("protocol","API or protocol"),("data_received","Data received"),("data_sent","Data sent"),("auth","Authentication method"),("permissions","Permissions"),("rate_limits","Rate limits"),("cost_model","Cost model"),("licensing","Licensing restrictions"),("android","Android compatibility"),("backend","Backend requirements"),("failure_behavior","Failure behavior"),("fallback","Fallback"),("security_risks","Security risks"),("testing","Testing approach"),("acceptance","Acceptance criteria")]
        for k, label in labels:
            out.append(f"- **{label}:** {i[k]}")
        out.append("")
    (REG/"integration_inventory.md").write_text("\n".join(out), encoding="utf-8")

build_md()
print("OK:", {"requirements": len(reqs), "tests": len(tests), "decisions": len(decs), "screens": len(screens), "chart_caps": len(charts), "entities": len(ents), "integrations": len(ints)})
print("Categories:", dict(Counter(i["category"] for i in ints)))
