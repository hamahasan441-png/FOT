# Track C — Chart Instrument Prompts

Issue each prompt as: Global Preamble (`09 §3`) + prompt (re-baselined per `09 §4`) + Evidence Report (`09 §5`).
Baseline: commit `b61b08d`, 2026-12-18. Audit: `03_CHART_PERFORMANCE_QA_AUDIT.md`. Visual spec: `06 §1.3` (chart palette), `06 §7` (formatting).

All three packages work on the **one existing renderer**, `ChartPaneView.kt`, which shell B (chart terminal) and shell D (Institutional Terminal) already share. None of them may add a second chart renderer or a charting library. D13-05 (chart renderer) is still UNDECIDED. These packages improve the de facto Compose Canvas renderer and record it as the de facto choice. They do not decide D13-05.

---

## C01 — Renderer Correctness and Efficiency

**Track** C · **Depends on** D01, D04, G01, G02 · **Owner decisions** D13-05 (record the de facto choice only) · **Size** L

### 1. Task objective
Make every chart show true, readable values: real calendar time in the session's timezone, prices at tick-size precision, no overprinted labels, axes clear of toolbars. Draw with cached paints and text layouts so pan and zoom do not allocate per label per frame.

### 2. Product context
Directive §5 (charts must be correct and responsive; "never claim smooth rendering without measurement"). Fixes V-01 (time axis), V-02 (label overprint), V-03 (raw enums and `1.0` truncation), V-04 (axis under toolbar). Roadmap `08` C01; on the critical path into N03.

### 3. Existing architecture
- `ChartPaneView.kt`: one `Canvas` (`:215`) draws everything. Shell B's `ChartTerminalScreen` and shell D's `InstitutionalTerminalScreen` both call it, through `TerminalController` and `institutionalLayer: InstitutionalChartLayer?` (`:138`).
- Text: `DrawScope.drawLabel` (`:750-761`) creates a new `android.graphics.Paint` on every call; 28 call sites; it clamps to bounds and does no collision handling.
- Time: `formatTimeLabel` (`:763-770`) prints `"${dayIndex % 100}d hh:mm"` (UTC, day index since epoch modulo 100). `WorkspaceScreen.kt:680` has a second formatter (`SimpleDateFormat("dd HH:mm")`, UTC).
- Prices: `formatPrice` (`:123-124`) is `String.format` with `instrument.pricePrecision`; `Instrument.tickSize` (`core/model/Market.kt:39-40`) is not used. Sweep labels show `1.0` (V-03).
- Fixed label offsets such as `plot.right - 118f * density` (`:531`, `:538`) and `x1 - 96f * density` (`:449`).
- Colours: series from `FotColors` (`paletteColor`, `:740-747`); overlays from `InstitutionalChartPalette`. That is two palettes in one canvas.
- Viewport: `ChartEngine` (`core/charts/engine/ChartEngine.kt`), `MIN_VISIBLE_BARS = 12`, `MAX_VISIBLE_BARS = 600` (`:370-371`).
- Session data: `InstrumentMapping.sessionProfile` (`core/p23/marketdata/MarketDataContracts.kt:64`, default `"24x7"`).

### 4. Relevant files and modules
`feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartPaneView.kt`, `.../terminal/TerminalController.kt`, `feature/workspace/src/main/java/com/fot/feature/workspace/WorkspaceScreen.kt:680`, `core/charts/src/main/kotlin/com/fot/core/charts/engine/ChartEngine.kt`, `core/charts/.../ChartContracts.kt`, the D04 formatting package (`core/common/.../format`, created by D04), the D01 tokens (`FotTokens.chart`), **NEW** `core/charts/.../layout/LabelLayout.kt` (pure Kotlin, unit-testable), tests `app/src/test/.../TerminalUiTest.kt`, `SmallHeightChartRenderTest.kt`, `P231InstitutionalUiTest.kt`, `core/charts/src/test/.../engine/ChartEngineTest.kt`.

