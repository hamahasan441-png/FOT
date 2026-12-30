# Phase 09 — validation designs

Status: every new frozen plan uses design 4, see [the end](#design-4-the-judge-that-can-see). Plans saved before keep their design, their
hash and their record. Design 3 is design 2 with two more gates: orders that come one bar later, and bars that are missing.

## Why

In design 1 no recipe could ever be accepted:

- The comparison of candidate and baseline was fixed to INCONCLUSIVE.
- One failed validation window rejected the candidate. No strategy survives that over many windows.
- The walk-forward chose between candidate and baseline, so its trades were a mixture of both.
- Three of four bars after the training data were never tested.
- A plan could hold 20,000 bars, about ten weeks of five-minute bars.
- The purge check needs a time exit, and a plan without one stayed INCONCLUSIVE.

## Design 2

| Part | Rule |
|---|---|
| Range | 800 to 120,000 bars, more than one year of M5 around the clock. |
| Windows | Test window = 1/50 of the bars, at least 100. Training block = three windows, 70/30 training and validation. Every later bar is in exactly one test window. |
| Candidate | Fixed. The baseline is used for comparison and for the overfitting probability, never selected. |
| Validation | At least half of the windows must pass. |
| Time exit | 1 to 60 bars, 60 when none is given. |
| Seven gates as before | Look-ahead, PBO, deflated Sharpe with the number of trials, purge, walk-forward consistency, block bootstrap, doubled costs. |
| `CANDIDATE_BASELINE_COMPARISON` | Candidate and baseline on the same windows. The 5 % quantile of the mean must be above zero for the candidate and for the difference. |
| `RANDOM_ENTRY` | 199 runs with the same number of entries at random bars and the same exits and costs. At most 5 % may be as good. |
| `PARAMETER_STABILITY` | Nine combinations of stop and target around the candidate. |

A candidate is accepted only when the walk-forward supports it and every gate passes. It is then a
validated finding (T5), not an approved strategy. Nothing is promoted.

## Check

Random test prices with a cost of 0.002 % slippage and one tick spread:

| Prices | Result |
|---|---|
| 8 random walks of 20,000 bars and one of 80,000 | All rejected |
| Return to a mean, 60,000 bars | Accepted, every gate passes |
| The same return, 20,000 bars | Inconclusive: too few trades for the number of tests |

The first and second row are kept as smaller tests in `QxValidationDesignTest`.

## Speed

A walk-forward used to compute every indicator over the whole series again for every window.
`SeriesWorkspace` keeps them. Twelve windows over 80,000 bars took 8.0 s before and 1.4 s now on the
build machine, with the same numbers. A complete plan of 80,000 bars took 17 s with three plans at the
same time. It has not been timed on a phone.

The check for look-ahead now runs once per rule on nine bars of the whole series, also in release
builds. Before, a release build could not check it, and the result stayed INCONCLUSIVE.

## What counts as a trial

The deflated Sharpe ratio needs the number of configurations that were tried on the same prices.

- Before, the count belonged to one imported file. A file with one more month is another dataset, so its count
  started at zero and the test became easier. Now an entry of the registry also states the instrument, the
  timeframe and the first and last bar. The count holds everything that the same strategy family tried on bars
  that overlap, whatever file they came from. A deleted dataset keeps its trials.
- Before, a repeated test of a finished plan ended as `ABORTED` with `RESUME_MISMATCH` when another search had
  added trials in between, and the stored run lost its status. Now the count of a plan stops at its first test,
  so the repeated test writes the same record.
- Registry files of older versions are read as before. Their entries have no prices, so they count only for
  their own dataset until the same configuration is tried there again.
- Each strategy family still has its own count. Another instrument or timeframe starts at zero.

## Limits

- A final holdout is not part of the protocol. The reserved bars stay unread.
- The thresholds are still the provisional ones of the statistics policy.
- A plan that is stopped starts again from its first step. It gives the same result.

## Design 4: the judge that can see

### What was wrong

A judge that never says yes looks strict. It can also be blind. So the full test got rules whose truth is known: made-up 4H prices, 1.2 % a
bar, with a real effect planted in them. Costs are included. The result of design 3:

- It **never** accepted a rule that trades seldom, however good it was.
- Nothing is learned in training, because the numbers of the rule are fixed before the test. But a window counted only when the rule had also
  earned in the bars before it. For a rule with 180 trades that check holds about one trade, so it was a coin toss that threw the evidence
  away: of 180 trades about 8 counted.
- With less than about 7,800 bars the safety gaps took the whole check, and no window counted at all.
- A rule of medium speed that earns +0.19 R a trade was rejected in all 24 markets, and a slow one in about every third. So a "no" said nothing.

### What changed

| Part | Rule |
|---|---|
| Windows | Every window counts. The bars before it are only compared with it, after the same safety gap |
| Length | A window is long enough for 10 trades of the rule, and never shorter than before. There are at least 3 windows, and every bar after the first block is in exactly one. Only the **number** of trades decides about the length, never their result |
| Comparison with the simple rule | 48 equal parts of all windows, because a slow rule has few of them |
| Own windows of the owner | The lengths stay as they were chosen. All of them count |
| The gates | The same as before, with the same limits. Nothing got easier to pass |
| Every "no" | Says how small an edge this test could see, and how large one can still be |
| Rejected or undecided | A rule is rejected only when an edge of 0.10 R a trade is no longer likely (95 %). Otherwise the test could not tell, and says so |

The smallest edge that a test sees is the one that passes the deflated Sharpe ratio in 80 % of all cases, for this number of trades and tries.
The largest one that is possible also counts what random entries earn in the same market, so a rise of the market is not taken for a skill
of the rule. Both values are recorded and are no gate.

### Measured

24 made-up markets for each row, the same ones for both designs, 10,500 bars:

| Rule | True edge | Trades | Design 3 accepts | Design 4 accepts | Design 4 rejects |
|---|---|---|---|---|---|
| Fast | +0.09 R | 745 | 3 | 16 | 0 |
| Medium | +0.19 R | 335 | 0 | 18 | 0 |
| Slow | +0.16 R | 180 | 0 | 5 | 0 |
| Slow | +0.28 R | 180 | 0 | 18 | 0 |
| Very slow | +0.64 R | 40 | 0 | 10 | 0 |
| Very slow | +1.06 R | 40 | 0 | 17 | 0 |

The rules that were not accepted were called undecided, never rejected. The test said before that it sees +0.11 R, +0.21 R, +0.31 R, +0.31 R,
+0.64 R and +0.58 R in these rows, which fits what it found.

And where nothing is:

| Prices | Design 4 accepts |
|---|---|
| No effect at all, fast rule, true result −0.09 R | 0 of 12, and all 12 are rejected |
| An effect that only pays the costs, three speeds, true result −0.02 to +0.03 R | 4 of 180 |
| A rising market and entries that know nothing, two speeds | 0 of 120 |
| Whole campaigns, first look included, on prices of chance | 0 of 308 rules, in 36 campaigns with 288 hypotheses |

`JudgePowerTest` keeps a small part of this as a test. When a change of a check makes the judge blind again, it fails. The whole table:
`./gradlew :core:p23:judgePower --args="24 4 10500,0.03,12,0.015"`, see `JudgePower.kt`.

### Seven nights on real prices again

The same seven nights of the researcher, 17 rules on BTC, ETH, SOL, XRP and PAXG:

| | Design 3 | Design 4 |
|---|---|---|
| Accepted | 0 | 0 |
| Rejected, and the trades are enough to say so | cannot be said | 15, most with 230 to 1,160 trades |
| Could not tell | cannot be said | 2, simple rules on gold with 70 and 80 trades, up to +0.37 R still possible |

So these rules were not lost by a blind judge. They really earn nothing after costs.

### Limits

- The planted effects are simple, and real ones come and go. The numbers say what the test can see, and nothing about any market.
- A slow rule still needs a large edge: 170 trades show +0.31 R, and 700 trades show +0.11 R. More trades can only come from more bars or from
  more markets together, and testing markets together is not built.
- The first look of a mission reads the same bars as the test. The count of tries and the campaigns on chance speak against a large effect of
  that, but only the last untouched bars and new prices are free of it.
- The thresholds, 10 trades a window and 0.10 R, are choices and not laws.
