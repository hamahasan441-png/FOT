# Evidence Report — R04 Research Protocol Orchestrator and Research Dossier

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`. Commit: the `feat(R04)` commit that adds this report.
- PR: the Wave 3 draft PR (#21).
- CI runs: listed in the PR body once they finish.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. `ResearchProtocol.run(spec)` runs steps 1–15 as in `07 §4`; V4 loop budgets are the outer limit | YES | NEW `core/p23/.../v4/protocol/ResearchProtocol.kt`. `V4AutonomousResearchLoop.runProtocol(protocol, spec, budgets, cancellation)` is the loop's entry point. The sanitized `ResearchLoopBudgets` apply: the runtime cap is checked before every step, and `maxExperiments = 0` stops at step 3 |
| 2. `ProtocolStepRecord(step, status, artefactIds, hashes, reason)` per step | YES | `ResearchDossier.kt`. A `recordHash` covers every other field |
| 3. Resumable after process death | YES, with a deviation | Records are committed to a dedicated `ProtocolRunStore` (P23JsonStore, schema 1) before the next step starts, not to `ExperimentStore` (see §8.1). On resume, every step is re-executed, and each recomputed record hash must equal the committed one; a mismatch aborts with `RESUME_MISMATCH`. Side effects are idempotent: the experiment append returns `AlreadyExists`, Run Cards dedup by hash, the run's existing claim is reused and the existing draft version is found |
| 4. Step 8 aborts on look-ahead; step 14 at most T5, never T6; step 15 draft only | YES | Step 8 aborts on the optimizer's per-configuration point-in-time check, or on a look-ahead refusal deferred from step 4. Step 14 records T4 and proposes T5 only when every gate passes, the experiment is ACCEPTED, there is no contradiction and no cap. Step 15 calls `createDraftVersion` only |
| 5. `ResearchDossier`: JSON schema v1 plus Markdown | YES | `ResearchDossier` (`toJson`/`fromJson`, `dossierHash`), `DossierExporter.toMarkdown`, NEW `fot-v5/schemas/research_dossier_v1.schema.json`. The dossier carries a summary, every verdict with `policyVersion`, every stop and downgrade reason, dataset provenance and the licence cap |
| 6. Entry points: Quant OS research action and a Master Trader tool | **NO**, deferred | See §8.2 |

**Step map as built** (component → artefact → stop condition):

| # | Step | Calls | Stop / status rule |
|---|---|---|---|
| 1 | Hypothesis | frozen `Hypothesis` | `CRITERIA_NOT_FROZEN`, `CRITERIA_MISSING` |
| 2 | Dataset selection | `DatasetSourceResolver`, manifest capabilities, `WalkForwardPlanner` | unavailable, `CAPABILITY_MISMATCH`, `INSUFFICIENT_BARS`, `SPLIT_PLAN_EMPTY`; synthetic or unknown licence → cap T4 |
| 3 | Experiment definition | `StrategyValidator`, spec hash | `EXPERIMENT_BUDGET_ZERO`, `SPEC_INVALID` |
| 4 | Execute | `BacktestLabEngine` | `KERNEL_ERROR`; look-ahead refusal → INCONCLUSIVE, judged at 8 |
| 5 | Trade analysis | `FailureIntelligence`, `SuccessIntelligence` | no trades → SKIPPED_WITH_REASON |
| 6 | Conditions | `RegimeModels.DEFAULT` labels at entry | — |
| 7 | Regime comparison | `RegimeTransitions.matrix/evaluate`, `RegimeSampleRule.bucket` | buckets under the minimum show "Insufficient sample" |
| 8 | Overfitting and leakage | `WalkForwardOptimizer` (guard, purge/embargo, PBO, DSR), `TrialRegistry` | `LEAKAGE_DETECTED` → ABORTED; guard disabled → INCONCLUSIVE plus a downgrade |
| 9 | Walk-forward | WFO folds and consistency | too few evaluated windows → INCONCLUSIVE |
| 10 | Out-of-sample | isolated test windows | no OOS trades → INCONCLUSIVE |
| 11 | Monte Carlo and sensitivity | stationary block bootstrap, `ParameterStabilitySurface`, `CostStress` | — |
| 12 | Record | `ImmutableExperimentStore`, `RunCardBuilder` / `ResearchMemoryStore` | `PERSISTENCE_FAILURE` → ABORTED, no tier change |
| 13 | Compare | research memory: same symbol/timeframe and strategy version or hypothesis | contradiction → T5 withheld |
| 14 | Finding | `KnowledgeLedger.record` (T4, with the R06 `evidenceContext`), `propose(T5)` | gates not met → stays T4 |
| 15 | Improvement proposal | `StrategyVersionStore.createDraftVersion` | store error → SKIPPED_WITH_REASON |

Without a ledger, version store or trial registry, steps 13–15 are SKIPPED_WITH_REASON, and the trial count falls back to configurations × ratios of this run. Nothing is faked.

## 3. Acceptance criteria
| # | Result | Evidence |
|---|---|---|
| 1 15-step dossier on the synthetic fixture, tier capped at T4 | PASS | `ResearchProtocolTest.endToEndOnTheCommittedSyntheticDatasetRecordsAllFifteenStepsAndCapsAtT4`. The committed CSV is imported into a `FileDatasetCatalog`. The test checks: COMPLETE; steps 1–15; none STOPPED; `licenceCap` and `tierOutcome` T4; experiment, Run Card, claim (with `evidenceContext`) and DRAFT version stored; every verdict names its policy; JSON round trip and hash |
| 2 Look-ahead aborts at step 8 | PASS | `lookAheadAbortsTheRunAtStepEightAndNothingIsRecorded`: a peeking `SignalModel`; step 4 INCONCLUSIVE, step 8 STOPPED `LEAKAGE_DETECTED`, no experiment, no claim |
| 3 Resume after simulated process death gives identical hashes | PASS | `resumeAfterSimulatedProcessDeathReproducesEveryStepHash`: halt after step 7 (7 records on disk), then reload every store from disk and run again. The result is COMPLETE, and all 15 record hashes equal an uninterrupted run's |
| 4 No code path writes T6 or promotes | PASS | `theProtocolSourceNeverPromotesNeverNamesT6AndNeverTrades` (the protocol package names no `T6_`, `promote(`, `approve(`, `submitForApproval`, broker or order call); the existing `KnowledgeLedgerTest.noCodePathOtherThanThePromotionMirrorNamesT6` still passes with the new files; the schema rejects a `T6_PRODUCTION_APPROVED` tier outcome |
| 5 Dossier JSON validates against schema v1; Markdown renders | PASS | `theCommittedExampleDossierMatchesTheSchemaAndTheMarkdownExport`: a minimal draft-2020-12 subset checker validates the live dossier and the committed example. The committed example equals a fresh run byte for byte. A dossier missing `specHash`, or with a T6 outcome, fails |
| 6 Existing tests and guard scans green | PASS | §4, §7 |

Other edge cases from prompt §13 and §14:
- `aZeroExperimentBudgetStopsAtStepThreeAndUnfrozenCriteriaStopAtStepOne` (through `V4AutonomousResearchLoop.runProtocol`).
- `capabilityMismatchStopsAtStepTwoWithAStatedReason` (BOOK_DEPTH required; synthetic data has VOLUME only); the partial dossier renders with NOT RUN rows.
- `aPersistenceFailureAtStepTwelveAbortsWithoutAnyTierChange` (the experiment-store path is a directory).
- `theSameSpecReproducesTheSameDossierAndARerunIsIdempotent` (two fresh environments give equal steps and verdicts; a rerun in the same stores adds no second claim or draft).
- All folds INCONCLUSIVE and zero trades are status rules in code (step 9 and steps 5/10) and appear in the example run (walk-forward INCONCLUSIVE).

Not covered by a dedicated test: a ledger contradiction at step 13, the runtime budget expiring mid-run, and a dataset quarantined between steps. The code paths exist (`CONTRADICTS` row plus downgrade; `TIME_BUDGET_REACHED` → INCOMPLETE; `DATASET_QUARANTINED` stop) but are not exercised.

## 4. Tests
- NEW `core/p23/.../ResearchProtocolTest.kt`: 10 tests, one of them the opt-in benchmark.
- NEW test resource `core/p23/src/test/resources/datasets/SYNTHETIC_eurusd_h1_protocol.csv`: 1,200 synthetic H1 bars, seed 20261220, drift changes every 150 bars. The dataset README states it is synthetic.
- No existing test modified.
- Full CI unit-test command (this container, `--continue`): BUILD SUCCESSFUL in 16m 39s. JUnit XML totals excluding `testReleaseUnitTest`: **1,595 tests, 0 failures, 9 skipped**. R06 ended at 1,585 / 0 / 8, so this is +10 tests and +1 skip (the opt-in benchmark).
- `V4ResearchLoop.kt` got its `runProtocol` entry point while that run was in progress, so `:core:p23:test` was run again on the final sources: 213 tests, 0 failures, 6 skipped.

## 5. Visual evidence
N/A: no UI changed. Only `core/p23` sources, docs and a schema changed.

## 6. Performance evidence
`FOT_BENCHMARK=1 ./gradlew :core:p23:test --tests '*ResearchProtocolTest*'`. The benchmark uses 50,000 synthetic H1 bars, a 20-configuration ATR-stop grid, a 4,000/1,000 rolling split and a 0.7 ratio:
- Full protocol run (15 steps, all stores on disk): **8,085 ms**, best of 2 after a JIT warm-up. The sanitized V4 runtime cap for the run is 300,000 ms.
- The same engines called directly (full-period backtest, failure and success analysis, regimes, WFO, 20 stability backtests, cost-stress grid): 7,843 ms, best of 2.
- **Overhead 3.1%** (budget ≤ 10%).

An earlier measurement was 21.6%. That version ran the point-in-time guard for every configuration in step 8 on top of the optimizer's own up-front check, and timed the protocol on a cold JIT. The duplicate check was removed, because the optimizer already checks every configuration over the whole series. These are JVM numbers, not device evidence.

## 7. Guard scans
All PASS:
- phase 2–2.4 scans (6/8/7/9/9 checks);
- `verify_artifacts.py` (all phases);
- `fot-p1/tools/validate_p1.py`;
- `contrast_check.py`, `scan_tokens.py`;
- the `tools/v5` unit tests.

Lint is not applicable: `core:p23` is a JVM module, and no Android module changed.

## 8. Deviations and open items
1. **Step records are not stored through `ExperimentStore`.** That store holds only immutable `ExperimentRecord`s, one per experiment; the step log changes as the run proceeds. `ProtocolRunStore` is a separate schema-1 file. The experiment record (step 12) carries the spec hash as `reproducibleRef`, so the two link.
2. **No entry points yet.** The Quant OS research action would change a screen, and therefore screenshot baselines (W02/W04 render dossiers). The Master Trader tool conflicts with the registry's read-only rule, because a protocol run writes to the experiment store, ledger and version store. Adding it would also change `AgentToolRegistryTest`'s fixed tool count. Both entry points are left to the workspace packages; `V4AutonomousResearchLoop.runProtocol` is the programmatic entry.
3. **Gate set for T5 is fixed in code**: LOOK_AHEAD, PBO, DEFLATED_SHARPE, PURGE_EMBARGO, WFO_CONSISTENCY, BLOCK_BOOTSTRAP, COST_STRESS. The thresholds themselves are the PROVISIONAL `StatPolicy` (V5-DEC-06).
4. **Step 13 relation is coarse.** It compares experiment verdicts (ACCEPTED / REJECTED / INCONCLUSIVE) against claim categories of the same symbol and timeframe. It does not compare effect sizes.
5. **Example run quality.** On the 1,200-bar synthetic fixture, only 1 of 3 walk-forward windows met the minimum trades, so walk-forward, DSR, bootstrap and cost stress are INCONCLUSIVE, and parameter stability FAILs. That is what the dossier says; it is a fixture, not market evidence.
6. Step 5 counts a `DATA_QUALITY_FAILURE` for every trade on the synthetic series, because the series carries its synthetic data warning. This is the existing Failure Intelligence behaviour, passed through unchanged.

## 9. Honesty statement
- No live execution path added: yes. The protocol runs on catalog or synthetic series only.
- No promotion: step 15 creates a DRAFT version; no code path promotes or writes T6, and a test enforces it.
- No probability of profit: the dossier and its Markdown say so; verdict values are statistics named with their policy.
- Missing data stays missing: absent verdicts are INCONCLUSIVE with a reason, never filled.
- Results above are from commands actually run in this container.
