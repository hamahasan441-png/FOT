# Evidence Report — C03 Research and Trading Overlays, Level of Detail

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`. Commit: the `feat(C03, R07)` commit that adds this report.
- PR: a new draft PR (opened with this commit; #24 is merged).
- Owner decisions: none required by C03. V5-DEC-08 applies: no screenshots or baselines.

## 2. Scope delivered
| Scope item | Done? | Where |
|---|---|---|
| 1. Research annotations with `evidenceRef` | YES | NEW `core/charts/.../drawing/EvidenceRef.kt`; `DrawingObject.evidenceRef`, `DrawingEditor.setEvidence`, drawings schema 2 (`ChartDrawings.kt`); `ChartDrawing.evidenceRef` (`ChartContracts.kt`) (§2.1) |
| 2. Strategy trade overlay spec | YES | NEW `core/charts/.../overlay/TradeOverlay.kt` (`TradeOverlaySpec`); adapters in NEW `feature/workspace/.../ResearchOverlays.kt`; drawn by `drawTradeOverlay` in `ChartPaneView.kt` (§2.2) |
| 3. Risk and position overlays | YES | `PositionOverlay` (from `PaperOpenPosition`); entry line, size label, engine stop/target, unrealized R (§2.3) |
| 4. Higher-timeframe overlay | YES | NEW `core/charts/.../htf/HigherTimeframe.kt`; layer `htf_overlay` in `ChartTemplates.kt`; `drawHtfOverlay` (§2.4) |
| 5. Level of detail | YES | NEW `core/charts/.../lod/CandleAggregator.kt` (`LodPyramid`, `LodCache`); `ChartEngine.zoom(maxVisibleBars)`; LOD render path in `ChartPaneView.kt` (§2.5) |

### 2.1 Research annotations
- **Model.** `EvidenceRef(kind ∈ {RUN_CARD, EXPERIMENT, HYPOTHESIS, LEDGER_CLAIM}, id, datasetId?, datasetFingerprint?)`. Optional on every drawing; default `null`.
- **Validation.** The id is non-blank, at most 160 characters, with no control characters. An invalid reference fails `DrawingObject.validate`.
- **Binding.** Drawings were already anchored by timestamp. The reference also records the dataset id (`instrument|timeframe|feed`) and a DatasetFingerprint v2 over the closed candles up to the anchor (the developing bar is excluded, so the fingerprint is stable while the bar forms).
- **Opening.** `EvidenceResolution.resolve` never throws.
  - Found: a detail with title and rows. If the dataset fingerprint differs: "Dataset changed since this annotation was linked."
  - Not found: "Reference not found". The annotation stays in place.
  - The resolver reads Run Cards, experiments, hypotheses and ledger claims read-only (`ResearchEvidenceResolver`, wired in `AutonomousController`).
- **UI.**
  - Drawing toolbar: "Link evidence", "Open evidence", "Unlink evidence" for the selected drawing.
  - Link prompt: kind chips and an id field (in-tree overlay).
  - Evidence opens in a `FotSheet` on Compact and in a side panel on Expanded and wider (`EvidenceHost`).
- **Schema.** `DrawingFile.SCHEMA_VERSION = 2`; schemas 1..2 are readable. Before the first write over a v1 file, the store copies it to `<file>.v1-bak`. A newer schema is refused with a warning and not overwritten.

### 2.2 Trade overlay spec (one component for backtest, replay and paper)
| Marker | Glyph | Colour role |
|---|---|---|
| Entry long / short | triangle up / down | positive / negative |
| Exit | circle | structure |
| Partial exit | diamond | structure |
| Stop | dashed level | danger |
| Trailing (moved) stop | dotted level | danger |
| Target | dashed level | positive |
| Bracket (entry → exit) | shaded band | WIN positive, LOSS negative, BREAKEVEN structure (\|R\| < 0.05), OPEN info |

- `TradeOverlaySpec.markers(trade)` derives the markers from the trade only; the source (BACKTEST, REPLAY, PAPER) is not an input, so the three views are identical by construction (tested).
- Adapters: `fromBacktest(TradeRecord)`, `fromSimulated(SimulatedTrade, source)`, `openPaperTrade(PaperOpenPosition)`. `TradeOverlay` is derived, never persisted.
- **List ↔ chart.** The backtest card lists the last 12 trades (`TradeOverlayList`). Tapping a row selects the trade and highlights its bracket; tapping the chart inside a bracket selects the row (`selectTradeAt`). At most 60 trades are drawn, plus the selected one. Trades are shown under the existing `STRATEGY_SIGNALS` layer (not on Renko).

### 2.3 Position overlay
- Open paper position: entry line, size label, stop and target from the Risk Engine decision recorded on the position, and unrealized R from the engine's `riskPerUnit`.
- It reads the paper engine snapshot only. It computes no risk verdict of its own.
- Shown under the existing `ORDERS_POSITIONS` layer; the label goes through C01 `LabelLayout` (`LabelKind.POSITION_RISK`).

### 2.4 Higher-timeframe overlay
- Defaults: base < 15m → 1H; < 4H → 4H; < 1D → 1D; otherwise none.
- `HigherTimeframe.aggregate(candles, baseMs, htfMs, asOfIndex, zone)` uses only bars up to `asOfIndex`. The developing HTF bar is marked incomplete and shows data up to the current bar only.
- Periods below one day are floored in UTC. Daily periods start at local midnight in the given zone, so 23- and 25-hour days are handled (DST test, America/New_York).
- A gap starts a new bucket; a partial first bucket is kept and marked.
- Toggle: layer "Higher-timeframe overlay" (Analysis group), off by default.

### 2.5 Level of detail
- `CandleAggregator.build` makes a pyramid with ×4 steps. Each level keeps, per bucket, the first open, the max high, the min low, the last close and the summed volume, in primitive arrays.
- `LodPyramid.levelFor(visibleBars, pixelWidth)` picks the finest level whose bar count fits the pixel width. Level 0 is the exact series.
- `LodCache(maxEntries = 4)` is an LRU keyed by dataset fingerprint. Zooming between levels reuses the pyramid (`buildCount` unchanged; tested).
- `ChartEngine.zoom(..., maxVisibleBars)` keeps the 600-bar cap by default. The terminal passes up to 5,000,000 only when a pyramid was built for the series.
- **Failure.** Non-finite values or high < low fail the build (`LodBuildResult.Failed`); OOM is caught. The chart then stays at the 600-bar cap with a notice naming the exact-bar cap. Nothing approximate is drawn silently: aggregated windows carry the label "AGGREGATED ×N · highs and lows exact · zoom in for exact bars".

## 3. Acceptance criteria
| Criterion | Status | Evidence |
|---|---|---|
| 1. Annotations carry evidence references, persist across restart and survive migration | PASS | `DrawingEvidenceMigrationTest` (schema 1 loads, migrates on first write, `.v1-bak` kept; newer schema refused); `C03ResearchOverlaysUiTest.evidenceLinkPersistsAcrossRestartAndFlagsAChangedDataset` |
| 2. LOD property test shows no lost highs or lows at any level | PASS | `CandleAggregatorTest.everyLevelKeepsExactHighsLowsFirstAndLast_property` (random series, every level and bucket checked against the raw bars) |
| 3. HTF overlay passes the point-in-time test | PASS | `HigherTimeframeTest` (developing bar never includes data after `asOfIndex`; 4H from 15m; gaps; DST) |
| 4. Trade overlay identical in backtest, replay and paper views | PASS | `TradeOverlaySpecTest.markersDoNotDependOnSource`; `C03TradeOverlayParityTest.backtestReplayAndPaperProduceTheSameGlyphsAndColours` |
| 5. Pyramid build and memory figures reported (JVM) | PASS | §6: 172.7 ms for 1,000,000 bars (budget 2 s); pyramid 0.333 × raw (budget 2×) |
| 6. Existing chart tests green; G01 diffs approved | PASS / N/A | core:charts 71 tests, 0 failures; full suite in §4. G01 visual diffs are not produced (V5-DEC-08) |

## 4. Tests
**New:**
- `core/charts`:
  - `lod/CandleAggregatorTest` (6): property test, level-0 window, invalid data, cache, zoom cap, 1M-bar benchmark.
  - `htf/HigherTimeframeTest` (4): point-in-time, 4H from 15m, gaps and partial buckets, DST.
  - `overlay/TradeOverlaySpecTest` (5): source independence, glyphs and colours, bracket shading, open trade, position unrealized R.
  - `drawing/DrawingEvidenceMigrationTest` (4): v1 migration, newer schema, invalid references, dangling reference and fingerprint mismatch.
- `app` (Robolectric):
  - `C03ResearchOverlaysUiTest` (4): list ↔ bracket highlight including a chart tap; link through the prompt and open in a Compact sheet, plus not-found; Expanded side panel; persistence across restart and dataset changed.
  - `C03TradeOverlayParityTest` (2): parity across sources; partial exits and a moved stop from engine output only.

**Updated, with the reason commented in the test:**
- `ChartDrawingsTest`: the schema probe now reads `DrawingFile.SCHEMA_VERSION` instead of the literal 1.

**Results (run in this container):** core:charts 71 tests, 0 failures. All six C03 app tests pass. Full CI unit command (one run covering C03 and R07): **943 tests, 0 failures, 0 errors, 8 skipped** (details in `R07_EVIDENCE.md` §4).

## 5. Visual evidence
None, per the owner's instruction (V5-DEC-08). The baselines listed in the prompt (trade overlays win/loss/open, position, HTF, annotation, multi-year zoom-out) were not produced.

## 6. Performance evidence
- **LOD build (JVM, this container):** `C03 LOD benchmark (JVM): bars=1000000 levels=10 buildMs=172.7 pyramidBytes=16000176 rawBytes=48000000 ratio=0.333`.
  - Budget: ≤ 2 s and ≤ 2× the raw array. Raw is counted at 48 bytes per bar (6 primitive fields).
- **Zoom level switching** allocates no new pyramid (cache test asserts `buildCount` stays 1).
- **Device budgets** (`10 §4` large-dataset row) are not measured here; they belong to Q02.

## 7. Guard scans
All PASS: phase 2–2.4 scans; `verify_artifacts.py` (all phases); `fot-p1/tools/validate_p1.py`; `contrast_check.py`; `scan_shell.py`; the `tools/v5` unit tests (21); `scan_tokens.py` with the dp total unchanged at 645 (allowlist not regenerated). Lint: see `R07_EVIDENCE.md` §7.

## 8. Deviations and open items
1. **Index-based layers are hidden while aggregated.** Indicators, SMC, AI overlays and institutional layers are computed per exact bar. When the LOD path draws an aggregated window they are not drawn, and the label says the view is aggregated. Zooming in returns exact bars and the layers.
2. **HTF overlay off while aggregated.** The HTF overlay is drawn on exact bars only.
3. **The terminal's own series is short.** The terminal keeps 240 bars per pane, so the LOD path triggers only for series over 600 bars (imported datasets). The pyramid is built over the displayed, as-of-replay series, so it never contains future bars. A 5-year M15 dataset was exercised at the core level (1,000,000-bar benchmark and property test), not through the terminal UI.
4. **Moved stops.** Engines record only the final stop. A moved stop is drawn as a trailing (dotted) level from the last partial fill or the exit, not as a full stop history.
5. **Evidence detail is a sheet, not W04.** W04 has not landed; the read-only detail sheet or side panel is the fallback the prompt allows.
6. **Overlay toggles.** HTF has its own layer toggle; trades use the existing `STRATEGY_SIGNALS` layer and positions the existing `ORDERS_POSITIONS` layer. They are not yet listed as rows in the C02 legend.

## 9. Honesty statement
- No change to how trades, stops or risk are computed; overlays read engine output only.
- A dangling reference renders as "Reference not found" and never crashes; a changed dataset is flagged, not hidden.
- Aggregated views are always labelled; a failed pyramid falls back to exact bars with a notice.
- No live or broker path was added. Results above are from commands actually run in this container.
