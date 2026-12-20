# 03 — Charts, Performance and Quality-Assurance Audit

Scope: directive §5 (charts and data visualisation, performance), §9 (master QA). Evidence rules: `00 §2`.

## 1. Chart stack

- **Renderer:** custom Jetpack Compose `Canvas`. One `Canvas` per pane in `feature/workspace/.../terminal/ChartPaneView.kt` (1,223 lines) over the geometry and viewport engine in `core/charts/engine/ChartEngine.kt`. Institutional overlays (`InstitutionalChartLayer`) draw into the same canvas.
- **Decision status:** D13-05 (Chart renderer) is still **UNDECIDED**. P2 built a spike harness for Vico 3.2.3, MPAndroidChart 3.1.0 and Lightweight Charts 5.4.0 (`spike/chartbench`), but on-device benchmarks were never run (`fot-p2/07`). In practice every chart since P2.1 is custom Canvas. The roadmap treats the custom renderer as the de facto choice and asks the owner to record that (`11`, linked to D13-05).
- **Viewport:** visible-window rendering with `MIN_VISIBLE_BARS = 12`, `MAX_VISIBLE_BARS = 600` (`ChartEngine.kt:370-371`). There is no level-of-detail aggregation, so multi-year historical datasets cannot be viewed zoomed out beyond 600 bars.

## 2. Chart capability inventory against directive §5

| Directive item | Status | Evidence / gap |
|---|---|---|
| Candlestick rendering | PRESENT | Candles, OHLC, line types in shell B; correctness of intrabar wick drawing verified by screenshot only |
| Multi-timeframe charts | PRESENT | Multi-pane layouts (shell B Workspace). **V5 C03:** higher-timeframe overlay on a lower-timeframe pane (`core/charts/htf/HigherTimeframe.kt`, layer `htf_overlay`, off by default), aggregated from the same series and point-in-time: the developing HTF bar shows data up to the current bar only. Daily periods follow local midnight, so DST is handled. |
| Footprint charts | PARTIAL | Footprint cells drawn in canvas, capped at 10 bars × 12 levels (genuine) or 4 levels (approximation) (`fot-p2.3.1/13`); "approx" cells greyed. Data is synthetic/approximated (`02 §2`). **V5 H03:** historical tick, trade and quote datasets now replay into the footprint engine with a per-layer quality (GENUINE / INFERRED / APPROXIMATED / UNAVAILABLE) for C02's legend. The engine side is done; the chart replay UI follows in W06. **V5 C02:** each layer now carries that quality state on the chart model. Approximated cells use the `approximation` role with a "≈" glyph, and the legend gives the reason. |
| Bid/Ask volume | PARTIAL | Footprint ladder panel; data limitation as above |
| Delta and cumulative delta | PRESENT (synthetic data) | **V5 C02:** delta histogram and CVD line panes below the price plot. Each pane has its own axis and zero line (`PaneAxis`, `FlowPaneLayout`) and can be toggled. Pane height is adjustable within 8–24% of the canvas and, since N05, persists in the layout store (`flowPane.<layerId>`). The CVD strip that shared the price plot is gone. |
| Volume profile | PRESENT | POC/VAH/VAL/HVN/LVN levels and histogram |
| HVN / LVN visualisation | PRESENT | Labels collide (V-02) |
| Adaptive Dual HVN | PRESENT | **V5 C02:** profile A is drawn solid and profile B dashed (`ChartLevelLine.stroke`), so they differ in grayscale. Each profile has its own legend row and quality state. |
| Liquidity levels | PARTIAL | DOM heat bands only when book snapshots exist (they never do today); sweep markers. **V5 C02:** without book data the layer is UNAVAILABLE, and the legend gives the reason. |
| Large-trade markers | PRESENT | Diamonds and hatched PROXY markers |
| Market-structure overlays | PRESENT | BOS / sweep markers, capped at 8 (labels show raw enums, V-03) |
| Session boundaries | PARTIAL | Session levels and labels; session shading colours exist in `FotColors` only |
| Historical replay | PRESENT | Replay index, step ±1/±5, point-in-time guard |
| Research annotations | PRESENT | **V5 C03:** a drawing can carry `evidenceRef` (Run Card, experiment, hypothesis or ledger claim) bound to the dataset id and fingerprint. It opens a read-only detail in a sheet (Compact) or side panel (Expanded); a missing item shows "Reference not found", a re-imported dataset shows "Dataset changed". Drawings store schema 2, with a v1 migration and `.v1-bak` copy. |
| Strategy entries and exits | PRESENT | **V5 C03:** one `TradeOverlaySpec` (`core/charts/overlay`) for backtest, replay and paper: entry, exit, partial exit, stop, trailing stop and target glyphs, and a bracket shaded by outcome (`06 §1.3`). The backtest trade list and the chart bracket highlight each other. |
| Risk and position overlays | PRESENT (paper engine) | Risk overlays in shell B. **V5 C03:** open paper position overlay: entry line, size label, stop and target from the Risk Engine decision, unrealized R from the engine's risk per unit. It reads engine output only. The Institutional paper ticket is not yet drawn (W06). |

