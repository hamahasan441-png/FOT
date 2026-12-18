# Track G — Governance and QA Infrastructure Prompts

Issue each prompt as: Global Preamble (`09 §3`) + the prompt below (re-baselined per `09 §4`) + Evidence Report template (`09 §5`).
Baseline for all evidence below: commit `b61b08d`, 2026-12-18.

---

## G01 — Visual Regression Gate

> **Re-baselined 2026-12-18 on main commit `3ed4c25`:** the §5 commands were re-run on the current `main`. Output matched the recorded baseline (3 `captureRoboImage` call sites; qualifiers `w390dp-h844dp-xhdpi`, `w411dp-h659dp-xhdpi`, `w412dp-h915dp-xhdpi` x12, `w1280dp-h800dp-mdpi` x4, `w1280dp-h800dp-xhdpi` x4; CI still recorded only). No changes to sections 3–5 or 17 were needed.

**Track** G · **Depends on** — · **Owner decisions** none · **Size** M

### 1. Task objective
Make CI fail when any rendered screen changes unexpectedly, by committing Roborazzi baselines and running Roborazzi *verify* in CI across a defined window-size and font-scale matrix.

### 2. Product context
Directive §9 requires screenshot comparison and visual regression testing. Every later UI package (D, N, C, W) depends on this gate to make visual change reviewable. Roadmap `08` Wave 0.

### 3. Existing architecture
- Roborazzi 1.82.0 + Robolectric 4.16.1 in `:app` tests (`gradle/libs.versions.toml:17-18`, `app/build.gradle.kts:7,100-102`).
- Helpers `captureFot` / `captureFotAfter` write to the explicit path `build/outputs/roborazzi/$name.png` (`app/src/test/java/com/fot/app/ScreenshotSupport.kt`). Some tests call `captureRoboImage` directly.
- CI step "Record rendered screenshots (Roborazzi)" runs `./gradlew :app:recordRoborazziDebug --tests '*ScreenshotsTest*'` (`.github/workflows/android-ci.yml`).

### 4. Relevant files and modules
`app/build.gradle.kts`, `app/src/test/java/com/fot/app/ScreenshotSupport.kt`, all `app/src/test/java/com/fot/app/*ScreenshotsTest.kt`, `Boards.kt`, `.github/workflows/android-ci.yml`, `.gitignore`.

### 5. Current implementation evidence
```
grep -rn "captureRoboImage" app/src/test | wc -l            # 3 direct call sites (helpers wrap the rest)
grep -rhoE '@Config\([^)]*\)' app/src/test | sort | uniq -c   # qualifiers: w390dp-h844dp, w411dp-h659dp,
                                                             # w412dp-h915dp (x12), w1280dp-h800dp (mdpi, xhdpi)
grep -n "Roborazzi" .github/workflows/android-ci.yml         # recordRoborazziDebug only; no verify step
```
Missing: committed baselines, verify step, narrow phone, landscape, foldable, desktop windows, font-scale variants.

### 6. Exact scope
1. Move screenshot output to a committed baseline directory (for example `app/src/test/screenshots/`) via one helper constant; all capture sites use it.
2. Add a shared `@Config`/qualifier matrix helper with: `w360dp-h800dp`, `w412dp-h915dp`, `w915dp-h412dp` (phone landscape), `w673dp-h841dp` (foldable), `w840dp-h1280dp`, `w1280dp-h800dp`, `w1920dp-h1080dp`; font scales 1.0, 1.3, 2.0 (2.0 on phone only).
3. Apply the matrix to the existing Institutional, Quant OS and terminal screenshot tests (do not add new screens).
4. Configure Roborazzi compare options with a small, documented change threshold for anti-aliasing noise.
5. CI: replace record with `verifyRoborazziDebug`; on failure upload the diff images; keep a manual `workflow_dispatch` input to re-record.
6. Document the baseline update procedure.

### 7. Required behaviour
- A PR that changes any pixel beyond the threshold fails CI and uploads `*_compare.png` diffs.
- A deliberate baseline update is a separate, reviewable commit produced by the record task.

### 8. UI/UX requirements
N/A — no UI change. Baselines must capture the current UI exactly as it is.

### 9. Data and API contracts
Baseline file naming: `<test-class>__<scenario>__<window>__fs<scale>.png`. No production data contract changes.

### 10. Security requirements
No secrets in workflow; workflow permissions stay `contents: read`. The re-record dispatch must not push automatically.

### 11. Performance requirements
CI job time increase ≤ 15 minutes over the current run; if exceeded, shard screenshot tests and record the measured times.

### 12. Dependencies
None. No new libraries (Roborazzi already present).

