# Phase 2 — Chart Renderer Technical Spike Report

**Decision D13-05 remains UNDECIDED.** Nothing in this report is an approval or a renderer selection. It records what was built, what was (and was not) measured, and the current recommendation for the owner to review.

## 1. Candidates and status

| Candidate | Version in spike | Integration status | Benchmark status |
|---|---|---|---|
| Vico (`com.patrykandpatrick.vico:compose-m3`) | **3.2.3** | Compiles and is wired in `:spike:chartbench` (Compose `CartesianChartHost` + `CandlestickCartesianLayer`, `candlestickModel`) | **NOT TESTED** (no emulator/device) |
| MPAndroidChart (`com.github.PhilJay:MPAndroidChart`) | **v3.1.0** (JitPack, group-scoped repository) | Compiles and is wired (`CandleStickChart` in `AndroidView`, `CandleDataSet`/`CandleEntry`) | **NOT TESTED** (no emulator/device) |
| TradingView Lightweight Charts (WebView) | **5.4.0** standalone production JS (199,981 bytes, bundled offline asset + Apache-2.0 `LICENSE.txt`) | Compiles and is wired (`WebView` loading `file:///android_asset/lightweight-charts/index.html`; JS `createChart` + `addSeries(CandlestickSeries)`; JS→Kotlin bridge `FotChartBridge`) | **NOT TESTED** (no emulator/device) |
| SciChart Android | — | Not integrated, not downloaded, no licence purchased | **NOT TESTED** (commercial; excluded without budget approval) |

**Version-compatibility finding (evidence):** Vico **3.4.0** (named in P1 D13 options) fails `checkDebugAarMetadata` against the verified compileSdk 36 baseline: `com.patrykandpatrick.vico:compose-m3-android:3.4.0` requires compileSdk **37** or later; AGP 8.13.2's maximum recommended compileSdk is 36. Vico 3.3.0 and its pre-releases also declare `minCompileSdk=37`; 3.2.0–3.2.3 declare `minCompileSdk=36`. The spike therefore evaluates 3.2.3. Using Vico 3.4.x requires an owner-approved baseline upgrade (AGP + compileSdk 37), which is outside Phase 2's verified baseline. MPAndroidChart v3.1.0 resolved from JitPack; P1 mentions a v4.0.1 line — coordinates and maintenance must be verified before any approval.

## 2. Environment

| Item | Value |
|---|---|
| Environment | Linux cloud container, 2 vCPU, 3,910 MiB RAM, no swap |
| JDK | Temurin 21.0.13.1+2 (build toolchain); Java 17 bytecode target |
| Android SDK | `platforms;android-36`, `build-tools;35.0.0` and `36.0.0`, `platform-tools`; **no `emulator` package, no system images, no connected device, no AVD** |
| Spike app | `spike/chartbench/build/outputs/apk/debug/chartbench-debug.apk` (12,483,234 bytes) — built successfully with `./gradlew :spike:chartbench:assembleDebug` |
| Spike permissions | **None** (no INTERNET permission); network access is impossible by manifest; only local assets are loaded |
| Screenshots | **NOT TESTED** — no rendered spike screenshots (no emulator/device). The app renders the selected candidate when launched manually. |

## 3. Benchmark methodology (reproducible harness)

`spike/chartbench/src/main/java/com/fot/spike/chartbench/ChartBenchActivity.kt`