### 5. Current implementation evidence
```
grep -o "drawLabel(" feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartPaneView.kt | wc -l   # 29 (1 definition + 28 calls)
sed -n 750,770p feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartPaneView.kt            # Paint per call; day-index time label
grep -c "drawWithCache\|rememberTextMeasurer\|derivedStateOf" feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartPaneView.kt  # 0
grep -n "tickSize" feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartPaneView.kt          # no match
grep -n "SimpleDateFormat" feature/workspace/src/main/java/com/fot/feature/workspace/WorkspaceScreen.kt        # :680
sed -n 1009,1013p feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartPaneView.kt          # if/else with identical branches
```
Screenshots showing the defects: `fot-p2.3.1/visual/p231_desktop_01_trading_focus.png`, `p231_phone_01_trading_focus.png`.

### 6. Exact scope
1. **Time axis.** Replace `formatTimeLabel` and the `WorkspaceScreen` formatter with the D04 timestamp formatter. Labels show calendar values in the session timezone (UTC when the instrument has no session profile, with the zone shown in the axis corner). Tick spacing is chosen from a fixed ladder (1m, 5m, 15m, 30m, 1h, 4h, 1D, 1W, 1M) so labels never overlap. Day and month boundaries get a stronger label.
2. **Price axis.** Prices are formatted from `tickSize` through D04 (the precision comes from the tick). `pricePrecision` stays as a fallback only when `tickSize` is missing, and that case is flagged in diagnostics. Axis ticks are "nice" multiples of the tick.
3. **Label layout engine** (**NEW** `LabelLayout`, pure Kotlin). Input: candidate labels (text size, anchor y, priority, kind). Output: placed labels and dropped labels. Priorities: last price > crosshair > position/risk lines > POC > VAH/VAL > HVN/LVN > session levels > structure. A dropped label stays reachable through the inspector or tooltip. No two placed labels intersect.
4. **Gutters.** The price-axis gutter and time-axis gutter are reserved areas that toolbars and chips may not overlap. In-chart chips move to a chip row above the plot, or collapse into a single overflow chip on Compact.
5. **Text and paint caching.** One cached `Paint` per text style (keyed by colour and size). Measured text layouts are cached per frame-stable string. The static layers (grid, axes, profile histogram, session shading) are drawn through `drawWithCache` and invalidated only by viewport, size or data change. Crosshair and last-price drawing stay in the dynamic layer.
6. **Display labels.** Every canvas string that is an enum name goes through the D04 label mapping (`LIQUIDITY_SWEEP` → "Liquidity sweep"). Remove the redundant ternary at `:1011`.
7. **One chart palette.** Both series and overlays read `FotTokens.chart` (`06 §1.3`). `InstitutionalChartPalette` becomes a deprecated alias of it. Ask, VWAP and POC no longer share the gold hue.
8. **Input.** Mouse wheel and trackpad zoom, keyboard pan and zoom (←/→, +/−, Home/End) on Medium and wider windows. The existing `detectTransformGestures` touch behaviour is unchanged.
9. **Decision record.** Add a section to the chart doc stating that Compose Canvas is the de facto renderer and that D13-05 stays UNDECIDED.

### 7. Required behaviour
- A 1H EURUSD chart spanning a weekend shows labels like `Fri 21:00`, `Mon 00:00` (or `Dec 15`, `Dec 18` at day zoom), never `97d 06:00`.
- At every zoom level in `MIN..MAX_VISIBLE_BARS`, no two axis or level labels overlap. Lower-priority labels disappear first and come back when space allows.
- Price labels end on tick boundaries (a `tickSize` of 0.00001 shows 5 decimals; 0.25 shows `.00/.25/.50/.75`).
- The chart reads the same under shell B and shell D (same palette, same label rules).

