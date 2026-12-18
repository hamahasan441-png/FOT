#!/usr/bin/env python3
"""V5 G02 performance report generator (schema v1, report-only budgets).

Reads Macrobenchmark output JSON (`*benchmarkData*.json`) produced by the `:benchmark` module
and writes `perf_report.json` and `perf_report.md` with environment information, every metric and
report-only budget checks read from `tools/v5/perf_budgets.json`.

No device attached / no Macrobenchmark output -> writes a NOT RUN report and exits 0 (not a
failure). Budget misses are reported, never enforced (exit code stays 0). Emulator results are
always labelled EMULATOR — NOT ACCEPTANCE.
"""

from __future__ import annotations

import argparse
import json
import math
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_BUDGETS = REPO_ROOT / "tools" / "v5" / "perf_budgets.json"
DEFAULT_OUT_DIR = REPO_ROOT / "benchmark" / "build" / "reports" / "perf"
SEARCH_ROOTS = [
    REPO_ROOT / "benchmark" / "build" / "outputs",
]

JOURNEY_BY_TEST = {
    "coldStart": "cold_start",
    "warmStart": "warm_start",
    "terminalPanZoom100Gestures": "terminal_pan_zoom",
    "workspaceSwitch": "workspace_switch",
    "backtestLabRunToResult": "backtest_lab_run",
}

STAT_KEYS = ("p50", "p90", "p95", "p99")


def percentile(values: list[float], p: float) -> float | None:
    if not values:
        return None
    ordered = sorted(values)
    if len(ordered) == 1:
        return round(float(ordered[0]), 4)
    position = (len(ordered) - 1) * p / 100.0
    lower = int(math.floor(position))
    upper = int(math.ceil(position))
    if lower == upper:
        return round(float(ordered[lower]), 4)
    value = ordered[lower] + (ordered[upper] - ordered[lower]) * (position - lower)
    return round(float(value), 4)


def unit_for(metric: str) -> str:
    if metric.endswith("Ms") or metric.endswith("_ms"):
        return "ms"
    if metric == "allocated_bytes":
        return "bytes"
    if metric == "allocation_count":
        return "objects"
    return "unitless"


def flatten_numbers(value) -> list[float]:
    numbers: list[float] = []
    if isinstance(value, (int, float)) and not isinstance(value, bool):
        numbers.append(float(value))
    elif isinstance(value, list):
        for item in value:
            numbers.extend(flatten_numbers(item))
    elif isinstance(value, dict):
        for item in value.values():
            numbers.extend(flatten_numbers(item))
    return numbers


def journey_for(test_name: str) -> str:
    base = test_name.split("[", 1)[0]
    if base in JOURNEY_BY_TEST:
        return JOURNEY_BY_TEST[base]
    for key, journey in JOURNEY_BY_TEST.items():
        if base.startswith(key):
            return journey
    return base


def is_emulator(build: dict) -> bool:
    haystack = " ".join(
        str(build.get(key) or "")
        for key in ("fingerprint", "device", "model", "brand", "id")
    ).lower()
    markers = ("emu", "generic", "sdk_", "sdk_gphone", "ranchu", "goldfish")
    return any(marker in haystack for marker in markers)


def find_benchmark_files(search_dir: Path | None) -> list[Path]:
    roots = [search_dir] if search_dir else SEARCH_ROOTS
    found: list[Path] = []
    for root in roots:
        if not root.exists():
            continue
        for path in root.rglob("*.json"):
            name = path.name.lower()
            if "benchmarkdata" in name or "benchmark-data" in name:
                if "perf_report" not in name:
                    found.append(path)
    return sorted(found)


def load_benchmark_payloads(files: list[Path]) -> list[dict]:
    payloads: list[dict] = []
    for path in files:
        data = json.loads(path.read_text(encoding="utf-8"))
        if isinstance(data, list):
            for entry in data:
                if isinstance(entry, dict):
                    payloads.append(entry)
        elif isinstance(data, dict):
            payloads.append(data)
    return payloads


