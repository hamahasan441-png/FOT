#!/usr/bin/env python3
"""Check independently captured e6deb83 contracts and successful Gradle XML cases. No update mode."""
import collections
import hashlib
import json
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
FIXTURES = ROOT / "core/p23/src/test/resources/preserve-v1"
# Updating a fixture must be a separate, explicitly reviewed compatibility decision.
PINNED = {
    "capabilities": "43e53acd5ee8333b51b0b6876ef3e719c193b2e6226c758f75d8543a67ed7e60",
    "dna": "38287f284ca911e052cd22a7a2a4d0c531e248c7a1e02b15ce4844112b01a76c",
    "master_ai_chat": "9d206b292deff113e273c1f3586268fdf4a12ba947c1ac0c4b6bfc5289140193",
    "memory": "6b9b9e3e3d28ca566d96a53770229c78f59533923ebd49233df30dcda5ecc67f",
    "mission": "285a79119aa6a2041c7bd964eefaccc389b6cc9328ab1cd6c385da81f78bf57a",
    "settings": "4c6bd66e7d231ff6d14120c01a172f8758b36727fa40b8dd1677033ddc2516cb",
    "task": "857549a6c198e60b453e6af008faea2610d4b0528115dacd98922e100b4021c2",
    "template": "38d4854589d1339ff1a91e8e3fe25e3f81c8be3956f0246b4e44e522b69f1127",
    "tests": "39545ec80342affdf71d8df43b62e4a18bb5a43590f077f25bb1cabf8adfa308",
}


def check(root=ROOT, fixtures=FIXTURES):
    errors = []
    for name, expected in PINNED.items():
        path = fixtures / (name + ".json")
        if not path.is_file() or hashlib.sha256(path.read_bytes()).hexdigest() != expected:
            errors.append(f"Missing or changed compatibility fixture {name}")
    if errors:
        return errors
    inventory = json.loads((fixtures / "tests.json").read_text())
    passed = collections.defaultdict(set)
    totals = collections.Counter()
    for path in sorted(root.glob("**/build/test-results/*/TEST-*.xml")):
        suite = ET.parse(path).getroot()
        module = str(path.relative_to(root)).split("/build/")[0] + ":" + path.parent.name
        for test in suite.iter("testcase"):
            if any(test.find(k) is not None for k in ("skipped", "failure", "error")):
                continue
            passed[suite.attrib["name"]].add(test.attrib["name"])
            totals[module] += 1
    for module, minimum in inventory["passing"].items():
        if totals[module] < minimum:
            errors.append(f"{module} passed {totals[module]}, baseline {minimum}")
    for name, methods in inventory["methods"].items():
        for missing in sorted(set(methods) - passed[name]):
            errors.append(f"Removed, not executed or failing method {name}.{missing}")
    for name, count in {
        "com.fot.core.p23.MasterAiPreservationTest": 4,
        "com.fot.core.p23.qx.mission.levels.LevelMissionTest": 8,
        "com.fot.core.p23.qx.mission.MissionExposureTest": 6,
        "com.fot.core.p23.marketdata.news.EconomicCalendarTest": 5,
        "com.fot.core.p23.quant.factor.SparseEquationTest": 3,
        "com.fot.core.p23.omega.SignalIntegrityTest": 6,
        "com.fot.core.p23.qx.mission.levels.LevelRulesTest": 5,
        "com.fot.core.p23.qx.mission.levels.LevelReplayTest": 4,
    }.items():
        if len(passed[name]) < count:
            errors.append(f"{name} requires {count} or more successful checks")
    if "soraniLevelStudyNeedsAnOwnerAndKeepsTheSameIdAfterRestart" not in passed["com.fot.app.MasterAiChatTest"]:
        errors.append("The approved Sorani research path was not exercised")
    for name, method in {
        "com.fot.app.OmegaLabUiTest": "levelStudyKeepsTheOrdinaryChartAndReplaysOnlyVerifiedOuterRecords",
        "com.fot.core.p23.marketdata.DatasetFileImporterTest": "compressedM1AndM5AgreeAndOrdersUseTheFirstEligibleTick",
        "com.fot.core.p23.qx.mission.levels.LevelMissionTest": "pauseBetweenSelectionAndEvaluationResumesOnlyTheFrozenDecision",
    }.items():
        if method not in passed[name]:
            errors.append(f"Missing integration result {name}.{method}")
    return errors


if __name__ == "__main__":
    problems = check()
    if problems:
        print("\n".join(problems), file=sys.stderr)
        raise SystemExit(1)
    print("e6deb83 preservation checks passed, including 319 inherited cases and the new owner path")
