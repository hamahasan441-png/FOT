# Phase 07 increment — specialist tools that run on real engines

Status: connected in the app. The registry had 26 typed tools (31 now: `SearchKnowledge`, see `PHASE06_KNOWLEDGE.md`, `StudyPriceLevels`, see `PHASE08_LEVEL_STUDY.md`, `ForecastLevel`, see `PHASE10_VERSIONS.md`, and `StudyFormula` and `SearchFormulas`, see `PHASE07_CAPABILITIES.md`). Before this change, ten of them were
descriptions without an executor.

| Tool | Engine it calls | Role that uses it |
|---|---|---|
| `GetMarketStructure` | `StructureAnalyzer` | market structure |
| `InspectLiquidity` | `MarketObserver` (confirmed observations), `StructureAnalyzer` | market structure |
| `InspectVolatility` | ATR and volatility percentile from the indicator registry, `QxReturnEvidence` | market structure, chart |
| `CompareTimeframes` | `TimeframeAggregator`, `StructureAnalyzer`, `AdxEmaRegimeModel` | market structure |
| `CalculateIndicator` | indicator registry (all indicators, was a fixed list of nine) | chart |
| `FindFactors`, `CalculateFactor` (new) | `FactorLibrary`, `FactorEngine` | quant, chart |
| `RunBacktest` | `BacktestLabEngine` | quant, strategy |
| `RunWalkForward` | `WalkForwardOptimizer` | quant, strategy |
| `RunReplay` | `ReplayStrategySession` | strategy |
| `EvaluateHypothesis` | `HypothesisEngine` through the stored hypotheses | quant, learning |
| `CompareTemplates` | stored evaluations of `TemplateIntelligenceEngine` | strategy, learning |

## Rules

- Tools read closed bars only. A bar that is still open is left out, and `asOfMs` gives the close of
  the last bar that was read.
- A request for another symbol or timeframe than the visible one is refused. Earlier,
  `CalculateIndicator` answered such a request with the visible instrument.
- Unknown indicator parameters are refused, not ignored.
- Volume indicators need a series with volume. Volume formulas need exchange-reported volume.
- Backtest and walk-forward need an explicit slippage, and they stop before a holdout that a frozen
  plan reserved on the same dataset.
- `RunReplay` leaves a position open at the last bar. `RunBacktest` closes it there.
- `EvaluateHypothesis` runs a stored hypothesis as it is and records the attempt, also a failed one.
- `CompareTemplates` reads evaluations that were made earlier. Without one it says so and runs nothing.
- The learning and experiment stores can now be read while a run writes to them.
- Higher timeframes are built from whole closed buckets. Buckets with missing bars are counted.

The V4 cycle now calls the four market tools. Their results are in the observations and in the report
of the market structure role, and the regime assessment receives the higher-timeframe context.

## Not done

- `GetOrderBook` and `InspectSpread` answer for live crypto markets since `PHASE04_TRADES_AND_BOOK.md`. `RunVectorBTResearch` needs an external worker.
- The cycle does not choose factors by itself. The two factor tools run when they are called.
- An AI model cannot call tools directly. That boundary (`toolCallsAllowed = false`) is unchanged.
