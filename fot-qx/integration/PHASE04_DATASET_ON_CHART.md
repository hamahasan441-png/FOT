# Phase 04 increment — imported datasets on the chart

Status: connected in the app. Backtest Lab → research dataset → "Show on the chart".

## What it does

A bar dataset of the catalog opens in the active chart pane. Indicators, drawings, replay and the
research roles then read the same bars as the owner sees, with the name, the licence and the meaning of
the volume of that dataset.

| Part | Where |
|---|---|
| Reading, limits, volume meaning, costs | `core/p23/.../marketdata/catalog/ChartDataset.kt` |
| Panes | `TerminalController` (`publishDataset`, `datasetFor`, `isDataset`) |
| Opening, restart, reserved bars | `AutonomousController` (`showDatasetOnChart`, `refreshChartDatasets`) |

## Rules

- Bars that a frozen plan reserved are not shown, on no timeframe. If it cannot be checked which bars are
  reserved, the chart shows none. When a plan is frozen while the dataset is open, the chart gives the
  reserved bars up and ends a replay.
- The badge says "IMPORTED HISTORY" or "REPLAY OF IMPORTED HISTORY". It is never called live.
- Higher timeframes are built from the bars. Lower timeframes stay empty with a reason.
- After a restart the pane waits for its dataset. A dataset that is gone gives a message, and the pane
  returns to the demo instrument with the demo badge.
- Paper trading does not start on a dataset, because its bars do not go on.
- The chart holds the newest 5000 bars. Backtest Lab still uses the whole dataset when it is selected there.
- Volume of unknown meaning is now a kind of its own and is not treated as exchange volume.

## Costs

Runs on a dataset now assume 0.02 % slippage, and a fee of 0.1 % per fill for crypto. Before, a run on an
imported dataset was free. See `PHASE09_TRADING_COSTS.md`.

## Limits

- A plan protects only the bars that nobody used before it was frozen. The app cannot know what the owner
  saw on another chart or in an earlier run.
- The price step is read from the prices, because a manifest does not have one.
- Datasets with single events have no bars and are refused.
