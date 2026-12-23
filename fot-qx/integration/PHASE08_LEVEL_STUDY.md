# Phase 07/08 — why price levels break or reverse

Status: reachable in the app (AI Intelligence → FOT QX evidence → "Study why levels break or
reverse") and as the tool `StudyPriceLevels`. Research only. Nothing here promotes a strategy.

This answers the first half of the example in the specification: "discover why support levels break or
reverse, and develop a robust strategy". The second half starts with a button that puts the rule into
the frozen research form.

## Definitions

| Term | Meaning |
|---|---|
| Level | A swing low or high with 5 bars on each side. It is known from the close of the fifth later bar. A close beyond it ends it, as does an age of 500 bars. |
| Visit | A bar that reaches the nearest level and closes on its near side, after a bar that did not reach it. |
| Outcome | The price moves 2 ATR(14) away from the level: near side = reversed, far side = broke. |
| Left out | Both targets in one bar, no outcome yet or after 300 bars, a visit during an earlier test, a feature without a value. Each is counted on the screen. |

`SwingLevels` in `core:indicators` holds the rule. The market structure tool, the indicators
`swing_levels` and `level_visit`, the study and the strategy all use it.

## The comparison with chance

A bar that visits a level often closes some distance away from it, so it starts nearer to the
"reversed" target. A price without memory then reverses with probability `(d + x) / 2d`, where `x` is
the distance of the close from the level and `d` the distance of the targets. Every number is compared
with this, never with 50 %.

- Ten features, or twelve when the data states the buy volume: approach, trend, close inside the bar,
  volatility, bar range, volume (exchange volume only), buyers in the bar and before it, how far the bar went through the level, earlier visits, age, and round numbers.
- First 70 % of the visits, then the later 30 %. The first part is corrected for all hypotheses
  (Bonferroni). The later part must agree.
- A logistic model that starts from the chance and has a fixed penalty. It is trained on the past only,
  in five steps, and compared with the chance and with the average of the past (block bootstrap).
- The cost line shows how many more reversals than chance pay for spread, slippage and fees.
- Every hypothesis is a trial of the family in which the rule is tested later.
- The result is stored in the knowledge ledger, also when it is negative.

## Check on prices without an effect

60 random walks of 12,000 bars, 22,146 visits:

| Measure | Result |
|---|---|
| Mean of outcome minus chance | −0.0033, standard error 0.0033 |
| Series with an overall effect | 0 of 60 |
| Features that held | 0 of 540 |
| Models better than both baselines | 0 of 60 |

The first version ranked the outcome minus the chance as well. The feature "close inside the bar"
then held in most of these series, although there was nothing to find. The test now ranks the feature
only. `LevelStudyTest` keeps six of the random series and one series that returns to its mean, which
must be found.

## The rule

`LEVEL_BOUNCE` buys after a bar that visits a support and holds it, with one optional formula, an ATR
stop and a target. It exits when that support breaks. The AI can propose it as well.

## Limits

- The numbers above are random prices. `PHASE05_ALGORITHM_FAMILIES.md` holds the results on real prices: levels
  of BTC, ETH, BNB, SOL and XRP reversed about as often as chance.
- The rule only buys. Results for support and resistance are counted together in the hypothesis.
- The study reads up to 150,000 bars. The research protocol tests the last 120,000 of them, which is
  more than one year of five-minute bars. See `PHASE09_VALIDATION_DESIGN.md`.
- The study looks at a bar at a time. It does not know in which order the high and low came.
- The tool in the Master AI cycle reads up to 5,000 bars of the visible series and does not count
  trials.
