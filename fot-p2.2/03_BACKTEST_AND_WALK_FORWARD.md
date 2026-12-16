# FOT P2.2 — Backtest Lab and Walk-Forward

## 1. Shared execution model

`SharedExecutionEngine` is the single execution simulator used by Backtest Lab, Replay, Strategy Evaluation and Paper Trading.

- Signals are evaluated at bar close on visible candles only (`PointInTimeSeries`).
- Entry fills occur at the next eligible bar open plus configured latency bars.
- Costs: spread in ticks × tick size, slippage percent, commission per trade, swap/funding per bar held.
- Stop-first handling when a bar touches both stop and target (`ambiguousIntrabar=true`); the assumption is recorded on the trade and in `SharedExecutionResult.INTRABAR_NOTE`.
- Deterministic partial fills when volume-limited (`allowPartialFills`), with remainder handled on later bars.
- Position management: planned partial exit at R, breakeven move, ATR trailing stop, time exit, optional end-of-data force close or open-position snapshot.
- OHLC data cannot prove intrabar order; tick-level execution accuracy is not claimed.

## 2. Backtest Lab

`BacktestLabEngine.run(BacktestLabRequest)` returns `BacktestLabReport` with:

- `runId`, `status`, `errors`, `warnings`, `note`, `syntheticResearchOnly`, `lookAheadGuard`.
- `metrics: MetricsSnapshot` (see below).
- `trades: List<SimulatedTrade>` with entry/exit indices and prices, initial/final stop, target, quantity, risk per unit, gross/net PnL, commission/spread/slippage/swap, R multiple, exit reason, ambiguous intrabar flag, MAE/MFE in R, duration bars, entry regime, partial-exit flag, fills, entry/exit detail.
- `equityCurve`, `annotations` (entry, exit, stop loss, take profit, partial exit, stop moved, invalidation, strategy event, time exit).
- `scenarioAnalysis` (bullish/bearish/neutral) and `metrics.regimePerformance` (trending/ranging/transition/volatile).
- `reproducibility: ReproducibilityRecord` with config hash, data fingerprint, engine version, strategy/symbol/timeframe/feed identity, look-ahead guard, point-in-time flag and intrabar note.
- `barsEvaluated`, `barsInMarket`.

`BacktestLabEngine.compare` runs multiple strategies on the same series/costs and returns `StrategyComparisonRow` with total/net return, max drawdown, profit factor, expectancy R, Sharpe, trade count, robustness score and run id.

`BacktestLabExporter` exports JSON and Markdown reports. The UI shows the Markdown export in Backtest Lab and History & Reports.

### Metric definitions and limitations

| Metric | Calculation | Limitation |
|---|---|---|
| Total return % | (final equity − initial equity) / initial equity × 100 | Includes unrealized only if force-closed; open positions are reported separately |
| Net return after costs % | Same as total return with all modelled costs deducted | Costs are assumptions, not broker-confirmed fills |
| Win rate / loss rate | Share of closed trades with net PnL > 0 / < 0 | Small samples are noisy; not an optimization objective |
| Profit factor | Gross profit / gross loss | Undefined (`n/a`) when gross loss is zero |
| Expectancy (R) | Mean R multiple of closed trades | R depends on modelled stop and costs |
| Avg win / avg loss | Mean net PnL of winning / losing trades | Currency units, not R |
| Max drawdown % | Largest peak-to-trough equity decline | Bar-close equity; intrabar drawdown may be larger |
| Recovery factor | Net profit / max drawdown | Undefined when drawdown is zero |
| Sharpe / Sortino / Calmar | Annualized return/volatility ratios from bar equity returns; Calmar = return / max drawdown | Synthetic series length is short; ratios are diagnostic only |
| MAE / MFE (R) | Worst / best excursion in R during the trade | Derived from OHLC bars, not ticks |
| Trade duration | Bars held per trade (average and max) | Bar-based, not wall-clock |
| Consecutive wins / losses | Longest streak in closed trades | Small samples |
| Exposure % | Bars in market / bars evaluated × 100 | Based on simulated position presence |
| Turnover | Sum of traded notional / initial equity | Includes partial fills |
| Cost attribution | Commission, spread, slippage, swap totals | Assumed cost inputs |
| Regime performance | Metrics grouped by `RegimeClassifier` regime | Regime classification is deterministic and heuristic |

The objective used by walk-forward selection is `RiskAdjustedObjective.score` (risk-adjusted, with minimum trade and drawdown constraints), not win rate or total profit alone.

## 3. Walk-forward optimization

`WalkForwardOptimizer.run(WalkForwardOptimizationRequest)`:

1. **Planner** (`WalkForwardPlanner`): rolling or anchored folds; multiple train/validation ratios; non-overlapping rolling default step; anchored training expands only with past bars. All indices are inclusive and size-bounded.
2. **Training**: selects the best variant per fold using `RiskAdjustedObjective` with minimum trades and optional max drawdown constraint.
3. **Validation**: evaluates the frozen selection once; validation never chooses parameters. A fold that fails validation does not evaluate the test slice.
4. **Independent test**: evaluated once only after validation passes; never used for selection.
5. **Aggregation**: out-of-sample test metrics, compounded/average test return, worst test drawdown, evaluation rate, OOS scenario/regime breakdowns.
6. **Diagnostics**: selection counts and stability ratio, parameter stability, train/validation/test mean scores, return degradation, drawdown increase, overfit warning, notes.
7. **Monte Carlo**: deterministic bootstrap of OOS trade R multiples (seed, runs, mean/p05/p50/p95 total R, probability of loss, median/worst max drawdown R). Returns `runs=0` when there are no OOS trades.
8. **Verdict**: `RESEARCH_SUPPORTED`, `REJECTED` or `INCONCLUSIVE` with explicit reasons. `testIsolationProof` states the separation.

Anti-leakage measures: point-in-time prefix access, training-only selection, frozen validation gate, single test evaluation, non-overlapping default folds, explicit look-ahead guard flags, deterministic seeds and hashes. Walk-forward support is research evidence only and never promotes a strategy automatically.

## 4. Verification

- `core/autonomous/src/test/.../ExecutionBacktestTest.kt`: entry/exit correctness, spread/slippage/commission, stop/target handling, partial fills, intrabar ambiguity, partial exit/breakeven/trailing/time exit, invalid strategy/timeframe, deterministic reproducibility.
- `core/autonomous/src/test/.../WalkForwardTest.kt`: rolling/anchored window correctness, training/validation/test isolation, ratio handling, parameter stability, OOS separation, Monte Carlo, reproducibility.
- `core/autonomous/src/test/.../SharedKernelTest.kt`: point-in-time access, no future data, replay controls, annotations, timeframe aggregation.
- `app/src/test/.../P22ControllerTest.kt`: Backtest Lab/WFO reproducibility, config hash equality across repeated runs, export content, replay prefix used by research series.
- `app/src/test/.../P22UiTest.kt`: Backtest Lab report and WFO isolation visible in UI.
- Observed: `:core:autonomous:test` 52 tests, 0 failures; full suite 402 tests, 0 failures.