### 8. UI/UX requirements
Tokens: `FotTokens.chart.*`, `FotTokens.type.chartAxis` (10sp minimum, `06 §2`), the `06 §1.3` chart palette. Gutter widths come from tokens, not literals. On Compact, the chip row collapses to one overflow chip. On Expanded and wider, chips sit in the header row. The high-contrast variant (`06 §1.4`) applies to the chart. Copy follows `06 §7` (no raw enums, no truncated prices).

### 9. Data and API contracts
`LabelLayout.place(candidates: List<LabelCandidate>, bounds: RectF, minGapPx: Float): LabelPlacement`, with `LabelCandidate(id, text, widthPx, heightPx, anchorY, priority, kind)` and `LabelPlacement(placed: List<PlacedLabel>, dropped: List<String>)`. The time-tick generator is `TimeAxisTicks.generate(startMs, endMs, widthPx, zone, minLabelPx): List<TimeTick>`. Neither changes anything persisted.

### 10. Security requirements
Global invariants. Provenance chips must stay visible: collapsing chips must never hide a SYNTHETIC, APPROXIMATED or DEGRADED state. A test asserts this.

### 11. Performance requirements
Measured with the G02 harness:
- Zero `Paint` and zero `String.format` allocations inside `DrawScope` during a steady pan (allocation tracking in a JVM test via a counting wrapper, plus the G02 allocation probe).
- `LabelLayout.place` for 200 candidates completes in ≤ 1 ms on JVM (median of 50 runs, JMH-style microbenchmark or `measureNanoTime` loop in a unit test, reported as JVM).
- Device frame-time budgets are those in `10 §4`, measured in Q02. This package reports JVM or emulator numbers and labels them **non-acceptance**.

### 12. Dependencies
D01 (tokens), D04 (formatters, labels), G01 (visual gate), G02 (allocation and frame probes). No new libraries.

### 13. Edge cases
Weekend and holiday gaps; DST transitions in the session zone (23h and 25h days); a series crossing a year boundary; a single bar; 600 bars at 360dp width; `tickSize` missing or 0; very large prices (BTC 100,000+) and very small ones (JPY pairs, 0.00001 ticks); every label candidate at the same y; 2.0× font scale; the landscape phone (height-compact) chart; RTL locale (axis stays LTR, labels are not mirrored).

### 14. Failure behaviour
If the timezone or session cannot be resolved, use UTC and show "UTC" in the axis corner. Never print an unlabelled guess. If `tickSize` is invalid, fall back to `pricePrecision` and add a diagnostics entry. A label the layout engine cannot place is dropped and stays reachable in the inspector, never drawn on top of another.

### 15. Testing requirements
- Unit: `LabelLayoutTest` (no intersections, property test over random candidates; priority order kept; determinism), `TimeAxisTicksTest` (ladder selection, DST, weekend gaps, year boundary), tick-size formatting tests in D04's suite.
- Robolectric: `TerminalUiTest` and `P231InstitutionalUiTest` gain assertions that no axis label text matches `^\d+d \d\d:\d\d$` and that the provenance chip stays visible when collapsed.
- Existing `SmallHeightChartRenderTest`, `ChartEngineTest` and `TerminalControllerTest` stay green.

### 16. Visual verification requirements
Update the baselines for every chart screenshot (shell B and shell D) at Compact, Medium, Expanded and Large, font scale 1.0 and 2.0, high-contrast on and off. Add new baselines for: a weekend gap, a DST day, 600 bars at 360dp, and the dense-label case (`fot-p2.3.1` institutional fixture). The diff review must show V-01 to V-04 resolved in before/after pairs.

