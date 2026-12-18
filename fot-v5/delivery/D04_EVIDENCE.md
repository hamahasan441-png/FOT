# Evidence Report — D04 Presentation and Formatting Layer

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2` (on top of D01 `6f7f355`); head: the commit that adds this file, followed by a separate commit with the CI-recorded baselines.
- PR: #17 (draft).
- CI: the baseline record run and the PR run are listed in the PR body; local results below.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. `PriceFormatter` (tick size, precision, locale grouping), `QuantityFormatter`, `PercentFormatter`, `RatioFormatter`, `DurationFormatter` | YES | `core/common/src/main/kotlin/com/fot/core/common/format/Formatters.kt`. `PriceFormatter` also has an exact `BigDecimal` overload for the order-flow engines (never via `Double`) |
| 2. `TimeFormatter` with explicit `ZoneId` (UTC default, labelled), axis, record and relative modes | YES | `TimeFormatter(zone)`: `axis`, `crosshair`, `record`, `clock` (tape rows with seconds), `relative`, `zoneLabel`; `TimeFormatter.forZone(id)` falls back to UTC for a missing or unknown zone |
| 3. `EnumLabels` registry with a title-case fallback that logs missing mappings in debug | YES | `EnumLabels`: registry, sentence-case fallback that keeps acronyms, `missingReporter` called once per unmapped id. `FotApplication` sets it to `Log.d("FotLabels", …)` only when `BuildConfig.DEBUG` |
| 4. `MissingValue` presentation ("—" with reason) | YES | `MissingValue.DASH`, `MissingValue.Missing(reason)` with `display` and `accessibleLabel` |
| 5. `formatTimeLabel` replaced by `TimeFormatter` axis mode | YES | `ChartPaneView.kt`: `formatTimeLabel` deleted; bottom axis calls `ChartTime.axis(epoch, previousLabelEpoch, timeframe.minutes)`; crosshair calls `ChartTime.crosshair` |
| 6. Local formatter copies become thin wrappers (same output where correct, corrected where not) | YES (wrappers documented, not `@Deprecated`, see §8.1) | `formatPrice` (`ChartPaneView.kt`), `FotFormat.price` (`core/model`), `fmt`/`fmtPct` (`QuantScreens.kt`), `fmt`/`fmtBd`/`fmtTime` (`InstitutionalTerminalScreen.kt`), `SimpleDateFormat("dd HH:mm")` (`WorkspaceScreen.kt` candle table) |

### 2.1 Output corrections (each old output that was wrong)
| Where | Before | After |
|---|---|---|
| Chart bottom axis | Epoch offsets: `19d 02:00`, `0d 00:00`, daily `D20437` | Calendar labels in UTC: `Sat 12 Dec` on a new day, `22:00` otherwise, `d MMM yyyy` on a new year |
| Chart crosshair time | Same epoch-offset label | `Sat 12 Dec 22:00` (intraday) / `Sat 12 Dec 2026` (daily) |
| Chart prices (`formatPrice`) | `NaN` / `Infinity` printed | `—` |
| Chart accessibility text | `Last close n/a` | `Last close unavailable` |
| `FotFormat.price` | `NaN` printed; `-0.00` for tiny negatives | `—`; `0.00` |
| `QuantScreens` `fmt` / `fmtPct` | `n/a`; `-0.00` | `—`; `0.00` (explicit digits kept) |
| Institutional `fmt` | `N/A` (for example `Buy / sell share  N/A / N/A`) | `—` (`— / —`) |
| Institutional `fmtTime` | `17 Dec 21:04:07 UTC` (no year) | Record mode `2026-12-17 21:04 UTC` (`06 §7`) |
| Institutional tape rows | `fmtTime(..).takeLast(12)` → `21:04:07 UTC` | `fmtClock` → `21:04:07 UTC` (same text, no string slicing) |
| Institutional `fmtBd` | Correct | Unchanged output; scaling and the missing dash now come from `PriceFormatter` |
| Workspace candle table | `17 06:00` (day of month, no month) | Axis mode: date on the first row and each new UTC day, `HH:mm` otherwise; the timeframe is taken from bar spacing because `Candle` has none |
| Institutional enum displays | Raw names (`UNAVAILABLE`, `SESSION_UTC`, `FOREX_PROXY_MODE`, `PROVIDER_VERIFIED`, …) in 47 places | `EnumLabels.label(..)` (`Unavailable`, `Session UTC`, `Forex proxy mode`, `Provider verified`, …); null chains keep their words (`Unavailable`, `Abstain`, `Unknown`) |
| Institutional policy copy | `VERIFIED_TRADE_MODE`, `FOREX_PROXY_MODE`, `UNAVAILABLE_MODE`, `ENTER_PAPER`, `PASS` inside sentences | `Verified trade mode`, `Forex proxy mode`, `Unavailable mode`, `Enter paper`, `Pass` (meaning unchanged; the risk-veto wording is kept) |

## 3. Acceptance criteria
| # | Result | Evidence |
|---|---|---|
| 1 Formatters in `core/common` with ≥ 40 table-driven cases | PASS | `FormattersTest`: 8 tests, 90+ asserted cases (16 price cases, a German-locale case, 4 `BigDecimal` cases, quantities/percent/ratio/duration tables, axis, DST, record/clock/relative, cache reuse, enum labels, identifiers) |
| 2 `formatTimeLabel` removed; axis shows calendar dates and times in the stated zone | PASS | `grep -rn formatTimeLabel` returns nothing. Compare image `p21_workspace_phone[w412dp-h915dp@fs1.0]`: axis now reads calendar labels such as `Sat 12 Dec`, `Sun 13 Dec`, `22:00`, `Mon 14 Dec`. No instrument or session zone exists in the model, so the chart uses UTC (as the table header "Time (UTC)" says) |
| 3 Debug log reports unmapped labels; Institutional baselines show no raw `SCREAMING_CASE` identifiers in visible text | PASS (manual review list in §5) | `FotApplication` debug reporter; source scan of `InstitutionalTerminalScreen.kt`: the only remaining `A_B` literals are `==` comparisons (`ENTER_PAPER`, `EXIT_PAPER`, `PROVIDER_VERIFIED`) and an enum constant reference, none displayed |

## 4. Tests
- New: `core/common/.../format/FormattersTest` (8 tests): `prices`, `quantitiesPercentRatiosDurations`, `axisLabelsShowDatesAtDayBoundariesAndTimesOtherwise`, `dstTransitionsUseTheZoneRules` (London spring/autumn changes, BST/GMT labels), `recordRelativeAndMissingZone` (also `clock`, unknown zone → UTC), `axisLabelsAreCachedSoRedrawingAllocatesNoNewStrings` (`assertSame` on the second call), `enumLabels` (registry, acronyms, one report per missing id), `identifiersAndMissingValues`.
- Existing tests modified: none.
- Commands (JVM, this container):
  - Full CI unit-test command with `--continue`: BUILD SUCCESSFUL in 18m 52s; 1,481 tests, 0 failures, 0 errors, 6 skipped (2 documented G01 skips, 4 opt-in benchmarks). Run before the last copy edit (§2.1 last row, three enum interpolations); after it, `:feature:autonomous:testDebugUnitTest` and `:app:testDebugUnitTest --tests '*Institutional*'` (including `P231InstitutionalUiTest`) were re-run: BUILD SUCCESSFUL.
  - `:app:assembleDebug :app:lintDebug`: BUILD SUCCESSFUL.
  - `:app:verifyRoborazziDebug --tests '*ScreenshotsTest*'` against the D01/H02 baselines: 811 tests, 333 expected failures (P231 Institutional 204, P21 phone 81, P21 tablet 32, P22 focus chart 13, shell chart terminal phone 1 and tablet 1, H02 catalog provenance at 840 dp 1), 2 skips. Every failing screen draws the chart axis or Institutional text. Baselines re-recorded on the CI runner (G01 rule), committed separately.

## 5. Visual evidence
- Baselines updated: the 333 screens above, recorded by the CI workflow (`record_baselines=true`) and committed in their own commit.
- Diff review (local compare images):
  - `p21_workspace_phone[w412dp-h915dp@fs1.0]`: only the bottom axis labels differ (epoch offsets → dates/times).
  - `p231_desktop_03_order_flow[w1920dp-h1080dp@fs1.0]`: chart axis, plus panel values `UNAVAILABLE` → `Unavailable`, `SESSION_UTC` → `Session UTC`, `UNKNOWN` → `Unknown`, `N/A / N/A` → `— / —`, `FOREX_PROXY_MODE` → `Forex proxy mode`.
  - Two images were inspected in detail; the remaining failures were attributed by screen family (each draws the changed axis or Institutional text), not opened one by one.
- Manual review list, visible upper-case text that remains in the Institutional workspace (written badge or heading copy, not identifiers): status badges `SYNTHETIC DEMO · NOT LIVE`, `DATA DEGRADED`, `FOREX · SYNTHETIC` / `CRYPTO · SYNTHETIC`, `FOOTPRINT: OHLCV APPROX`, `SIMULATED / RESEARCH`; section titles rendered with `uppercase()` (`ORDER FLOW`, `DELTA & CVD`, …); quality chips from `qualityLabel` (`VERIFIED`, `GOOD`, `DEGRADED`, `UNKNOWN`, `UNAVAILABLE`); value words `YES`, `NO — OHLCV APPROXIMATION`, `GENUINE TRADE EVENTS`, `OHLCV APPROX (labelled)`; row suffixes ` PROXY`, ` BIG`, `(EST)`, ` · SIMULATED ONLY`. Turning these into sentence case is a copy decision for the W packages (badge style), not a label mapping.

## 6. Performance evidence
- Axis labels: a direct-mapped 256-slot cache per `TimeFormatter`, keyed by (bar minute, label mode: time / date / date with year) returns the same `String` instance on redraw; `FormattersTest.axisLabelsAreCachedSoRedrawingAllocatesNoNewStrings` asserts reuse (JVM). The crosshair label is formatted once per frame (not cached).
- No frame-time measurement on a device: **NOT MEASURED**.

## 7. Guard scans
- `tools/phase2/scan_phase2.py` PASS (6), `phase21` PASS (8), `phase22` PASS (7), `phase23` PASS (9), `phase24` PASS (9).
- `tools/v5/contrast_check.py` PASS.

## 8. Deviations and open items
1. **Wrappers are documented, not `@Deprecated`.** `fmt`, `fmtPct`, `fmtBd`, `fmtTime` and `formatPrice` are private or internal and have about 300 call sites; the annotation would add that many warnings to every build without helping callers outside the file (there are none). Each wrapper's KDoc names the shared formatter for new code.
2. **Percentage band 10–100 %.** `06 §7` says "one decimal under 10 %, none above 100 %" and does not say what happens between. `PercentFormatter` uses one decimal under 100 % and none from 100 %. Screens that pass explicit digits (research tables) keep them.
3. **No session or exchange zone exists** in `Instrument` or the chart model, so the chart and tables use `TimeFormatter.Utc` and say UTC. `TimeFormatter.forZone` is ready for C01/W packages once a zone field exists (a model change with schema versioning, out of D04 scope).
4. **Missing-value reasons**: `MissingValue.Missing(reason)` exists; showing the reason as a tooltip and the identifier copy action belong to the W packages (no panel redesign in D04).
5. Only the Institutional workspace was swept for enum names (prompt acceptance 3). Other screens that interpolate enums (for example `QuantScreens2` status strings) are covered by the W packages.

## 9. Honesty statement
- No live execution path added: yes. Formatting and labels only; no execution, risk, data or persistence code changed.
- No synthetic data labelled live: yes. Synthetic badges are unchanged.
- Risk Engine veto unchanged: yes. Only the wording of identifiers in the paper-entry copy changed; the `ENTER_PAPER` + `RiskState.PASS` checks are untouched.
- Results above are from commands actually run; device behaviour is NOT TESTED.
