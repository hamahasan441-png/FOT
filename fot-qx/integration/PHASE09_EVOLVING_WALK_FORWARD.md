# A strategy that changes between the tests of a walk-forward

`EvolvingWalkForward` in `core:autonomous`, reached by Master AI as the tool `RunEvolvingWalkForward`.

## One window

1. The version in use is tested on bars that it has not seen. Its parameters do not move during the test.
2. The losing trades of the finished test are sorted into kinds of failure. A kind counts when it is found in at least three
   losing trades and in a quarter of them.
3. The kinds choose which changes of a fixed list of nine are tried next, at most three before a test.
4. A change is taken only when it beats the version before it in training and in the check after it. Both end before the next test.
5. The new version is frozen, and the next window tests it.

All rules are fixed before the first window. Every change that was tried counts as a trial.

## Two comparisons

- **The strategy that never changes.** It shows whether changing helped.
- **The strategy that changes by lot**, with the same limits. It shows whether the look at the failures helped, or whether any
  filter would have done the same.

Below 30 test windows no difference is claimed. A difference counts only when the whole range of a block bootstrap is on one side of zero.

## Measured on real prices

`./gradlew :core:p23:realDataCheck --args="--accept-terms --steps=evolve"` on 24 December 2026: BTC, ETH, XRP, SOL and PAXG against
USDT, one-hour and four-hour bars, 9,989 bars each, all ready strategies, a fee of 0.1 percent and slippage of 0.01 percent
for each side. 160 runs with 15,200 tests took 86 to 113 seconds on the build machine.

| | 1 hour | 4 hours |
|---|---|---|
| Runs | 80 | 80 |
| Changes tried / taken | 2,545 / 35 | 1,954 / 39 |
| Runs in which the strategy changed | 20 | 20 |
| Better / worse than the unchanged strategy | 14 / 6 | 14 / 6 |
| ... of the better ones, with fewer trades | 11 | 13 |
| ... of the better ones, above zero at the end | 0 | 3 |
| Better / worse than changes by lot | 8 / 10 | 12 / 8 |

What this says:

- Changing often made a losing strategy lose less, mostly because it traded less. That is no edge.
- It is not shown that the look at the failures chose better than the lot did.
- The report of the tool says both, so that a smaller loss does not read like a success.
- The runs share markets and times. They are not 160 independent tests, and no strategy was chosen from this table.

## Limits

- A kind of failure is an observation and no proven cause.
- The list of changes is short and fixed. A model cannot add code to it.
- The result is research on development bars. It promotes nothing, and reserved bars stay unread.

## Tests

`EvolvingWalkForwardTest`, `MarketReadToolsTest`, `LiveResearchTest`.