- **Dataset:** identical synthetic OHLC bars for every candidate from `SyntheticCandles.generate(count = N, timeframeMinutes = 5)` in `:core:charts` — `seed = 42`, `startPrice = 1.0850`, default volatility 0.0009%, volume base 5,000, ending at the fixed fixture timestamp `2026-12-15T00:00:00Z` (`1_797_292_800_000`). Sizes: **30,000** and **100,000** bars, generated once per size and reused for all three candidates on the same device run.
- **Sequence per candidate/size (same device, same run):** switch candidate view → load dataset → wait for first frame(s) → record result → append JSON line to `files/bench_results.jsonl` and logcat tag `FOT_CHARTBENCH` → `FOT_CHARTBENCH_DONE` at end.
- **Metrics recorded per result** (all wall-clock from `System.nanoTime()` unless noted):
  - `dataGenMs` — shared synthetic dataset generation time.
  - `dataPrepMs` — candidate-specific model/entry construction (Vico: boxed `Double` lists for open/close/low/high; MPAndroidChart: `ArrayList<CandleEntry>` + `CandleDataSet` + `CandleData`; Lightweight Charts: compact JSON `[[unixSec,o,h,l,c],…]` string for the bridge).
  - `renderMs` — Vico: `modelProducer.runTransaction { candlestickModel(...) }` wall time; MPAndroidChart: `setData + notifyDataSetChanged + invalidate`; Lightweight Charts: JS `series.setData(data)` measured with `performance.now()`.
  - `toFirstFrameMs` — Vico: transaction + next `Choreographer` frame callback; MPAndroidChart: two `Choreographer` frame callbacks after invalidate; Lightweight Charts: Kotlin call to bridge-result (includes JSON parse/map + setData + two animation frames + bridge overhead).
  - `panZoomMs` — MPAndroidChart: average of 5 scripted `moveViewToX(+400)` + `invalidate` + frame; Lightweight Charts: `timeScale().setVisibleLogicalRange({from: len-240, to: len-1})` to next frame; Vico: **not scripted (null / NOT TESTED)**.
  - `mainThreadCpuMs` — `Debug.threadCpuTimeNanos()` delta around prep/set/pan calls on the calling thread (Vico, MPAndroidChart); Lightweight Charts: null (JS thread timing only, exposed as JS `parseAndMapMs`, `renderToFrameMs`, `logicalRangePanZoomMs`, `jsHeapMB`).
  - `javaHeapAfterMB` — `Runtime.totalMemory() - freeMemory()` after render; `processPssAfterMB` — `Debug.getMemoryInfo().totalPss`.
  - Notes string records method caveats.
- **How to run once a device/emulator is available:**
  ```bash
  adb install -r spike/chartbench/build/outputs/apk/debug/chartbench-debug.apk
  adb shell am start -n com.fot.spike.chartbench/.ChartBenchActivity --ez autorun true
  adb logcat -s FOT_CHARTBENCH   # or: adb exec-out run-as com.fot.spike.chartbench cat files/bench_results.jsonl
  ```
  Single-candidate screenshot/render mode: `--es candidate vico|mpandroidchart|lightweight-charts --ei bars 30000|100000 --ez render_only true`, then `adb exec-out screencap -p > <name>.png`.
- **Harness limitations:** scripted pan is programmatic (not recorded touch gestures); frame callback timing marks the UI frame boundary, not GPU completion; Lightweight Charts timing is inside WebView JS and includes bridge marshalling only in `toFirstFrameMs`; Vico pan/zoom and multi-pane/overlay benchmarks are not scripted in the current harness.

## 4. Raw results

**On-device benchmark results: NOT TESTED.** No emulator package/system image is installed in this environment, `/dev/kvm` is present but an emulator + system image download (~2 GB) could not be provisioned and booted within the 3.9 GB / 2 vCPU container safely alongside Gradle builds. No numbers are fabricated. `fot-p2/benchmarks/` therefore contains only the harness location and this NOT TESTED record; re-run instructions are above.

| Metric | Vico 3.2.3 | MPAndroidChart v3.1.0 | Lightweight Charts 5.4.0 (WebView) | SciChart |
|---|---|---|---|---|
| 30,000 bars: data prep / render / first frame | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED |
| 100,000 bars: data prep / render / first frame | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED |
| Pan/zoom responsiveness (scripted) | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED |
| Java heap / process PSS after load | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED |
| Main-thread CPU time | NOT TESTED | NOT TESTED | NOT TESTED (JS-side timers only) | NOT TESTED |
| Multi-pane behaviour | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED |
| Drawing/annotation support | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED |
| Offline rendering | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED |
| Screenshots (30k/100k) | NOT TESTED | NOT TESTED | NOT TESTED | NOT TESTED |

## 5. Capability, integration and licence assessment (static / documentation-based; runtime claims marked NOT TESTED)

