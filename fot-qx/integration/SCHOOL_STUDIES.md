# School studies, version 1

In **Research → Discovery → Researcher → School studies**, choose one school, **All schools**, or **Standard questions**. The preference is stored on the phone and defaults to standard questions. It does not start work, accept archive terms, increase the budget, change an open mission or approve a strategy.

An available transfer comes first. A selected school gets priority over regular questions when local data supports it. All schools alternates new school questions with the original queue. When no eligible study remains the regular queue continues. Check **Next question** before asking. On a new phone the initial regular question can bring the first archive onto the phone. Paired studies need a dataset with a time-aligned second instrument.

## What one study tests

The 30 schools are ways to group 50 specific measurements. The names describe inspiration. For example, the Wyckoff spring proxy measures a move below the previous 20 lows, a close back above them and negative exchange-reported taker delta. The reverse side checks the opposite extreme and delta. The measurement cannot tell who traded or why.

- 48 measurements use the existing factor language. A long trigger crosses above +1.5 standard deviations over 60 bars. A short trigger crosses below −1.5. A constant window has no score. An isolated raw event need not produce a crossing.
- Two use the existing order block and confirmed structure break triggers directly.
- Each study has two directions. Each direction has a control and one variant with an additional state. These are 200 configurations. The variants share evidence. They are not 200 independent sources of information.
- The mission compares matching variants before any retry, with the same market, development period and costs. Its log shows the change in net return in percentage points and test-window trade counts. A missing side or a side with no test-window trades leaves the comparison undecided. The difference is descriptive and cannot establish causation.
- Short sales on a spot history are hypothetical. A spot dataset does not establish borrow availability, borrow fees or margin terms.

## Research and Master AI

Use **FindFactors** with a school or measurement name. For example, search for `Price Action`. The output gives the study ID, TestRules trigger and optional state. Use `school1_path` as a formula with **CalculateFactor** or **StudyFormula**. A native trigger has a study ID but no separate formula. To explore variations, put the ID in a strategy search with a nonzero search budget. For example, use `Strategy search school1_path`. Repeated IDs contribute one set of starting rules to the existing DNA search. Regular requests without those IDs keep their original interpretation.

**ReadEngines** reports recent score crossings on closed bars separately from the 24 Omega engines. The 48 computations use the factor evaluator and give no new votes to the trading verdict. The liquidity engine uses the existing heatmap for changes in displayed depth centres. A decrease followed immediately by an increase at the same nonzero price level and side counts as a visible refill. This requires observed snapshots and says nothing about hidden orders.

## Verification and limits

- School groups carry versioned IDs. The frozen mission records those IDs and the question stores the exact recipes. The queue checks the strategy configuration key against earlier tests and pending transfers by symbol and timeframe. The mission runner retains its own plan and trial checks.
- The same experiment store, validation, cost stress, failure critique, paper desk and forward checks remain in use. The normal nightly limit is two questions with up to six candidates per question. The monthly limit is 100 rules. Selection alone spends none of these.
- The formula library already contains 443 entries grouped into 381 signals. School studies check for matching signal fingerprints and reuse the same parser. Different formulas can still correlate or produce identical trades on a particular dataset.
- `SchoolLibraryTest` covers the registry, recipe compilation, replay prefixes, data availability, transfer deduplication and depth history. `ResearcherTest` exercises the saved preference through a complete mission. `OmegaMissionTest` checks the search budget and lineage. `MarketReadToolsTest` exercises discovery and calculation through the tool dispatcher.
- These checks use fixtures. No study comes with a measured trading advantage.

## How Master AI uses the existing seven layers

The capability map below identifies the 25 operations used across research and chart reading. A mission uses the relevant subset. Most of the checks are deterministic and work without a model.

| Layer | Operations | Where to inspect |
|---|---|---|
| Perception | 1. Select closed bars. 2. Check input provenance. 3. Measure signed flow. 4. Track visible depth changes. | EngineInput, FactorMarket, SchoolLibrary, LiquidityEngine |
| Reasoning | 5. Group related evidence. 6. Identify conflicts. 7. Abstain on insufficient evidence. | EvidenceGraph, WorldModel |
| Creation | 8. Resolve a named formula. 9. Construct directional rules. 10. Generate a matched control. 11. Mutate or combine DNA in a requested search. | NamedFormulas, SchoolStudy, DnaSearch |
| Experiment | 12. Freeze a baseline. 13. Simulate costs. 14. Evaluate walk-forward windows. 15. Compare with random entry. | MissionBaseline, SharedExecutionEngine, ResearchProtocol, RandomEntryTest |
| Criticism | 16. Stress fees and latency. 17. Check parameter stability. 18. Check selection bias. 19. Compare filtered and unfiltered outcomes. | MarketStress, ResearchProtocol, MissionCritique, SchoolReadings |
| Learning | 20. Retain failure reasons. 21. Rank questions using earlier tests. 22. Check a discovery on new prices. | MarketResearch, QuestionBook, Researcher |
| Governance | 23. Limit trials and time. 24. Protect reserved data. 25. Require owner approval of a version. | ResearcherLimits, MissionRunner, StrategyVersionStore |

**Interpretation.** The filter comparison is a limited counterfactual on a fixed historical sample. It cannot infer an intervention effect in a live market. A cross-market lead, a repeated depth change or a failed auction is an observation. None establishes who placed an order, the trader's intent or future profit.
