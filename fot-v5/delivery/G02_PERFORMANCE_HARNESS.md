# G02 Delivery Record — Performance Measurement Harness

**Package:** G02 (`08_MASTER_ROADMAP.md` Wave 0, depends on —, owner decision V5-DEC-05 for physical-device acceptance only)
**Branch / base:** `v5/g02-performance-harness` / `cc9b585` (`main`, 2026-12-18; merge of G01 PR #15)
**Change on 2026-12-25 (OMEGA 4.7):** JankStats counts frames in every build now, so that the owner can read frame times of the own phone in Settings. Nothing is sent. The log with the tag `FotJankStats` stays in debug builds only. The text below is the record of the first delivery.

**Re-baseline record (09 §4):** Re-ran the G02 prompt §5 commands on `cc9b585` on 2026-12-18. Output matched the recorded baseline: `gradle/libs.versions.toml` had no `benchmark`, `profile` or `tracing` matches; `feature` and `app` had no `JankStats` or `trace(` Kotlin matches. No prompt sections 3–5 or 17 needed changes; a re-baseline note was added to the G02 prompt.
**PR:** see the draft PR opened from this branch (Evidence Report is the PR description).

## 1. Scope delivered

| G02 prompt §6 item | Delivered |
|---|---|
| 1. `:benchmark` Macrobenchmark module: cold/warm start, terminal pan/zoom 100 gestures, workspace switch, Backtest Lab run-to-result | New `:benchmark` module (`com.android.test`, namespace `com.fot.benchmark`, target `:app`, `benchmark` build type) with `StartupBenchmarks` (`coldStart`, `warmStart`; `StartupTimingMetric`, 10 iterations, COLD/WARM), `TerminalBenchmarks` (`terminalPanZoom100Gestures`: 100 gestures = 50 pan swipes + 50 injected two-pointer pinches, `FrameTimingMetric` + `TraceSectionMetric("FotChartDraw")`, 10 iterations; `workspaceSwitch`: `FrameTimingMetric`, 10 iterations) and `BacktestLabBenchmark` (`backtestLabRunToResult`: `FrameTimingMetric`, 10 iterations). Journey helpers in `FotJourneys.kt` use UiAutomator (no production `testTagsAsResourceId` change). |
| 2. Baseline-profile generator for the same journeys | `BaselineProfileGenerator` (`BaselineProfileRule.collect`): startup, 20 pan/zoom gestures, workspace switch, Backtest Lab run-to-result, return to chart. Produced a 2,428,386-byte profile file (evidence below). |
| 3. `androidx.tracing` sections around chart draw, layer build and replay step (debug and benchmark only) | `core/designsystem/.../perf/FotPerfTrace.kt`: gated inline `trace(section) {}`; `FotChartDraw` wraps the Canvas draw body in `ChartPaneView.kt`; `FotChartLayerBuild` wraps `InstitutionalChartLayerBuilder.build` and `FotReplayStep` wraps `InstitutionalReplayEngine.replayStep` in `InstitutionalTerminalController.kt`. `FotApplication.onCreate` sets `FotPerfTrace.enabled = BuildConfig.FOT_PERF_TRACING` (`true` in debug and benchmark build types, `false` in release). |
| 4. JankStats reporting in debug builds to logcat with a stable tag | `MainActivity` creates `JankStats.createAndTrack(window)` only when `BuildConfig.DEBUG`, in `onResume` (after the window decor view exists), stops tracking in `onPause`/`onDestroy`, and logs jank frames with tag `FotJankStats`. |
| 5. JVM micro-benchmark for chart layer construction at 600 visible bars (allocation count and time) | `:core:p23:chartLayerBenchmark` JavaExec task + `ChartLayerBenchmark.kt` (test source set). 600 bars from `P23TestFixtures.syntheticSeries` → `InstitutionalReplayDataset` → `InstitutionalReplayEngine.replayStep(…, 599)`; measures `InstitutionalChartLayerBuilder.build` with 30 warmup + 30 measured iterations (time + `ThreadMXBean.getThreadAllocatedBytes`) and a child JVM with `-XX:-UseTLAB` + JFR allocation events for exact object-allocation count (5 iterations). Writes schema-v1 JSON + Markdown and prints the numbers. |
| 6. Gradle Managed Device configuration for CI smoke runs, labelled **EMULATOR — NOT ACCEPTANCE** | `pixel6Api35` local device in `benchmark/build.gradle.kts` (`device = "Pixel 6"`, `apiLevel = 35`, `systemImageSource = "aosp"`, `require64Bit = true`, `testedAbi = "x86_64"`). Workflow dispatch input `run_device_smoke` (default false) runs Macrobenchmark and Baseline Profile steps on the managed device. Report environment label is `EMULATOR — NOT ACCEPTANCE` for emulator runs. |
| 7. Performance budget file (values from `10 §4`) read in report-only mode | `tools/v5/perf_budgets.json` holds all `10 §4` scenarios/budgets with source and device classes. `tools/v5/perf_report.py` reads it, compares observed values for the selected device class in report-only mode (never fails a build), and writes the schema-v1 JSON + Markdown report. |

No performance fix, layout change or acceptance threshold was added. No G01 baseline was changed.

## 2. Dependencies, versions and notices

Added to `gradle/libs.versions.toml`; all Apache-2.0; recorded in `app/src/main/assets/licenses/THIRD_PARTY_NOTICES.md`:

| Component | Version | Where used |
|---|---|---|
| `androidx.benchmark:benchmark-macro-junit4` | 1.5.0 | `:benchmark` test module only (not shipped) |
| `androidx.profileinstaller:profileinstaller` | 1.4.1 | `:app` (profile installation, shipped) |
| `androidx.metrics:metrics-performance` (JankStats) | 1.0.0 | `:app` (debug-only tracking, shipped) |
| `androidx.tracing:tracing-ktx` | 1.1.0 | `core:designsystem` API (`FotPerfTrace`, shipped; enabled only when `FOT_PERF_TRACING=true`) |
| `androidx.test:runner` | 1.7.0 | `:benchmark` test module only (not shipped) |
| `androidx.test.uiautomator:uiautomator` | 2.4.0 | `:benchmark` test module only (not shipped) |

New Gradle plugin alias: `android-test` (`com.android.test`, AGP 8.13.2). `settings.gradle.kts` includes `:benchmark`.

## 3. Report generator and budgets

- `python3 tools/v5/perf_report.py` (default `--out-dir benchmark/build/reports/perf`) finds `*benchmarkData*.json` recursively under `benchmark/build/outputs` (or `--benchmark-dir`), merges context, derives environment from the Macrobenchmark `context.build` (`model`, `device`, `brand`, `buildId`, `osBuildType`, `fingerprint`, `apiLevel`), sets app `buildType=benchmark`, flags emulators (`emulator=true`, label `EMULATOR — NOT ACCEPTANCE`), reads every `sampledMetrics` and `metrics` entry, and emits schema-v1 rows:
  `{environment, journey, metric, unit, p50, p90, p95, p99, samples}`.
- Budget checks come from `tools/v5/perf_budgets.json`; every check has `enforced: false`. A miss prints `EXCEEDED` in the report and the command still exits 0.
- No benchmark output found → writes a `NOT RUN` report and exits 0 (verified with `python3 tools/v5/perf_report.py --out-dir build/tmp/perf_notrun`).
- Journey names: `cold_start`, `warm_start`, `terminal_pan_zoom`, `workspace_switch`, `backtest_lab_run`; trace-section metrics from `TraceSectionMetric` appear as `FotChartDrawCount` / `FotChartDrawSumMs` (Macrobenchmark's names).
- The report marks unmeasured scenarios `NOT MEASURED` (e.g. TTFD, JankStats percentage, footprint replay, 1M-bar open, PSS, import, steady-state draw allocations, battery/thermal report-only rows) rather than inventing values.

## 4. Build-type inspection (release unaffected)

Final build outputs inspected after the final edits:

| Build type | `BuildConfig.DEBUG` | `BuildConfig.FOT_PERF_TRACING` | Merged manifest `<profileable>` |
|---|---|---|---|
| `debug` | `true` | `true` | none (debuggable) |
| `benchmark` | `false` | `true` | `<profileable android:shell="true" />` (from `app/src/benchmark/AndroidManifest.xml`) |
| `release` | `false` | `false` | 0 matches |

- `app/build.gradle.kts`: `buildConfig = true`; `debug` sets `FOT_PERF_TRACING=true`; `release` sets `false`; new `benchmark` build type is `initWith(release)`, `isDebuggable = false`, `isMinifyEnabled = false`, debug signing, `matchingFallbacks += "release"`, `FOT_PERF_TRACING=true`.
- `feature`/`app` call sites go through `FotPerfTrace.trace`, which returns the block directly when `enabled` is false. Release therefore starts no `androidx.tracing` section; release carries the gated call sites and a single boolean check (R8/minify is not configured before Q03). Physical removal can be tightened with R8 in Q03.
- JankStats is created only when `BuildConfig.DEBUG`; benchmark and release builds (`DEBUG=false`) never create it.

## 5. JVM micro-benchmark evidence (JVM — NOT ACCEPTANCE)

Environment (inside the report): JVM, Eclipse Adoptium 21.0.13.1, Linux 7.0.0-38-generic amd64, 4 available processors. Layer at 600 bars: levels=20, footprints=40, markers=8, cvd=0, vwap=600, heatBands=0. Warmup 30, measured 30 iterations, allocation count 5 iterations in a child JVM (`-XX:-UseTLAB`, JFR `jdk.ObjectAllocationInNewTLAB` + `jdk.ObjectAllocationOutsideTLAB`).

| Journey | Metric | Unit | P50 | P90 | P95 | P99 | Samples |
|---|---|---|---:|---:|---:|---:|---:|
| chart_layer_build_600_bars | time_ms | ms | 0.3141 | 0.3655 | 0.4071 | 0.4885 | 30 |
| chart_layer_build_600_bars | allocated_bytes | bytes | 95,624 | 95,624 | 95,624 | 95,624 | 30 |
| chart_layer_build_600_bars | allocation_count | objects | 2,832 | 3,093.6 | 3,178.8 | 3,246.96 | 5 |

Files: `fot-v5/delivery/evidence/G02/chart_layer_micro_benchmark.json` and `.md`. These are JVM numbers only; they are not device, emulator or release-build performance evidence.

## 6. Macrobenchmark emulator run (EMULATOR — NOT ACCEPTANCE)

Environment copied from the report (Macrobenchmark `context`):

| Field | Value |
|---|---|
| Report label | **EMULATOR — NOT ACCEPTANCE** |
| Device model / device | Android SDK built for x86_64 / emu64x (GMD-created Pixel 6 API 35 AVD) |
| API / codename | 35 / REL |
| OS build | AE3A.240806.019, userdebug, test-keys |
| Fingerprint | `Android/sdk_phone64_x86_64/emu64x:15/AE3A.240806.019/12368160:userdebug/test-keys` |
| App build type | `benchmark` (`FOT_PERF_TRACING=true`, non-debuggable, profileable) |
| Compilation mode | `run-from-apk` |
| CPU / RAM | 2 cores, 2,593,685,504 bytes |
| Host | Linux x86_64 container, 8 GB RAM, `-Pandroid.testoptions.manageddevices.emulator.gpu=swiftshader_indirect`; emulator launched by GMD setup (`dev35_default_x86_64_Pixel_6`) |

Run method: the journeys were executed with `adb shell am instrument` on the running GMD-created emulator with `-e androidx.benchmark.enabledRules Macrobenchmark -e androidx.benchmark.suppressErrors EMULATOR`, because the local container could not complete the Gradle GMD task (see §10). Three instrumentation invocations produced three `com.fot.benchmark-benchmarkData.json` files (Backtest Lab; startup + pan/zoom; workspace switch), which `perf_report.py` merged. Per-run results:

| Journey | Metric | Unit | P50 | P90 | P95 | P99 | Samples |
|---|---|---|---:|---:|---:|---:|---:|
| cold_start | timeToInitialDisplayMs | ms | 1738.0428 | 1921.1956 | 2021.8629 | 2102.3968 | 10 |
| warm_start | timeToInitialDisplayMs | ms | 885.5973 | 1460.4158 | 1593.3742 | 1699.7409 | 10 |
| terminal_pan_zoom | frameDurationCpuMs | ms | 38.026489 | 80.131598 | 95.271091 | 145.160278 | 6739 |
| terminal_pan_zoom | frameOverrunMs | ms | 26.16973 | 78.775436 | 106.279357 | 173.429783 | 6739 |
| terminal_pan_zoom | FotChartDrawCount | count | 700 | 700 | 700 | 700 | 10 |
| terminal_pan_zoom | FotChartDrawSumMs | ms | 966.2232 | 1181.8942 | 1332.722 | 1453.3842 | 10 |
| terminal_pan_zoom | frameCount | count | 673.5 | 678.5 | 680.75 | 682.55 | 10 |
| workspace_switch | frameDurationCpuMs | ms | 108.784958 | 202.781592 | 226.705703 | 300.305079 | 302 |
| workspace_switch | frameOverrunMs | ms | 140.392625 | 250.710369 | 302.721047 | 389.269429 | 302 |
| workspace_switch | frameCount | count | 28.5 | 36.2 | 37.1 | 37.82 | 10 |
| backtest_lab_run | frameDurationCpuMs | ms | 59.363372 | 78.601600 | 82.540875 | 86.342953 | 110 |
| backtest_lab_run | frameOverrunMs | ms | 59.640841 | 84.143814 | 90.553885 | 101.214337 | 110 |
| backtest_lab_run | frameCount | count | 11 | 12.1 | 12.55 | 12.91 | 10 |

- TTID but not TTFD is emitted (the app does not call `reportFullyDrawn`); TTFD is `NOT MEASURED` in the report.
- `TraceSectionMetric("FotChartDraw")` recorded 696–700 chart draws per 100-gesture iteration (median 700, 10 iterations) and median 966.22 ms summed draw-section time, which confirms the benchmark-only trace section is active in the `benchmark` build type.
- Report-only budget comparison (reference column `mid-range phone`, `enforced=false`): chart pan/zoom `frameDurationCpuMs` P50/P90/P99 and `frameOverrunMs` P95 and cold-start TTID P50 are `EXCEEDED`; all other rows are `NOT MEASURED` or report-only. This is expected for a 2-core software-rendered emulator and is **not acceptance evidence**; no performance fix was made (excluded; owners C01/Q02).
- Files: `fot-v5/delivery/evidence/G02/perf_report.json` and `.md` (the full schema-v1 report), plus this table.

## 7. Baseline profile evidence

- Generator: `BaselineProfileGenerator` (`BaselineProfileRule.collect`), run on the same API 35 AOSP emulator after `adb root`, with `-e androidx.benchmark.enabledRules BaselineProfile -e androidx.benchmark.suppressErrors EMULATOR`.
- Instrumentation result: `OK (1 test)`, `Time: 186.852`; total run time 186,745,374,333 ns.
- Produced file: `fot-v5/delivery/evidence/G02/BaselineProfileGenerator_generate-baseline-prof.txt` — 2,428,386 bytes, 23,809 lines, 844 `Lcom/fot` class entries, 3,841 `HSPL` lines; SHA-256 `5e62ad5095a08992190165061db1550cacaf446d0767e0cb7e6d852541b617bf`.
- The generated profile is stored as delivery evidence only and is not wired into the app build.

## 8. JankStats and tracing runtime checks

- Debug JankStats: installed debug APK (`DEBUG=true`, `FOT_PERF_TRACING=true`), launched terminal, generated load (4 `yes` processes on the emulator) and swiped the chart. Logcat showed tag `FotJankStats`: 6 jank lines, e.g. `D FotJankStats: jank frameDurationUiMs=49.57 states=[]`, `34.44`, `37.59`. `states` is empty because no state provider is attached (out of G02 scope).
- Found and fixed during this check: the first implementation called `JankStats.createAndTrack(window)` in `onCreate`, which crashed debug builds with `IllegalStateException: window.peekDecorView() is null`. It now starts in `onResume` and stops in `onPause`/`onDestroy` (F-G02-01).
- Tracing gating is shown by the BuildConfig table in §4; the benchmark run in §6 confirms `FotChartDraw` is active in the `benchmark` build type.

## 9. CI behaviour

- Existing steps (guard/artifact scans, Python/Go tests, unit tests, debug build, Roborazzi verify, lint, artifact upload) are unchanged; workflow permissions remain `contents: read`.
- Build step now runs `:app:assembleDebug :app:assembleBenchmark :benchmark:assembleBenchmark :spike:chartbench:assembleDebug`.
- New step `JVM chart-layer micro-benchmark (report-only, JVM — NOT ACCEPTANCE)`: `./gradlew :core:p23:chartLayerBenchmark --console=plain` (prints 600-bar time/allocation metrics and writes `core/p23/build/reports/perf/`).
- New step `Performance report`: `python3 tools/v5/perf_report.py --out-dir benchmark/build/reports/perf`; with no device output it writes a `NOT RUN` report and exits 0.
- New manual `workflow_dispatch` input `run_device_smoke` (default false): when true, two Gradle Managed Device steps run on `pixel6Api35` with `swiftshader_indirect` — Macrobenchmark (`androidx.benchmark.enabledRules=Macrobenchmark`) and Baseline Profile (`androidx.benchmark.enabledRules=BaselineProfile`). Both are labelled **EMULATOR — NOT ACCEPTANCE**.
- Artifact upload adds `core/p23/build/reports/perf/`, `benchmark/build/reports/perf/`, `benchmark/build/outputs/managed_device_android_test_additional_output/`, `benchmark/build/outputs/androidTest-results/`.
- `fot-v5/10_QA_FRAMEWORK.md` §8 lists the G02 commands and states the report-only/emulator labelling rules.

## 10. Local verification runs (Linux x86_64, JDK 21 Temurin, Android SDK 36 / build-tools 36)

- `./gradlew :core:p23:chartLayerBenchmark`: **BUILD SUCCESSFUL**; output in §5.
- Final combined build on the final source content: `./gradlew :core:p23:test :app:assembleRelease :app:assembleBenchmark :benchmark:assembleBenchmark` → **BUILD SUCCESSFUL in 4 m 52 s** (564 tasks).
- `:core:p23:test`: **126 tests, 0 failures, 0 errors, 0 skipped** (18 test classes), including the new benchmark source set compiled in `:core:p23:testClasses`.
- `:app:assembleRelease`: **BUILD SUCCESSFUL**; release BuildConfig `DEBUG=false`, `FOT_PERF_TRACING=false`; release merged manifest has 0 `<profileable>` entries.
- `:app:assembleBenchmark` / `:benchmark:assembleBenchmark`: **BUILD SUCCESSFUL**; benchmark BuildConfig `DEBUG=false`, `FOT_PERF_TRACING=true`; benchmark manifest has `<profileable android:shell="true" />`; the `testedAbi` warning is gone.
- `:app:assembleDebug`: **BUILD SUCCESSFUL** (2 m 18 s on the rebuild after the JankStats fix; debug BuildConfig `DEBUG=true`, `FOT_PERF_TRACING=true`); debug APK installed on the API 35 emulator and JankStats verified (§8).
- `./gradlew :app:verifyRoborazziDebug --tests '*ScreenshotsTest*'`: **BUILD SUCCESSFUL in 4 m 30 s**; 743 tests, 0 failures, 2 skipped (F-G01-01, unchanged); 0 tracked files changed under `app/src/test/screenshots/`.
- Guard scans: `tools/phase2..24/scan_*.py`, `tools/phase2..24/verify_artifacts.py`, `fot-p1/tools/validate_p1.py`, `python3 tools/v5/contrast_check.py`: all **exit 0 / PASS**.
- GMD Gradle task `:benchmark:pixel6Api35BenchmarkAndroidTest`: **NOT RUN to completion locally** (see below). The same tests were executed with `am instrument` on the GMD-created API 35 AVD: Backtest Lab passed (166.181 s); warmStart, coldStart and terminalPanZoom passed; workspaceSwitch failed once (the "Main Dashboard" title is under the status bar, so the wait was changed to a visible section label) and passed after the fix (91.324 s); Baseline Profile generator passed (186.852 s).
  - First GMD attempt failed because the host lacked `libX11.so.6` for the emulator binary (environment limitation). Local copies of `libX11`, `libxcb`, `libxau`, `libxdmcp` and `libX11-xcb` were extracted into ignored `build/tmp/x11` and passed through `LD_LIBRARY_PATH`, after which the emulator started and booted.
  - Second GMD attempt started the emulator but the Gradle daemon was killed while the emulator used ~3.4 GB in the 8 GB container (`Gradle build daemon disappeared unexpectedly`). To avoid claiming a GMD run that did not finish, the journeys and profile generation were run directly through `adb shell am instrument` on that emulator. CI GMD smoke still needs a runner with KVM and sufficient memory; it remains optional/manual and labelled non-acceptance.
- Physical-device performance and acceptance runs: **NOT TESTED** (no physical device; Q02/V5-DEC-05).
- Full CI: recorded in the PR Evidence Report with run ID and conclusion copied from GitHub.

## 11. Findings and open items (not fixed here unless noted)

| ID | Severity | Finding | Owner / disposition |
|---|---|---|---|
| F-G02-01 | High (debug crash, fixed in G02) | `JankStats.createAndTrack(window)` in `onCreate` threw `window.peekDecorView() is null` and crashed debug builds. Fixed by creating JankStats in `onResume` and disabling tracking in `onPause`/`onDestroy`; verified on emulator (§8). | Fixed in this package. |
| F-G02-02 | Medium (UiAutomator visibility, pre-existing layout) | Quant OS title `FOT QUANT OS` and Dashboard title `Main Dashboard` render under the status-bar region on the Pixel 6 AVD; UiAutomator treats them as not visible (`By.text` never matches), so the journeys wait for visible content labels (`Live Chart`, `Needs attention`) instead. | D02/N03 layout owners; G02 journey helpers avoid these titles. |
| F-G02-03 | Low (tooling) | `:benchmark:connectedBenchmarkAndroidTest` ignores a running emulator whose id is marked `GradleManagedDevice` (AGP behaviour); use the GMD task for managed devices or a non-GMD connected emulator. Documented in `10_QA_FRAMEWORK.md` §8. | Documented; no code change. |
| F-G02-04 | Informational | Emulator measurements exceed the mid-range budgets (software GPU, 2 cores) and are labelled **EMULATOR — NOT ACCEPTANCE**. No thresholds were enforced; performance work belongs to C01 and Q02. | C01 / Q02. |
| F-G02-05 | Low | Release build type has `FOT_PERF_TRACING=false`, so `FotPerfTrace.trace` returns the block directly and emits no section; the gated call sites remain in release until R8/minify is configured (Q03). | Q03. |
| F-G02-06 | Low | Macrobenchmark reports only TTID, not TTFD (the app does not call `reportFullyDrawn`); TTFD is `NOT MEASURED` in the report. | Future app instrumentation package. |
| F-G02-07 | Informational | The generated baseline profile is stored as evidence, not wired into the app build; shipping a baseline profile requires a later package/Q03. | Q03 / C01. |

## 12. Evidence Report (09 §5 template)

### 1. Identity
- Branch / base commit / head commit: `v5/g02-performance-harness` / `cc9b585` / head commit recorded in the PR.
- PR link: draft PR opened from this branch.
- CI run ID(s) and conclusion: copied from GitHub into the PR description after the run (not predicted here).

### 2. Scope delivered
| Scope item (from prompt §6) | Done? | Evidence (file:line, test name) |
|---|---|---|
| 1. `:benchmark` Macrobenchmark module (5 journeys) | Yes | `benchmark/build.gradle.kts`; `benchmark/src/main/java/com/fot/benchmark/{StartupBenchmarks,TerminalBenchmarks,BacktestLabBenchmark,FotJourneys}.kt`; report §6 |
| 2. Baseline-profile generator | Yes | `benchmark/src/main/java/com/fot/benchmark/BaselineProfileGenerator.kt`; profile evidence §7 |
| 3. Tracing around chart draw, layer build, replay step (debug+benchmark) | Yes | `core/designsystem/.../perf/FotPerfTrace.kt`; `ChartPaneView.kt`; `InstitutionalTerminalController.kt`; BuildConfig table §4; `FotChartDrawCount`/`FotChartDrawSumMs` in §6 |
| 4. JankStats debug-only to logcat with stable tag | Yes | `MainActivity.kt`; runtime logcat check §8 (`FotJankStats`, 6 jank lines) |
| 5. JVM micro-benchmark at 600 bars (allocation count + time) | Yes | `core/p23/.../benchmark/ChartLayerBenchmark.kt`; `:core:p23:chartLayerBenchmark`; §5 |
| 6. GMD configuration for CI smoke, labelled EMULATOR — NOT ACCEPTANCE | Yes (configured; local Gradle run not completed, equivalent am-instrument run on GMD AVD) | `benchmark/build.gradle.kts` (`pixel6Api35`); CI workflow steps; report label; §10 |
| 7. Performance budget file from `10 §4`, report-only | Yes | `tools/v5/perf_budgets.json`; `tools/v5/perf_report.py`; §3, §6 |

### 3. Acceptance criteria
| # (from prompt §17) | PASS / FAIL / NOT RUN / NOT TESTED | Evidence |
|---|---|---|
| 1. `:benchmark` builds in CI | PASS (local build; CI result in PR) | `:benchmark:assembleBenchmark` BUILD SUCCESSFUL; CI build step updated; CI run ID in PR |
| 2. JVM chart-layer micro-benchmark runs in CI and prints allocations and time for 600 bars | PASS (local); CI step added and result in PR | `:core:p23:chartLayerBenchmark` output §5; CI step `JVM chart-layer micro-benchmark (report-only, JVM — NOT ACCEPTANCE)` |
| 3. Macrobenchmark run on at least one environment produces schema-v1 report with environment labelled | PASS (emulator only; **EMULATOR — NOT ACCEPTANCE**) | `fot-v5/delivery/evidence/G02/perf_report.json` (13 result rows, 5 journeys, environment with `emulator=true`, label `EMULATOR — NOT ACCEPTANCE`); §6 |
| 4. Baseline profile generator produces a profile file | PASS | `fot-v5/delivery/evidence/G02/BaselineProfileGenerator_generate-baseline-prof.txt` (2,428,386 bytes, SHA-256 above); §7 |
| 5. No change to G01 baselines; release build unaffected (build-type inspection) | PASS | G01 verify 743 tests / 0 failures / 2 skipped, 0 changed baselines; release BuildConfig `FOT_PERF_TRACING=false`, 0 `<profileable>`; §4 |

### 4. Tests
- New checks (not JUnit tests in the app): JVM micro-benchmark task; Macrobenchmark journeys on emulator; BaselineProfileGenerator; runtime JankStats logcat check; report generator manual runs (sample file + NOT RUN).
- Existing tests modified: none. G01 verify run: 743 tests, 0 failures, 2 skipped (known F-G01-01). `:core:p23:test`: 126 tests, 0 failures, 0 errors, 0 skipped.
- Commands and summarized output: §10 and the PR body (CI run ID, conclusion).

### 5. Visual evidence
- No UI change intended. G01 baselines: 0 tracked differences; `verifyRoborazziDebug --tests '*ScreenshotsTest*'` BUILD SUCCESSFUL in 4 m 30 s (743 tests, 0 failures, 2 skipped).
- Not viewed: no new screenshots were produced for G02 (no UI change).

### 6. Performance evidence
- Measurements and environments: JVM chart-layer micro-benchmark (§5; JVM — NOT ACCEPTANCE); Macrobenchmark emulator run (§6; **EMULATOR — NOT ACCEPTANCE**); baseline profile (§7).
- Environment caveats: emulator is a 2-core software-GPU AVD; no physical device run; no performance fixes. Numbers are report-only and must not be cited as acceptance evidence.

### 7. Guard scans
- `tools/phase2..24/scan_*.py`, `tools/phase2..24/verify_artifacts.py`, `fot-p1/tools/validate_p1.py`: all PASS (exit 0).
- `python3 tools/v5/contrast_check.py`: PASS; `python3 tools/v5/perf_report.py`: RAN (emulator input) and NOT RUN (no input) both exit 0.

### 8. Deviations and open items
- Local GMD Gradle task did not complete (host missing libX11, then 8 GB container memory pressure killed the Gradle daemon with the emulator running); journeys/profile were run via `am instrument` on the GMD-created API 35 AVD instead. CI GMD smoke step is configured and optional.
- JankStats start moved from `onCreate` to `onResume` after the first runtime check exposed a debug crash (F-G02-01).
- UiAutomator journey helpers wait on visible labels instead of titles hidden under the status bar (F-G02-02).
- Generated profile stored as evidence, not wired into the app build (F-G02-07).
- No new decisions; no acceptance thresholds enforced.

### 9. Honesty statement
- No live execution path added: yes — only benchmark/test/tracing/JankStats code; no order or broker path (diff inspected).
- No synthetic data labelled live: yes — journeys use the existing synthetic demo feed; the report labels the build/run as emulator non-acceptance.
- No test skipped or weakened: yes — no test files changed; G01 verify still shows the same 2 known F-G01-01 skips.
