# Phase 05: which algorithm families FOT needs

The instruction names many families and one condition: add a capability only when it gives measurable
value beyond what exists. This file holds the measurement and the decision for each family.

## The measurement

`RealDataCheck` runs the import, the level study, the formula search and a whole mission of the app on
public Binance candles. `LevelModelFamilies` compares other families with the logistic model that the app
uses for the outcome of a visit to a price level. All settings were fixed before the first run on market
data, every model learns from the past only (five walk-forward steps), and outcomes that were not known
yet are left out of the training.

```
./gradlew :core:p23:realDataCheck --args="--dir=/tmp/real --accept-terms \
  --symbols=BTCUSDT,ETHUSDT,BNBUSDT,SOLUSDT,XRPUSDT --from=2022-01 --to=2024-12 --steps=study,models,formulas"
```

`LevelModelFamiliesTest` shows that the comparison can say yes: trees find a planted curved effect that the
logistic model cannot see, the logistic model finds a planted linear one, and nothing is found where
nothing was planted.

## Result on five coins, five-minute bars, 2022 to 2024

28,332 later visits. Gain is the mean improvement of the log loss, p05 the lower end of a block bootstrap.

| Model | Gain over chance | p05 | Better in | Gain over the logistic model | p05 |
|---|---|---|---|---|---|
| Logistic model (in the app) | -0.0005 | -0.0010 | 1 of 5 | | |
| Boosted trees, two splits deep | -0.0002 | -0.0008 | 1 of 5 | +0.0002 | -0.0003 |
| Average of both | +0.0001 | -0.0004 | 2 of 5 | +0.0005 | +0.0003 |
| Logistic + hidden Markov volatility state | -0.0005 | -0.0010 | 1 of 5 | -0.0000 | -0.0001 |
| Logistic + Kalman trend | -0.0006 | -0.0011 | 1 of 5 | -0.0001 | -0.0002 |
| Logistic + permutation entropy | -0.0005 | -0.0010 | 1 of 5 | +0.0000 | -0.0001 |
| Logistic + clusters of visits | -0.0005 | -0.0011 | 1 of 5 | -0.0001 | -0.0003 |

On hourly BTC and ETH bars from 2018 to 2025 (2,312 later visits) every model is worse than chance.

The average of both is a little better than the logistic model alone, because it is closer to chance. It
does not beat chance, so it predicts nothing. **No family beat the known chance, so none was added.** The app
says the same to the owner: "A small model does not predict the outcome of a visit reliably better than chance."

## Decisions

| Family | State | Reason |
|---|---|---|
| Logistic regression | In the app (`LevelModel`) | Starts from the known chance; used only where its improvement holds |
| Linear and rank correlation | In the app (`RankCorrelation`, `TimingStudy`, `CrossSectionalStudy`) | |
| Genetic programming, symbolic search | In the app (`FormulaSearch`) | Finds real effects, see below |
| Change-point detection | In the app (`RegimeTransitions`, `DegradationMonitor`, `MarketChange`) | |
| Uncertainty | In the app (block bootstrap, deflated Sharpe, probability of overfitting, abstaining) | |
| Feature selection, ablation | In the app (score test with correction, ablation of rule parts) | |
| Anomaly detection | In the app (data quality states, unusual spread, volume and move in the evidence tools) | |
| Clustering | In the app for failures and order flow | No gain as a feature of level visits |
| Decision trees, boosting | Not added | No gain over chance on market data |
| Hidden Markov model | Not added | No gain over the features of volatility that exist |
| Kalman filter | Not added | Worse than the logistic model alone in all five markets |
| Entropy | Not added | No gain |
| Bayesian optimization | Not added | A mission tests at most 12 rules, and the grid of stops and targets has 9 points. Each point is one backtest, so there is nothing to save. A stronger search for the best parameter also raises the risk of overfitting. |
| Online learning | Not added | The model is fitted again on every study in less than a second. Versions change only through the champion and challenger test. |
| Bayesian estimation | Partly | The penalty of `LevelModel` is a normal prior with a standard deviation of 0.3 |

The comparison stays in the test sources. A family that gains on other markets, such as gold from an
imported file, can be found with the same command and then added.

## Do prices turn after a bar that looks exhausted?

Role B20 looks for exhaustion and failed auctions. The order-flow engine already marks such bars from single
trades. Before more was built on these marks, the rules were tested on real candles. The plan was fixed before
the first run.

- Rules: a long outer wick with a volume in the top tenth of the 100 bars before; a high above the last 5 bars that
  closes back below it; the same with 20 bars and high volume; and buyers in their top tenth without a higher close.
  Each one also mirrored.
- The price turns when it goes two average ranges back before it goes two on. A fair price gives 50 %.
- BTC, ETH, BNB, SOL and XRP from 2022, joined to 5 minutes, 15 minutes, 1 hour and 4 hours, and BTC and ETH from
  2018, joined to 1 hour and 4 hours. The last fifth of every file, from about May 2024 on, stayed unread.
- A rule holds when the first 60 % is clear after a correction for 24 tests and the later part agrees.

| Rule, five-minute bars of five markets | First part | Later part |
|---|---|---|
| Long wick, high volume | 50.8 % of 19,291 (t +1.8) | 50.3 % of 13,276 (t +0.7) |
| Failed auction, 5 bars | 50.1 % of 41,601 (t +0.2) | 49.7 % of 28,626 (t -0.7) |
| Failed auction, 20 bars, high volume | 49.2 % of 14,717 (t -1.4) | 49.5 % of 9,514 (t -1.0) |
| Buyers without a result | 50.8 % of 2,629 (t +0.8) | 48.4 % of 1,120 (t -1.3) |

