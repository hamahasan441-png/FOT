# Phase 11 — charts in Research, on the chart and in Memory

Status: connected in the app.

## Backtest Lab

`ReportPictures` (core) turns a report into the few points that a screen can show. A year of bars has
more points than a screen has pixels, so every strip keeps its extremes. No fall gets lost by leaving
bars out. `ReportCharts.kt` draws them.

| Question | Picture |
|---|---|
| How did the capital go? | Capital after costs, and under it the distance to the highest point. A touch shows the numbers of a place. |
| Are a few trades the whole result? | How often each result came, in units of the first risk |
| Where does it work? | Average result by market state at the entry and by scenario. A group with fewer trades than `StatPolicy.minTrades` shows its count and no average. |
| Which strategy is better? | Return and deepest fall of each strategy on one scale |
| Was the walk-forward test clean? | Every window on the time line: chosen, checked, tested once. The return of the test stands next to it. A window whose check failed is hollow. |
| How much is luck? | The middle and the 90 % range of the same trades, drawn at random |

The numbers are still there, under "All numbers". Paper trading shows its capital with the same chart.
Colour is never the only sign: every bar has its number or its side of the zero line.

## A formula on the chart

`FormulaIndicator` draws a formula of the typed language as a line under the chart. It shows the score
that a rule about this formula reads, or the value itself. The rule and the line take the score from
one function, so they cannot differ.

- "Draw it on the chart" next to a found formula opens its dataset with the line.
- Chart → Indicators → Add indicator takes a formula that you write.
- A formula that compares several markets is refused with a reason. A formula that needs traded volume
  stays empty on a market without it, and the chart says why.
- The line survives a restart and can be saved in a chart template. A template with a wrong formula is
  refused. No code runs.

## Memory

Memory → Saved Research starts with "What research found": for every subject how much held, how much
did not hold and what is undecided. The results that did not hold can be read by themselves. A finding
that was withdrawn counts as one that did not hold. An open Memory screen now updates when a study
ends.

## Settings

The live crypto candles can be switched in Settings too.

## Not done

- No pictures were compared before and after, because the owner wants no screenshot work. The tests
  read the semantics of the charts.
- The chart draws a formula only for the market it stands on.
