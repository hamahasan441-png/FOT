#!/usr/bin/env python3
"""Phase 01 inventory generator for the FOT QX integration work.

Reads `git ls-files` from the repository root and writes a machine-readable inventory
(path, language, module, classification, declarations, caller files, test references,
line count, sha256). It is read-only and never edits the tree.

Usage: python3 tools/qx/integration_inventory.py [--out PATH] [--sha SHA]
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]

DECL_RE = re.compile(
    r"^\s*(?:(?:public|private|internal|protected|open|abstract|sealed|data|value|inline|expect|actual|suspend|operator|infix|tailrec|external|const|lateinit|override|annotation|fun)\s+)*"
    r"(class|object|interface|enum\s+class|fun|val|var|typealias)\s+([A-Za-z_][A-Za-z0-9_]*)",
    re.MULTILINE,
)

SOURCE_EXT = {".kt", ".kts", ".java", ".py", ".go", ".js", ".ts", ".sh", ".c", ".cpp", ".h"}
CONFIG_EXT = {".gradle", ".kts", ".toml", ".properties", ".xml", ".yml", ".yaml", ".pro", ".cfg", ".ini", ".editorconfig"}
DOC_EXT = {".md", ".txt", ".rst", ".adoc"}
DATA_EXT = {".json", ".csv", ".jsonl", ".parquet", ".db", ".sqlite"}
BINARY_EXT = {".png", ".jpg", ".jpeg", ".webp", ".gif", ".ico", ".apk", ".aab", ".jar", ".zip", ".so", ".dex", ".woff", ".woff2", ".ttf", ".pdf", ".bin", ".pyc"}

# Phase 03 targets named by the integration prompt. Used only to attach known gaps.
KNOWN_GAPS = {
    "core/p23/src/main/kotlin/com/fot/core/p23/quant/BigTradeEngine.kt": [
        "Phase 03 repair: duplicate provider sequence with a different trade ID was still analysed (return@let did not skip the outer loop). Fixed with regression tests in FoundationRepairTest."
    ],
    "core/p23/src/main/kotlin/com/fot/core/p23/quant/FootprintEngine.kt": [
        "Phase 03 repair: isTrueFootprint was !approximationUsed, so empty, synthetic, inferred-side and unknown-side results claimed a true footprint. Fixed with trueFootprint/trueFootprintReason and regression tests."
    ],
    "core/marketdata/src/main/kotlin/com/fot/core/marketdata/FileCandleStore.kt": [
        "Phase 03 repair: persist deleted the target before rename and rewrote a non-atomic fallback; query(limit) copied the whole series. Fixed with atomic replace, crash recovery, bounded tail query and tests in FileCandleStoreHardeningTest."
    ],
    "core/p23/src/main/kotlin/com/fot/core/p23/marketdata/catalog/CsvDatasetImporter.kt": [
        "Phase 03 repair: quality validation built a full List<Candle> and conflict detection boxed/sorted all row indices. Replaced by CandleReader validation and a primitive index merge sort; tests in FoundationRepairTest and DatasetCatalogTest."
    ],
    "core/p23/src/main/kotlin/com/fot/core/p23/marketdata/catalog/DatasetCatalog.kt": [
        "Phase 03 repair: range reads re-parsed out-of-range rows into candles. FileDatasetCatalog.candles now skips out-of-range rows after the timestamp; tested in PointInTimeCatalogTest."
    ],
    "core/autonomous/src/main/kotlin/com/fot/core/autonomous/execution/DatasetSource.kt": [
        "Phase 03 repair: ranged catalog requests loaded and materialised the full series before windowing. Added CatalogRangeProvider capability; tested in DatasetRangeResolveTest and PointInTimeCatalogTest."
    ],
    "core/p23/src/main/kotlin/com/fot/core/p23/marketdata/catalog/DatasetAdapters.kt": [
        "Phase 03 repair: CatalogSeriesProvider now implements CatalogRangeProvider so ranged resolution reads only the window."
    ],
    "core/p23/src/main/kotlin/com/fot/core/p23/marketdata/DataQualityEngine.kt": [
        "Phase 03 repair: DataQualityValidator validates through CandleReader (allocation-free) with the List<Candle> overload kept."
    ],
    "core/p23/src/main/kotlin/com/fot/core/p23/marketdata/catalog/RecordTable.kt": [
        "Phase 03 repair: added allocation-free candleReader() and sameValues() for quality validation and duplicate conflict detection."
    ],
}

SCOPE_NOTES = {
    "core/p23/src/main/kotlin/com/fot/core/p23/qx": "QX runtime (Master AI, direct provider, budget ledger, research bridge)",
    "core/p23/src/main/kotlin/com/fot/core/p23/marketdata": "Market data evidence, quality and dataset catalog",
    "core/p23/src/main/kotlin/com/fot/core/p23/quant": "Institutional quant engines (footprint, big trade, order flow, DOM, profiles, backtester)",
    "core/p23/src/main/kotlin/com/fot/core/p23/research": "Research contracts and run manifests",
    "core/p23/src/main/kotlin/com/fot/core/p23/v4": "V4 research protocol, experiments, dossiers",
    "core/autonomous": "Autonomous research loop, dataset resolution, backtest lab, walk-forward",
    "core/marketdata": "Candle repository and market data foundation",
    "core/strategy": "Strategy DSL and catalog",
    "core/charts": "Chart engines and overlays",
    "core/database": "Room persistence",
    "core/security": "Keystore-backed secrets",
    "core/network": "HTTP transport",
    "app": "Android application shell and navigation",
    "feature": "Compose feature surfaces",
    "services": "Non-Android research/ingest services (not runtime dependencies of the APK)",
    "tools": "Repository verification and evidence scripts",
}


def git(*args: str) -> str:
    return subprocess.run(["git", *args], cwd=ROOT, check=True, capture_output=True, text=True).stdout


def module_of(path: str) -> str:
    parts = path.split("/")
    if len(parts) >= 2 and parts[0] in {"core", "feature", "services", "spike"}:
        return "/".join(parts[:2])
    if parts[0].startswith("fot-"):
        return parts[0]
    return parts[0]


def classify(path: str) -> str:
    ext = Path(path).suffix.lower()
    name = Path(path).name.lower()
    if ext in BINARY_EXT or "/visual/" in f"/{path}" or "device_evidence" in path:
        return "generated_or_binary_asset"
    if "/src/test/" in path or "/src/androidTest/" in path or Path(path).name.startswith("test_"):
        return "test"
    if ext in DOC_EXT:
        return "documentation"
    if ext in DATA_EXT:
        return "data_or_fixture"
    if ext in CONFIG_EXT or name in {"gradlew", "gradlew.bat"}:
        return "config_or_build"
    if ext in SOURCE_EXT:
        return "source"
    return "other"


def scope_of(path: str) -> str:
    for prefix, note in SCOPE_NOTES.items():
        if path.startswith(prefix):
            return note
    return "repository artefact"


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default="fot-qx/integration/PHASE01_INVENTORY.json")
    ap.add_argument("--sha", default=None)
    args = ap.parse_args()

    sha = args.sha or git("rev-parse", "HEAD").strip()
    tracked = [p for p in git("ls-files").splitlines() if p.strip()]
    texts: dict[str, str] = {}
    for p in tracked:
        f = ROOT / p
        try:
            if f.stat().st_size <= 2_000_000:
                texts[p] = f.read_text(encoding="utf-8")
        except (UnicodeDecodeError, OSError):
            continue

    kt_files = [p for p in tracked if p.endswith(".kt")]

    # First pass: declarations per Kotlin file.
    declarations: dict[str, list[dict]] = {}
    symbol_index: dict[str, list[str]] = {}
    for p in kt_files:
        text = texts.get(p, "")
        decls = []
        for m in DECL_RE.finditer(text):
            kind = " ".join(m.group(1).split())
            name = m.group(2)
            line = text.count("\n", 0, m.start()) + 1
            decls.append({"name": name, "kind": kind, "line": line})
            symbol_index.setdefault(name, [])
            if p not in symbol_index[name]:
                symbol_index[name].append(p)
        declarations[p] = decls

    test_files = [p for p in kt_files if classify(p) == "test"]
    files_out = []
    kind_counter: Counter[str] = Counter()
    module_counter: Counter[str] = Counter()
    for p in tracked:
        f = ROOT / p
        kind = classify(p)
        kind_counter[kind] += 1
        mod = module_of(p)
        module_counter[mod] += 1
        entry = {
            "path": p,
            "module": mod,
            "classification": kind,
            "scope": scope_of(p),
            "bytes": f.stat().st_size if f.exists() else None,
            "lines": texts[p].count("\n") + 1 if p in texts else None,
            "sha256": hashlib.sha256(f.read_bytes()).hexdigest() if f.exists() and kind != "generated_or_binary_asset" else None,
        }
        if p in declarations:
            decls = declarations[p]
            entry["declarations"] = decls
            entry["symbol_count"] = len(decls)
            callers: dict[str, list[str]] = {}
            tests: dict[str, list[str]] = {}
            for d in decls:
                if d["name"].startswith("_") or len(d["name"]) < 4:
                    continue
                refs = [other for other in symbol_index.get(d["name"], []) if other != p]
                if refs:
                    callers[d["name"]] = refs[:50]
                trefs = [t for t in test_files if d["name"] in texts.get(t, "")]
                if trefs:
                    tests[d["name"]] = trefs[:25]
            entry["caller_files"] = callers
            entry["test_references"] = tests
            entry["has_test_reference"] = bool(tests)
            entry["maturity"] = "unknown_unverified"
            gaps = KNOWN_GAPS.get(p)
            if gaps:
                entry["gaps"] = gaps
                entry["maturity"] = "repaired_with_unit_tests_jvm"
        elif kind == "test":
            entry["maturity"] = "present"
        files_out.append(entry)

    # Data contracts for the canonical foundation files (declared, not inferred).
    contracts = {
        "core/p23/src/main/kotlin/com/fot/core/p23/marketdata/catalog/DatasetManifest.kt": {
            "record": "DatasetManifest", "immutable": True,
            "fields": ["datasetId", "fingerprint", "source", "licence", "licenceText", "instrument", "assetClass", "venue", "eventKinds", "resolution", "timeRangeUtc", "timezoneOfSession", "volumeSemantics", "capabilities", "qualityReport", "recordCount", "rejectedRowCount", "rowErrorsSample", "ignoredColumns", "sourceManifest", "ingestorVersion", "importedAtUtc", "isSynthetic", "schemaVersion"],
        },
        "core/autonomous/src/main/kotlin/com/fot/core/autonomous/execution/DatasetSource.kt": {
            "record": "DatasetSource / DatasetProvenance / DatasetSourceResolver", "immutable": True,
            "fields": ["datasetId", "fromMs", "toMs", "fingerprint", "fingerprintVersion", "licence", "isSynthetic"],
        },
        "core/p23/src/main/kotlin/com/fot/core/p23/marketdata/catalog/RecordTable.kt": {
            "record": "RecordTable / DatasetRecord", "immutable": False,
            "fields": ["timestampMs", "open", "high", "low", "close", "volume", "bid", "ask", "price", "size", "side"],
        },
        "core/marketdata/src/main/kotlin/com/fot/core/marketdata/FileCandleStore.kt": {
            "record": "TimeSeriesRepository", "immutable": True,
            "fields": ["feedId", "instrumentId", "timeframe", "openTimeEpochMs", "open", "high", "low", "close", "volume"],
        },
    }

    inventory = {
        "schema": "fot-qx-integration-inventory-v1",
        "generated_by": "tools/qx/integration_inventory.py",
        "pinned_sha": sha,
        "counts": {
            "tracked_files": len(tracked),
            "kotlin_files": len(kt_files),
            "test_files": len(test_files),
            "by_classification": dict(sorted(kind_counter.items())),
            "by_module": dict(sorted(module_counter.items(), key=lambda kv: (-kv[1], kv[0]))),
        },
        "data_contracts": contracts,
        "files": files_out,
    }
    out = ROOT / args.out
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(inventory, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"wrote {out.relative_to(ROOT)} files={len(tracked)} kotlin={len(kt_files)} tests={len(test_files)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
