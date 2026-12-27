# The risk plan: how far, how large, and is it worth its costs?

Asked by the owner on 27 December 2026, as step 3 of the upgrade plan. The exam of the engines (`ENGINE_EXAM.md`) found no engine that foretells the
direction, but the size of the next moves can be foretold, and costs alone turned small gains into losses. So this part uses the forecast of the size for the
stop and the size of an order, and refuses an order whose costs take too much of its risk.

## 1 The rules, written before any number was seen

This section was committed before the measurement ran. It is not changed afterwards.

**Markets.** The ten markets that the volatility forecast was built and checked on set the constants: BTC, ETH, XRP, SOL, PAXG, BNB, ADA, DOGE, LTC and LINK against
USDT. Eight markets that no measurement of this repository has read judge them: ATOM, XLM, UNI, NEAR, FIL, AAVE, ALGO and VET. Both on 1H and on 4H, up to
17,500 bars each, public candles of Binance spot. A market whose past is too short for 100 cases on a timeframe is left out there and named.

**Cases.** Every 40 bars, with the 2,000 bars before it known, as on a chart. The question is about the next 20 bars, so no two cases overlap.

**Two constants**, taken from the ten markets and then frozen:

1. The *steady stop* is `k` times the forecast of the usual move of the next 20 bars. `k` makes it as wide on average (geometric mean) as the stop of
   today, two average ranges of 14 bars. So the two are compared at the same width.
2. The *noise curve*: how often the price touches a distance of `z` usual moves on one side within 20 bars, whatever the reason.

**Questions to the eight markets**, all of them asked once:

| | Question | It passes when |
|---|---|---|
| S1 | Is the steady stop nearer to the size that came than two average ranges? QLIKE, the best common factor of each rule taken out in each series | Its loss is smaller in at least three quarters of the series, and t is above 2 over all, with the cases of one month counted as one group |
| S2 | Is the steady stop touched equally often in calm and in wild times? The cases are cut in three by forecast against average range | The gap between the wildest and the calmest third is smaller than the one of two average ranges, on 1H and on 4H |
| N | Is the noise curve true? At 0.5, 0.75, 1, 1.5 and 2 usual moves | What is said and what came differ by at most 5 points at each distance, on 1H and on 4H |
| C1 | Were the refused signals bad? The signals of the World Model, looked for at every fourth bar. Refused: costs of 0.24 % in and out take more than 20 % of the risk | The refused ones lose after costs on average, with t below -2 by months |
| C2 | Were the refused signals worse than the kept ones, after costs? | The difference has t above 2 by months |

The limit of 20 % is not fitted. It says that costs may take at most a fifth of what the trade risks, twice the limit that already stands for the spread alone.

**What follows from the answers.**

- S1 and S2 pass: the plan offers the steady stop and counts the size with it. If one fails, two average ranges stay and only the size of the move is shown.
- N passes: the app says how often ordinary movement alone touches a stop. If it fails, the app does not say it.
- C1 and C2 pass: the gate of paper orders gets the limit, and the owner can change it. If one fails, the costs are only shown.
- The signals on the chart do not change in any case. V5-DEC-24 stands: the engines keep their voice, with the label that says what is proven.

None of this can make a signal right about the direction. A trade without an edge loses its costs, with any stop and any size.

## 2 What the first round said about the stop

7,533 cases of the ten markets gave `k` = 0.6258 and the noise curve. 5,766 cases of the eight other markets judged them.

| | Result | |
|---|---|---|
| S1 | **Failed** | The steady stop was nearer in 6 of 16 series, t -1.8. On ATOM it was much worse: a flash crash came when the forecast was low |
| S2 | Passed | Touched in calm / middle / wild times: 41 / 47 / 51 % with two average ranges, 50 / 47 / 44 % with the steady stop on 1H; the same picture on 4H |
| N | Passed | The largest error of the ten answers was 1.0 points |

