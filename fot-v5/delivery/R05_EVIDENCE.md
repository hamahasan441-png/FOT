# Evidence Report — R05 Regime Engine Consolidation

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`. Commit: the `feat(R05)` commit that adds this report.
- PR: the Wave 2 draft PR (opened with this push).
- CI runs: listed in the PR body once they finish.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. `RegimeModel` interface (`id`, `version`, `vocabulary`, `classify(series, index)`); both classifiers implement it with unchanged outputs | YES | `core/autonomous/regime/RegimeModel.kt`: `RegimeModel`, `AdxEmaRegimeModel` (`fot-adx-ema@1`), `RegimeModels` registry. `core/p23/v4/V4RegimeModel.kt`: `RegimeIntelligenceV4Model` (`fot-v4-regime-intelligence@1`), in p23 because p23 depends on autonomous, never the reverse; it registers itself on first use |
| 2. Canonical `RegimeLabel` = `RegimeCategoryV4`'s nine values; ADX/EMA mapping is a documented table | YES | `RegimeLabel`, `RegimeVocabulary.ADX_EMA`, `RegimeCategoryV4.toLabel()` / `RegimeLabel.toCategoryV4()`; table below and in `02 §5` |
| 3. Transition matrix per dataset and model version | YES | `RegimeTransitionMatrix` (serializable): counts, `frequency` (null for a label that never occurs), `regimeChanges`, `absentLabels`, `unknownBars`, semantics "…not a forecast" |
| 4. Transition-conditioned evaluation | YES | `RegimeTransitions.phases` / `evaluate`: TRANSITIONAL (entry ≤ N bars after a change, N = 5, PROVISIONAL), STABLE, UNKNOWN_REGIME buckets |
| 5. Minimum-sample rule from R02 `StatPolicy` | YES | `RegimeSampleRule.bucket` / `summary` use `StatPolicy.minTrades` (30): under the minimum every metric is null and the text reads "Insufficient sample (n = 4, minimum 30)" |
| 6. Every regime-tagged artefact records `modelId@version` | YES (new artefacts) | `BacktestLabReport.regimeModel`, the matrix and the evaluation carry the tag; `MarketSeries.regimeModel` (supplied labels with no tag are recorded as `unrecorded`, never attributed to the default); `RegimeAssessmentV4.regimeModel`; observer evidence `regimeModel=fot-adx-ema@1`. Open items in §8 |

**Mapping table (native → canonical):**

| Native label | `fot-adx-ema@1` | `fot-v4-regime-intelligence@1` |
|---|---|---|
| `TRENDING_UP` | `TRENDING_UP` | `TRENDING_UP` |
| `TRENDING_DOWN` | `TRENDING_DOWN` | `TRENDING_DOWN` |
| `RANGE` | `RANGE` | `RANGE` |
| `TRANSITION` (ADX 18–20, or ADX ≥ 20 without EMA/close alignment) | `TRANSITION` | `TRANSITION` |
| `HIGH_VOLATILITY` / `LOW_VOLATILITY` | never emitted | same name |
| `BREAKOUT` / `BREAKDOWN` | never emitted | same name |
| `UNKNOWN` (warm-up, indicator failure, unrecognised stored id) | `UNKNOWN` | `UNKNOWN` |

## 3. Acceptance criteria
| # | Result | Evidence |
|---|---|---|
| 1 One interface implemented by both classifiers, outputs unchanged (parity) | PASS | `RegimeEngineTest.adx_ema_classify_all_equals_classify_series_mapped`; `V4RegimeModelTest.batch_classify_all_equals_assess_candles_on_every_prefix` compares the batch path with `assessCandles(prefix).primary` at every bar of a 260-bar synthetic series and a constructed 160-bar series that produces BREAKOUT, BREAKDOWN and volatility labels. `assessCandles` itself was not changed apart from the additive `regimeModel` field |
| 2 Vocabulary mapping documented and tested | PASS | Table above and in `02 §5`; `vocabulary_maps_every_native_adx_ema_label…`, `category_and_label_names_are_one_to_one` |
| 3 Transition matrix and transition-conditioned metrics available | PASS | `transition_matrix_counts_consecutive_pairs_on_a_constructed_series`, `single_regime_series…`, `phases_are_causal_and_window_bounded`, `evaluate_buckets_trades_by_entry_phase`, `backtest_lab_report_records_model_tag…` |
| 4 Under-sampled buckets never show a metric | PASS | `bucket_below_minimum_shows_insufficient_sample_and_no_metric`, `regime_performance_summary_applies_the_minimum_sample_rule`; the Backtest Lab regime table now renders `RegimeSampleRule.summary` |
| 5 Existing tests and guard scans green | PASS | §4, §7 |

## 4. Tests
- New: `core/autonomous/.../regime/RegimeEngineTest.kt` (11), `core/p23/.../V4RegimeModelTest.kt` (7, one opt-in benchmark).
- Causality: both models are checked by perturbing every bar after a cut and asserting labels up to the cut are unchanged, and by comparing `classifyAll(prefix).last` with the full-series label.
- Edge cases: warm-up (UNKNOWN), empty series, out-of-range index, a flat series (never trending), a single-regime series (no changes, every bar STABLE), labels that never occur (`frequency` null, listed in `absentLabels`).
- Existing tests modified: none.
- Full CI unit-test command (this container): BUILD SUCCESSFUL in 15m 44s; **1,520 tests, 0 failures, 7 skipped** (Wave 1 end: 1,502 / 0 / 6; +18 new tests, +1 skip = the opt-in benchmark).

## 5. Visual evidence
Text changes only, in the Backtest Lab body: the regime rows show the model tag and `RegimeSampleRule.summary` (with D04 `EnumLabels` regime names), and a new "Regime transitions" block appears. `:app:verifyRoborazziDebug --tests '*ScreenshotsTest*'`: 811 tests, **0 diffs**, 2 documented skips. No baseline captures a filled Backtest Lab regime table (the P2.2 screenshots stop above it), so no G01 baseline record was needed. Lint (`lintDebug` + `lint_summary.py`): 13 modules, 0 errors, 38 warnings, 23 hints (unchanged).

## 6. Performance evidence
`FOT_BENCHMARK=1 ./gradlew :core:p23:test --tests '*V4RegimeModelTest.benchmark*'`: `RegimeIntelligenceV4Model.classifyAll` on 1,000,000 synthetic H1 bars in **874 ms** (budget 3 s). JVM number, not device evidence. The batch path computes the indicators once, keeps the 100-bar ATR median in a sorted window and scans the 19-bar structure window per bar. `AdxEmaRegimeModel.classifyAll` is `RegimeClassifier.classifySeries` (single pass), which Backtest Lab already ran before R05; it was not benchmarked separately.

## 7. Guard scans
Phase 2–2.4 scans (6/8/7/9/9 checks), `verify_artifacts.py` (all phases), `fot-p1/tools/validate_p1.py`, `contrast_check.py`, `scan_tokens.py` (it caught two literal `sp` sizes in the new block, replaced with `FotTheme.tokens.type.section` / `caption`), scanner unit tests: PASS.

## 8. Deviations and open items
1. **Consumers still on native strings.** `SuccessIntelligence` (its own ≥ 2-trade regime threshold), `TemplateOs.regimeCompatibility`, `PaperTradingEngine`, `MasterTrader`, `AutonomousController` and `WalkForwardOptimizer`'s regime field keep the ADX/EMA native strings. Every native string is also a canonical label name, so `RegimeLabel.fromId` reads them, but they do not record the model tag. Moving them is follow-up work (R06/R07 touch these paths).
2. **`SimulatedTrade.entryRegime` and `MetricsSnapshot.regimePerformance` are unchanged** (native strings). The model tag sits on the report next to them, so no persisted format changed. The new report fields are additive and nullable (owner sign-off on schema, as with earlier additive fields).
3. **Registry for the V4 model is lazy.** `RegimeModels.byTag("fot-v4-regime-intelligence@1")` returns the model only after `RegimeIntelligenceV4Model` has been touched once (the module layering prevents autonomous from registering it).
4. **Transition window N = 5 bars is PROVISIONAL** (`RegimeTransitions.DEFAULT_WINDOW_BARS`); it should move into `StatPolicy` if the owner wants it governed with the other thresholds.
5. No new regime algorithm (prompt §18). The hysteresis band is documented, not changed.

## 9. Honesty statement
- No live execution path added: yes (research analytics only).
- No synthetic data labelled live: yes.
- No probability of profit: transition frequencies are labelled historical, not a forecast.
- Results above are from commands actually run in this container.
