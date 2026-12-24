# Phase 14: scenarios with a record, a weekly limit, and strategies that stay

Work of 24 December 2026 for the "FOT ∞" instruction. Every part is reachable in the app and has tests. Nothing here
places an order.

## What may come next

**Where:** Research > Discovery > "What may come next", and the tool `ForecastScenarios` of Master AI.

**The question** is one that later bars answer without doubt: does the price first make one usual move up, one usual move down, or
neither within a number of bars? The usual move is the volatility of now times the root of the time.

**The answer** is three chances beside the usual chances of the market, what confirms each scenario and what proves it wrong. The two
prices can be drawn on the chart as dashed lines that are marked as not observed.

**The method** (`ScenarioModel`, version `scenario-1`) counts what followed earlier bars in the same state. There are five views:
every bar, the trend, the change of volatility, the time of day and the last move. They are weighted by their own misses. A start counts
only when all of its bars are over, so quick hits are not counted before slow cases. Every answer shows a test on the later half
of the history with forecasts from earlier bars only and without overlap.

### On real prices

The method was made on BTC, ETH and XRP. It was then run **once**, without a change, on seven other markets of Binance: SOL, PAXG, BNB, LTC,
ADA, LINK and EUR against USDT, on 15-minute, one-hour and four-hour bars, 6 to 48 bars ahead, 9,988 bars each. These are 84 tests.

| Question | Result |
|---|---|
| Better than the usual chances, in log loss | 84 of 84, and clearly (t above 1.645) in 69 |
| Size of the gain | 0.007 to 0.030 nats for one forecast as the mean of the markets. This is small |
| **Direction** better than the usual chances | Clearly in 2 of 84, and clearly worse in 5. **This is no edge** |
| Distance between what was said and what happened | Mostly 1 to 5 points, up to 8 |

So it tells whether a large move is more or less likely than usual, and it does not tell which way. The app says this beside
every answer. The seven markets move together, so the 84 tests are far fewer than 84 separate proofs.

Again with: `./gradlew :core:p23:realDataCheck --args="--accept-terms --steps=scenarios --symbols=SOLUSDT,PAXGUSDT --timeframes=H1,H4"`.
The numbers move with the date.

### The record

A test on old bars can be repeated until something fits. `ForecastLedger` cannot: a forecast is written down before its bars exist, only once
for an author, a bar and a time ahead, and later bars answer it.

- Only the newest bar of a live market is recorded, dated by the clock of the exchange. Demo prices, files and a replay never are.
- Master AI can add its own estimate. It counts only while at most 1 % of the time ahead is over. It is judged by the same rules as
  the model of FOT, against the usual chances and against that model.
- Forecasts that overlap in time count as one case. Below 30 cases the app says "too few to judge".
- When one bar reached both prices, the case is left out, because its order is unknown.

**Limits:** following a market works only while the app is open and the market is on a chart. All AI models share the author
name "Master AI". No real model used the tool yet, because that needs a key of the owner.

## Weekly loss limit

Paper trading stopped new entries after a lost day and after a drawdown, and not after a lost week. `RiskEngine` 2.3.0 checks the result
since Monday 00:00 UTC. The limit is 5 %. See V5-DEC-15. Open positions keep their stops. A saved session that does not know
its week starts to count at its next bar. The risk tool of
Master AI answers UNKNOWN and not PASS when the week of an account is not given.

## Bars that shoot away and come straight back

The check of a series found missing, double, disordered and impossible bars, and not a wrong price that looks like a price. It now
counts wicks, and closes that the next close takes back, of at least 15 times the median range of the 50 bars before. They are named in
the issues of the dataset. Nothing is removed and the quality state stays, because a real flash move looks the same.

The same rule, run by a script on 24 series of Binance (six markets, 5 minutes to one day, 2,310 to 5,000 bars each) 15 ranges marked: BTC, ETH and SOL none, LTC 0 or 1, EUR 2
to 16, and PAXG up to 75 on 5-minute bars, where most bars hardly move.

## Strategies that stay, and files for them

The strategy builder said "Saved", but its strategies were gone after a restart (DEF-047). They are kept in `own_strategies.json` now. A strategy can
be saved to a file and read from one in the strategy builder. A file brings rules and no proof: approval, tests and state are
dropped, it is read as a draft, it never replaces a strategy, and the usual validation applies, including the ban on later bars.
A stored strategy that a later version cannot run is named, is not shown, and stays in the file.
Strategies of missions keep their own list and have no file yet.

## Speed

Measured on the build machine, not on a phone.

| What | Before | After |
|---|---|---|
| Strength of the moves at 1,000 trades in 63,000 bars | 237 to 271 ms, 244 MB | 6 ms, 4 MB, equal results |
| A whole mission on 79,200 bars, three runs each | 8.8 to 9.9 s | 7.7 to 10.0 s: **no measurable change** |

The profile also blamed a check of the order of the bars for a fifth of a mission. Without it the mission was not faster, so that
change was taken out again.

The device measurements looked for pages of an earlier app (DEF-046). They lead through the three screens now, and `JourneyTagsTest` walks the same
way in every build. They were compiled and **not run**, because this work has no device.
