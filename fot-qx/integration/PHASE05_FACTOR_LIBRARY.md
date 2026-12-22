# Phase 05 — one factor library

Status: reachable in the app (AI Intelligence → FOT QX evidence → "Explore Alpha Zoo" and "Compare
factors across imported datasets"). Research only. Nothing here promotes a strategy.

## What exists

| Part | Role |
|---|---|
| `FactorExpression` | Formula language: fixed fields and operators, limits on size, depth and window. No operator can read a later bar. |
| `FactorEngine` | The only evaluator. Works on one instrument or a panel. Undefined stays undefined. |
| `FactorLibrary` | The only registry. It replaced `QxPriceFactors`, `QxVolumeFactors` and `QxBarFactor`. |
| `FactorMarket` | Puts imported datasets of the same kind and timeframe on one time axis. |
| `CrossSectionalStudy` | Rank correlation of a factor with the next returns, over separate periods. |

## Counts

| Count | Value |
|---|---|
| Entries in the bundled catalog | 478 |
| Entries that calculate | 434 (Qlib158 154, GTJA 191 186, Alpha101 83, academic 11) |
| Different calculations | 401 (`fingerprint`) |
| Different signals | 375 (`signalFingerprint`: scale, offset and sign ignored) |
| Catalog-only | 44 |

The target of 500 is not reached. The upstream catalog has no more entries that work from bars, and
variants of the same formula are not counted as new factors.

The 44 need sector labels, a benchmark, factor returns or fundamentals, except the
correlation-network factor and GTJA 143, whose value grows with the length of the history.

| Input beyond open, high, low, close | Factors |
|---|---|
| None | 207 |
| Exchange-reported volume only | 77 |
| Traded value (VWAP), one instrument | 10 |
| Several instruments | 140, of which 60 also use VWAP |

## Check against the reviewed upstream code

`tools/qx/factor_golden.py` runs the pinned upstream functions on a deterministic panel of 12
instruments and 330 bars and writes `factor-golden.tsv`. `FactorLibraryTest` compares every factor.
In a comparison of all cells, 429 of 434 factors are equal wherever both are defined. The others:

| Factor | Difference |
|---|---|
| alpha101_021, alpha101_062 | One and two cells: rounding decides a comparison upstream. |
| alpha101_098 | 74 cells: ties in the position of the lowest value. |
| gtja191_023 | Upstream starts its average with zeros. The values converge. |
| gtja191_064 | Ranks among fewer instruments where one has no value. |

FOT is never defined where upstream is not. This checks the arithmetic, not market value.

## The comparison across datasets

- Uses the selected dataset and up to 29 others with the same asset class, instrument type and
  timeframe, one for each instrument. At least five are needed. Synthetic data, unknown licences and
  bars published late are refused.
- The panel holds up to 2,048 bars and ends before the reserved holdout of every dataset in it.
- Missing bars stay missing. No price is carried forward.
- A factor is known at a bar's close. The return runs from the next open over three bars.
- Selection uses the first 70% of the periods; the last 30% is a separate check.
- The p-value is multiplied by the number of different signals tried. "Passed" needs an adjusted p
  below 0.05 and the same direction in the later part at 5% one-sided.

Limits: no costs; the p-value does not count earlier runs, so repeated runs on the same data weaken
it; coins that left the market are missing from the owner's datasets; and the periods are treated as
independent. A factor that passes is a hypothesis for the frozen research protocol, not a strategy.

## Not done

- Factors as entry and exit rules in the strategy language, and as tools of Master AI.
- A trial count kept across runs.
- Sector, benchmark and fundamentals inputs.
- A check on a real phone or with live data.