def extract_rows(payloads: list[dict]) -> tuple[dict, list[dict], list[str]]:
    environment: dict = {}
    rows: list[dict] = []
    notes: list[str] = []
    for payload in payloads:
        context = payload.get("context") or {}
        build = context.get("build") or {}
        version = build.get("version") or {}
        if not environment:
            emulator = is_emulator(build)
            environment = {
                "type": "Android",
                "label": "EMULATOR — NOT ACCEPTANCE" if emulator else "PHYSICAL DEVICE — INFORMATIONAL (Q02 ACCEPTANCE PENDING)",
                "emulator": emulator,
                "deviceModel": build.get("model"),
                "device": build.get("device"),
                "brand": build.get("brand"),
                "buildId": build.get("id"),
                "buildType": "benchmark",
                "osBuildType": build.get("type"),
                "fingerprint": build.get("fingerprint"),
                "apiLevel": version.get("sdk"),
                "osCodename": version.get("codename"),
                "compilationMode": context.get("compilationMode"),
                "cpuCoreCount": context.get("cpuCoreCount"),
                "memTotalBytes": context.get("memTotalBytes"),
            }
        benchmarks = payload.get("benchmarks")
        if not isinstance(benchmarks, list):
            continue
        for test in benchmarks:
            if not isinstance(test, dict):
                continue
            test_name = str(test.get("name") or test.get("className") or "unknown")
            journey = journey_for(test_name)
            repeat_iterations = test.get("repeatIterations")
            sampled = test.get("sampledMetrics") or {}
            if isinstance(sampled, dict):
                for metric, result in sampled.items():
                    if not isinstance(result, dict):
                        continue
                    values = flatten_numbers(result.get("runs"))
                    counts = values
                    lowered = {str(key).lower(): value for key, value in result.items()}
                    p50 = lowered.get("p50")
                    p90 = lowered.get("p90")
                    p95 = lowered.get("p95")
                    p99 = lowered.get("p99")
                    if p50 is None and counts:
                        p50 = percentile(counts, 50.0)
                    if p90 is None and counts:
                        p90 = percentile(counts, 90.0)
                    if p95 is None and counts:
                        p95 = percentile(counts, 95.0)
                    if p99 is None and counts:
                        p99 = percentile(counts, 99.0)
                    samples = len(counts) if counts else (repeat_iterations if isinstance(repeat_iterations, int) else 0)
                    rows.append(
                        {
                            "journey": journey,
                            "metric": metric,
                            "unit": unit_for(metric),
                            "p50": p50,
                            "p90": p90,
                            "p95": p95,
                            "p99": p99,
                            "samples": samples,
                        }
                    )
            single = test.get("metrics") or {}
            if isinstance(single, dict):
                for metric, result in single.items():
                    if not isinstance(result, dict):
                        continue
                    values = flatten_numbers(result.get("runs"))
                    median = result.get("median")
                    p50 = percentile(values, 50.0) if values else median
                    p90 = percentile(values, 90.0) if values else None
                    p95 = percentile(values, 95.0) if values else None
                    p99 = percentile(values, 99.0) if values else None
                    samples = len(values) if values else (repeat_iterations if isinstance(repeat_iterations, int) else 0)
                    rows.append(
                        {
                            "journey": journey,
                            "metric": metric,
                            "unit": unit_for(metric),
                            "p50": p50,
                            "p90": p90,
                            "p95": p95,
                            "p99": p99,
                            "samples": samples,
                        }
                    )
    if not environment and payloads:
        notes.append("Benchmark payloads had no environment context.")
    return environment, rows, notes