**Time axis (S1):** `formatTimeLabel` produces `97d 06:00`-style labels: day index since epoch modulo 100 plus UTC clock (`ChartPaneView.kt:763-770`). Every chart in every shell inherits this.

**Text and label layout (S1):** all canvas text goes through `drawLabel` (28 call sites), which clamps to bounds but does no collision avoidance or priority. That causes the overprinting in V-02 and V-04.

## 3. Rendering implementation findings

| Finding | Evidence | Impact |
|---|---|---|
| A new `android.graphics.Paint` is allocated on every label draw | `ChartPaneView.kt:750-761` inside `DrawScope.drawLabel` | Allocation during draw on every frame (28 call sites), which adds GC pressure during pan and zoom |
| No `drawWithCache`, no `rememberTextMeasurer`, no `derivedStateOf` in the pane | grep counts: 0 / 0 / 0 | Text measurement and path building repeat every frame; static layers (grid, profile histogram) are not cached |
| Two palettes in one canvas | Series colours from `FotColors` (`ChartPaneView.kt:740-747`); overlays from `InstitutionalChartPalette` | Inconsistent market semantics (two greens/reds) |
| Gestures | `detectTransformGestures` for pan/zoom (`ChartPaneView.kt:261-263`); drawing-tool gestures separate | Functional; mouse wheel, trackpad and keyboard zoom are not handled (desktop) |
| Accessibility | Pane has a `contentDescription` semantics block; a table alternative exists in shell B | Good basis; Institutional Terminal has no table alternative |

### 3.1 V5 C01 status (renderer correctness)

| Finding | Status after C01 | Evidence |
|---|---|---|
| V-01 day-index time labels (`97d 06:00`) | FIXED | `TimeAxisTicks` (`core/charts/.../layout/AxisTicks.kt`): fixed calendar ladder over bar open times, `Fri 21:00` / `Mon 00:00`, `Dec 15` at day zoom; "UTC" in the axis corner. `C01ChartInstrumentTest.timeAxisNeverShowsDayIndexLabelsAndNamesItsZone`, `AxisTicksTest` (weekend, DST, year boundary) |
| V-02 overprinted level labels | FIXED | `LabelLayout.place` (priority: last price > crosshair > position/risk > POC > VAH/VAL > HVN/LVN > session > structure > other). Price axis, time axis and in-plot level labels go through it. `LabelLayoutTest` property test (1,500 random cases, no intersections) |
| V-03 raw enums and truncated prices | FIXED | Enum labels through `EnumLabels.label`; prices through `PriceFormatter` with `Instrument.tickSize` (axis ticks are multiples of the tick); the identical-branch ternary is removed |
| V-04 axis under toolbars and chips | FIXED | Reserved gutters (`ChartGutters`) sized from the 10sp axis text; shell B's header chips and shell D's status chips and controls sit in one band above the plot, which starts below it; shell D's layer toggles get a reserved band below the time axis; the provenance chip is never hidden (`provenanceChipStaysVisibleOnCompact`) |
| Paint per label per frame | FIXED | `ChartText` caches one Paint per style and measured widths (LRU); `panningCreatesNoPaint` and a source guard (no `Paint()`, no `String.format` in `ChartPaneView.kt`) |
| Two palettes in one canvas | PARTIAL | One `FotChartPalette`; `FotTokens.chart` and the deprecated `InstitutionalChartPalette` both read it; the shared pane draws overlays from `FotTheme.tokens.chart`. Ask, VWAP and POC no longer share a hue. Shell D's own panels keep `LegacyInstitutionalTokens` until D02 |
| No wheel / keyboard input | FIXED (Medium+) | Wheel zoom and ←/→, +/−, Home/End on Medium and wider windows (`keyboardPansAndZoomsOnExpandedWindows`) |
| No `drawWithCache` for static layers | OPEN | Axis ticks are cached per viewport (`AxisCache`); grid, profile and session shading still draw every frame. Deferred to C02 with the G02 frame probe |

### 3.2 Renderer decision record (D13-05)

The de facto renderer is a single Compose `Canvas` in `FotChartPane`, shared by shell B and shell D. C01 improves it in place and adds no renderer. **D13-05 stays UNDECIDED**: this record states what is used today, not an owner decision.

## 4. Performance evidence

