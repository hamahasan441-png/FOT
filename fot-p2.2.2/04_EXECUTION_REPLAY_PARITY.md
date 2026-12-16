# FOT P2.2.2 — Execution, Replay and Backtest Parity Audit

Baseline: `main` at `2f1f26eef188b9e62f0ac0dc35135ba260f22419` (merge of P2.2.1 / PR #5).
Scope: source inspection only. This subagent did not edit code and did not run Gradle.
Test references below are existing test sources; their execution result must be taken from `02_CI_TEST_EVIDENCE.md`.

## Verdict summary

| Area | Status | Evidence |
|---|---|---|
| Shared indicator calculations | VERIFIED | Live chart and strategy evaluator both call `IndicatorRegistry`. |
| Shared strategy evaluation | VERIFIED for Backtest Lab, ReplayStrategySession, PaperTradingEngine | All three call `SharedStrategyEvaluator`; live terminal backtest does not (F-PARITY-01). |
| Shared market structure / ICT-SMC | NOT VERIFIED | `SmcDetector` is used only by the chart evidence screen; it is not a strategy operand or execution input. |
| Shared risk calculations | VERIFIED for paper sizing; intentional extra gates in paper | Shared kernel and paper use `RiskEngine` sizing only in paper; paper adds hard risk gates. |
| Candle normalization | NOT VERIFIED | `MarketDataNormalizer` is not called by the execution kernels; validation differs per engine. |
| Timestamp and session logic | VERIFIED (UTC-based, limited) | Candle time is UTC epoch; paper day rollover uses UTC day key. No exchange calendar is modelled. |
| Explicit execution assumptions | VERIFIED | `ExecutionCosts` and `SharedExecutionResult.INTRABAR_NOTE` document spread, slippage, commission, swap, latency, partial fills and stop-first ambiguity. |
| Point-in-time / no future data | VERIFIED for tested paths | Prefix tests exist for indicators, evaluator, replay and paper. |
| No synthetic ticks from OHLC | VERIFIED | Fills use next eligible bar open or stop/target prices; no tick generator exists. |
| OHLC intrabar ambiguity | VERIFIED | Stop-first is applied and `ambiguousIntrabar` is set when stop and target are both touched. |
| Cross-engine deterministic parity tests | NOT VERIFIED | Backtest/Replay/Paper parity is tested for one long fixture; several fields and cases are not covered (F-PARITY-06). |

## 1. Shared calculation evidence

### Indicator engine

- Live chart: `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/TerminalController.kt:387-391` calls `IndicatorRegistry.compute`.
- Strategy DSL: `core/strategy/src/main/kotlin/com/fot/core/strategy/dsl/StrategyDsl.kt:221-232` calls `IndicatorRegistry.compute` and blocks negative offsets (`offset < 0` returns null values).
- Shared execution: `core/autonomous/src/main/kotlin/com/fot/core/autonomous/execution/SharedExecutionEngine.kt:111` calls `SharedStrategyEvaluator.evaluateSeries`; ATR at `:116` calls `IndicatorRegistry.compute("atr", ...)`.
- Paper trading: `core/autonomous/src/main/kotlin/com/fot/core/autonomous/paper/PaperTradingEngine.kt:442-443` calls `SharedStrategyEvaluator.evaluateSeries` and `RegimeClassifier.classifySeries`; ATR at `:1477` uses `IndicatorRegistry.compute("atr", ...)`.
- Indicator causality test exists for every registered indicator: `core/indicators/src/test/kotlin/com/fot/core/indicators/IndicatorQualityTest.kt:128-150` compares full-series and prefix output.

### Strategy evaluation

- Backtest Lab delegates to `SharedExecutionEngine`: `core/autonomous/src/main/kotlin/com/fot/core/autonomous/execution/BacktestLab.kt:152`.
- Replay delegates to `SharedExecutionEngine` on the prefix and evaluates the current bar with `SharedStrategyEvaluator.evaluateAt`: `core/autonomous/src/main/kotlin/com/fot/core/autonomous/execution/ReplayStrategySession.kt:201-211`.
- Paper uses the same evaluator and regime classifier: `PaperTradingEngine.kt:442-443`.
- Conflict handling is the same: both shared engine and paper avoid a trade when long and short rules fire on one bar (`SharedExecutionEngine.kt:536-537`, `PaperTradingEngine.kt:826-838`).

### Market structure / ICT-SMC

- `core/strategy/src/main/kotlin/com/fot/core/strategy/smc/SmcDetector.kt:20-47` is the only SMC implementation.
- Its only runtime consumer found is `TerminalController.kt:470` for chart evidence.
- `StrategyDsl.kt:215-232` resolves only OHLC, volume, constants and registered indicators. There is no SMC operand.
- `SharedExecutionEngine`, `BacktestLabEngine`, `ReplayStrategySession` and `PaperTradingEngine` do not call `SmcDetector`.
- Result: SMC is not duplicated, but it is **not shared** with strategy evaluation or any execution engine. This is a scope gap, not a hidden calculation difference.

### Risk calculations

- Paper uses `RiskEngine.evaluate` at decision time (`PaperTradingEngine.kt:859`), at fill time (`:991`) and for partial-fill remainders (`:662`, `:672`). It passes risk policy limits at `:1430-1434`.
- Shared execution uses strategy risk percentage for sizing only: `SharedExecutionEngine.kt:146-151` and `:370-374`. It does not call `RiskEngine`.
- Paper risk percentage is capped by `minOf(riskPolicy.maxRiskPerTradePctCap, strategy.riskRequirements.maxRiskPerTradePercent)` (`PaperTradingEngine.kt:445`). Backtest/Replay use the strategy percentage directly (`SharedExecutionEngine.kt:146`). With the default cap of 5% and a strategy that requests more than 5%, paper sizes smaller than Backtest/Replay. This is an intentional safety cap only if documented and tested; it is currently not tested in `CrossEngineParityTest`.
- Paper adds daily-loss, drawdown, exposure, cost-ratio, warning and unknown-state gates (`PaperTradingEngine.kt:859-866`, `:991-993`). Backtest/Replay do not have these gates. This is an intentional paper-trading safety difference; it must be stated whenever results are compared.

### Candle normalization and timestamp/session logic

- `MarketDataNormalizer.normalize` checks finite values, positive OHLC, high/low against open/close, volume, positive open time and timeframe grid alignment: `core/marketdata/src/main/kotlin/com/fot/core/marketdata/NormalizationAndQuality.kt:25-70`.
- The shared execution kernel checks only non-empty input and strict timestamp ordering: `SharedExecutionEngine.kt:94-109`.
- Paper checks strict ordering and finite positive OHLC plus `high >= low`: `PaperTradingEngine.kt:429-431`. It does not check `high >= max(open, close)`, `low <= min(open, close)` or timeframe alignment.
- Paper checks the strategy timeframe only indirectly; `SharedExecutionEngine.kt:88-93` rejects unsupported timeframes, while `PaperTradingEngine` has no equivalent `supportedTimeframes` check.
- All engines use candle `openTimeEpochMs` directly. Paper day rollover uses UTC day key via `Math.floorDiv(bar.openTimeEpochMs, 86_400_000L)` (`PaperTradingEngine.kt:614`). Order-flow session profiles also use UTC day buckets (`core/charts/src/main/kotlin/com/fot/core/charts/orderflow/OrderFlow.kt:146`). No exchange session or holiday calendar exists; this is an explicit limitation.
- `TimeframeAggregator` buckets by UTC `floorDiv` and drops an incomplete final bucket (`core/autonomous/src/main/kotlin/com/fot/core/autonomous/observer/MarketObserver.kt:1240-1266`). It does not check for missing bars inside a bucket (F-PARITY-07).

## 2. Execution assumptions and causal guarantees

- Costs are explicit in `ExecutionModels.kt`: half-spread per side (`:39-58`), adverse slippage, commission per trade/unit (`:60`), swap per bar, latency bars, deterministic partial fills (`:64-68`). `INTRABAR_NOTE` is explicit at `ExecutionModels.kt:238-240` and attached to every trade (`SharedExecutionEngine.kt:258`, `PaperTradingEngine.kt:1231`).
- Entry signals are evaluated at bar close and filled at the next eligible open plus latency: `SharedExecutionEngine.kt:533-543`, `PaperTradingEngine.kt:824-826` and `:954-976`.
- Stop and target are checked intrabar; when both are touched, stop-first is used and `ambiguousIntrabar` is set: `SharedExecutionEngine.kt:453-474`, `PaperTradingEngine.kt:711-735`. No synthetic tick data are created.
- Backtest defaults to force-close at the final bar (`SharedExecutionEngine.kt:585-604`). Replay forces `forceCloseAtEnd = false` (`ReplayStrategySession.kt:125`). Paper does not force-close; it leaves the open position and marks it to market at each close (`PaperTradingEngine.kt:975-976` region and `:1450-1475`). This is an intentional lifecycle difference; comparisons must use closed trades before the end or compare open-position state separately.
- Point-in-time tests:
  - Evaluator: `core/autonomous/src/test/kotlin/com/fot/core/autonomous/SharedKernelTest.kt:24-47`.
  - Regime classifier prefix parity: `SharedKernelTest.kt:49-56`.
  - Replay prefix equals shared kernel and ignores future mutations: `SharedKernelTest.kt:58-140`; `CrossEngineParityTest.kt:228-246`.
  - Paper ignores future candle changes: `CrossEngineParityTest.kt:207-226`.
  - Replay prefix equals truncated shared run: `CrossEngineParityTest.kt:139-205`.
- No test found that proves the live chart's replay indicator cache is prefix-computed; see F-PARITY-03 (safe today because all indicators pass prefix-invariance tests).

## 3. Cross-engine parity test coverage

`core/autonomous/src/test/kotlin/com/fot/core/autonomous/CrossEngineParityTest.kt` contains four tests:

1. `backtest_replay_and_paper_agree_on_closed_trade_economics` (`:70-137`) uses zero costs, one long fixture, partial exit at 1R, breakeven at 1R; compares Backtest Lab, Replay end snapshot and Paper closed trade via `assertSameEconomics` (`:42-69`).
2. `replay_step_seek_and_prefix_match_backtest_prefix` (`:139-205`) uses realistic costs and compares Replay prefix, truncated shared run and full Backtest Lab.
3. `paper_engine_is_point_in_time_and_ignores_future_candle_changes` (`:207-226`).
4. `replay_never_sees_future_candles` (`:228-246`).

`assertSameEconomics` compares: signal bar, entry/exit bar, entry/exit price, initial/final stop, target, quantity, risk per unit, initial risk amount, gross P&L, commission, spread, slippage, swap, net P&L, R multiple, exit reason, intrabar ambiguity, duration, entry regime, partial-exit flag and synthetic flag.

Not compared or not tested:
- Realistic costs for paper versus Backtest/Replay (paper parity test uses zero costs at `:127`).
- `latencyBars > 0`.
- ATR-based stop/target and short-side trades across all engines.
- Partial entry fills across Backtest, Replay and Paper in one test (paper partial-entry tests exist in `PaperHardeningTest.kt:100-205` and compare selected fields against the shared kernel).
- Risk-policy cap and risk-gate differences.
- MAE/MFE, `entryContext`, `fills` detail, annotations and equity curve for paper versus backtest.
- Signal boolean values (`longEntry`, `shortEntry`, exit/invalidation booleans); only signal bar index is compared.

## 4. Findings

### F-PARITY-01 — High — Duplicate legacy backtest and walk-forward engine remains wired to the live terminal

- Files: `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/TerminalController.kt:695-703` and `:718-729`; `core/strategy/src/main/kotlin/com/fot/core/strategy/backtest/BacktestEngine.kt:105,127,180`; `core/strategy/src/main/kotlin/com/fot/core/strategy/walkforward/WalkForward.kt:131-142,154-165`.
- Evidence: `TerminalController.runBacktest` calls `BacktestEngine.run(BacktestRequest(...))`, and `runWalkForward` calls `WalkForwardRunner.run(...)`, which calls `BacktestEngine.run`. The legacy engine has `ENGINE_VERSION = "fot-backtest-1.0.0"`, a separate `CostModel` (commission per trade and slippage only), and its own fill/position loop. Backtest Lab uses `SharedExecutionEngine` through `BacktestLabEngine.run` (`BacktestLab.kt:152`).
- Root cause: P2.2 added a shared kernel and Backtest Lab, but the P2.1 terminal backtest and walk-forward paths were not migrated.
- Impact: The same strategy and candles can produce different trades, fees and metrics in the Live Chart Strategy Builder/Backtest screen versus Backtest Lab. This violates the single-execution-engine requirement and creates two maintenance paths.
- Proposed correction: Make `TerminalController.runBacktest` and legacy walk-forward delegate to `BacktestLabEngine` / `WalkForwardOptimizer` (or make legacy `BacktestEngine.run` a thin adapter over `SharedExecutionEngine`), mapping legacy UI types. Preserve existing UI contracts.
- Proposed regression test: Run the same strategy/candles through `TerminalController.runBacktest` and `BacktestLabEngine` with equivalent costs; assert identical entry/exit indices, prices, quantity, costs and net P&L; add the same parity check for walk-forward window reports. Mark legacy APIs as deprecated only if no external callers remain.

### F-PARITY-02 — Medium — Shared ReplayStrategySession is not wired to the Quant OS UI; live chart replay is visual only

- Files: `feature/autonomous/src/main/java/com/fot/feature/autonomous/AutonomousController.kt:40-50` (nine destinations, no Replay); `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/TerminalController.kt:334-357` (replayIndex toggle/step); `core/charts/src/main/kotlin/com/fot/core/charts/engine/ChartEngine.kt:403-417` (`asOfWindow`/`stepReplay`); `core/autonomous/src/main/kotlin/com/fot/core/autonomous/execution/ReplayStrategySession.kt:104-214`.
- Evidence: `ReplayStrategySession` is referenced only by tests and research reproduction strings. `TerminalController` replay state only truncates chart candles and clears on template apply (`:634`), so the chart shows past candles but does not display replay trades, annotations, open position or trade explanations. `AutonomousController.activeSeries()` (`:150-158`) does respect the truncation for research calls, but no replay session object or replay destination exists.
- Root cause: P2.2 implemented the replay kernel and tests, but did not connect it to navigation/UI.
- Impact: Replay cannot be validated as an integrated feature. Live Chart, Replay, Backtest and Paper do not share one visible execution path; users cannot inspect the tested replay economics on screen.
- Proposed correction: Add a Replay destination or a replay panel in Quant OS that owns `ReplayStrategySession` with the active series and config, and renders its snapshot/annotations/equity. Keep chart replayIndex synchronized if desired.
- Proposed regression test: Controller/UI test that starts replay, steps one bar, asserts snapshot currentIndex changes, trades/annotations are bounded by currentIndex, and the shared chart state renders the replay overlay. Until implemented, mark device Replay validation NOT TESTED.

### F-PARITY-03 — Low — Live chart replay displays indicators computed on the full series, not the replay prefix

- Files: `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/TerminalController.kt:375-378`, `:387-391`; `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartPaneView.kt:134,154,172-176`.
- Evidence: `ChartPaneView` displays `controller.candlesFor(...)`, which is truncated during replay, but calls `controller.indicatorResult(pane, cfg)`, which computes on `allCandles(pane)` (full series) and returns a full-length result. The current 51 indicators pass prefix-invariance tests (`IndicatorQualityTest.kt:128-150`), so visible values are expected to be equal to a prefix computation; this is not a current lookahead leak.
- Impact: A future non-causal indicator or a length-dependent indicator would leak or misalign silently during replay. The cache key at `TerminalController.kt:389` also excludes replayIndex.
- Proposed correction: Compute indicator results from `candlesFor` (or document and test prefix invariance at the controller layer); include replay index in the cache key.
- Proposed regression test: With replayIndex set, assert chart candle count and indicator value list length match, and values at indices 0..replayIndex equal a fresh computation on the truncated candle list.

### F-PARITY-04 — Medium — Paper partial-fill remainder has additional risk checks that SharedExecutionEngine does not apply

- Files: `SharedExecutionEngine.kt:430-440`; `PaperTradingEngine.kt:659-698`.
- Evidence: Shared kernel fills a pending partial-fill remainder as `remainingUnfilled * frac` at the next open without rechecking risk. Paper re-evaluates `RiskEngine` with existing exposure and remaining risk budget; it can reduce or cancel the remainder and records CANCEL/WAIT. `PaperHardeningTest.kt:187-205` proves this behavior for an exposure-blocked case.
- Impact: When partial fills and active risk limits coincide, paper trades can differ from Backtest/Replay. This is an intentional safety difference, but it is not documented or tested as an intentional difference in `CrossEngineParityTest`.
- Proposed correction: Keep the safety behavior. Document it in `03_RISK_PAPER_TRADING_AUDIT.md` and parity documentation. Add two parity tests: (a) partial fills with permissive risk policy produce identical economics across Shared/Backtest/Replay/Paper; (b) blocked remainder produces a documented divergence (paper cancels, shared fills) with no false equality assertion.

### F-PARITY-05 — Medium — Paper does not share timeframe and full OHLC validation with the shared kernel / normalizer

- Files: `SharedExecutionEngine.kt:88-93,107-109`; `PaperTradingEngine.kt:429-431`; `core/marketdata/src/main/kotlin/com/fot/core/marketdata/NormalizationAndQuality.kt:25-70`.
- Evidence: Shared kernel rejects unsupported strategy timeframes and enforces strictly ordered timestamps. Paper does not check `strategy.supportedTimeframes`; it checks finite positive OHLC and `high >= low` but not `high >= max(open, close)`, `low <= min(open, close)`, positive open time or timeframe grid alignment. `MarketDataNormalizer` implements the complete checks but is not called by either kernel. Paper also caps risk at 5% by default while the shared kernel can use a strategy risk above 5% (`PaperTradingEngine.kt:445` vs `SharedExecutionEngine.kt:146`).
- Impact: Malformed candles or an unsupported timeframe can be accepted by paper and rejected by backtest/normalizer. A strategy with risk >5% produces different position sizes in paper unless the paper policy cap is raised or the shared config uses the same cap.
- Proposed correction: Extract one shared candle-validation function (or call `MarketDataNormalizer`) for all engines; add the supported-timeframe check to paper; document or make the paper risk cap explicit in `ExecutionConfig` for fair comparisons.
- Proposed regression test: Feed malformed candles (e.g., high below open, negative timestamp, misaligned time) and unsupported timeframe to Shared, Backtest, Replay and Paper; assert consistent rejection or documented behavior. Add a risk-cap parity test with a strategy risk of 10% and compare paper versus Backtest/Replay.

### F-PARITY-06 — Medium — SMC/market structure is not part of the shared strategy and execution path

- Files: `core/strategy/src/main/kotlin/com/fot/core/strategy/smc/SmcDetector.kt:20-47`; `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/TerminalController.kt:470`; `core/strategy/src/main/kotlin/com/fot/core/strategy/dsl/StrategyDsl.kt:215-232`.
- Evidence: The only SMC detector implementation is used for chart evidence. Strategy DSL operands are OHLC, volume, constants and indicators only. No autonomous engine calls `SmcDetector`.
- Impact: The requirement "market structure calculations are shared" is not met; ICT/SMC evidence shown on the chart cannot be reproduced in Backtest/Replay/Paper decisions.
- Proposed correction: Either (a) declare SMC chart evidence as non-executable and remove any implication that it is part of strategy parity, or (b) add a causal SMC feature adapter with a fixed output contract to the strategy DSL and route all engines through it. Do not add a second SMC implementation.
- Proposed regression test: If integrated, evaluate the same SMC-derived operand on full and prefix candles and compare all four engines on a fixture with an SMC-based strategy. If not integrated, assert no engine imports/uses `SmcDetector` and document as NOT CONFIGURED for execution.

### F-PARITY-07 — Low — Timeframe aggregation does not detect missing source bars inside a bucket

- Files: `core/autonomous/src/main/kotlin/com/fot/core/autonomous/observer/MarketObserver.kt:1240-1266`.
- Evidence: `TimeframeAggregator.aggregate` groups supplied bars by UTC bucket and drops only a final bucket whose end is after `lastCompleteClose`. It does not verify that a bucket contains all expected source bars. A gap inside an otherwise completed bucket yields a higher-timeframe candle built from fewer bars.
- Impact: Higher-timeframe series used by observers/research may silently contain partial buckets when a source gap exists.
- Proposed correction: Track expected source count per bucket and drop or flag incomplete buckets (prefer explicit data-quality warning). Add the rule to the existing quality semantics rather than silently repairing candles.
- Proposed regression test: Remove one H1 bar from the middle of a completed H4 bucket; assert the partial H4 bucket is excluded or flagged, and complete buckets remain identical to the full-series aggregation.

## 5. Intentionally different behavior (not parity defects)

- **Paper risk gates:** paper blocks BLOCKED/UNKNOWN and, by default, WARNING states; Backtest/Replay do not apply `RiskEngine` gates. This is required safety behavior (`PaperTradingEngine.kt:859-866`, `:991-993`).
- **Paper risk cap:** default 5% cap can reduce size versus a strategy requesting >5% (`PaperTradingEngine.kt:445`). Must be aligned or documented for comparisons.
- **End-of-data handling:** Backtest force-closes at final close by default; Replay keeps the open position; Paper leaves the open position and marks it to market. Compare closed trades or open snapshots explicitly.
- **Warm-up/start index:** Backtest default `warmUpBars = 50`; Paper defaults `startIndex = 0`; parity tests set `warmUpBars = 0` and `startIndex = 0` (`CrossEngineParityTest.kt:73,105,139`). Equity curve length therefore differs on default settings while trade economics should match once signals start.
- **Fill price for bracket rules:** Shared, Replay and Paper all compute stop/target at the fill price using the signal-bar ATR/value, so bracket parity holds for tested long fixtures (`SharedExecutionEngine.kt:163-180`, `PaperTradingEngine.kt:984-985`).

## 6. Recommended concrete parity tests (not yet added by this subagent)

1. **Realistic-cost parity:** Backtest vs Replay vs Paper with spread ticks, tick size, slippage, commission per trade/unit, swap per bar, latency 0 and latency 1; compare all `SimulatedTrade` fields and fills.
2. **Latency parity:** Signal at bar i, latencyBars = 1; assert all engines fill at bar i+2 open and produce identical economics.
3. **ATR bracket parity:** Strategy with `StopRule.AtrMultiple` and `TargetRule.RiskReward` / `AtrMultiple`; assert stop/target/size/net P&L match.
4. **Short-side parity:** Valid short entry and short exit/invalidation; assert all engines match.
5. **Partial-entry parity:** `allowPartialFills = true`, modest volume; permissive risk policy must match Shared/Backtest/Replay/Paper; restrictive policy must show documented paper-only cancellation without changing the shared engine.
6. **Intrabar ambiguity parity:** Bar touches stop and target; all engines must use stop-first and set `ambiguousIntrabar = true` with the same exit price and note.
7. **Legacy live-terminal parity:** `TerminalController.runBacktest` / `runWalkForward` results must match `BacktestLabEngine` / `WalkForwardOptimizer` after F-PARITY-01 correction.
8. **Replay UI wiring:** Controller test for replay destination/session snapshot and chart overlay after F-PARITY-02 correction.
9. **Validation parity:** Malformed candles and unsupported timeframe rejected consistently after F-PARITY-05 correction.

## 7. Honesty statement

- No code or tests were modified by this audit doc owner.
- No Gradle execution was performed here; all test results and counts must come from the parent's Phase C run in `02_CI_TEST_EVIDENCE.md`.
- Device-level Replay, chart animation, FPS and memory behavior are NOT TESTED; no emulator or system image exists in this workspace.

## 8. P2.2.2 closure status (Phase J)

| Finding | Severity | Closure status | Evidence |
|---|---|---|---|
| F-PARITY-01 | High | FIXED | `SharedBacktestAdapter.kt` maps `SharedExecutionEngine` results to legacy terminal `BacktestReport`/`WalkForwardReport` types; `TerminalController.runBacktest` and `runWalkForward` use it. Test: `TerminalControllerTest.terminalBacktestAndWalkForwardUseSharedExecutionKernel` asserts engine version, trade fields and WFO window engine version against direct shared execution. |
| F-PARITY-02 | Medium | ACCEPTED LIMITATION | Quant OS still has no Replay destination or replay trade overlay. Core `ReplayStrategySession` remains tested. |
| F-PARITY-03 | Low | ACCEPTED LIMITATION | Chart replay indicator cache still uses the full series; all registered indicators pass prefix-invariance tests. |
| F-PARITY-04 | Medium | INTENTIONAL / DOCUMENTED | Paper keeps stricter risk checks at partial-fill remainders. Allowed partial entry now matches shared economics (tested). Blocked remainder intentionally differs and is tested. |
| F-PARITY-05 | Medium | ACCEPTED LIMITATION | Paper does not call `MarketDataNormalizer` or check unsupported strategy timeframe directly; paper risk cap stays at 5%. |
| F-PARITY-06 | Medium | ACCEPTED LIMITATION | SMC stays chart evidence only; no duplicate engine exists; SMC execution parity is NOT VERIFIED. |
| F-PARITY-07 | Low | ACCEPTED LIMITATION | Timeframe aggregation does not flag missing source bars inside a complete bucket. |

Shared kernel and parity tests executed in Phase C: `SharedKernelTest`, `CrossEngineParityTest`, `ExecutionBacktestTest`, and `PaperHardeningTest` partial-fill parity. All 444 tests passed. Device-level replay remains NOT TESTED — BLOCKED.