def evaluate_budgets(budgets_doc: dict, rows: list[dict], device_class: str) -> tuple[dict, list[str]]:
    notes: list[str] = []
    classes = budgets_doc.get("deviceClasses") or []
    if device_class not in classes and classes:
        notes.append(f"Unknown device class '{device_class}'; using '{classes[0]}' for report-only reference.")
        device_class = classes[0]
    checks: list[dict] = []
    for scenario in budgets_doc.get("scenarios") or []:
        journey = scenario.get("journey")
        for budget in scenario.get("budgets") or []:
            metric = budget.get("metric")
            stat = str(budget.get("stat") or "P50").lower()
            max_by_class = budget.get("max")
            threshold = None
            if isinstance(max_by_class, dict):
                threshold = max_by_class.get(device_class)
            metric_key = str(metric).lower()
            if journey == "*":
                candidates = [r for r in rows if str(r.get("metric") or "").lower() == metric_key]
            else:
                candidates = [
                    r
                    for r in rows
                    if r.get("journey") == journey and str(r.get("metric") or "").lower() == metric_key
                ]
            observed = None
            if candidates:
                candidate = candidates[0]
                if stat in STAT_KEYS:
                    observed = candidate.get(stat)
                else:
                    observed = candidate.get(stat, candidate.get("p50"))
            if threshold is None:
                status = "REPORT ONLY (no threshold)"
            elif observed is None:
                status = "NOT MEASURED"
            elif float(observed) <= float(threshold):
                status = "WITHIN"
            else:
                status = "EXCEEDED"
            checks.append(
                {
                    "scenario": scenario.get("id"),
                    "journey": journey,
                    "metric": metric,
                    "stat": budget.get("stat"),
                    "unit": budget.get("unit"),
                    "observed": observed,
                    "threshold": threshold,
                    "deviceClass": device_class,
                    "status": status,
                    "enforced": False,
                    "note": budget.get("note"),
                }
            )
    return {
        "source": budgets_doc.get("source"),
        "mode": "report-only",
        "deviceClass": device_class,
        "checks": checks,
    }, notes


def write_not_run(out_dir: Path, budgets_file: Path, reason: str) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    budgets_doc = {}
    if budgets_file.exists():
        budgets_doc = json.loads(budgets_file.read_text(encoding="utf-8"))
    checks = []
    for scenario in budgets_doc.get("scenarios") or []:
        for budget in scenario.get("budgets") or []:
            checks.append(
                {
                    "scenario": scenario.get("id"),
                    "journey": scenario.get("journey"),
                    "metric": budget.get("metric"),
                    "stat": budget.get("stat"),
                    "unit": budget.get("unit"),
                    "observed": None,
                    "threshold": None,
                    "deviceClass": None,
                    "status": "NOT RUN",
                    "enforced": False,
                    "note": budget.get("note"),
                }
            )
    report = {
        "schemaVersion": 1,
        "status": "NOT RUN",
        "environment": None,
        "results": [],
        "budgets": {
            "source": budgets_doc.get("source", "fot-v5/10_QA_FRAMEWORK.md §4"),
            "mode": "report-only",
            "deviceClass": None,
            "checks": checks,
        },
        "notes": [reason, "NOT RUN is not a failure; run the Gradle Managed Device benchmark on a machine with an emulator/device to produce metrics."],
    }
    (out_dir / "perf_report.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    markdown = [
        "# FOT G02 Performance Report — NOT RUN",
        "",
        f"- **Reason:** {reason}",
        "- **Budgets:** report-only; no device metrics available.",
        "",
        "NOT RUN is not a failure. Start the JVM micro-benchmark with `./gradlew :core:p23:chartLayerBenchmark`; "
        "the device/emulator smoke run needs a device or the G02 Gradle Managed Device.",
        "",
    ]
    (out_dir / "perf_report.md").write_text("\n".join(markdown), encoding="utf-8")
    print(f"FOT G02 performance report: NOT RUN ({reason})")
    print(f"wrote {out_dir / 'perf_report.json'}")
    print(f"wrote {out_dir / 'perf_report.md'}")