### 17. Acceptance criteria
1. No chart baseline contains a day-index time label (Robolectric assertion and baseline review).
2. `LabelLayoutTest` property test (≥ 1,000 random cases) finds no intersecting placed labels.
3. Price labels in the EURUSD and BTC fixtures end on tick boundaries (unit test).
4. No toolbar or chip overlaps a gutter at any window class (G01 baselines plus a bounds test).
5. Allocation probe shows 0 `Paint` and 0 `String.format` allocations per frame during pan (JVM).
6. One palette: `InstitutionalChartPalette` is deprecated and contains no colour literals (grep).
7. Keyboard and wheel zoom work on an Expanded window (Robolectric key-event test).
8. All existing chart tests green; G01 diffs reviewed and approved.

### 18. Explicit exclusions
No order-flow visual redesign (C02). No research or trade overlays or LOD (C03). No shell merge (N03). No new renderer or charting library. No change to engine computations in `core/p23/quant`.

### 19. Documentation updates
`03_CHART_PERFORMANCE_QA_AUDIT.md` status rows for V-01 to V-04; a chart renderer note (de facto Compose Canvas, D13-05 UNDECIDED); delivery record.

### 20. Final evidence report
Per `09 §5`, plus before/after screenshot pairs for V-01 to V-04 and the allocation-probe output.

---

## C02 — Order-Flow Visual Semantics

**Track** C · **Depends on** C01 · **Owner decisions** — · **Size** L

### 1. Task objective
Give every order-flow visual (footprint, bid/ask, delta, CVD, profile, HVN/LVN, Dual HVN A/B, big trades, liquidity, structure, sessions) one defined visual grammar, a legend, and a visible data-quality state, so the user can tell what each mark means and how genuine it is.

### 2. Product context
Directive §5 (order-flow charts). Audit `03 §2` rows marked PARTIAL; V-02 and V-05. Roadmap `08` C02.

### 3. Existing architecture
- Engines (unchanged by this package): `FootprintEngine`, `BigTradeEngine`, `DualHvnEngine`, `LiquidityMarketStructure`, `OrderFlowAnalytics` (`core/p23/quant`); `VolumeProfile` (`core/indicators`).
- Two render-model paths reach the same canvas:
  - `InstitutionalChartLayer` (`core/p23/quant/InstitutionalChartLayer.kt`: `ChartLevelLine :5`, `ChartFootprintCell :25`, `ChartTradeMarker :37`, `ChartCurvePoint :47`, `ChartHeatBand :49`), drawn by `drawInstitutionalChartLayer` (`ChartPaneView.kt:897`).
  - `OrderFlowSnapshot` / `OrderFlowCapability` / `SessionVolumeProfile` (`core/charts/orderflow/OrderFlow.kt`), cached in `TerminalController.orderFlowCache` (`:127`), exposed by `orderFlowFor` (`:469`).
- Footprint caps: 10 bars × 12 levels for genuine data, 4 levels for approximated (`fot-p2.3.1/13`).

### 4. Relevant files and modules
`ChartPaneView.kt` (`:897-1050`), `core/p23/.../quant/InstitutionalChartLayer.kt`, `core/charts/.../orderflow/OrderFlow.kt`, `TerminalController.kt`, `TerminalPanels.kt`, `InstitutionalTerminalScreen.kt` (layer chips), **NEW** `core/charts/.../legend/ChartLegend.kt`, tests `InstitutionalQuantEnginesTest.kt`, `OrderFlowTest.kt`, `P231InstitutionalUiTest.kt`.

### 5. Current implementation evidence
```
grep -n "data class" core/p23/src/main/kotlin/com/fot/core/p23/quant/InstitutionalChartLayer.kt
grep -n "class\|enum" core/charts/src/main/kotlin/com/fot/core/charts/orderflow/OrderFlow.kt
grep -n "orderFlowFor\|orderFlowCache" feature/workspace/src/main/java/com/fot/feature/workspace/terminal/TerminalController.kt
```
At baseline there is no legend component, and the Dual HVN profiles A and B differ only by label prefix.

