# Phase 2.1 — Indicators and Strategies Report

## 1. Indicator engine (`:core:indicators`)

**Contract:** every indicator is pure and causal — value at bar `i` uses bars `0..i` only. `IndicatorRegistry` is the single registry; `get`, `compute`, `require`, `defaultParams`, `sanitizeParams` are the public entry points. Metadata includes id, name, category, output plots and parameter descriptors (key, default/min/max/step/description). Indicator results carry series/values/levels plus explicit insufficient-history behaviour; unavailable inputs produce explicit empty/unavailable results rather than invented numbers. `IndicatorQualityTest` and `IndicatorReferenceTest` verify causality, reference values, parameter validation and edge cases.

**55 indicators by category:**

| Category | Count | Indicators |
|---|---:|---|
| Trend | 12 | SMA, EMA, WMA, VWMA, HMA, DEMA, TEMA, KAMA, Supertrend, Ichimoku, PSAR, ADX |
| Momentum | 11 | RSI, Stochastic, Stochastic RSI, MACD, CCI, ROC, Momentum, Williams %R, Awesome Oscillator, TRIX, MFI |
| Volatility | 9 | ATR, Bollinger Bands, Keltner Channels, Donchian Channels, Historical Volatility, Realized Volatility, Volatility Percentile, Standard Deviation Bands, Choppiness Index |
| Volume | 10 | Volume, Volume SMA, OBV, A/D Line, Chaikin Money Flow, VWAP, Anchored VWAP, Volume Profile, Fixed Range Volume Profile, Session Volume Profile |
| Statistical | 13 | Z-Score, Rolling Mean, Rolling Std Dev, Rolling Correlation, Rolling Beta, Regression Channel, LinReg Slope, Percentile Rank, ATR-Normalized Movement, Volatility-Adjusted Momentum, Return Distribution, Drawdown, Regime Statistics |

**UI integration:** Indicators panel lists all 55 with category, add/remove, visibility, overlay/separate pane mode, parameter editing (clamped to metadata ranges), line width and colour token. `ChartEngine` maps indicator outputs to overlay or separate pane series; `ChartPaneView` draws overlays/oscillator panes; templates validate indicator ids/params against the registry.

## 2. Strategy engine (`:core:strategy`)

### DSL and evaluator
- `Operand`: `IndicatorValue(indicatorId, params, offset/field)` or `Constant(value)`.
- `RuleOperator`: comparison and cross operators (e.g. greater/less/cross-above/cross-below) with explicit missing-data behaviour: a condition with unavailable operands evaluates to unknown/not-satisfied and reports reason, never silently true.
- `RuleExpr`: `Condition`, `And`, `Or`, `Not`; pure `RuleEvaluator` (tested in `RuleEvaluatorTest`).

### Model, validator, lifecycle
- `StrategyDefinition` stores id, name, version, parent version, category, lifecycle, entry/exit/invalidation rules, stop/target/risk rules, indicator dependencies, required market data, regime assumptions, known weaknesses, owner approval, risk validation, test reports and `syntheticResearchOnly` flag.
- `StrategyValidator` checks required fields, rule references, indicator ids/params and risk constraints.
- `StrategyLifecycle`: DRAFT → TESTED → REVIEWED → APPROVED → (promotion guarded); transitions require evidence; owner approval + risk validation required before any promotion; demo build blocks live promotion. `StrategyLifecycleTest` covers valid and rejected transitions.

### Catalog (15 built-in editable examples)
All are synthetic-research examples, not claims of profitability or advice:
1. `trend.ma_adx_pullback` — MA + ADX pullback
2. `trend.mtf_alignment` — multi-timeframe alignment
3. `trend.macd_momentum` — MACD momentum
4. `meanrev.bollinger_reversion` — Bollinger reversion
5. `meanrev.rsi_reversion` — RSI reversion
6. `meanrev.zscore_deviation` — Z-score deviation
7. `momentum.momentum_breakout` — momentum breakout
8. `momentum.volatility_expansion` — volatility expansion
9. `breakout.donchian_breakout` — Donchian breakout
10. `breakout.consolidation_range` — consolidation range
11. `structure.bos_continuation` — BOS continuation
12. `smc.liquidity_sweep_fvg` — liquidity sweep + FVG
13. `smc.ote_pullback` — OTE pullback
14. `stat.zscore_mean_reversion` — statistical Z-score mean reversion
15. `stat.risk_adjusted_momentum` — risk-adjusted momentum