def main() -> int:
    parser = argparse.ArgumentParser(description="V5 G02 Macrobenchmark report generator (schema v1, report-only budgets)")
    parser.add_argument("--benchmark-dir", type=Path, default=None, help="Directory containing Macrobenchmark output JSON files")
    parser.add_argument("--budgets", type=Path, default=DEFAULT_BUDGETS, help="Performance budget file")
    parser.add_argument("--out-dir", type=Path, default=DEFAULT_OUT_DIR, help="Directory for perf_report.json and perf_report.md")
    parser.add_argument("--build-type", default="benchmark", help="App build type used for the benchmark run")
    parser.add_argument("--device-class", default="mid-range phone", help="Budget column to use for report-only comparison")
    args = parser.parse_args()

    files = find_benchmark_files(args.benchmark_dir)
    if not files:
        write_not_run(args.out_dir, args.budgets, "no Macrobenchmark output found (no device/emulator attached or smoke run not executed)")
        return 0

    payloads = load_benchmark_payloads(files)
    environment, rows, notes = extract_rows(payloads)
    if not rows:
        write_not_run(args.out_dir, args.budgets, f"found {len(files)} Macrobenchmark file(s) but no benchmark metrics")
        return 0
    environment["buildType"] = args.build_type
    budgets_doc = json.loads(args.budgets.read_text(encoding="utf-8")) if args.budgets.exists() else {}
    budget_result, budget_notes = evaluate_budgets(budgets_doc, rows, args.device_class)
    notes.extend(budget_notes)
    notes.append("Report-only: budget misses are reported and never fail the build.")
    notes.append(f"Source files: {', '.join(str(p.relative_to(REPO_ROOT)) if p.is_relative_to(REPO_ROOT) else str(p) for p in files)}")

    report = {
        "schemaVersion": 1,
        "status": "RAN",
        "environment": environment,
        "results": rows,
        "budgets": budget_result,
        "notes": notes,
    }
    args.out_dir.mkdir(parents=True, exist_ok=True)
    json_path = args.out_dir / "perf_report.json"
    markdown_path = args.out_dir / "perf_report.md"
    json_path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")

    label = environment.get("label") or "NOT ACCEPTANCE"
    lines = [
        f"# FOT G02 Performance Report — {label}",
        "",
        "## Environment",
        "",
        "| Field | Value |",
        "|---|---|",
    ]
    for key in ("type", "label", "deviceModel", "device", "apiLevel", "buildType", "osBuildType", "emulator", "compilationMode", "cpuCoreCount", "memTotalBytes", "fingerprint"):
        value = environment.get(key)
        lines.append(f"| {key} | {value if value is not None else '—'} |")
    lines.extend(
        [
            "",
            "## Results (schema v1)",
            "",
            "| Journey | Metric | Unit | P50 | P90 | P95 | P99 | Samples |",
            "|---|---|---|---:|---:|---:|---:|---:|",
        ]
    )
    for row in rows:
        lines.append(
            "| {journey} | {metric} | {unit} | {p50} | {p90} | {p95} | {p99} | {samples} |".format(
                journey=row["journey"],
                metric=row["metric"],
                unit=row["unit"],
                p50="—" if row["p50"] is None else row["p50"],
                p90="—" if row["p90"] is None else row["p90"],
                p95="—" if row["p95"] is None else row["p95"],
                p99="—" if row["p99"] is None else row["p99"],
                samples=row["samples"],
            )
        )
    lines.extend(
        [
            "",
            f"## Budgets (report-only; reference device class: {budget_result['deviceClass']})",
            "",
            "| Scenario | Journey | Metric | Stat | Observed | Threshold | Status |",
            "|---|---|---|---|---:|---:|---|",
        ]
    )
    for check in budget_result["checks"]:
        lines.append(
            "| {scenario} | {journey} | {metric} | {stat} | {observed} | {threshold} | {status} |".format(
                scenario=check["scenario"],
                journey=check["journey"],
                metric=check["metric"],
                stat=check["stat"],
                observed="—" if check["observed"] is None else check["observed"],
                threshold="—" if check["threshold"] is None else check["threshold"],
                status=check["status"],
            )
        )
    lines.extend(["", "## Notes", ""])
    lines.extend(f"- {note}" for note in notes)
    lines.append("")
    markdown_path.write_text("\n".join(lines), encoding="utf-8")

    print(f"FOT G02 performance report: RAN — {label}")
    print(f"results={len(rows)} files={len(files)}")
    print(f"wrote {json_path}")
    print(f"wrote {markdown_path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
