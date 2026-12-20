# Evidence Report — C02 Order-Flow Visual Semantics

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`. Commit: the `feat(C02)` commit that adds this report.
- PR: the Wave 3 draft PR (#21).
- CI runs: listed in the PR body once they finish.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. One render model | YES | `InstitutionalChartLayer` is the model the canvas draws (`drawInstitutionalChartLayer`, `drawFlowPanes`). `OrderFlowSnapshot` has one consumer, the shell-B order-flow side panel, and no canvas use, so it is the path behind an adapter: NEW `core/p23/quant/OrderFlowSnapshotAdapter.kt` maps the snapshot to levels, VWAP and quality states. A parity test covers it. |
| 2. Visual grammar | YES, with the gaps in §8 | `ChartPaneView.kt`. Approximated footprint cells use the `approximation` role and a "≈" glyph. Delta histogram and CVD line panes each have their own axis and zero line. Profile A is drawn solid and profile B dashed. Session levels are dashed. INFERRED layers are dotted. Proxy big-trade markers are hatched. Heat bands are drawn only with book data. |
| 3. Legend | YES | NEW `feature/workspace/.../terminal/ChartLegendView.kt` `FotChartLegend`. Each row shows a swatch in the layer's own stroke, the name, the quality state and the reason. On Medium and wider it is a `FotDisclosure`; on Compact a button opens a `FotSheet`. It sits at the top of the Institutional analytics panel. |
| 4. Data-quality rendering states | YES | NEW `core/charts/.../legend/ChartLegend.kt` (`LayerQuality`, `LayerQualityState`, `LayerStroke`, `LegendEntry`). `LayerQualityDerivation` in `InstitutionalChartLayer.kt` sets a state per layer from engine flags and provenance only, and caps synthetic input at APPROXIMATED. An UNAVAILABLE layer is hidden on the canvas, and the legend gives the reason. |
| 5. Pane management | YES (in memory) | Overlay toggles `delta_pane` (off by default) and `cvd_pane` (on), plus quick chips "Δ" and "CVD". Legend −/+ buttons set the pane height. The value is clamped to 8–24% of the canvas (`FlowPaneLayout`) and held in `InstitutionalTerminalController.flowPaneFractions`. Persistence is N05's. |

**Quality derivation** (`LayerQualityDerivation.derive`). Each layer takes the first matching row:

| Layer | UNAVAILABLE | APPROXIMATED | INFERRED | GENUINE |
|---|---|---|---|---|
| footprint | no volume, no result, or no bars | `approximationUsed`, or any bar flagged as an approximation. Reason: "Approximated from quotes: no aggressor side" | — | trade events with aggressor side |
| dual_hvn A / B, poc_value | no volume or no profile | `VolumeProfile.approximation`, with the engine's note | — | trade-by-trade volume |
| big_trade | no result, or no trade sizes | `proxyUsed` (FX proxy) | — | `isTrueTradeData` |
| liquidity_heatmap | no DOM, or DOM not `available` (the reason is the engine's) | — | book not observed | observed book |
| delta_pane, cvd_pane | no flow, classification UNAVAILABLE, or no points | `isProxy` | classification ESTIMATED | PROVIDER_VERIFIED |
| cvd_vwap (VWAP) | no volume | always: typical price × bar volume | — | — |
| market_structure, session_levels | session: no session window | — | — | price-derived |

- **Synthetic cap.** When the dataset is synthetic (`ds.isSynthetic`, or any engine provenance with `isSynthetic`), `ChartLegend.capForSynthetic` turns GENUINE and INFERRED into APPROXIMATED, with "Synthetic fixture data, not market data" in front of the reason.
- **H03 mapping.** `LayerQualityDerivation.fromReplay` maps the H03 `ReplayLayerQuality` one to one.

**Data contract (prompt §9).**
- `LayerQuality { GENUINE, APPROXIMATED, INFERRED, UNAVAILABLE }` with a reason, through `LayerQualityState`.
- `InstitutionalChartLayer` gains `qualities`, `delta`, `quality(id)`, `isDrawn(id)`, `flowPanes()` and `legend()`.
- `ChartLevelLine` gains `stroke`.
- `ChartFootprintCell.approximation` maps to APPROXIMATED.
- No persisted format change. Two new overlay ids appear in `InstitutionalTemplates.defaultOverlays`. Saved overrides are keyed by layer id, so older saved files load unchanged.

## 3. Acceptance criteria
| # | Criterion | Result | Evidence |
|---|---|---|---|
| 1 | One render model reaches the canvas; the other path is behind a tested adapter | PASS | `OrderFlowVisualSemanticsTest.orderFlowSnapshotAdapterMatchesTheSnapshotPath`. POC/VAH/VAL and VWAP match the snapshot exactly. Footprints and markers are empty on both paths. Each mapped layer's quality equals `ChartLegend.fromCapability`. |
| 2 | Every layer has a legend entry with a quality state (Robolectric) | PASS | `C02ChartLegendTest.everyActiveLayerHasALegendRowWithItsQualityAndTogglesFollow`: one row per active layer, its state text, and the row's accessible description. Turning a layer off removes its row and turning it on restores it. `compactLegendOpensInABottomSheet` covers Compact. |
| 3 | No synthetic or approximated input produces GENUINE | PASS | `noSyntheticOrApproximatedInputProducesGenuine` checks both markets at three replay indices, with synthetic, genuine-shaped-plus-synthetic and approximated-non-synthetic inputs. `genuineStateIsReachableOnlyFromGenuineFlags` shows GENUINE is reachable only when the flags are genuine and the data is not synthetic. `ChartLegendTest.syntheticCapNeverLeavesGenuineOrInferred`. |
| 4 | Profile A and B use different stroke styles | PASS (model) | `profileAAndBUseDifferentStrokesSoTheyReadApartInGrayscale`: every A level is SOLID and every B level DASHED, and the legend swatch strokes differ. No new baseline (§5). |
| 5 | Delta and CVD panes have independent axes | PASS (bounds test) | `FlowPanesTest.panesAreDisjointFromPriceAndEachOther` and `axesAreIndependentPerPane`. The delta axis is symmetric about zero and computed from delta values only. The CVD axis includes zero and is computed from CVD values only. Values clamp inside their own pane. No new baseline (§5). |
| 6 | Existing order-flow tests green | PASS | `InstitutionalQuantEnginesTest`, `V3IntelligenceTest`, `P231InstitutionalUiTest` and `TerminalControllerTest` are green; full suite in §4. G01 diffs: the existing institutional baselines that change are re-recorded through the CI `record_baselines` run. |

**Required behaviour (prompt §7).**
- A synthetic FX fixture shows the footprint as APPROXIMATED, every cell flagged, glyph "≈", and the legend reason "Approximated from quotes: no aggressor side": `syntheticFxFootprintIsApproximatedWithGlyphReasonInEveryCell`.
- Turning a layer on adds its legend row; turning it off removes it: Robolectric test above.

**Edge cases (prompt §13).**
- No volume: profile, footprint and VWAP are UNAVAILABLE with "No volume in the active series". Their levels, cells and curve are empty, not zero. `noVolumeMakesProfileAndFootprintUnavailableNotZero`.
- No book snapshots: heat bands hidden, layer UNAVAILABLE.
- Engine returned nothing (`step = null`): every legend entry stays, as UNAVAILABLE with a reason. `missingEngineResultKeepsEveryLegendEntryAsUnavailable`.
- Delta and CVD come from the same bars; an UNAVAILABLE flow is hidden but keeps its legend row.
- Too little room for the panes: they are dropped and the price plot keeps at least 35% of the canvas. `tooLittleRoomDropsPanesAndKeepsThePricePlot`.

## 4. Tests
- NEW `core/charts/.../legend/ChartLegendTest.kt` (4 tests).
- NEW `core/charts/.../orderflow/FlowPanesTest.kt` (4 tests).
- NEW `core/p23/.../OrderFlowVisualSemanticsTest.kt` (11 tests).
- NEW `app/.../C02ChartLegendTest.kt` (3 tests).
- No existing test was modified.
- Full CI unit-test command (this container, `--continue`), JUnit XML totals excluding `testReleaseUnitTest`: **1,628 tests, 0 failures, 10 skipped**. H03 ended at 1,606 / 0 / 10, so this is +22 tests.
  - The first full run had one failure, in the new `C02ChartLegendTest`: it looked for the accessible description on the outer row instead of the merged inner row.
  - The test was corrected and that class rerun: 3 / 0 / 0. The other 1,625 results come from that same full run.
- `lintDebug` on `feature:workspace` and `feature:autonomous`: 0 errors. The lint summary is unchanged at 0 errors, 38 warnings, 23 hints.

## 5. Visual evidence
At the owner's instruction (no screenshot work), the per-layer baseline matrix in prompt §16 was not produced: each layer alone and all together, two fixtures, two widths, two font scales, legend open and closed. The existing G01 screenshot tests still run. The Institutional baselines whose pixels change, because CVD moved into its own pane and the legend was added to the analytics panel, are re-recorded by the CI `record_baselines` run and committed separately.

## 6. Performance evidence
- No `Paint()` and no `String.format` in `ChartPaneView.kt`: the C01 source guard `chartPaneSourceHasNoPaintAllocationOrStringFormat` still passes. Pane text goes through the cached `drawLabel`.
- The pane axes are pure functions over the visible points.
- Delta and CVD are not drawn from cached paths in a static layer, because `drawWithCache` static layers are still open from C01 (§8).
- No device numbers; Q02 owns them.

## 7. Guard scans
All PASS:
- phase 2–2.4 scans;
- `verify_artifacts.py` (all phases);
- `fot-p1/tools/validate_p1.py`;
- `contrast_check.py`;
- `scan_tokens.py`: dp count unchanged at 651, and the new files use tokens only;
- the `tools/v5` unit tests.

## 8. Deviations and open items
1. **No inspector card.** Pointer hover or long-press opening an inspector, and the "text moves to the inspector" fallback for cells too small for text, are not built. Small cells are colour-only, as before. The inspector belongs with W03/W06 chart interactions.
2. **No static-layer caching.** The delta and CVD panes redraw each frame. The `drawWithCache` static layer remains a C01 open item (`03 §5`).
3. **H01 dataset capabilities are not wired into the Institutional screen.** That screen replays the synthetic series, so its quality comes from engine flags and `isSynthetic`. A catalog dataset's states would come through H03 `CapabilityGate`, which `fromReplay` maps; that wiring is W06's.
4. **Dashed means two things.** Session levels and profile B are both dashed. Their labels ("SESSION …" vs "B …") and legend rows tell them apart. A distinct session dash pattern can come with D02 chart tokens if the owner wants it.
5. **Footprint text size.** Canvas text uses `CHART_TEXT_SP`, the same 10 sp minimum as `type.chartAxis`, through the shared `drawLabel` cache rather than the Compose `TextStyle`.
6. **No per-layer baselines** (§5).

## 9. Honesty statement
- No live execution or network path added: yes.
- Invariant 3 holds: no synthetic or approximated input renders GENUINE. Tests enforce it, and the legend shows the state and reason the model carries.
- Missing data stays missing: an UNAVAILABLE layer draws nothing and says why. No volume means unavailable, not zero.
- Results above are from commands actually run in this container.
