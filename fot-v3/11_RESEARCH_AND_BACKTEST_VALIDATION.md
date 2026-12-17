# 11 — Research and Backtest Validation

Implementation: `core/p23/src/main/kotlin/com/fot/core/p23/v3/ResearchEvolution.kt` (commit `d5ae520`); controller/UI path `AutonomousController.v3ResearchDataset()/runV3Research()` and Template Studio "Run V3 research" (commit `f75e58f`). Existing `InstitutionalBacktester`/`SharedExecutionEngine` kernels are reused; no second backtest kernel.

## 1. `ResearchEvolution.run`

Signature parameters: `dataset`, `variant = BacktestVariant.G_ADAPTIVE_FULL`, `costs = ExecutionCosts()`, `initialEquity = 100_000.0`, `templateId`, `includeWalkForward = false`, `wfTrainBars = 60`, `wfTestBars = 20`, `wfGrid = listOf(70.0)`, `monteCarloTrials = 200`, `monteCarloSeed = 42L`, `sensitivityGrid = listOf(66.0, 70.0, 74.0)`, `createdAtMs`.

Steps:

1. Base run via `InstitutionalBacktester.runVariant(dataset, variant, costs, initialEquity)`.
2. Optional WFO via `InstitutionalBacktester.runWalkForward(...)` (existing kernel).
3. Deterministic Monte Carlo bootstrap over `base.trades` (`Random(seed)`; trials clamped 10..20_000).
4. Sensitivity grid (values filtered 0<x<100, up to 6) via `runVariant` with `profileConfigOverride` value-area change.
5. Regime segments keyed by `SimulatedTrade.entryRegime` and session segments via `SessionCalendar.windowAt`.
6. Verdict + reasons + manifest with data fingerprint, config hash, reproducibility SHA-256 (`V3Hash.sha256`) over version/variant/symbol/market/timeframe/session/isSynthetic/hashes/templateId/costs/equity/MC params/grid/WFO flag.

`autoPromotionApplied` is always `false`; report note: "Research diagnostics only. No automatic strategy promotion. Synthetic profitability is not evidence of market edge."

## 2. Verdict semantics

- Base status not `OK` or metrics null: `BLOCKED` if errors mention unsupported/blocked, else `INSUFFICIENT_DATA`.
- Dataset `isSynthetic` → `INCONCLUSIVE` (even if profitable; reasons say "A profitable synthetic path is not proof of market edge").
- Non-synthetic sample < 10 → `INSUFFICIENT_DATA`.
- No WFO evidence → `INCONCLUSIVE`.
- WFO OOS trades < 10 or WFO verdict `INCONCLUSIVE` → `INCONCLUSIVE`.
- WFO verdict `REJECTED_OOS` → `FAIL`.
- WFO `RESEARCH_SUPPORTED_OOS` + base netReturn > 0 → `PASS` (research-only; no promotion/live-performance claim).
- Otherwise `INCONCLUSIVE`.

Monte Carlo: `INSUFFICIENT_DATA` with null distribution when no closed trades or initial equity ≤0 (note includes "No outcome distribution is fabricated" and "not a forecast probability"); otherwise trials, median/p05/p95 final return, negative-return sample fraction (labelled a historical sample statistic, not forecast probability); verdict `INSUFFICIENT_DATA` if trades <10, `INCONCLUSIVE` if synthetic, `PASS` if p05 >0 else `FAIL`. Empty trade set is tested as `INSUFFICIENT_DATA`.

## 3. Template → backtest integration

`AutonomousController.v3ResearchDataset()`:

- Uses active shared chart series (`activeSeries()`, reflects replay/index state), active pane instrument/timeframe, market from instrument asset class.
- Tick size from instrument metadata; `ProfileConfig`/`AdaptiveProfileConfig` from selected institutional template when selected, otherwise defaults; footprint settings from `FootprintSettingsLibrary.forMarket` with `allowOhlcvApproximation = true` (labelled).
- Empty trades/book snapshots; data notes explicitly state synthetic flag and no connected trades/order book, and that existing kernels are used.
- `runV3Research()` uses `ResearchEvolution.run(... templateId, includeWalkForward = false, monteCarloTrials = 60, monteCarloSeed = 42L, sensitivityGrid = listOf(70.0))` and publishes `v3ResearchReport`; UI shows it under `v3_research_report` with verdict, manifest hashes, synthetic/point-in-time/look-ahead flags, auto promotion false, Monte Carlo/sensitivity/segment summaries and reasons.

## 4. Test evidence

- Core `V3IntelligenceTest.researchEvolutionManifestMonteCarloAndSensitivityStayHonestOnSyntheticData` — asserts manifest fingerprint/config hash, synthetic/point-in-time/look-ahead flags, template ID, sensitivity grid values [68.0, 70.0], MC note "not a forecast probability" and verdict name, report note "No automatic strategy promotion", empty MC = `INSUFFICIENT_DATA` with null median. Passed (18.98s single-test wall time in JVM test run).
- UI/controller `V3IntelligenceUiTest.v3ResearchManifestAndVerdictStayHonestAndNeverAutoPromote` — actual `runV3Research()` on active synthetic EURUSD series returns manifest with synthetic/PIT/look-ahead, autoPromotionApplied false, template ID matched, verdict INCONCLUSIVE/INSUFFICIENT_DATA, reasons non-empty, MC note disclaimer, one sensitivity point, no promoted versions; UI `v3_research_report` shows "Auto promotion". Passed (22.456s single-test wall time including UI render).
- Regression core tests `InstitutionalStrategyResearchTest` and existing Backtest Lab UI remain green in `:core:p23:test` (60/60) and `P22UiTest` (9/9).

## 5. Anti-leakage and limits

- Structure calculation is prefix-only with explicit confirmation timestamps; research manifest marks `pointInTime = true`, `lookAheadGuard = true`, and uses existing InstitutionalBacktester point-in-time replay.
- Look-ahead, survivorship and realistic fill assumptions rely on existing kernels; no independent audit of every engine assumption beyond existing P2.3.1 tests.
- VectorBT parity remains as delivered in P2.3.1: worker unit tests only; real Python parity with Kotlin is **INCONCLUSIVE / NOT TESTED** (no vectorbt environment run in V3).
- Demo results are synthetic and always INCONCLUSIVE; no profitability/edge claim.
- Studio quick research disables WFO; full WFO/ablation remains available via existing Backtest Lab and research APIs. No device performance claim.