So the forecast alone is **not** a better stop than two average ranges. The "20 of 20" of `ENGINE_EXAM.md` compared it with the fading average of the last
moves, which no stop of the app uses. S2 shows why neither is best: two average ranges are too near in wild times, and the forecast corrects too much.

## 3 A second question, written before its markets were read

Seen after the first round, so it is no evidence yet: the geometric mean of both distances was nearer than two average ranges in 18 of 20 series of the
ten markets (t 4.7) and in 14 of 16 of the eight (t 1.5). It needs no new constant.

- **The even stop** is the square root of (two average ranges × `k` × the forecast of the usual move), with the same `k`.
- **Markets**, read by no measurement before: ZEC, IOTA, NEO, DASH, THETA, HBAR, SAND and INJ against USDT, on 1H and 4H, with the cases of section 1.
- **It passes** when S1 and S2 hold for it with the same measures, but with t above 2.5, because it is the second try.
- If it passes, the plan offers the even stop and counts the size with it. If it fails, two average ranges stay, and there is no third try on this question.

## 4 What came out

**The even stop passed.** 5,929 cases of the eight markets of section 3, read once:

| | Result |
|---|---|
| S1 | Nearer to the moves that came in 15 of 16 series, from 2.5 % worse (DASH 1H) to 11.7 % better (SAND 1H), t 3.2 by months |
| S2, 1H | Touched in calm / middle / wild times: 42 / 47 / 52 % with two average ranges, 46 / 47 / 47 % with the even stop |
| S2, 4H | 40 / 45 / 51 % with two average ranges, 46 / 46 / 47 % with the even stop |
| N | The noise curve held there too, with an error of at most 1.6 points |

**The cost limit passed.** 5,338 signals of the eight markets of section 1:

| Signals | Count | Before costs | Costs | After costs |
|---|---|---|---|---|
| Costs above 20 % of the risk | 872 | +0.04 R | 0.36 R | **-0.33 R** (t -4.4) |
| The others | 4,466 | -0.015 R | 0.08 R | **-0.10 R** |

The difference after costs has t 2.9 (C2). Before costs there is none (t -0.7).

## 5 What this does not say

- **It earns nothing by itself.** The signals that stay lose 0.10 times their risk on average. The limit leaves out the most expensive sixth of them, and
  the even stop makes the risk alike in calm and wild times. Neither knows the side.
- The limit works because costs are certain, not because expensive signals are worse. A cheaper market or a farther stop does the same.
- Even stops were judged on the moves of the price, not on finished trades. That trades end better with them was not tested and is not said.
- All 26 markets are crypto on one exchange and move together. On other markets and bar lengths the app calls the numbers a guess.
- The noise curve is an average. On PAXG 4H it was wrong by 7 points at half a usual move; the other 35 series of the first 18 markets were within 5.

## 6 What the app does with it

| Where | What |
|---|---|
| The page of the reading | The usual move in 20 bars, how often ordinary movement reaches the stop, the even stop with its target and costs, and where the numbers come from |
| Paper order | A second button takes the even stop into the form. The largest allowed size follows from it |
| Order gate | "Costs against the risk": spread and fees, in and out, at most 20 % of the risk. The owner changes it in Settings, Paper trading and risk |
| Master AI | `ReadEngines` tells the same plan under "risk" |

Unchanged: Buy and Sell on the chart, the stop of the saved signals, the exams and every other limit. The forecast needs 1,800 bars; with fewer the plan is not shown.

Code: `core/p23/.../omega/risk/RiskPlan.kt`. Run it again:
`./gradlew :core:p23:realDataCheck --args="--dir=/tmp/real --accept-terms --steps=risk --part=stops"`, with `--part=costs` for the signals (19 minutes on 4 cores),
and `--part=even --symbols=ZECUSDT,IOTAUSDT,NEOUSDT,DASHUSDT,THETAUSDT,HBARUSDT,SANDUSDT,INJUSDT` for section 3.