### 13. Edge cases
Non-deterministic content (timestamps, random IDs, animations) → freeze via fixed clock/fixtures; font rendering differences between local machines and CI → baselines recorded on CI runner image only; very large desktop PNGs → check repository size growth and report it; tests that currently fail at new sizes → record as findings, do not fix layout here; Robolectric native graphics availability.

### 14. Failure behaviour
Verify failure blocks merge (once branch protection is enabled by the owner) and always uploads diffs. Missing baseline = failure, not auto-record.

### 15. Testing requirements
All existing `*ScreenshotsTest*` and UI tests stay green. Add one self-test proving the gate: a temporary 1-px change on a branch fails verify (record the CI run ID in the evidence report, then revert).

### 16. Visual verification requirements
Commit the full baseline set for the matrix. List any screen that clips, overlaps or overflows at the new sizes in the evidence report (these become inputs to D/N/C packages; do not fix here).

### 17. Acceptance criteria
1. CI runs `verifyRoborazziDebug` and no longer runs `recordRoborazziDebug` by default.
2. Baselines for every existing screenshot test × applicable matrix entry are committed.
3. A recorded CI run shows a verify failure for an intentional 1-px change, with diff artifacts.
4. A recorded CI run on the final commit is green.
5. Baseline update procedure documented in `fot-v5/` delivery notes.
6. Repository size increase reported in MB.

### 18. Explicit exclusions
No layout fixes, no token changes, no new screens, no changes to production code except test-only helpers.

### 19. Documentation updates
`fot-v5/` delivery record (G01 section); README V5 section line for the new CI behaviour.

### 20. Final evidence report
Per `09 §5`, plus: matrix table (test × window × font scale), list of layouts that break at new sizes, CI run IDs for the failing proof run and the final green run.

---

## G02 — Performance Measurement Harness

> **Re-baselined 2026-12-18 on main commit `cc9b585`:** the §5 commands were re-run on the current `main`. Output matched the recorded baseline: `gradle/libs.versions.toml` has no `benchmark`, `profile` or `tracing` matches, and `feature`/`app` have no `JankStats` or `trace(` Kotlin matches. No changes to sections 3–5 or 17 were needed.

**Track** G · **Depends on** — · **Owner decisions** V5-DEC-05 (device lab) for acceptance runs · **Size** M

### 1. Task objective
Provide a repeatable way to measure startup, frame time, jank, memory and chart interaction cost, so that performance claims can be made only from measurements.

### 2. Product context
Directive §5 "Never claim smooth rendering without measurement". Today there is no benchmark, baseline-profile or JankStats dependency, and the only frame data comes from a software-rendered emulator (`03 §4`). Feeds C01 and Q02.

### 3. Existing architecture
`spike/chartbench` (P2 renderer spike app, not shipped); `InstitutionalPerformanceProbe` (JVM engine throughput, `core/p23/.../quant/InstitutionalPerformanceProbe.kt`); `fot-p2.2.2.1/07` emulator gfxinfo procedure.

### 4. Relevant files and modules
`settings.gradle.kts`, `gradle/libs.versions.toml`, new `:benchmark` module (**NEW**), `app/build.gradle.kts` (profileable / benchmark build type), `feature/workspace/.../terminal/ChartPaneView.kt` (trace sections only), `.github/workflows/android-ci.yml`.

### 5. Current implementation evidence
```
grep -n "benchmark\|profile\|tracing" gradle/libs.versions.toml   # no matches
grep -rn "JankStats\|trace(" feature app --include=*.kt           # no matches
```

### 6. Exact scope
1. `:benchmark` Macrobenchmark module: cold/warm start; terminal pan/zoom scroll (100 gestures); workspace switch; Backtest Lab run-to-result.
2. Baseline-profile generator for the same journeys.
3. `androidx.tracing` sections around chart draw, layer build and replay step (debug and benchmark builds only).
4. JankStats reporting in debug builds to logcat with a stable tag.
5. JVM micro-benchmark for chart layer construction at 600 visible bars (allocation count and time).
6. A Gradle Managed Device configuration for CI smoke runs, results labelled **EMULATOR — NOT ACCEPTANCE**.
7. Performance budget file (values from `10 §4`) read by the benchmark assertions in report-only mode.

### 7. Required behaviour
One command produces a JSON + Markdown report with environment (device model, API, build type, emulator yes/no) and every metric.

### 8. UI/UX requirements
N/A.

### 9. Data and API contracts
Report schema v1: `{environment, journey, metric, unit, p50, p90, p95, p99, samples}`.

### 10. Security requirements
Profileable build only for benchmark variant; release build unaffected; no network calls in journeys.

### 11. Performance requirements
Tracing overhead must not ship in release (verify via build-type check).

### 12. Dependencies
New: `androidx.benchmark:benchmark-macro-junit4`, `androidx.profileinstaller`, `androidx.metrics:metrics-performance` (JankStats), `androidx.tracing:tracing-ktx`. Record versions and licences (Apache-2.0) in the evidence report and `THIRD_PARTY_NOTICES.md` if shipped.