### 6. Exact scope
1. **One render model.** `OrderFlowSnapshot` becomes an input adapter into `InstitutionalChartLayer`, or the reverse: pick whichever has more call sites, document the choice, and deprecate the other path behind an adapter. The canvas draws one model.
2. **Visual grammar** (`06 §1.3`): footprint cells (bid × ask text, imbalance highlight, approximated cells in the `approximation` role with a "≈" glyph); a delta histogram pane with its own zero line and axis; a CVD line pane with its own axis; profile histogram (POC in accent, value area in `valueArea`, HVN/LVN markers); Dual HVN profile A solid and B dashed; big trades (buy and sell roles, size-scaled glyph, proxy hatched); liquidity heat bands only when book data exists; structure markers (BOS, CHoCH, sweep) with D04 labels; session boundaries dashed with session name.
3. **Legend.** `FotChartLegend` lists every active layer with swatch, name and data-quality state (GENUINE, APPROXIMATED, INFERRED, UNAVAILABLE). It is collapsible; on Compact it opens in a bottom sheet.
4. **Data-quality rendering states** for each layer: GENUINE (full colour), APPROXIMATED (reduced chroma plus glyph), INFERRED (dotted), UNAVAILABLE (layer hidden, legend says why). The state comes from `OrderFlowCapability` and the dataset capabilities (H01). It is never guessed in the UI.
5. **Pane management.** Delta and CVD panes can be added and removed. Each pane's height is adjustable within token limits and persisted through N05 once N05 exists; until then it is held in memory.

### 7. Required behaviour
- Turning a layer on adds it to the legend with its quality state. Turning it off removes it.
- A synthetic FX fixture shows footprint as APPROXIMATED with the "≈" glyph in every cell, and the legend says "Approximated from quotes: no aggressor side".
- Profile A and profile B are distinguishable in grayscale (stroke style), not only by colour or prefix.

### 8. UI/UX requirements
`06 §1.3` chart roles only; legend uses `FotDisclosure` / `FotBottomSheet` (D03). Footprint text uses `FotTokens.type.chartAxis`. Cells whose text cannot fit at the current zoom switch to colour-only and show the text in the inspector. Hover (pointer) and long-press (touch) open an inspector card.

### 9. Data and API contracts
`LayerQuality { GENUINE, APPROXIMATED, INFERRED, UNAVAILABLE }` added to the chart layer model with a `reason: String`. Existing `ChartFootprintCell.approx` (or its equivalent) maps to APPROXIMATED. No persisted format change; if pane heights are persisted, that belongs to N05.

### 10. Security requirements
Global invariant 3: no layer may render GENUINE unless the dataset capability says it is. A test feeds synthetic and approximated inputs and asserts no GENUINE state.

### 11. Performance requirements
Footprint at the existing caps draws within the C01 per-frame allocation rule (0 `Paint`/format allocations). Delta and CVD panes reuse cached paths in the static layer. Device budgets per `10 §4`, measured in Q02.

### 12. Dependencies
C01. H01 for dataset capabilities: until H01 lands, quality comes from `OrderFlowCapability` alone, and the evidence report must say so.

### 13. Edge cases
No volume (`volume` absent, see `02 §5.1`): profile and footprint UNAVAILABLE, not zero; book snapshots absent, so heat bands hidden; all trades the same side; a zero-range bar; profile A equal to profile B; more than the cap of structure markers; 2.0× font.

### 14. Failure behaviour
If an engine throws or returns empty, the layer shows UNAVAILABLE with a reason, and the other layers keep rendering. A failure never drops the legend entry.

### 15. Testing requirements
Unit: render-model adapter parity (old path and new path give equal cells, levels and markers for the same fixture); quality-state derivation tests. Robolectric: legend content per fixture; grayscale distinguishability of A/B (stroke style asserted on the model). Existing `InstitutionalQuantEnginesTest`, `OrderFlowTest` and `P231InstitutionalUiTest` green.

### 16. Visual verification requirements
New baselines for each layer alone and all layers together, for synthetic FX (approximated) and a trade-data fixture (genuine), at Compact and Expanded, font 1.0 and 2.0. Legend open and closed.

