# 10 — Master QA Framework

This framework defines how every FOT workspace is verified (directive §9) and what "done" means for each of the 30 target workspaces. Prompts in `prompts/` refer to its sections: §3 (per-workspace matrix), §4 (performance budgets), §5 (accessibility criteria) and §7 (certification record).

## 1. Verification types

| Type (directive §9) | What is checked | Tool | Environment | Gate |
|---|---|---|---|---|
| Functional | Primary task works; state transitions; controller ↔ engine wiring | JUnit, Robolectric Compose tests | JVM | CI, every PR |
| Visual (**retired 2026-12-20, V5-DEC-08**: screenshot tests removed at the owner's request) | Rendered pixels match approved baselines in every state | Roborazzi record/verify (G01) | JVM (Robolectric native graphics) on the CI runner image | CI verify fails on diff beyond threshold |
| Responsive | Layout per window class; no clipping, overlap or overflow; correct pane model | Roborazzi matrix (§2) + bounds assertions | JVM | CI |
| Accessibility | §5 criteria | Semantics-tree tests, `AccessibilityChecks` (device), `tools/v5/contrast_check.py`, manual TalkBack | JVM + device | CI (automated); Q01 (manual) |
| Performance | §4 budgets | Macrobenchmark, JankStats, allocation probes (G02) | JVM / emulator (informational), **physical device (acceptance)** | Q02 |
| Error handling | Every failure path shows the designed state; fail-closed where risk is involved; no fabricated values | Fault-injection unit and UI tests | JVM | CI |
| Integration | Engines, stores and adapters agree (parity); provenance carried end to end | Parity tests, cross-engine tests | JVM | CI |
| Regression | Nothing previously passing breaks | Full test suite, guard scans, Roborazzi verify | JVM | CI |

### 1.1 Static checks (V5 G03) — implemented

| Check | Rule | Tool | Gate |
|---|---|---|---|
| Design-token bypasses | Per-file counts of literal `.sp`, literal `.dp` (except `0.dp` and the hairline `1.dp`), `Color(0x`, `screenWidthDp` and system fonts in `feature/*/src/main` and `core/designsystem/src/main` outside `theme/`, compared with `tools/v5/token_allowlist.json`. A count that rises or a new file with violations fails, naming the file and the token to use; a count that drops passes and prints the reduction. Comments, strings, tests and generated sources are not counted | `tools/v5/scan_tokens.py` (+ `test_scan_tokens.py`) | CI, every push and PR |
| Contrast | Obsidian text/background pairs meet `06` ratios | `tools/v5/contrast_check.py` | CI |
| Android lint | `lintDebug` on every Android module (13); any Error fails; warnings and hints are counted per module | Gradle + `tools/v5/lint_summary.py` | CI |

Initial allowlist (G03): 33 files; 440 `.sp`, 676 `.dp`, 0 `Color(0x`, 0 `screenWidthDp`, 3 system fonts. D02 migrates literals and ratchets the allowlist down.

**Result vocabulary** (same as `00`): PASS (ran, met the criterion), FAIL (ran, did not), NOT RUN (could have run here, did not, with reason), NOT TESTED (cannot be tested in this environment, for example a physical device or a live provider). A row is never PASS by default or by omission.

## 2. Device and window matrix

### 2.1 Window-size matrix (JVM, G01)

| Qualifier | Window class (`06 §4`) | Represents |
|---|---|---|
| `w360dp-h800dp` | Compact | Small phone |
| `w412dp-h915dp` | Compact | Typical phone (the most common qualifier in current tests) |
| `w915dp-h412dp` | Expanded width, compact height | Phone landscape |
| `w673dp-h841dp` | Medium | Foldable, unfolded |
| `w840dp-h1280dp` | Expanded | Tablet portrait |
| `w1280dp-h800dp` | Large | Tablet landscape / small laptop window |
| `w1920dp-h1080dp` | Extra-large | Desktop windowing / external display |

Font scales: 1.0, 1.3, 2.0. High-contrast variant: on and off for chart and status-heavy workspaces. Reduce Motion: on for one baseline per workspace.

A workspace's baseline set is: every state in §3 × {`w412dp`, `w840dp`, `w1280dp`} × font 1.0, plus primary state × all seven qualifiers × font 2.0. That bounds the baseline count while covering every window class.

### 2.2 Physical reference devices (Q01, Q02; V5-DEC-05)

| Class | Proposed profile | Used for |
|---|---|---|
| Low-end phone | 3–4 GB RAM, 60 Hz, Android 12+ | Low-resource behaviour, memory budgets |
| Mid-range phone | 6–8 GB RAM, 90–120 Hz, Android 14+ | Primary performance budgets |
| Tablet or foldable | ≥ 8 GB RAM | Medium/Expanded layouts, posture changes |
| Large screen | ChromeOS or Android desktop windowing | Large/Extra-large layouts, keyboard and mouse |

Until V5-DEC-05 names devices, every device row is NOT TESTED.

## 3. Per-workspace verification matrix

### 3.1 Checks every workspace must pass

| # | Check | Method | Environment |
|---|---|---|---|
| F1 | Primary task completes end to end on engine data | Robolectric UI test | JVM |
| F2 | Deep link and command-palette entry open the workspace with context | Navigation test | JVM |
| F3 | Process death restores workspace state (N05) | `StateRestorationTester` / recreate test | JVM |
| S1 | States designed and rendered: loading, empty, partial, error, degraded data, synthetic data, not configured, success | Robolectric + baselines | JVM |
| S2 | No fixture data outside Demo mode | UI test with Demo off | JVM |
| V1 | Baselines approved for the §2.1 set | Roborazzi verify | JVM |
| V2 | No clipped primary action or overlapping text at font 2.0 | Bounds assertions + baseline review | JVM |
| R1 | Pane model matches `06 §4` for each window class | Layout test | JVM |
| A1–A9 | §5 criteria | §5 methods | JVM + device |
| P1 | First content within 300 ms of navigation (test clock, fixture scale) | Robolectric timing | JVM (informational) |
| P2 | §4 budgets for the workspace's scenario | Macrobenchmark | Device |
| E1 | Each failure path shows its designed state; risk paths fail closed | Fault-injection tests | JVM |
| H1 | Provenance: one global badge; local exceptions only; never LIVE for synthetic | Provenance invariant test | JVM |
| H2 | No raw enum names or key-value machine strings outside the diagnostics disclosure | Text-scan UI test | JVM |

### 3.2 Workspace-specific checks

| # | Workspace | Group | Primary task (F1) | Specific checks | Package |
|---|---|---|---|---|---|
| 1 | Main Dashboard | Home | Read current state and open a workspace from a tile | Tile numbers equal source numbers; tiles load independently | W09 |
| 2 | Trading Focus | Trade | Read chart, decision and risk for one instrument | Time axis real calendar time; no label overprint; risk chip exact | N03, C01 |
| 3 | Advanced Chart Workspace | Trade | Arrange multi-pane layout and analyse | Pane resize; layout persistence; keyboard and wheel zoom | N03, N05 |
| 4 | Footprint Terminal | Trade | Inspect footprint cells and imbalance | Quality state (GENUINE/APPROXIMATED/INFERRED) always shown; caps respected | C02, H03 |
| 5 | Order Flow Intelligence | Trade | Read delta, CVD, bid/ask | Independent axes; quality per layer | C02 |
| 6 | Volume Profile Workspace | Trade | Compare profiles, read POC/VA | Profile A/B distinguishable in grayscale | C02 |
| 7 | HVN / Adaptive Dual HVN | Trade | Inspect HVN/LVN levels and A/B selection | Level labels never overlap; selection rationale readable | C02 |
| 8 | Big Trade Intelligence | Trade | Find and inspect large trades | Proxy hatching on FX; UNAVAILABLE without trade sizes | C02, H03 |
| 9 | Liquidity Intelligence | Trade | Read liquidity and sweeps | Heat bands only with book depth; otherwise UNAVAILABLE with reason | C02 |
| 10 | AI Command Center | Intelligence | Read latest decision and its rationale | WARNING never renders as Pass; AI NOT CONFIGURED shown | W05 |
| 11 | Specialist Agent Control Center | Intelligence | Inspect a specialist's last output and bounds | No key-value dumps | W05 |
| 12 | Quantitative Research Center | Research | See research state; start an action | Actions hidden when their engine is absent | W01 |
| 13 | Historical Intelligence Center | Research | Browse datasets and claims by tier | Tier caps shown; licence UNKNOWN visible | W01 |
| 14 | Backtesting Laboratory | Research | Configure and run a backtest on a dataset | Refuses to run without dataset; synthetic labelled | W02 |
| 15 | Walk-Forward Research | Research | Read fold results and consistency | Purge/embargo shown; INCONCLUSIVE never styled PASS | W02 |
| 16 | Monte Carlo Analysis | Research | Read the resampled distribution | Fan uses percentile bands; "not a forecast" definition present | W02 |
| 17 | Strategy Builder | Strategy | Build and validate a strategy | Validation messages formatted; "Backtest this" works | W03 |
| 18 | Strategy Optimizer | Strategy | Optimize within the allowlist | Out-of-policy parameter refused with reason; draft only | W03, R07 |
| 19 | Strategy Comparison | Strategy | Compare 2–4 versions | Same dataset and costs enforced | W03 |
| 20 | Paper Trading Terminal | Portfolio & Risk | Submit a simulated order | Submit enabled only on exact PASS; "simulated" labels | W07 |
| 21 | Portfolio Intelligence | Portfolio & Risk | Read exposure and concentration | Numbers equal paper engine | W07 |
| 22 | Risk Management Center | Portfolio & Risk | Read risk state and veto log | Veto never styled as success | W07 |
| 23 | Decision Replay | Intelligence | Step through a session | Point-in-time across all panels | W06 |
| 24 | Research and Experiment History | Research | Find an experiment by ID and read lineage | Integrity failures visible | W04 |
| 25 | Performance Analytics | Research | Read performance by period and regime | Numbers equal engine; minimum-sample rule | W04 |
| 26 | Data Provider Management | System | Check provider health; import a dataset | NOT CONFIGURED shown as such | W08 |
| 27 | Integration Management | System | Check integration status | Brokerage shown as PROHIBITED | W08 |
| 28 | System Health and Integrity | System | Read the integrity audit trail | Health failure → UNKNOWN, never OK | W08 |
| 29 | Settings and Configuration | System | Change a setting and see it applied | Demo toggle shows banner everywhere | W08 |
| 30 | Notification and Event Center | System | Read and acknowledge events | Risk events never auto-dismiss | W08 |

## 4. Performance budgets

These are **proposed acceptance budgets**. They become binding when the owner accepts them with V5-DEC-05. Acceptance is measured only on physical devices (§2.2) with the G02 harness. JVM and emulator numbers are informational and must be labelled so.

| Scenario | Metric | Mid-range phone | Low-end phone | Tablet / large screen |
|---|---|---|---|---|
| Chart pan and zoom, 600 bars, all default layers | `frameDurationCpuMs` P50 / P90 / P99 | ≤ 8 / ≤ 12 / ≤ 20 ms | ≤ 12 / ≤ 16 / ≤ 33 ms | ≤ 8 / ≤ 12 / ≤ 20 ms |
| Same | `frameOverrunMs` P95 (≤ 0 means no missed deadline) | ≤ 0 | ≤ 4 ms | ≤ 0 |
| Same | Janky frames (JankStats) | ≤ 5% | ≤ 10% | ≤ 5% |
| Any scenario | Frozen frames (> 700 ms) | 0 | 0 | 0 |
| Footprint replay, 1× speed, 10 min | `frameDurationCpuMs` P90 | ≤ 12 ms | ≤ 16 ms | ≤ 12 ms |
| Same | Memory growth over run (after GC) | ≤ 10% | ≤ 10% | ≤ 10% |
| Cold start to terminal | TTID / TTFD | ≤ 1.5 s / ≤ 2.5 s | ≤ 2.5 s / ≤ 4.0 s | ≤ 1.5 s / ≤ 2.5 s |
| Navigation between groups | Time to first content | ≤ 300 ms | ≤ 500 ms | ≤ 300 ms |
| Open 1,000,000-bar dataset on chart | Time to first frame | ≤ 2 s | ≤ 4 s | ≤ 2 s |
| Peak memory, chart + footprint + one research workspace | PSS | ≤ 350 MB | ≤ 250 MB | ≤ 450 MB |
| Import 1,000,000 M1 rows (H01) | Wall time | ≤ 120 s | ≤ 240 s | ≤ 120 s |
| Steady-state drawing | `Paint`/`String.format` allocations per frame in chart draw | 0 | 0 | 0 |
| 10-min replay | Battery drain and thermal status | Report only | Report only | Report only |

Measurement rules:
1. Release-like variant with R8 once Q03 lands; before that, the `benchmark` build type from G02, stated in the report.
2. At least 10 iterations per scenario. Report P50/P90/P95/P99 and the iteration count.
3. The device starts cool (thermal status NONE); background apps closed; the display refresh rate recorded.
4. Each budget miss is filed against the owning package with a Perfetto trace.

## 5. Accessibility criteria

Mapped to WCAG 2.2 AA where a criterion exists.

| # | Criterion | Threshold | Method | WCAG |
|---|---|---|---|---|
| A1 | Text contrast | ≥ 4.5:1 normal text, ≥ 3:1 large text (≥ 18sp, or ≥ 14sp bold) | `contrast_check.py` on tokens + sampled baselines | 1.4.3 |
| A2 | Non-text contrast (controls, focus rings, chart marks that carry meaning) | ≥ 3:1 | Token check + baseline sampling | 1.4.11 |
| A3 | Touch targets | ≥ 48 × 48dp for every clickable node | Semantics-tree test | 2.5.8 (exceeds the 24px AA minimum) |
| A4 | Text resize | Usable at 200% (font scale 2.0): no clipped primary actions, no lost content | Bounds test + baselines | 1.4.4 |
| A5 | Screen reader | Every actionable node labelled; charts have a summary and a table alternative; state changes announced (risk changes assertively) | Semantics test + TalkBack walk-through | 1.1.1, 4.1.2, 4.1.3 |
| A6 | Not by colour alone | Direction, verdict, quality and profile A/B carry a glyph, text or stroke difference | Baseline review in grayscale | 1.4.1 |
| A7 | Focus and keyboard | Logical focus order; all actions keyboard-reachable on large screens; no focus traps except modal dialogs | Focus-order test + manual keyboard run | 2.1.1, 2.4.3, 2.4.7 |
| A8 | Reduced motion | With animator scale 0 or app Reduce Motion, no non-essential animation | Test + manual | 2.3.3 |
| A9 | Orientation and reflow | Works in portrait and landscape; no horizontal scroll for text at Compact except data tables and charts | Matrix baselines | 1.3.4, 1.4.10 |

## 6. Visual regression and screenshot comparison

1. Baselines live in the repository (G01) and are recorded on the CI runner image only.
2. The compare threshold is documented in G01 and covers anti-aliasing noise only. Any real change fails verify.
3. A baseline update is its own commit, produced by the record task, with a diff review note: which screens changed, why, and the before/after for each defect fixed (for example V-01 to V-14).
4. A missing baseline is a failure, never an automatic record.
5. Non-determinism (clock, random IDs, animations) is frozen in tests. A flaky screenshot is fixed, not retried.
6. Pixel-level review checklist for each changed baseline: alignment to the 4dp grid, spacing tokens, type scale, truncation and ellipsis, label overlap, icon optical size, state colours, provenance badge placement, and chart axis legibility.

## 7. Screen certification record (template)

One record per workspace under `fot-v5/certification/screens/<nn>_<workspace>.md`.

```markdown
---
workspace: <nn> <name>
group: <group>
build: <commit SHA> (<variant>)
date: <YYYY-MM-DD>
certifier: <name or role>
devices: [<model, OS>, ...]   # or NOT TESTED
---

## Matrix
| Check | Result (PASS/FAIL/NOT RUN/NOT TESTED) | Evidence (test name, baseline path, report path) |
| F1 | | |
| F2 | | |
| F3 | | |
| S1 | | |
| S2 | | |
| V1 | | |
| V2 | | |
| R1 | | |
| A1–A9 | | |
| P1 | | |
| P2 | | |
| E1 | | |
| H1 | | |
| H2 | | |
| Workspace-specific (§3.2) | | |

## Open defects
| ID | Severity | Owning package | Summary |

## Sign-off
- Certifier: <statement that every PASS above was observed in a run listed in Evidence>
- Owner: APPROVED / NOT APPROVED, date
```

A workspace is **certified** only when every row is PASS, including device rows, and the owner has approved. A record with any NOT TESTED row is complete but not certified.

## 8. How to run

Commands that work at the baseline commit:

```bash
# Guard scans and artifact verification (Python 3)
for p in phase2 phase21 phase22 phase23 phase24; do python3 tools/$p/scan_$p.py; python3 tools/$p/verify_artifacts.py; done
python3 fot-p1/tools/validate_p1.py
python3 tools/v5/contrast_check.py

# Unit and Robolectric tests (needs JDK 17 and the Android SDK)
./gradlew test
./gradlew :app:testDebugUnitTest

# Record screenshots (today: written to build/outputs/roborazzi, not compared)
./gradlew recordRoborazziDebug
```

Commands added by roadmap packages (not available at baseline):

| Command | Added by |
|---|---|
| `./gradlew verifyRoborazziDebug` (CI gate) | G01 |
| `./gradlew :core:p23:chartLayerBenchmark` (JVM chart-layer micro-benchmark, 600 bars; report-only, JVM — NOT ACCEPTANCE) | G02 |
| `./gradlew :benchmark:pixel6Api35BenchmarkAndroidTest` (Gradle Managed Device smoke; EMULATOR — NOT ACCEPTANCE) or `./gradlew :benchmark:connectedBenchmarkAndroidTest` on a connected device | G02 |
| `python3 tools/v5/perf_report.py` (schema-v1 JSON + Markdown report; report-only budgets from `tools/v5/perf_budgets.json`) | G02 |
| `./gradlew :benchmark:pixel6Api35BenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=BaselineProfile` (baseline-profile generator on GMD; or `connectedBenchmarkAndroidTest` on a non-GMD device) | G02 |
| `python3 tools/v5/scan_tokens.py` (design-token allowlist; `--update` ratchets it down) | G03 |
| `./gradlew lintDebug --continue` then `python3 tools/v5/lint_summary.py` (every Android module; errors fail, warnings reported) | G03 |
| `python3 -m unittest discover -s tools/v5 -p 'test_*.py'` (scanner tests) | G03 |
| `./gradlew :app:connectedDebugAndroidTest` (a11y checks on device) | Q01 |
| `./gradlew testReleaseUnitTest` | Q03 |

G02 performance harness details (report-only; no acceptance threshold is enforced):

```bash
# JVM chart-layer micro-benchmark at 600 bars — prints time, allocated bytes and allocation count;
# writes JSON + Markdown to core/p23/build/reports/perf/ (JVM — NOT ACCEPTANCE).
./gradlew :core:p23:chartLayerBenchmark

# Emulator smoke: Macrobenchmark journeys on the pixel6Api35 Gradle Managed Device
# (EMULATOR — NOT ACCEPTANCE; CI runs this only via workflow_dispatch run_device_smoke=true).
./gradlew :benchmark:pixel6Api35BenchmarkAndroidTest -Pandroid.testoptions.manageddevices.emulator.gpu=swiftshader_indirect
# Or on a connected device/emulator:
./gradlew :benchmark:connectedBenchmarkAndroidTest

# Baseline-profile generator (rootable AOSP managed device, or a normal connected device/emulator
# that is not a Gradle Managed Device; AGP's connected task skips GMD-managed emulators):
./gradlew :benchmark:pixel6Api35BenchmarkAndroidTest -Pandroid.testoptions.manageddevices.emulator.gpu=swiftshader_indirect -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=BaselineProfile

# Report: reads benchmark/build/outputs/**/*benchmarkData*.json and writes
# benchmark/build/reports/perf/perf_report.{json,md}; no device output -> NOT RUN, exit 0.
python3 tools/v5/perf_report.py
```

Emulator results are labelled **EMULATOR — NOT ACCEPTANCE**; physical-device acceptance remains Q02 and V5-DEC-05. Debug builds log JankStats janky frames to logcat with tag `FotJankStats`. Tracing sections (`FotChartDraw`, `FotChartLayerBuild`, `FotReplayStep`) exist only when `BuildConfig.FOT_PERF_TRACING` is true (debug and benchmark build types; false in release).
