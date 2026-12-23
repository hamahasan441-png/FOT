# The trades of a tested rule, on the chart

A tested rule can be opened in Research. The app shows its test windows as pictures, and walks through a
window on the shared chart trade by trade or bar by bar.

## What is computed

The trades of a test are not stored. A frozen plan always gives the same trades, so `QxRunReplay` tests
the plan again when the owner asks. It uses the same request, costs and windows as the stored test
(`ResearchProtocol.backtestRequest`, `walkForwardRequest`). It writes nothing, and no experiment is added.

- The number of trades and the mean result are compared with the stored test. A difference is shown as a
  warning. For plans of design 1 there is no comparison, because the training could choose another rule.
- The fingerprint of the data must be that of the plan. The reserved bars are not read.
- Every window shows the rule, the simple rule of the plan and the price change, after costs. Windows that
  the stored test leaves out are shown and marked "not counted".

## What each part of the rule adds

`RuleParts` takes away one part at a time (a condition, a filter, an exit, the target, the time limit) and
tests the shorter rule on the same windows. It shows the mean difference and its 90 % range from a block
bootstrap. The stop is never taken away. Nothing is chosen with these numbers: a shorter rule is a new
rule, with its own plan, its own test and its own entry in the count of trials.

## On the chart

The chart gets the bars until the end of the window. A dashed line marks where the test begins. In "bar by
bar", later bars are hidden, and so are later trades, the exit and result of an open trade, and the result
of the window. This now holds for every replay of the chart, also for backtest and paper trades, which
were drawn before their time.

## A defect that was found

The chart placed trades and drawings by clock time. After a weekend or another closed market they stood at
the wrong bars. They are now placed by counting bars.

## Tests

- `RulePartsTest`, `QxValidationDesignTest`, `ChartDatasetTest`, `ChartEngineTest`, `TradeOverlaySpecTest`.
- `RunReplayUiTest`: from a mission to the pictures and to the chart; next trade; bar by bar without a
  look at the future; next window; closing gives back all bars that are not reserved.

The test data are random prices, so the tests say nothing about profit. No screenshots were made, at the
wish of the owner. The app was not run on a device.

## Limits

- One run is kept in memory. Opening another one replaces it, and it is not kept after a restart.
- A run cannot be opened while a mission works, because both need the whole history in memory.
- The time of a replay of one year of M5 bars was not measured on a phone.