### 17. Acceptance criteria
1. One render model reaches the canvas; the other path is deprecated behind a tested adapter.
2. Every layer has a legend entry with a quality state (Robolectric).
3. No synthetic or approximated input produces GENUINE (unit test).
4. Profile A and B use different stroke styles (model assertion plus baseline).
5. Delta and CVD panes have independent axes (baseline plus bounds test).
6. Existing order-flow tests green; G01 diffs approved.

### 18. Explicit exclusions
No change to engine maths in `core/p23/quant` or `core/indicators`. No historical tick replay (H03). No research or trade overlays (C03).

### 19. Documentation updates
`03 §2` table statuses; layer grammar section in `06 §1.3` if anything was refined; delivery record.

### 20. Final evidence report
Per `09 §5`, with the per-layer baseline set.

---

## C03 — Research and Trading Overlays, Level of Detail

**Track** C · **Depends on** C01, H02 · **Owner decisions** — · **Size** L

### 1. Task objective
Show research and trading context on the chart (research annotations linked to Run Cards, strategy entries, exits, stops and targets, risk and position overlays, higher-timeframe overlays) and keep multi-year datasets responsive through level-of-detail aggregation.

### 2. Product context
Directive §5 (research annotations, strategy entries and exits, risk overlays, large datasets). Audit `03 §2`: research annotations MISSING; entry/exit, risk and multi-timeframe PARTIAL. Roadmap `08` C03.

### 3. Existing architecture
- `ChartOverlay` / `OverlayKind { ENTRY, STOP_LOSS, TAKE_PROFIT, SIGNAL, SESSION }` (`core/charts/ChartContracts.kt:27-36`).
- `ChartDrawing` and the 15-tool drawing editor (`core/charts/drawing/ChartDrawings.kt`).
- `ChartTradeMarker` (`InstitutionalChartLayer.kt:37`).
- Risk stop and target drawing (`ChartPaneView.kt:531-538`).
- Run Cards (`core/p23/agent/RunCards.kt`); experiments (`core/autonomous/research/ExperimentStore.kt`).
- `ChartEngine` viewport is capped at 600 visible bars (`ChartEngine.kt:370-371`).
- H02 provides point-in-time dataset access with dataset fingerprints.

### 4. Relevant files and modules
`core/charts/.../ChartContracts.kt`, `core/charts/.../drawing/ChartDrawings.kt`, `core/charts/.../engine/ChartEngine.kt`, **NEW** `core/charts/.../lod/CandleAggregator.kt`, `ChartPaneView.kt`, `TerminalController.kt`, `RunCards.kt` (read-only), `ExperimentStore.kt` (read-only), tests `ChartEngineTest.kt`, `ChartDrawingsTest.kt`, `TerminalUiTest.kt`.

### 5. Current implementation evidence
```
sed -n 25,45p core/charts/src/main/kotlin/com/fot/core/charts/ChartContracts.kt
grep -rn "runCardId\|experimentId" core/charts/src/main/kotlin | head      # no match: annotations are not linked
grep -n "MAX_VISIBLE_BARS" core/charts/src/main/kotlin/com/fot/core/charts/engine/ChartEngine.kt
```

### 6. Exact scope
1. **Research annotations.** Extend `ChartDrawing` with an optional `evidenceRef(kind ∈ {RUN_CARD, EXPERIMENT, HYPOTHESIS, LEDGER_CLAIM}, id)`. An annotation with a reference opens the referenced item (in W04 once W04 lands, a read-only detail sheet before then). Annotations are bound to dataset ID and timestamps, not bar indices.
2. **Strategy trade overlay spec.** Entry, exit, stop, target, trailing stop, partial exit: one glyph and colour set from `06 §1.3`, the same in backtest, replay and paper views. A trade bracket (entry to exit) is shaded by outcome.
3. **Risk and position overlays.** Open paper position: entry line, size label, stop and target from the Risk Engine decision, unrealized R. These read the existing paper engine and Risk Engine outputs only.
4. **Higher-timeframe overlay.** Draw HTF candles or levels (for example 4H on 15m) aggregated from the same dataset, point-in-time correct: the developing HTF bar shows only data up to the current bar.
5. **Level of detail.** `CandleAggregator` builds a min/max/first/last pyramid per dataset (×4 steps). The renderer picks the level that keeps the drawn bars ≤ the pixel width. This allows zoom-out beyond 600 bars over multi-year datasets with no loss of highs and lows. Overlays snap to the active level.

