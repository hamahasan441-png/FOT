# Phase 09 — validation design 2

Status: every new frozen plan uses it. Plans saved before keep design 1 and their hash.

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