### 13. Edge cases
No device attached → task reports NOT RUN, not failure; emulator without GPU → label results; thermal throttling → record device temperature state if available; journeys depending on synthetic data → fixed seed.

### 14. Failure behaviour
Budget violations are reported, not failing, until Q02 sets acceptance mode.

### 15. Testing requirements
Benchmark module compiles in CI; JVM micro-benchmark runs in CI; Managed Device smoke run optional and labelled.

### 16. Visual verification requirements
None (no UI change); G01 baselines must stay unchanged.

### 17. Acceptance criteria
1. `:benchmark` builds in CI.
2. JVM chart-layer micro-benchmark runs in CI and prints allocations and time for 600 bars.
3. A Macrobenchmark run on at least one environment produces the schema-v1 report (environment labelled).
4. Baseline profile generator produces a profile file.
5. No change to G01 baselines; release build unaffected (shown by build-type inspection).

### 18. Explicit exclusions
No performance fixes (those are C01 and others). No acceptance thresholds enforced.

### 19. Documentation updates
`fot-v5/` delivery record; `10_QA_FRAMEWORK.md` §4 "How to run".

### 20. Final evidence report
Per `09 §5`, plus the produced report files and the exact environment of every number.

---

## G03 — Static Enforcement of Tokens and Lint Scope

**Track** G · **Depends on** D01 · **Owner decisions** none · **Size** S

### 1. Task objective
Stop new design-token bypasses and extend lint to every module, with an allowlist of existing violations that can only shrink.

### 2. Product context
`01 §5.2`: 427 literal `.sp`, 514 literal `.dp` in two feature modules; ad hoc breakpoints and `screenWidthDp`. Without enforcement, consolidation regresses.

### 3. Existing architecture
Python guard scans `tools/phase*/scan_*.py` run in CI; `:app:lintDebug` only.

### 4. Relevant files and modules
**NEW** `tools/v5/scan_tokens.py`, **NEW** `tools/v5/token_allowlist.json`, `tools/v5/contrast_check.py` (exists), `.github/workflows/android-ci.yml`.

### 5. Current implementation evidence
```
grep -rhoE '[0-9]+(\.[0-9]+)?\.sp' feature/*/src/main | wc -l      # 427
grep -rhoE '[0-9]+(\.[0-9]+)?\.dp' feature/*/src/main | wc -l      # 594
grep -rn "screenWidthDp" feature --include=*.kt                     # InstitutionalTerminalScreen.kt:277
python3 tools/v5/contrast_check.py                                   # RESULT: PASS
```

### 6. Exact scope
1. `scan_tokens.py`: counts per file of literal `.sp`, literal `.dp` (excluding `0.dp`, hairline `1.dp`), `Color(0x`, `screenWidthDp`, `FontFamily.SansSerif|Monospace` in `feature/*` and `core/designsystem` outside theme files.
2. Allowlist JSON generated from current counts; scan fails if any file's count increases or a new file appears with violations; passes and prints the reduction when counts drop.
3. Run lint for all Android library modules in CI.
4. Add `tools/v5/contrast_check.py` and `scan_tokens.py` to CI.
5. CI push triggers include all branches (not only historical names).

### 7. Required behaviour
Adding one literal `9.sp` to any feature file fails CI with a message naming the file and token alternative.

### 8. UI/UX requirements
N/A.

### 9. Data and API contracts
Allowlist schema: `{ "version": 1, "files": { "<path>": { "sp": n, "dp": n, "color": n, "screenWidthDp": n, "systemFont": n } } }`.

### 10. Security requirements
Scanner reads files only; no network.

### 11. Performance requirements
Scan completes in under 10 s on CI.

### 12. Dependencies
D01 (tokens must exist so the message can name the replacement).

### 13. Edge cases
Literal values in comments or strings; `sp` in test files (excluded); generated sources (excluded); deleted files in allowlist (ignored); Windows line endings.

### 14. Failure behaviour
Clear per-file diff of counts.

### 15. Testing requirements
Unit tests for the scanner with fixture files (increase fails, decrease passes, new file fails).

### 16. Visual verification requirements
None; G01 baselines unchanged.

### 17. Acceptance criteria
1. Scanner and allowlist committed and run in CI.
2. Proof run: adding a literal size fails CI (run ID recorded), then reverted.
3. Lint runs for every Android module; current lint errors = 0 (warnings counted and reported).
4. Contrast check runs in CI and passes.

### 18. Explicit exclusions
No migration of existing literals (D02 does that).

### 19. Documentation updates
`10_QA_FRAMEWORK.md` (static checks), delivery record.

### 20. Final evidence report
Per `09 §5`, plus initial allowlist totals.
