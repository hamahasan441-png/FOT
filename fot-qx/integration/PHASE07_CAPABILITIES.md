# Phase 07 — the 24 capabilities on the 67 roles

Status: connected in the app. No role was added. `QxSpecialists` names the engines and tools of every
role, and maps each of the 24 capabilities to existing roles. `QxSpecialistsTest` loads every class
and looks up every tool, so the list cannot name something that does not exist.

| State | Roles | Which |
|---|---|---|
| Works | 55 | all others |
| Needs trade data | 8 | B13 Footprint, B14 Delta & CVD, B15 Big Trade, B16 Dual HVN, B18 Order Book, B19 Absorption, B21 Imbalance, B22 Microstructure |
| No engine yet | 4 | B10 Macro & News, B11 Sentiment, B20 Exhaustion, B55 Portfolio |

The owner sees this list in Master AI under Specialists. A mission writes the roles that it uses into
its first step. A mission about levels uses 25 roles, one about formulas uses others. The validation
roles are always part of it.

## What was missing and is there now

### Symbolic and feature discovery (B30, B34)

`FormulaSearch` looks for formulas that go with the next move of one instrument.

- It starts with the formula library, then changes, crosses and fuses the best formulas in the typed
  formula language. It runs no code that a model wrote.
- Two formulas that give the same order count as one and run once.
- Only the first 60 % of the history guides the search. The weaker half of that part decides, so an
  effect of one period does not lead it. Every part of a formula costs a little.
- At most eight formulas that differ from each other are looked at in the later part. A formula holds
  when both parts agree, and when the later part is clear after a correction for these looks and is
  stronger than 95 % of time-shifted copies of itself, with the same correction.
- Every formula that ran is a trial of the rule family. The deflated Sharpe ratio of a later test
  allows for the whole search.
- The same bars start the same search and give the same answer.

Measured on random test prices of 10,000 bars with waves of volatility, 100 formulas in each search:

| Test prices | Searches with a formula that held |
|---|---|
| Without memory | 2 of 50 |
| Weak return to the average (0.002) | 38 of 50 |
| Stronger return (0.004) | 49 of 50 |

A search of 240 formulas over 96,000 bars took 4.5 seconds in the build container. A phone is slower;
this was not measured on a device.

### Causal hypothesis research (B25)

`TimingStudy` asks what is left of a formula when a simpler cause is held equal: the last move, the
trend, the size of the moves, and the time of the day. It uses the partial rank correlation. A formula
that loses more than half of its correlation is marked with that cause and is tested last. The study
also reports every market regime by itself. This is evidence against simple explanations and no proof
of a cause.

### Transfer learning (B39)

`EarlierResearch.transfers` takes rules that passed every test on another market with the same
timeframe. A mission tests at most two of them on its own market without any change. The result is
saved as knowledge, also when the rule fails. A rule that failed on untouched bars is not moved.

### Meta-learning (B66, B31)

`ResearchRecord` learns from finished tests which kinds of rules have entries better than random
ones. A kind with few tests stays close to the wider group. Before it is used, it must have predicted
at least 20 earlier tests, each from the tests before it, with a lower log loss than the plain average
of those tests. It decides only which rule is tested first. No check becomes easier.

## Tools

| Tool | Engine | Role |
|---|---|---|
| `StudyFormula` | `TimingStudy` | quant |
| `SearchFormulas` | `FormulaSearch` | quant |

Both read closed bars of the visible series and stop before a reserved holdout. They are not counted
as trials, because no rule comes out of them. The panel in Research and the missions do count.

## Not done

- A level model is not moved to another market. Only rules are.
- No engine measures the lead of one market over another, chooses portfolio weights, or reads news.
- The eight roles that need trades wait for a source with single trades or an order book.
