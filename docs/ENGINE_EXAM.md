# Do the engines help? Real prices, 26 December 2026

Everything here was measured on public candles of Binance spot, with `:core:p23:realDataCheck` on a computer. Nothing here is a promise for later prices.

## 1 The engines and the signals

Each engine reads the past bar by bar, as on the chart. The first 60 % of the past choose the sign of its effect, and the later 40 % judge it:
rank correlation between the lean of the engine and the move of the next 12 bars. The chance comes from shifted copies of the same past. It is
corrected for all engines and all markets of the run (Benjamini and Hochberg 1995).

| Markets | Bars | Questions | Findings after the correction |
|---|---|---|---|
| BTC, ETH, XRP, SOL, PAXG on 1H | 35,000 each, from December 2022 | 57 | **0** |
| The same on 4H | up to 17,500 each, from December 2018 | 54 | **0** |
| BNB, ADA, DOGE, LTC, LINK on 4H | up to 17,500 each | 55 | **0** |

**No engine has proof that it foretells the direction.** The votes of all engines together have a later correlation of -0.017 (1H), -0.008 and
-0.025 (4H), which is nothing. This does not prove that there is no effect: one smaller than about 0.06 (1H) or 0.08 (4H) stays unseen in such a past.

The signals Buy and Sell, in units of the risk to the stop. The costs are 0.24 % in and out:

| Market | Signals | Before costs | After costs | The same trades at random times reach this in |
|---|---|---|---|---|
| BTC 1H | 424 | +0.08 | -0.24 | 19 % |
| ETH 1H | 432 | -0.02 | -0.28 | 69 % |
| XRP 1H | 450 | +0.01 | -0.24 | 56 % |
| SOL 1H | 444 | -0.08 | -0.25 | 90 % |
| PAXG 1H | 473 | +0.08 | -0.76 | 13 % |
| BTC 4H | 186 | +0.24 | +0.12 | 2 % |
| ETH 4H | 196 | +0.13 | +0.06 | 23 % |
| XRP 4H | 174 | -0.13 | -0.21 | 90 % |
| SOL 4H | 162 | +0.04 | -0.01 | 44 % |
| PAXG 4H | 164 | +0.09 | -0.28 | 22 % |
| BNB 4H | 200 | +0.09 | +0.00 | 30 % |
| ADA 4H | 172 | -0.15 | -0.22 | 95 % |
| DOGE 4H | 167 | -0.13 | -0.20 | 94 % |
| LTC 4H | 178 | -0.24 | -0.32 | 99 % |
| LINK 4H | 196 | -0.03 | -0.10 | 69 % |

**All five markets lose on 1H after costs.** BTC on 4H looks good alone. But among 15 tries, one this good comes by luck
in more than a quarter of all cases, and it is not clear after the correction.

### What the app does with it
- "Do the engines help?" in Research runs this exam on the market of the chart and keeps the result.
- Every Buy and Sell on the chart says "not tested", "unproven" or "held in the past". Alerts say it too, and Master AI gets it with each reading.
- An engine that was proven to point the wrong way on a market is silent there.
- The owner can let only proven engines speak. With the results above, that means no Buy and no Sell on these markets.
- The page of a reading says what the costs take from the risk of this plan.

## 2 How much the price will move

The size of the next moves can be foretold, the direction not. Six rules were compared: the fading average that FOT used, the range of 14 bars, the
fading average of whole bars (Rogers and Satchell 1991), GARCH(1,1) (Bollerslev 1986), HAR with the hour of the day (Corsi 2009), and the
geometric mean of the last two.

The first five markets showed that the mean of GARCH and HAR was the steadiest. The five others were read after that. Here each forecast for
20 bars knew only the 2,000 bars that a chart holds. The first number is how much smaller the error (QLIKE) of the used rule is than the old
one. The second is the error of the 90 % band of the scenarios: a band is good when it is narrow and still holds.

| Market | 1H forecast | 1H band | 1H inside | 4H forecast | 4H band | 4H inside |
|---|---|---|---|---|---|---|
| BTC | 16 % (t 2.5) | 3.4 % (1.9) | 89.5 % | 13 % (1.5) | 7.5 % (5.4) | 90.1 % |
| ETH | 37 % (3.8) | 4.8 % (2.9) | 90.3 % | 20 % (1.7) | 7.7 % (5.6) | 89.0 % |
| XRP | 15 % (1.9) | 2.3 % (1.0) | 90.2 % | 25 % (1.8) | 2.5 % (1.0) | 88.8 % |
| SOL | 15 % (1.7) | 2.9 % (1.6) | 90.8 % | 8 % (1.0) | 6.6 % (4.0) | 91.0 % |
| PAXG | 25 % (3.6) | 3.2 % (1.5) | 85.5 % | 18 % (2.4) | 2.0 % (0.7) | 88.7 % |
| BNB | 6 % (0.8) | 1.8 % (0.9) | 89.3 % | 10 % (1.2) | 4.5 % (2.7) | 89.3 % |
| ADA | 20 % (2.6) | 4.7 % (3.3) | 89.9 % | 20 % (1.9) | 5.4 % (3.9) | 89.0 % |
| DOGE | 29 % (3.3) | 3.6 % (2.3) | 88.5 % | 25 % (2.5) | 7.8 % (3.5) | 90.0 % |
| LTC | 17 % (2.1) | 4.4 % (3.5) | 91.5 % | 10 % (0.9) | 3.1 % (1.7) | 89.7 % |
| LINK | 25 % (3.0) | 6.0 % (4.5) | 90.1 % | 4 % (0.7) | 3.5 % (2.3) | 89.9 % |

