# G02 Evidence Files (EMULATOR / JVM — NOT ACCEPTANCE)

All files here were produced by local runs on 2026-12-18 in the Linux x86_64 workspace
(JDK 21 Temurin, Android SDK 36 / build-tools 36), except where noted. They are evidence for
G02 and are **not** physical-device acceptance evidence.

## JVM chart-layer micro-benchmark (JVM — NOT ACCEPTANCE)

- `chart_layer_micro_benchmark.json` / `.md` — copied from `core/p23/build/reports/perf/` after
  `./gradlew :core:p23:chartLayerBenchmark` (600 bars, 30 warmup, 30 measured iterations,
  5 allocation-count iterations in a child JVM with `-XX:-UseTLAB` + JFR allocation events).
- Environment: Eclipse Adoptium 21.0.13.1, Linux 7.0.0-38-generic amd64, 4 processors.

## Macrobenchmark emulator run (EMULATOR — NOT ACCEPTANCE)

- `perf_report.json` / `.md` — schema-v1 report from
  `python3 tools/v5/perf_report.py --benchmark-dir build/tmp/device-bench-runs --out-dir benchmark/build/reports/perf`.
- `raw/device-backtest-benchmarkData.json` — raw `com.fot.benchmark-benchmarkData.json` from
  `BacktestLabBenchmark#backtestLabRunToResult` (10 iterations; SHA-256 `758249113382b95bca707f362e1625d96530475d1eb6c1aa4fb9e808b7496a33`).
- `raw/device-startup-terminal-benchmarkData.json` — raw JSON from
  `StartupBenchmarks` (`warmStart`, `coldStart`) + `TerminalBenchmarks#terminalPanZoom100Gestures`
  (10 iterations each; SHA-256 `6547502e13e00e5c7deb20ce295922f427e72a7014af5ed4a1c1d066269a8f00`).
- `raw/device-workspace-benchmarkData.json` — raw JSON from
  `TerminalBenchmarks#workspaceSwitch` (10 iterations; SHA-256 `9cfed763e9c24040a1623f43488a31c4c8908d6ddc5c0e86e71e02d1ab5b00dd`).
- Method: executed with `adb shell am instrument -w -e androidx.benchmark.enabledRules Macrobenchmark -e androidx.benchmark.suppressErrors EMULATOR` on the GMD-created Pixel 6 API 35 AVD (`dev35_default_x86_64_Pixel_6`) because the local 8 GB container could not finish the Gradle GMD task. Environment copied from the raw `context`: model `Android SDK built for x86_64`, device `emu64x`, API 35, fingerprint `Android/sdk_phone64_x86_64/emu64x:15/AE3A.240806.019/12368160:userdebug/test-keys`, app build type `benchmark`, compilation mode `run-from-apk`, 2 CPU cores, 2,593,685,504 bytes RAM.

## Baseline profile

- `BaselineProfileGenerator_generate-baseline-prof.txt` — profile produced by
  `BaselineProfileGenerator#generate` (`BaselineProfileRule.collect`) on the same API 35 AOSP
  emulator after `adb root`, with `-e androidx.benchmark.enabledRules BaselineProfile`.
  2,428,386 bytes, 23,809 lines, 844 `Lcom/fot` class entries, 3,841 `HSPL` lines.
  SHA-256 `5e62ad5095a08992190165061db1550cacaf446d0767e0cb7e6d852541b617bf`.
  Stored as delivery evidence only; not wired into the app build.