**No rule held on any timeframe, so no tool was added.** On hourly bars the price went on slightly more often than
it turned, but never clearly in both parts of the data.

`:core:p23:realDataCheck` with `--steps=exhaustion` repeats the first two rules for each market.

The check showed two faults in the marks of the order-flow engine, which are repaired:

- Every mark had a "confidence" such as 0.40. It was a fixed number that nobody had measured. It is gone, and the
  panel now names the result of this test.
- The limit for a high volume came from the whole window. A later bar could therefore remove an earlier mark or
  add one. Each bar is now compared only with the bars before it.

## Do patterns with a name tell the next move?

Books name many chart patterns and say what comes after them. FOT finds 22 of them: double top and bottom, head
and shoulders, triangle, wedge, rectangle, broadening, flag; Gartley, bat, butterfly, crab and equal legs; structure
break, change of character, sweep, return to a price gap and to an order block; engulfing, pin bar, morning and
evening star, three bars, inside bar. A pattern counts at the close that completed it, never at its corner, and its mirror image is
found by the same rule. Other books draw the limits elsewhere, and other limits can give other results.

- The price is right when it goes two average ranges the way of the pattern before it goes two against it, from
  the next open. A fair price gives 50 %. The usual share of the same bars is taken off, so a trend helps no pattern.
- The first 60 % of the history says in which direction a pattern worked, the later part tests that. The chance
  comes from shifted copies, corrected for all patterns that came often enough (30 and 20 cases).
- Markets together are tested on one time axis. All of them are shifted by the same time, so prices that move
  together count as one witness. On random prices 22 of 800 studies found something by mistake.
- Real prices, about 10,000 bars of each market, patterns of about 16, 24 and 48 bars, 0.1 % fee and 0.02 % slippage:

| Later part, points against the usual share (cases) | 1H to Dec 2026, 5 markets | 1H to Oct 2025, same 5 | 4H to Dec 2026, same 5 | 4H to May 2022, 5 markets | 4H to Dec 2026, 8 others |
|---|---|---|---|---|---|
| Triangle, 24 bars | -2.0 (719) | +2.6 (664) | +0.4 (652) | -1.1 (801) | -2.4 (1,021) |
| Head and shoulders, 24 bars | +14.1 (60) | -2.3 (64) | -3.9 (73) | -2.2 (58) | +0.8 (110) |
| Flag, 24 bars | +2.5 (189) | -1.7 (217) | +6.9 (202) | -4.5 (214) | +1.8 (244) |
| Broadening, 24 bars | +2.5 (300) | +1.9 (297) | +6.6 (288) | +3.0 (299) | -0.2 (454) |
| Equal legs, 16 bars | -6.6 (447) | +1.8 (444) | +0.3 (440) | -3.0 (473) | +0.3 (720) |
| Structure break | +2.9 (2,024) | -1.7 (2,065) | -0.3 (2,020) | -0.1 (2,025) | -0.3 (3,159) |
| Sweep | -1.8 (1,982) | +0.4 (1,938) | -0.8 (1,884) | -1.1 (1,830) | +0.2 (3,025) |
| Return to a gap | +1.4 (2,625) | -0.3 (2,584) | +0.7 (2,623) | -0.5 (2,423) | -1.2 (4,282) |
| Return to an order block | -4.4 (689) | -0.7 (578) | -2.7 (738) | -2.7 (552) | -1.4 (991) |
| Engulfing | +0.3 (700) | +2.0 (729) | +0.8 (693) | -1.0 (576) | +0.2 (1,083) |
| Pin bar | +0.6 (411) | -4.9 (410) | -7.2 (376) | -6.2 (424) | -1.8 (615) |
| Three bars | -3.2 (190) | +0.8 (253) | +7.6 (232) | +2.7 (203) | +4.8 (391) |

**With all markets together none of 203 tests held.** The markets were BTC, ETH, XRP, SOL and PAXG; before June 2022
BTC, ETH, XRP, BNB and LTC; and BNB, LTC, ADA, DOGE, LINK, TRX, AVAX and DOT, all against USDT. In the 84 tests with 300 or
more later cases the difference was at most 8 points. The costs need 6 to 9 points on 1H and 2 to 4 on 4H.

In single markets 5 of 676 tests held, in 84 studies that may each be wrong once in 20. Three of the five could be read
in other years, and none held there: the change of character of BTC on 4H had -6.5 points until 2022 and -0.2 after it.

The columns two, four and five were read after the first and third. Seven patterns that had come close there were
named before that, to see whether they come again. (The shifted copies were improved later; the seven stayed the same.)
None did. The nearest is the pin bar on 4H bars. The price went on against its claim in both parts of all three sets, but the
oldest and the eight other markets gave a chance of only 0.02 and 0.2, and seven candidates were tried. It stays open.

So no strategy is made of a named pattern. The test is in Research, for the chosen file or for all files of its kind, and
Master AI has it as `StudyPatterns` with `find` NAMED. Every pattern can be shown on the chart with its corners and the
time at which it was known. `:core:p23:realDataCheck` with `--steps=named` repeats the table; `--timeframes`, `--symbols` and
`--end` choose the prices.

## What the formula search finds

On all five coins the search found formulas that held on later bars after its corrections: high values of
the price relative to its last hour came before lower prices one hour later (rank correlation about -0.05
in both parts). FOT reports that the last move alone explains it. This is the known short-term
reversal. The costs of a trade are 1.4 times the average range of a five-minute bar, so the rules that
follow from it lost money and were rejected in the missions.

## Limits

- Crypto only. Gold and currencies need a file of the owner.
- The comparison reads the whole period, also the part that a mission would reserve. No rule was chosen with it.
- Times were measured on the build machine, not on a phone.