`StrategyCatalogTest` verifies count, unique ids, valid indicator references, lifecycle DRAFT start and synthetic-only flags.

### Backtest engine
`BacktestEngine.run(BacktestRequest)` runs deterministic synthetic candles with:
- next-bar-open entry/exit fills;
- stop checked before target within a bar (conservative intrabar ordering);
- explicit `CostModel` (spread, slippage, commission);
- trade records and performance metrics (net return, win rate, profit factor, drawdown, trades, exposure-type metrics, warnings);
- `BacktestStatus` incl. insufficient data / invalid strategy; no future-performance claims.
`BacktestEngineTest` covers fills, stop-first ordering, costs, insufficient history and determinism.

### Walk-forward runner
`WalkForwardRunner.run(WalkForwardRequest)` splits the synthetic series into explicit windows, runs parameter variants, aggregates metrics and returns per-window results plus `WalkForwardReport` warnings. `WalkForwardTest` covers window construction, aggregation and invalid requests.

### SMC detector
`SmcDetector` identifies swing highs/lows, BOS/CHoCH, liquidity sweeps, fair value gaps, order blocks and premium/discount zones with `ConfirmationStatus` (confirmed vs unconfirmed vs invalidated) and `PriceZone` ranges. Evidence IDs are deterministic. `SmcDetectorTest` covers each event type, unconfirmed state and determinism. Evidence feeds the chart SMC layer, SMC panel, strategies and intelligence engine.

### Visual builder
`StrategyBuilder.create(id, name, category)` produces a DRAFT strategy from typed builder selections (indicator, rule mode, operator, threshold, direction, stop/target/risk, costs); `StrategyBuilderValidator` and `validate()` return `BuildResult.Success/Invalid` with messages. `StrategyBuilderScreen` exposes the builder, saves DRAFT versions (parent version tracking), runs backtest/walk-forward, shows comparison and strategy detail with promotion guard; custom strategies persist in the controller session.

## 3. Data source, state model, failure behaviour, tests, traceability

| Feature | Data source | State model | Failure behaviour | Tests | Docs |
|---|---|---|---|---|---|
| Indicators | Synthetic candles + computed series | Registry metadata + per-pane `IndicatorDisplayConfig` | Insufficient history → explicit unavailable result; invalid params clamped/rejected | `IndicatorQualityTest`, `IndicatorReferenceTest` | this file, 06 |
| DSL/evaluator | Strategy rules + indicator values | `RuleExpr` AST | Missing operand → condition not satisfied with reason | `RuleEvaluatorTest` | this file |
| Lifecycle | Strategy records | `StrategyLifecycle` state + evidence | Invalid transition → `Rejected(errors)` | `StrategyLifecycleTest` | this file |
| Catalog | Built-in definitions | `StrategyDefinition` list | Unknown id → null/fallback error | `StrategyCatalogTest` | this file |
| Backtest | Synthetic candles | `BacktestReport` | Insufficient data/invalid strategy → explicit FAILED/INVALID status | `BacktestEngineTest` | this file |
| Walk-forward | Synthetic candles | `WalkForwardReport` | Invalid window/request → rejected with reasons | `WalkForwardTest` | this file |
| SMC | Synthetic candles | `SmcEvidence` list | No structure → empty list, unconfirmed kept explicit | `SmcDetectorTest` | this file |
| Builder | Controller draft state | `StrategyDefinition` DRAFT | Validation errors surfaced; promotion blocked | `StrategyBuilderValidatorTest`, `TerminalUiTest` | this file, 04 |
