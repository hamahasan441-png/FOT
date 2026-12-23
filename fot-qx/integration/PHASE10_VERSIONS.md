# Phase 10: from a tested rule to an approved version

Before this change the research missions ended with a tested rule, and the version store with its approval
steps knew nothing about it. Now a rule goes one fixed way, and every step needs evidence of its own.

| Step | Evidence | Where |
|---|---|---|
| Candidate | The plan passed every test (`ACCEPTED`, design 2 or newer), its trades are the same today, and it did not fail on untouched bars. | `StrategyEvolution.admit` |
| Confirmed once | The untouched bars of the mission, or a first test on new bars. | `recordOutOfSample` |
| Passed on new bars | Better than the approved version and better than doing nothing, on bars that no research has read. The paper engine with its risk limits also made a profit. | `StrategyEvolution.forwardTest` |
| Review | The risk engine passes every trade it checks, and the critic approves. | `CandidateRiskReview`, `AdversarialCriticEngine` |
| Approved | The owner approves and types the phrase in the confirmation panel. | unchanged |

Nothing is approved or replaced without the owner. An approved version is tested on new bars too, but the
result only informs: the version, its state and the active pointer stay as they are.

## New bars

- `SeenData` gives the first bar of an instrument that no claim, plan or mission has read. The missions use
  the same rule for their untouched bars.
- A version remembers that time when it is made. A later test starts after the last test it passed, because
  it was kept for that result. The bars of the approved version count in the same way.
- Bars that a plan or a mission keeps for its last test are never used.
- A test needs 30 new trades. Before that only the number of trades is told, not the result.

## The verdict

The new bars are cut into 40 equal windows. The verdict uses the range of the mean net return of a window
(stationary block bootstrap, 10,000 runs), for the rule alone and for its difference to the opponent.

- **Better**: both ranges are above zero. **Worse**: one of them is below zero. Otherwise **undecided**.
- The same bars can be looked at again when more are there. Look *k* leaves out `0.05 / (k(k+1))` at each
  end, so all looks together stay below 5 %. In a test with 150 series of noise and four looks each, the
  number of wrong "better" results stays in that range.
- Every test is one file with a hash over its content. A changed or damaged file stops new tests, because
  the number of looks is not known any more.
- Every result is a claim in the Knowledge Ledger. A worse result is stored as negative knowledge.

## Paper trading and monitoring

A candidate or approved version can trade the live candles of its own market on paper. The session keeps
the rule after a restart. The monitor for degradation compares the trades of that session, or of the last
test on new bars, with the trades of the original test.

## Prediction models

Every level study now trains a small logistic model on all of its visits and keeps it as a numbered version
(`LevelModels`): the weights, the scaling, the dataset and its fingerprint, the trained range, the errors
inside the study, and the version before it. The studies of a mission do the same.

- The baselines are fixed at training time: the chance that follows from the distance to the level, and the
  average of the same visits. The model in use is a third opponent for a later version.
- A test on new bars reads only bars after everything that any research had read when the model was trained.
  It needs 60 new visits and uses the same limit for repeated looks as the rules.
- The owner can use a version only when it did better than every baseline there. A later test that says the
  opposite stops it. "Use this model" on an earlier version goes back to it.
- Master AI tells the probability when a visited level is still open, next to the chance without the model
  and the errors on new bars. The tool `ForecastLevel` gives the same to the specialists. Without a model
  that passed, both say that there is no forecast.

A model opens no trade and changes no rule.

## Has the market changed?

`MarketChanges` compares new bars with every earlier period of the same length: size of a move, range of a
bar, memory of the moves, net distance, and share of bars in a trend. A value is called unusual only when no
earlier period had it, so no threshold is chosen by hand. Without a change, one comparison in
(periods + 1) / 2 is still unusual. Each test of a rule or model on new bars keeps this report. It needs at
least 20 earlier periods of 200 bars; otherwise there is no report.

## Memory

"Rules and where they come from" shows every rule that was tested on this phone, also the failed ones, under
the rule it was changed from: its parts, what the change touched, its trades and what became of it. "Factors"
shows which formulas the rules use and how many of those rules passed. "Prediction models" shows every
trained version, its errors next to the baselines, what it learned, and which one is in use.

## Limits

- Costs are assumed, as in the research itself.
- One test reads at most 60,000 new bars.
- Only crypto markets have a live feed, so other markets are tested on imported bars.
