# 00 — Canonical State and Audit Method

**Phase:** V5 — Extended Master Directive: audit, roadmap and implementation prompt system.
**Type of work:** Planning only. No production source, test, schema, dependency or CI file was changed. One standalone checker was added (`tools/v5/contrast_check.py`); CI does not run it.
**Date of record:** 2026-12-18 (UTC).

## 1. Repository state audited

| Item | Value | How verified |
|---|---|---|
| Repository | `hamahasan441-png/FOT` | `git remote` |
| Audited commit | `b61b08d7ebbeb71242e34ed6c3b368598f627f35` (merge of PR #13) | `git rev-parse HEAD`; equals `git ls-remote origin refs/heads/main` |
| Working branch | `ccr-7cd3c1ba-rzbei2` (created from that commit) | `git status` (clean at start) |
| Open PRs before this work | PR #13 is **merged** (the README Phase 2.4 paragraph still says "not merged"; that text is stale) | `git log` shows `Merge pull request #13` at HEAD |

### 1.1 Code size at the audited commit

| Area | Production Kotlin lines | Test Kotlin lines |
|---|---:|---:|
| `:app` | 825 | 4,400 |
| `core/*` (15 modules) | 50,334 | 16,639 |
| `feature/*` (8 modules) | 16,099 | 0 (feature UI tests live in `:app`) |
| `:services:gateway` | 1,196 | 496 |
| `:spike:chartbench` | 629 | 0 |
| **Total** | **69,083** | **21,535** |

Largest modules: `:core:p23` (19,101), `:core:autonomous` (12,782), `:feature:autonomous` (6,268), `:feature:workspace` (6,074). Go (`services/bitfinex_adapter`) and Python (`services/dukascopy_ingestor`, `services/vectorbt_worker`) services were not counted.

### 1.2 Baseline guard result (before any V5 change)

All 11 CI guard scripts were run locally on the audited commit:

```
tools/phase2/scan_phase2.py        PASS (6 passed, 0 failed)
tools/phase21/scan_phase21.py      PASS (8 passed, 0 failed)
tools/phase22/scan_phase22.py      PASS (7 passed, 0 failed)
tools/phase23/scan_phase23.py      PASS (9 passed, 0 failed)
tools/phase24/scan_phase24.py      PASS (9 passed, 0 failed)
tools/phase2..24/verify_artifacts  PASS (all five)
fot-p1/tools/validate_p1.py        PASS
```

Gradle builds and tests were **not run** in this phase: the container has no Android SDK (`ANDROID_HOME` unset), and no code changed. The last recorded CI result for code at this lineage is the PR #13 run `50155521972` (`success`, recorded in `fot-v4/13_POST_MERGE_RISK_CLOSURE.md`).

## 2. Audit method

Every finding in `01`–`04` and every baseline fact in the prompt pack was derived from one of these sources, and each cites its source:

1. **Code reading** of the navigation shell (`app/.../FotApp.kt`), every feature module screen file, the design-system theme and component files, and the research/learning engines in `:core:autonomous`, `:core:p23`, `:core:strategy`.
2. **Mechanical counts** with `grep`/`find` (commands are given inline where a number is quoted, so anyone can rerun them).
3. **Direct inspection of rendered screenshots** already committed in `fot-p2.2/visual/`, `fot-p2.3.1/visual/` and `fot-v4/visual/` (Robolectric/Roborazzi renders produced by earlier phases). These were viewed at full resolution in this phase; the pixel-level findings in `01 §6` come from that viewing, not from earlier reports.
4. **Earlier phase records** (`fot-p1` … `fot-v4`) for what the team has already declared NOT TESTED / NOT CONFIGURED / BLOCKED. These are cited, not re-asserted as fresh evidence.

### 2.1 Evidence vocabulary used in all V5 documents

| Status | Meaning |
|---|---|
| **PRESENT** | Implemented, wired to a real engine, and covered by at least one automated test in the repository. |
| **PARTIAL** | Implemented but incomplete against the directive requirement (scope, depth, or coverage gap stated). |
| **FIXTURE-ONLY** | A screen exists but renders `SyntheticFixtures` static data and imports no core engine. |
| **DUPLICATED** | Two or more competing implementations of the same concept exist. |
| **MISSING** | Not found in the code at the audited commit. |
| **BLOCKED** | Requires an external dependency the project does not have (licence, provider, physical device, owner decision). |
| **NOT VERIFIED** | Code exists, but the directive's required verification (device measurement, visual comparison, accessibility service) has not been performed. |

### 2.2 What was not done

- No device or emulator was available; nothing in V5 is a device measurement.
- No screenshot was re-rendered; visual findings use the committed renders and may not reflect uncommitted local changes (there were none).
- No external provider, AI model or network data source was contacted.
- No owner decision was taken. Decisions needed are listed in `11_DECISIONS_REQUIRED.md`.

## 3. Product boundary carried forward unchanged

These invariants from P1–V4 remain in force and are restated as non-negotiable constraints in every V5 implementation prompt (`09 §3`):

- FOT is research and simulated paper trading only. No real-money or brokerage order path exists or may be added.
- The deterministic Risk Engine has final veto; only an exact `PASS` permits a simulated entry.
- Synthetic, proxy or approximated data is never labelled LIVE, VERIFIED or real order flow.
- No strategy is promoted or replaced without explicit human approval.
- No probability of profit is shown unless produced by a verified calibration pipeline (none exists).
- All 20 D13 decisions remain **UNDECIDED**; V5 does not resolve any of them.