| Measurement | Status | Source |
|---|---|---|
| Engine throughput (JVM, synthetic): footprint 138k events/s, big trade 218k events/s, incremental profile 1.3k updates/s | Measured on JVM, **not device** | `fot-p2.3.1/13` |
| H03 event replay (JVM, synthetic): footprint + profile sinks 1.16M events/s replayed, 270k events/s including the final engine outputs; seek on 10M events (profile sink, 201 checkpoints) median 15.6 ms, max 31.8 ms | Measured on JVM, **not device** | `delivery/H03_EVIDENCE.md` |
| Emulator frame timing (API 30, SwiftShader, 2 vCPU): 35/35 frames janky, p50 150 ms, p90 650 ms | Measured; explicitly **not acceptance-grade** | `fot-p2.2.2.1/07` |
| Paper snapshot persistence: about 7.8 s for 239 bars on emulator (full JSON per bar) | Measured on emulator | `fot-p2.2.2.1/07` (DEV-02) |
| Physical-device frame time, jank, memory, CPU, GPU, battery, thermal | **NOT TESTED** | `fot-v4/09 §2` |
| Large historical dataset performance | **NOT TESTED** on device. **V5 C03 (JVM):** LOD pyramid for 1,000,000 bars built in 172.7 ms, 0.333 × the raw bar array; zoom level switching reuses the cached pyramid | `delivery/C03_EVIDENCE.md` |
| Scroll, zoom and panel-resize responsiveness | **NOT TESTED** on device | — |
| Low-resource device behaviour | **NOT TESTED** | — |
| Release build (R8/minify), baseline profiles | **NOT CONFIGURED** (`R8/minify NOT CONFIGURED`, `fot-v4/09 §2`); no `androidx.benchmark`, baseline-profile or JankStats dependency in `gradle/libs.versions.toml` | — |

The project correctly makes no smoothness claims. It also has no harness that would let anyone measure smoothness, so the directive's rule "never claim smooth rendering without measurement" currently means "never claim it at all". Package G02 adds the harness; Q02 runs it on physical devices.

## 5. Quality-assurance infrastructure

### 5.1 CI pipeline (`.github/workflows/android-ci.yml`)

Single job: guard scans → Python and Go service tests → debug APKs → unit tests for all modules → **`recordRoborazziDebug`** → `:app:lintDebug` → artifact upload.

| Gap | Detail |
|---|---|
| **No visual regression gate** | CI runs `recordRoborazziDebug`, which *writes* screenshots. It never runs `verifyRoborazziDebug` against committed baselines, so a layout regression cannot fail the build. Screenshots are uploaded as artifacts for manual viewing only. |
| Lint scope | `:app:lintDebug` only. Feature and core modules are linted only transitively as far as app lint reaches. |
| No design-token enforcement | Nothing prevents new literal `.sp`, `Color(0x…)` or `screenWidthDp` in feature code. |
| No accessibility checks | Compose test semantics are used for tags, but there are no automated touch-target, contrast or font-scale checks (for example Accessibility Test Framework checks in Robolectric). |
| No performance job | No Macrobenchmark, no Gradle Managed Device, no baseline-profile generation. |
| Branch protection | Disabled on `main` (recorded in `fot-v4/13 §1`); CI is advisory. |
| Push triggers | Hard-coded historical feature branch names; new branches only get CI through a PR to `main`. |

### 5.2 UI test coverage

`app/src/test` has 22 files and 4,400 lines covering navigation, the 25-screen contract (`NavigationAndShellTest.kt:89-96` asserts exactly 25 canonical screens), controllers, P2.1/P2.2/P2.3/V3/V4 UI flows, and screenshot capture (`captureRoboImage`). Device qualifiers used: `w390dp-h844dp`, `w411dp-h659dp`, `w412dp-h915dp` (×12), `w1280dp-h800dp` (mdpi and xhdpi). Feature modules have no tests of their own.

### 5.3 Verification-type coverage against directive §9

| Verification type | Status |
|---|---|
| Functional | PRESENT (controller and Robolectric UI tests) |
| Visual | PARTIAL: screenshots rendered and manually viewed; **no automated comparison** |
| Responsive | PARTIAL: 4 window sizes; missing narrow phone, landscape, foldable, desktop, font scale |
| Accessibility | PARTIAL: 4 tests on P2 components only |
| Performance | NOT VERIFIED on device |
| Error state | PARTIAL: corrupt-store, NOT CONFIGURED and fail-closed paths are well tested in core; UI error, empty and loading states are not systematically captured |
| Integration | PRESENT for core engines (parity tests); provider integrations NOT TESTED (not configured) |
| Regression | PRESENT for logic; ABSENT for visuals |

### 5.4 Strength to preserve

The repository's evidence discipline (delivery records that cite CI run IDs, NOT TESTED labels, and guard scans that stop fabricated claims) is unusually strong. `10_QA_FRAMEWORK.md` extends that discipline to visual, responsive, accessibility and performance evidence instead of creating a parallel process.