**Better in 20 of 20**, clear alone (t above 2) in 9 of 20 by the forecast and in 12 of 20 by the band. The markets move together, so these are
not 20 independent proofs. On PAXG 1H the band held only 86 % instead of 90 %: it is too narrow there.

- **In the app:** the width of the scenarios follows this forecast, and X mode names the usual move of the next 20 bars. Where the market itself speaks
  against the new rule, the old one stays. The page still says how often the band held before.
- **A weakness that was found:** one candle of LINK (12 March 2020, low 0.0001) was 14,484 usual bars wide and spoiled the first measurement. A bar now counts as
  ten usual moves at most.
- **A defect that a test found:** the lower limit of a size came from all bars, also later ones, so the check of earlier forecasts knew a little of the future. It now comes
  from learned bars only. The table is from after the repair.
- **Not changed:** the stop of two usual ranges. No measurement here says that another stop makes the signals better.

## 3 Trust in a single signal

Can a second model say which signals to trust (Lopez de Prado 2018, meta-labeling)? Each signal ended at its target, its stop or after its time.
A logistic model learned from finished signals what the good ones had in common: ten facts, for example how many kinds of evidence agree, how far
the stop is, and how large the target is against the risk. It was judged on later signals. "Apart" is the mean result of the trusted half minus
the other half, in units of the risk and before costs. Its t counts months, because the markets move together.

| Signals | Learned from | Trusted, after costs | Others, after costs | Apart, before costs |
|---|---|---|---|---|
| 1,887 of ten markets on 4H | Earlier signals of the same markets | +0.02 | -0.26 | +0.21 (t 2.6) |
| 1,470 of AVAX, DOT, TRX, BCH, ETC on 4H, **never seen** | The frozen model below | -0.02 | +0.00 | **-0.09** (t -1.1) |
| 1,995 of the first five markets on 1H, later than all it learned from | The frozen model | -0.12 | -0.65 | +0.19 (t 2.4) |
| 1,908 of the other five on 1H, later than all it learned from | The frozen model | -0.12 | -0.37 | +0.08 (t 0.9) |

The first ten markets looked convincing: a chance of 0.1 % that luck does it. So the model was frozen with the signals that ended before
December 2024, and asked about markets that it had never seen. The rule was fixed before the answer came: the trusted half must be better
in each new group, also before costs.

**It failed.** On AVAX, DOT, TRX, BCH and ETC the trusted signals were the worse ones. Also where the model did part the signals, the trusted half earned nothing that is
clear after costs. So the app does **not** show a trust in a signal. The model stays in the test code (`SignalTrust`, step `trust`), where the measurement can be repeated.

What stays is arithmetic: the page of a reading says how much of the risk the costs of this plan take. On 1H it was 0.17 (SOL) to 0.83 (PAXG) of
the risk on average, and that alone turned small gains into losses.

## 4 How to repeat it

```
./gradlew :core:p23:realDataCheck --args="--dir=/tmp/real --accept-terms --steps=exam --timeframes=H1 --bars=35000"
./gradlew :core:p23:realDataCheck --args="--dir=/tmp/real --accept-terms --steps=window"
./gradlew :core:p23:realDataCheck --args="--dir=/tmp/real --accept-terms --steps=fan"
./gradlew :core:p23:realDataCheck --args="--dir=/tmp/real --accept-terms --steps=trust --timeframes=H4 --symbols=AVAXUSDT,DOTUSDT,TRXUSDT,BCHUSDT,ETCUSDT"
```

`--symbols` names other markets. The prices are read again each time, so later runs differ a little. With `--learn=FILE` the step `trust` also judges a frozen
model that learned from the signals in that file; the step writes such a file into the folder.

## 5 What was not measured

- Other kinds of markets: currencies, gold futures, shares. Only pairs of one crypto exchange were read.
- Engines that need single trades, the order book, positions or news. Their past is not in public candles, and the exam says so for each of them.
- Real fills. The costs are assumed: 0.24 % in and out.
- A phone. The exam there takes longer than here; how long is not known.