| Criterion | Vico 3.2.3 | MPAndroidChart v3.1.0 | Lightweight Charts 5.4.0 (WebView) | SciChart |
|---|---|---|---|---|
| Licence | Apache-2.0 | Apache-2.0 | Apache-2.0 (bundle header + `LICENSE.txt`) | Commercial (~$1,349/developer/year per P1 research; not purchased) |
| Android/Compose integration (verified by compile) | Compose-native: `CartesianChartHost`, `rememberCartesianChart(rememberCandlestickCartesianLayer())`, `CartesianChartModelProducer.runTransaction { candlestickModel(...) }` — compiles in spike | Classic Android View; embedded via `AndroidView`; `CandleStickChart` + `CandleDataSet` — compiles in spike | WebView + bundled JS asset; Kotlin↔JS bridge; offline asset loading; no network permission — compiles in spike | Not integrated |
| Candlestick support | Yes (CandlestickCartesianLayer) | Yes (CandleStickChart) | Yes (`addSeries(CandlestickSeries)`) | Yes (commercial) |
| Multi-pane | Compose composition of multiple chart hosts/panes possible; **NOT TESTED at scale** | Multiple chart views; **NOT TESTED at scale** | Possible via multiple chart instances/panes in HTML/JS; **NOT TESTED** | Commercial strength; **NOT TESTED** |
| Overlay extensibility | Compose layers/components; line/column/marker layers; requires verifying API stability across versions | Marker/dataset/axis APIs; older API style; requires custom work for complex financial overlays | Rich JS API (series, price lines, primitives/plugins, markers, crosshair) inside WebView | Strong annotation/overlay tooling (vendor claim) |
| Drawing/annotation tools | No built-in interactive drawing toolkit found in docs; custom Compose overlay needed; **NOT TESTED** | No built-in interactive drawing toolkit; custom view overlay needed; **NOT TESTED** | No built-in drawing-tool UI; requires JS primitives/custom layer; **NOT TESTED** | Strong built-in annotation tooling (vendor claim, not evaluated) |
| Offline | Fully on-device (library) | Fully on-device (library) | Works offline **if** JS/CSS assets bundled (done: 199,981-byte standalone asset); **runtime NOT TESTED** | On-device (library) |
| Accessibility | Compose semantics can be attached to host; canvas internals need table/text alternative; **NOT TESTED with TalkBack** | View-based chart accessibility custom work needed; table alternative needed; **NOT TESTED** | WebView content accessibility is weak for charts; native host needs alternative; **NOT TESTED** | Vendor accessibility claims; **NOT TESTED** |
| Version/maintenance | 3.4.0 latest (requires compileSdk 37); 3.2.3 compatible with baseline; active version line; frequent minor releases. Upgrading baseline needed for latest | v3.1.0 is the commonly distributed JitPack release; P1 cites a v4.0.1 line — release cadence and coordinates need verification; older codebase risk | Active TradingView project, frequent releases (5.4.0 current in Dec 2026); standalone bundle pinned and auditable | Commercial vendor with paid support |
| WebView / security overhead | None | None | WebView process/memory/battery, JS bridge surface, asset version pinning; spike has zero permissions and local assets only | None |
| Binary size impact | Library adds Compose UI code (spike APK 12.5 MB includes all three candidates) | Adds chart library | Adds 200 KB JS asset + WebView runtime (system) | Commercial AAR (not tested) |

## 6. Known limitations

- No on-device or emulator measurements exist; all performance criteria (30k/100k latency, pan/zoom responsiveness, memory, CPU) are **NOT TESTED**.
- Multi-pane rendering, drawing/annotation tooling and real-dataset (licensed) behaviour were not evaluated.
- Vico 3.4.0/3.3.x cannot compile on the verified compileSdk 36 baseline; either evaluate 3.2.3 or obtain baseline-upgrade approval.
- MPAndroidChart distribution depends on JitPack; v4.x line unverified.
- Lightweight Charts requires a WebView and JS bridge; chart accessibility would rely on native alternatives (the app already provides a table/text alternative pattern).
- Harness timings are scripted, not touch-recorded; GPU frame completion is not measured.

## 7. Recommendation (NOT an approval — D13-05 stays UNDECIDED)

1. **Do not select a renderer yet.** Run `:spike:chartbench` on a representative reference phone and tablet (including a low/mid-range device) with the autorun command above and capture 30k/100k numbers and screenshots before any decision.
2. **Provisional direction from static evidence only:** keep the renderer-neutral contract; weight Vico 3.2.3 (Compose-native, Apache-2.0) against Lightweight Charts (strongest financial charting UX/licence profile, but WebView overhead) for Phase 4 once measurements exist. Treat MPAndroidChart as the legacy option pending maintenance/licence verification. Consider SciChart only if measured native drawing/multi-pane requirements fail and budget is approved.
3. Regardless of choice, drawings, overlays and chart data stay in renderer-neutral models (`:core:charts`), and every chart surface retains a table/text alternative for accessibility and tests.
4. Owner decision inputs needed: acceptable WebView use, target minimum device performance, drawing/multi-pane must-haves, commercial budget, and baseline upgrade appetite (for Vico 3.3+).

**D13-05 status after Phase 2: UNDECIDED.**
