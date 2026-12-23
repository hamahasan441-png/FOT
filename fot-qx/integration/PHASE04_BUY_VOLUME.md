# Phase 04 increment — buy and sell volume of every bar

Status: used by the chart, the formulas, the studies, the strategies and the order-flow engine when the
source states it. Tested with made prices and with the documented answer format. No live request was made.

## What the source gives

Binance states two more numbers for every candle: the traded value and the volume that buyers took from
the order book (`taker buy base asset volume`). The rest was taken by sellers, so

    delta = 2 × bought − volume

This is a statement of the exchange. It is not derived from the colour or the shape of a candle. A
candle without it has no delta, and nothing fills the hole.

| Source | Traded value | Buy volume |
|---|---|---|
| Live candles (`BinanceSpotProvider`) | column 7 | column 9 |
| Archive download and any CSV with these columns | `turnover` | `taker_buy_volume` |
| FX, metals, demo data | no | no |

A value that contradicts its candle (average price outside low..high, more bought than traded) is left
out. The candle stays.

## Who reads it

| Part | With the numbers | Without them |
|---|---|---|
| Formulas | `vwap` and `bought` are fields like `close` | refused, with the missing value named |
| Formula search | tries order-flow formulas as well | does not try them |
| Level study and level models | two more features: buyers in the bar, buyers before it | ten features |
| Rules and AI recipes | the strategy declares `TRADED_VALUE` or `BUY_VOLUME` | the plan is blocked |
| Indicator `volume_delta` | delta and its sum over the last bars | empty, with a warning |
| Order-flow panel of the chart | "Buyers against sellers", delta marked as available | delta marked as not available |
| Institutional engine | delta, CVD and aggression are "provider verified" for whole bars | unavailable |

A field counts as given when at least 95 % of the bars have it. A single bar without it stays missing in
the calculation. The institutional engine is stricter: one bar without it leaves its flow unknown.

## What stays an approximation

The volume at each price of a bar is still spread over its range. Footprint cells, imbalances,
absorption and stacked levels need single trades. They keep their label "approximation" or stay
unavailable.

## Repaired on the way

- Three places grouped small bars into larger ones, each with its own code. `List<Candle>.asOneBar()`
  is now the only one, so the numbers above survive every change of timeframe.
- Checks for `vwap` and volume were spread over seven files. `FactorExpression.missing` replaced them.
- The version of the institutional backtest and of the order-flow engine went up, because their results
  change for data with these numbers. The fingerprint of a dataset did not change. Its trade details
  have a fingerprint of their own, which is part of the dataset ID.

## Not covered

- Single trades and the order book. Live markets have them now: `PHASE04_TRADES_AND_BOOK.md`.
- Older datasets that were imported without the two columns. A new import adds them.