### 7. Required behaviour
- Zooming out over a 5-year M15 dataset shows the full range without dropping highs or lows. Zooming back in returns exact bars.
- A backtest trade list item and its chart bracket highlight each other.
- In replay, HTF overlays never show future data (point-in-time test).

### 8. UI/UX requirements
Glyphs and colours from `06 §1.3`. Overlay visibility toggles live in the C02 legend. Annotation evidence opens a `FotBottomSheet` on Compact and a side panel on Expanded and wider. Labels go through C01's `LabelLayout`.

### 9. Data and API contracts
`ChartDrawing.evidenceRef: EvidenceRef?` (new optional field, serialization default `null`). The drawings store gets a schema version bump and a migration test that loads the previous version. `TradeOverlay(tradeId, entry, exit?, stop?, target?, partials, outcome)` is derived, not persisted. `LodPyramid(datasetFingerprint, levels)` is cached in memory and keyed by dataset fingerprint.

### 10. Security requirements
Global invariants. Annotation references are validated (the ID must exist; dangling references render as "Reference not found", never crash). Position overlays read Risk Engine output and never compute their own risk verdict.

### 11. Performance requirements
Building the LOD pyramid for 1,000,000 bars takes ≤ 2 s on JVM, with memory ≤ 2× the raw bar array (measured in a unit benchmark and reported as JVM). Zoom level switching does not allocate a new pyramid. Device budgets per `10 §4` (large-dataset row), measured in Q02.

### 12. Dependencies
C01, H02 (dataset access and fingerprints). W04 is not required; the annotation detail falls back to a sheet.

### 13. Edge cases
A trade with no exit (open); a stop moved several times; overlays on gaps; an annotation on a dataset that was re-imported (fingerprint mismatch: show "dataset changed"); HTF bar partially formed; a dataset shorter than one LOD step; DST in the HTF aggregation.

### 14. Failure behaviour
If a referenced item is missing, show a notice and leave the annotation in place. If a pyramid build fails, fall back to the 600-bar cap with a notice. Never render an approximate high or low silently.

### 15. Testing requirements
Unit: `CandleAggregatorTest` (min/max preserved at every level; property test), HTF point-in-time test, drawing-store migration test, trade overlay derivation tests. Robolectric: trade list ↔ bracket highlight; annotation opens evidence. Existing chart tests green.

### 16. Visual verification requirements
Baselines: trade overlays (win, loss, open), position overlay, HTF overlay, annotation with reference, multi-year zoom-out. Compact and Expanded; font 1.0 and 2.0.

### 17. Acceptance criteria
1. Annotations carry evidence references, persist across restart and survive migration (tests).
2. The LOD property test shows no lost highs or lows at any level.
3. The HTF overlay passes the point-in-time test.
4. The trade overlay is identical in backtest, replay and paper views (shared component, tested).
5. Pyramid build and memory figures reported (JVM) against the §11 budgets.
6. Existing chart tests green; G01 diffs approved.

### 18. Explicit exclusions
No change to how trades or risk are computed. No new drawing tools. No decision replay unification (W06). No layout persistence (N05).

### 19. Documentation updates
`03 §2` statuses; drawings schema note; delivery record.

### 20. Final evidence report
Per `09 §5`, with LOD benchmark output (labelled JVM).
