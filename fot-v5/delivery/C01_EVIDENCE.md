# Evidence Report — C01 Renderer Correctness and Efficiency

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`. Commits: `feat(C01): label layout engine and axis tick generators` (pure layer) and the `feat(C01)` commit that adds this report. The re-recorded screenshot baselines are a separate commit (G01 rule: recorded by CI, not locally).
- PR: the Wave 2 (cont.) draft PR.
- CI runs: listed in the PR body once they finish.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. Time axis: calendar labels, zone in the corner, fixed ladder, stronger day/month labels | YES | `core/charts/.../layout/AxisTicks.kt` `TimeAxisTicks` (ladder 1m…1M over bar open times, so weekend gaps take no space and produce no day-index labels); `ChartPaneView.drawTimeGutter` draws ticks, the crosshair time and "UTC". Major ticks (`EEE HH:mm`, `MMM d`, `yyyy`) are drawn in the primary text colour and win collisions. The `WorkspaceScreen` formatter had already moved to D04's `TimeFormatter` |
| 2. Price axis from `tickSize`; nice multiples of the tick; fallback flagged | YES | `PriceAxisTicks.generate` (1, 2, 2.5, 5 × 10ⁿ steps that are whole multiples of the tick, BigDecimal labels); every chart price goes through `PriceFormatter.format(price, precision, tickSize)`. `PriceAxis.usedTickSize = false` marks the precision fallback (see §8.4) |
| 3. `LabelLayout` (pure Kotlin), priorities, no intersections, dropped list | YES | `core/charts/.../layout/LabelLayout.kt`. Used for the price gutter (last price, crosshair, ticks), the time gutter (crosshair, ticks) and all in-plot level labels (`ChartLabelBatch`: AI levels, risk stop / target, scenarios, patterns, SMC, POC/VAH/VAL/HVN/LVN/session levels, VWAP, Big Trade, structure) |
| 4. Reserved gutters; chips in a band above the plot | YES | `ChartGutters` (axis width from the widest price at the 10sp axis size, axis height from the line height, top inset from the measured chip band). Shell B: one chip band with the pane header and the provenance chip. Shell D: one band with the status chips and chart controls, plus a reserved bottom band for the layer toggles (`FotChartPane(reservedTop, reservedBottom)`) |
| 5. Paint and text caching; static layers via `drawWithCache` | PARTIAL | `ChartText`: one Paint per (colour, size, weight), LRU of 96; measured widths LRU of 1,024. Axis ticks are cached per viewport (`AxisCache`). `drawWithCache` for grid / profile / session shading is NOT done (§8.1) |
| 6. Display labels through D04; redundant ternary removed | YES | `EnumLabels.label` for level kind, pattern kind, SMC kind, level-line kind and structure kind. Structure labels were `LIQUIDITY_SWEEP bear @ 1.0` (truncated by `.take(26)`); they now read `Liquidity sweep bear 1.08601` with the price at tick precision. Ternary removed |
| 7. One chart palette | PARTIAL | NEW `core/designsystem/.../theme/FotChartPalette.kt`. `FotTokens.chart` and the now-deprecated `InstitutionalChartPalette` both read it, and the shared pane draws institutional overlays from `FotTheme.tokens.chart` (was `LegacyInstitutionalTokens.chart`). Ask is lilac, VWAP warm white, value area blue, POC the primary colour: no shared gold hue. Shell D's own panels keep `LegacyInstitutionalTokens` until D02 |
| 8. Wheel/trackpad and keyboard input on Medium+ | YES | `Modifier.pointerInput` (scroll → zoom ×1.15 per notch) and `onKeyEvent` (←/→ pan a tenth of the visible bars, + / = / NumPad+ zoom in, − / NumPad− zoom out, Home / End) when `currentFotWindowClass().width ≥ MEDIUM`; touch gestures unchanged |
| 9. Decision record (Compose Canvas de facto; D13-05 UNDECIDED) | YES | `03 §3.2` |

## 3. Acceptance criteria
| # | Result | Evidence |
|---|---|---|
| 1 No `97d 06:00`-style label; weekend shows `Fri 21:00` / `Mon 00:00` or `Dec 15` | PASS | `AxisTicksTest` (weekend gap, ladder, DST, year boundary); `C01ChartInstrumentTest.timeAxisNeverShowsDayIndexLabelsAndNamesItsZone` renders the pane and checks every drawn tick label against `^\d+d \d\d:\d\d$` and the zone label "UTC"; screenshots show `Dec 11 … Dec 14` / `UTC` |
| 2 No two axis or level labels overlap at any zoom | PASS (property) | `LabelLayoutTest` property test (1,500 random candidate sets incl. all-same-y): no two placed boxes intersect; the gutters and the in-plot batch only draw placed boxes |
| 3 Prices end on tick boundaries (0.00001 → 5 decimals; 0.25 → .00/.25/.50/.75) | PASS | `AxisTicksTest` (EURUSD, 0.25 tick, BTC, JPY, missing tick) |
| 4 Same palette and label rules under shell B and shell D | PASS for the shared pane | Both call `FotChartPane`, which draws everything from `FotTheme.tokens.chart` / `ChartText` / `LabelLayout` |
| 5 Provenance chip never hidden | PASS | `provenanceChipStaysVisibleOnCompact` (360dp); shell D's chips scroll in their band and the SYNTHETIC chip is first |
| 6 Zero Paint and zero `String.format` in `DrawScope` during a steady pan | PASS | `panningCreatesNoPaint` (12 pans, `ChartRenderProbe.paintsCreated` unchanged); `chartPaneSourceHasNoPaintAllocationOrStringFormat` (source guard) |
| 7 `LabelLayout.place` 200 candidates ≤ 1 ms (JVM) | PASS (JVM, non-acceptance) | median 0.091 ms over 50 runs in `LabelLayoutTest` (this container's JVM) |

## 4. Tests
- New: `core/charts/.../layout/LabelLayoutTest.kt` (7), `AxisTicksTest.kt` (9), `app/.../C01ChartInstrumentTest.kt` (5: axis labels, compact provenance chip, keyboard on an Expanded window, Paint probe, source guard).
- Existing tests modified: none. `SmallHeightChartRenderTest`, `TerminalControllerTest`, `TerminalUiTest`, `P231InstitutionalUiTest`, `FotTokensTest`, `ChartEngineTest` pass unchanged.
- Full CI unit-test command (this container, `--continue`): BUILD SUCCESSFUL in 11m 54s; JUnit XML totals (excluding `testReleaseUnitTest`, counted before the screenshot verify): **1,553 tests, 0 failures, 0 errors, 7 skipped** (the opt-in benchmarks).

## 5. Visual evidence
`:app:verifyRoborazziDebug --tests '*ScreenshotsTest*'`: 811 tests, **332 diffs** (expected), 2 documented skips. Diffs by class: P21 phone 81, P21 tablet 32, P22 phone 13 (`p22_focus_live_chart_phone`), P231 Institutional 204, `shell_phone_chart_terminal` 1, `tablet_shell_chart_terminal` 1. Every diff is a chart screen (P21 phone/tablet terminal, P22 phone, P231 Institutional, and the two shell screenshots that contain a chart); no non-chart screen changed. Before/after pairs are in the `compare` images of the CI baseline-record run; reviewed locally for the 412dp terminal (`p21_focus_phone`) and the Institutional desktop and 360dp screens (`p231_desktop_01_trading_focus`).

Lint: 13 modules, 0 errors, 38 warnings, 23 hints (unchanged from baseline). Guard scans: §7.

## 6. Performance evidence
- JVM only, **non-acceptance** (device budgets are Q02): `LabelLayout.place` 200 candidates, median 0.091 ms.
- Allocation: no Paint created during a steady pan (Robolectric probe). Strings for tick labels are built once per viewport change (`AxisCache`), not per frame; level-label strings are still built per frame (§8.2).

## 7. Guard scans
Phase 2–2.4 scans (6/8/7/9/9 checks), `verify_artifacts.py` (all phases), `validate_p1.py`, `contrast_check.py`, `tools/v5` unit tests: PASS. `scan_tokens.py`: PASS, and the allowlist was ratcheted down (ChartPaneView dp 19 → 18; InstitutionalTerminalScreen dp 177 → 176).

## 8. Deviations and open items
1. **`drawWithCache` for static layers is not done.** Grid, profile histogram and session shading still draw every frame; only the tick computation is cached. Left for C02 with the G02 frame probe, so the change can be measured.
2. **Per-frame label strings.** In-plot level label text (e.g. `Risk stop 1.08474`) is still concatenated each frame; Paints and widths are cached. A per-viewport label cache is a C02 follow-up.
3. **Dropped labels in the inspector.** `ChartLabelBatch.lastDropped` records them; the values they carry are already in the side panels and the table alternative, but no inspector row lists them yet (N03).
4. **Tick-size fallback diagnostics.** `PriceAxis.usedTickSize` reports the fallback; it is not yet surfaced in a diagnostics panel. All bundled instruments have a tick size.
5. **Session zone.** Terminal instruments carry no session profile, so the axis is UTC with "UTC" in the corner. Shell D's "SESSION London (Europe/London)" is a profile setting of the HVN engine, not the chart's time zone.
6. **Compact chip collapse.** Shell D's chips scroll horizontally in their band instead of collapsing into one overflow chip; the provenance chip is always first and fully visible.
7. **Full palette unification across shells is D02.** C01 unifies the chart canvas only.
8. **New build dependency (owner sign-off needed).** The prompt says "no new libraries". `java.time` is used on the chart render path (D04 `TimeFormatter`, C01 `TimeAxisTicks`) and already in `DualHvnEngine` / `MarketObserver`, while `minSdk` is 24 and `java.time` arrived in API 26. I enabled core-library desugaring (`com.android.tools:desugar_jdk_libs:2.1.5`, build-time only) so Android 7.x does not crash. Device behaviour on API 24/25: NOT TESTED. If the owner prefers, the alternative is raising `minSdk` to 26.
9. **No persisted format changed.** Templates, drawings and snapshots are untouched.

## 9. Honesty statement
- No live execution path added: yes (rendering only).
- No synthetic data labelled live: yes; provenance chips are kept visible and tested.
- Results are from commands actually run in this container; device frame times are NOT TESTED.
