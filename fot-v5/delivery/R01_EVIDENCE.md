# Evidence Report — R01 Consolidate Duplicate Research Engines

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`, base `4f3db8a` (V5 docs), head: the commit that adds this file.
- PR: #14 (draft).
- CI: not yet run on GitHub for this commit; local results below.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Evidence |
|---|---|---|
| 1. Monte Carlo: one engine; v3 delegates; one trial-cap policy; loss wording | YES | `MonteCarloEngine.bootstrap` / `simulate` / `simulateEquityReturns` and `MonteCarloPolicy` (`core/autonomous/.../execution/WalkForwardOptimizer.kt`); `ResearchEvolution.monteCarlo` now maps the canonical result (`core/p23/.../v3/ResearchEvolution.kt`); `QuantScreens.kt` shows `MonteCarloPolicy.NEGATIVE_SHARE_LABEL` instead of `P(loss)` |
| 2. Walk-forward: callers delegate; legacy deprecated; fold-boundary parity | PARTIAL (see §7) | Fold boundaries are now single-sourced in `TrainTestFoldPlanner` and used by `InstitutionalBacktester.runWalkForward` and `SharedBacktestAdapter.runWalkForward`; `SampleSplitter` and `WalkForwardRunner` are `@Deprecated` with `ReplaceWith`; `FoldPlanParityTest` |
| 3. Hypothesis: canonical model; mappings; rename the order-flow status | YES | `V4Hypothesis.toCanonicalHypothesis()` (`core/p23/.../v4/V4HypothesisMapping.kt`); `Hypothesis.toScenarioCard()` (`core/autonomous/.../research/HypothesisMappings.kt`); `OrderFlowAnalytics.HypothesisStatus` renamed `FlowHypothesisStatus` |
| 4. Cost model: `ExecutionCosts` canonical; `toExecutionCosts()` for each | YES (deprecation differs, see §7) | `CostModelAdapters.kt` (legacy `core:strategy` `CostModel`); `CostModel.toExecutionCosts()` (`core/p23/.../risk/RiskContext.kt`); `CostModelV4.toExecutionCosts()` already existed; `SharedBacktestAdapter.toExecutionCosts` delegates |
| 5. Parity tests for each adapter | YES | see §4 |
| 6. Guard scans re-run, none loosened | YES | phase2, 21, 22, 23, 24 scans: PASS, no scan file changed |

## 3. Acceptance criteria
| # | Result | Evidence |
|---|---|---|
| 1 One `MonteCarloEngine`; v3 delegates | PASS | `R01P23ParityTest.v3MonteCarloDelegatesWithIdenticalResults` (1,008 cases, max deviation 0.0); `grep -rn "Random(seed)" core/p23/src/main` returns nothing for Monte Carlo |
| 2 Three walk-forward callers delegate to `WalkForwardOptimizer`; legacy deprecated | PARTIAL | Fold planning delegates; per-fold selection does not (§7). Legacy deprecated: PASS |
| 3 One canonical `Hypothesis`; mapping tests; no two `HypothesisStatus` enums | PASS | `grep -rn "enum class HypothesisStatus"` returns one hit (`HypothesisEngine.kt:43`); `v4HypothesisMapsOntoCanonicalWithoutDroppingFields` |
| 4 One canonical cost model; parity for all four | PASS | `CostModelParityTest` (legacy fills and round-trip commission), `p23AndV4CostModelsGiveIdenticalFills` |
| 5 No screen shows "probability of loss" | PASS (grep) / NOT RUN (Robolectric text search) | Source grep of `feature`, `app`, `core` main sources: no display string contains it. A Robolectric text search needs G01's screenshot harness. |
| 6 All existing tests and guard scans green; no test weakened | PASS | 649 tests, 0 failures, 0 skipped (see §4). Existing tests changed only by the mechanical rename (`InstitutionalQuantEnginesTest`) and a file-level `@Suppress("DEPRECATION")` on the legacy `core:strategy` `WalkForwardTest` |

## 4. Tests
- New:
  - `MonteCarloParityTest` (4): pre-R01 `simulate` copied verbatim versus canonical, 240 cases (6 trade sets incl. empty, single and non-finite R; 5 seeds; 8 run counts incl. -1, 0, 5,000), exact equality; equity view and policy cap; pre-R01 persisted JSON still decodes and round-trips; the label carries no probability claim.
  - `FoldPlanParityTest` (3): legacy `SampleSplitter.rolling` loop and legacy institutional cursor loop versus `TrainTestFoldPlanner`, exact boundaries over 880+ configurations; folds ordered and disjoint.
  - `CostModelParityTest` (3): legacy fill formula versus `ExecutionCosts.fillPrice` (100 cases, exact); round-trip commission; unmapped fields are zero.
  - `R01P23ParityTest` (4): v3 Monte Carlo pre-R01 copy versus delegating version (1,008 cases, exact); policy cap with extended opt-in (20,000 trials reproduces pre-R01 exactly); p23 and V4 cost wrappers; V4 → canonical hypothesis mapping and scenario card.
- Existing tests modified: `InstitutionalQuantEnginesTest` (enum rename only); `core:strategy` `WalkForwardTest` (deprecation warning suppressed; assertions unchanged).
- Commands: the CI unit-test command from `.github/workflows/android-ci.yml:104` with `--continue`: BUILD SUCCESSFUL in 7m56s; JUnit XML totals 649 tests, 0 failures, 0 errors, 0 skipped. Guard scans `tools/phase2*/scan_phase2*.py`: all PASS.

## 5. Baseline and environment notes
- Baseline (clean tree at `4f3db8a`, same command): one failure, `AgentToolRegistryTest.registry_enforces_unknown_tool_permission_validation_limits_timeout_and_audit` (expected `TOOL_ERROR`, got `TIMEOUT`). The test checks exception handling with a 1 ms tool timeout, and on a slow container the timeout fires first. It passed on the R01 run, so it is timing-flaky and was there before R01. Fixed later in `fix(agent): count in-flight tool executions…` (see `H01_EVIDENCE.md §5`).
- Local environment only (not committed): a Maven Central mirror in `~/.gradle/init.d` and `robolectric.dependency.repo.url`, because Maven Central returned HTTP 429 to this container.

## 6. Performance (prompt §11)
NOT MEASURED. Task durations for `:core:autonomous:test` and `:core:p23:test` were not timed separately before and after. The Monte Carlo inner loop is unchanged; the institutional walk-forward makes the same `runVariant` calls.

## 7. Divergences needing owner sign-off (prompt §7, §14)
1. **Walk-forward selection is not delegated to `WalkForwardOptimizer`.** The three engines have different semantics:
   - `WalkForwardOptimizer`: train/validation/test with a risk-adjusted objective.
   - `InstitutionalBacktester`: train/test, grid over `valueAreaPct`, objective is net return %, starts at bar 1.
   - Terminal: train/test, objective is total return %.
   Routing them through the optimizer would change every number they report. Per §14 the consolidation stops at the fold planner. Full delegation needs an owner decision on which selection rule and validation split is canonical (candidate D13 item; R02 adds embargo).
2. **Cost wrappers are documented, not `@Deprecated`.** p23 `CostModel` and `CostModelV4` hold no cost arithmetic: they wrap `ExecutionCosts` with provenance or nullable-spec metadata. Deprecating them would put warnings on the risk and experiment paths without removing a duplicate. Legacy `core:strategy` `CostModel` is marked legacy in KDoc rather than `@Deprecated`, for the same reason: the terminal report path still uses it.
3. **`core:model` `Hypothesis` is a scenario display card, not a research hypothesis.** It maps one way only, from canonical to card, so no research fields are invented.
4. **Trial cap.** The v3/V4 report now caps at 2,000 by default (was 20,000). The only production caller passes 60, so nothing visible changes. `allowExtendedMonteCarloRuns` restores 20,000.
5. **Terminal walk-forward with zero candles** now returns no windows; legacy `SampleSplitter` threw `IllegalArgumentException`.

## 8. Invariants
No execution path, Risk Engine or paper engine code changed. No synthetic data relabelled. No promotion or rollback path touched. D13 decisions untouched.
