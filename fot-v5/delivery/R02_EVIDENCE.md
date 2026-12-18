# Evidence Report — R02 Statistical Validation Suite

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2` (on top of R01, H01 and the tool-registry flake fix); head: the commit that adds this file.
- PR: #17 (draft).
- CI: GitHub runs listed in the PR; local results below.

## 2. Scope delivered
All code is in `core/autonomous/src/main/kotlin/com/fot/core/autonomous/stats/`: pure, seeded Kotlin with no new library.

| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. Purged and embargoed splits; WFO applies them to every fold; folds made too small are INCONCLUSIVE | YES | `PurgedSplits.kt`; `WalkForwardOptimizer.runRatio` purges every fold, and unusable folds are recorded with an "INCONCLUSIVE after purge/embargo" reason |
| 2. CSCV / PBO | YES | `Cscv.kt`; `WalkForwardOptimizationReport.pbo` (per-bar returns of every variant over the series) |
| 3. Deflated Sharpe beside raw Sharpe | YES | `DeflatedSharpe.kt`; `WalkForwardRatioReport.deflatedSharpe` keeps `rawSharpe` |
| 4. Trial registry (append-only, schema version) | YES | `TrialRegistry.kt` (JSON lines, header `schemaVersion = 1`); `WalkForwardOptimizationRequest.familyTrialCount` and `trialCountVerified` |
| 5. Stationary block bootstrap (Politis–White) as the default; IID as labelled comparison | YES (see §7.2) | `BlockBootstrap.kt`; `WalkForwardRatioReport.stationaryMonteCarlo` beside `monteCarlo` (IID) |
| 6. Cost and slippage stress with break-even multiple | YES (function; see §7.3) | `CostStress.kt` |
| 7. Tail metrics in `MetricsSnapshot` | YES | `TailMetrics.kt`; `MetricsSnapshot.tail` (nullable, filled by `MetricsCalculator.compute`) |
| 8. Walk-forward consistency | YES | `WfoConsistency.kt`; `WalkForwardRatioReport.consistency` |
| 9. Parameter-stability surface | YES (function; see §7.3) | `ParameterStability.kt` (`ParameterStabilitySurface`) |
| 10. `StatPolicy`, versioned, PROVISIONAL | YES | `StatPolicy.kt` (`fot-stat-policy-0.1-PROVISIONAL`); every `StatVerdict` carries `policyVersion` and `sampleSize` |
| 11. V4 gates cite R02 verdicts; no gate easier | YES | `PromotionEvidence.statVerdicts`, `R02_CITATIONS` (`core/p23/.../v4/V4Evolution.kt`). Only evidence references and detail text change; gate status logic is untouched |

## 3. Acceptance criteria
| # | Result | Evidence |
|---|---|---|
| 1 Nine methods with known-answer tests | PASS | §5 table; `StatisticalValidationTest` (17 tests) |
| 2 Every verdict carries `policyVersion` and `sampleSize`; insufficient samples are INCONCLUSIVE | PASS | `StatVerdict` has both fields as required constructor parameters; INCONCLUSIVE tests for DSR, PBO, bootstrap, purge, consistency, stability and cost stress |
| 3 WFO folds apply purge and embargo | PASS | `purgeAndEmbargoTrimInSampleSlicesAndNeverTouchTheTestSlice`, `walkForwardAppliesPurgeAndReportsR02Evidence` |
| 4 Tail fields present and null when not computable | PASS | `tailMetricsAreNullWhenNotComputableAndOldSnapshotsStillDecode` (also decodes a pre-R02 `MetricsSnapshot`) |
| 5 V4 gates cite R02 verdicts; no threshold lowered | PASS | `V4AgentIntelligenceTest.r02VerdictsAreCitedAsEvidenceWithoutChangingAnyGateStatus` (statuses identical with and without verdicts, for empty and passing evidence); no `PromotionGatePolicy` value changed |
| 6 JVM performance against §11 | PASS | §6 |
| 7 Existing tests and guard scans green | PASS (local) | §4 |

## 4. Tests and commands
- New: `StatisticalValidationTest` (17, one opt-in benchmark), `V4AgentIntelligenceTest.r02VerdictsAreCitedAsEvidenceWithoutChangingAnyGateStatus` (1).
- Existing tests: none changed. `WalkForwardTest`, `SharedKernelTest` and `V4AgentIntelligenceTest` pass.
- Full CI unit-test command with `--continue`: BUILD SUCCESSFUL in 11m 7s; JUnit XML totals 1,353 tests, 0 failures, 0 errors, 4 skipped (2 documented G01 skips and 2 opt-in benchmarks, H01 and R02).
- Guard scans (phase 2 to 2.4): PASS, no scan changed.
- `verifyRoborazziDebug` (run on the R03 head, which includes R02): 743 matrixed screenshot tests, 0 failures, 2 documented skips. R02 changes no baseline.

## 5. Known-answer table
| Method | Reference | Expected | Observed (test) |
|---|---|---|---|
| Deflated Sharpe | Bailey and López de Prado (2014), worked example: SR 2.5 annual, T = 1250, N = 100, V = 0.5, γ₃ = −3, γ₄ = 10 | SR₀ = 0.1132, DSR = 0.9004 | SR₀ 0.1132 (±1e-4), DSR 0.9004 (±5e-4); independent Python computation 0.900397 |
| PBO, pure noise | Bailey et al. (2017): no skill → PBO ≈ 0.5 | 0.5 ± 0.12 (mean of 5 seeds) | PASS |
| PBO, dominant configuration | Same: one configuration better in every period → PBO ≈ 0 | < 0.02 over C(16,8) = 12,870 splits | PASS |
| CVaR | Closed-form normal expected shortfall −φ(Φ⁻¹(α))/(1 − α) | −2.0627 (95 %), −2.6652 (99 %) | within 0.02 / 0.03 on 400,000 draws |
| Stationary bootstrap | Politis and Romano (1994); Politis and White (2004) | AR(1) φ = 0.7: resamples keep lag-1 autocorrelation; IID destroys it; white noise gets a short block | stationary mean lag-1 > 0.5, IID \|·\| < 0.05, white-noise block < 3 |
| Normal CDF / quantile | Reference values | Φ(1.959964) = 0.975, Φ⁻¹(0.01) = −2.326348 | within 2e-7 / 1e-8 |
| Purge / embargo | López de Prado (2018) §7.4 | h = e = 5 on train 0–83, validation 84–119, test 120–159 → train end 78, validation end 109, test unchanged | exact |
| WFO consistency | Pardo (2008) | OOS {0.6, 0.4, −0.2, 0.8}, IS 1.0 → positive share 0.75, efficiency 0.4 | exact |
| Parameter stability | Isolated peak versus plateau on a 5×5 grid | plateau PASS; peak FRAGILE with 24 neighbours | exact |
| Cost stress | Linear cost model 10 − 4m − 2k | break-even multiple 2.0 | exact |

## 6. Performance (prompt §11), JVM, median of 5
`FOT_BENCHMARK=1 ./gradlew :core:autonomous:test --tests '*StatisticalValidationTest*'`:

| Measure | Result | Budget |
|---|---|---|
| CSCV, S = 16, 50 configurations × 2,000 observations | 0.056 s | ≤ 3 s |
| Stationary block bootstrap, 2,000 runs × 500 trades | 0.029 s | ≤ 2 s |

## 7. Divergences and decisions
1. **Thresholds are PROVISIONAL** (`fot-stat-policy-0.1-PROVISIONAL`) until the owner decides V5-DEC-06: PBO ≤ 0.2, DSR ≥ 0.95, minimum 30 trades, 3 folds, 16 partitions, positive OOS share ≥ 0.5, WFO efficiency ≥ 0.5, fragility margin 0.25, embargo = 1 × max holding period, break-even cost multiple ≥ 1.5×.
2. **"Default Monte Carlo".** The stationary block bootstrap is reported on every WFO ratio report as `stationaryMonteCarlo`. The existing IID `monteCarlo` field keeps its values and is now documented as the comparison. Replacing the IID values in place would change every existing report, screen and the R01 parity tests; the V4 MONTE_CARLO gate cites `BLOCK_BOOTSTRAP` when supplied.
3. **Cost stress and parameter stability are functions, not yet wired into a run.** Both need re-runs of the strategy (cost multiples; grid neighbours) and a grid definition; the research orchestrator (R04) owns scheduling those runs. The WFO report does not show them yet.
4. **Purge needs a known holding period.** WFO derives it from `PositionManagement.maxBarsInTrade`. Without a time exit, nothing is trimmed and the purge verdict is INCONCLUSIVE ("purge cannot be guaranteed"); existing reports therefore keep their numbers. Each WFO slice is also backtested independently, so trades cannot cross slice boundaries in this engine; purge is still applied as required.
5. **DSR trial count.** Without a registry count, WFO uses variants × ratios of the run and states it. Persisting the registry per hypothesis family is wired when R03/R04 provide family IDs.
6. **None of the R02 verdicts change `WalkForwardVerdict`.** They are evidence; gates cite them; thresholds only tighten through `StatPolicy` once decided.

## 8. Invariants
No verdict is labelled a probability of profit; PBO uses the label "Probability of backtest overfitting" with its definition (`StatPolicy.PBO_DISCLOSURE`). No gate threshold lowered. No execution path, Risk Engine or paper engine change. D13 decisions untouched.

## 9. References
- Bailey, D. H., Borwein, J., López de Prado, M. and Zhu, Q. J. (2017). The Probability of Backtest Overfitting. Journal of Computational Finance 20(4).
- Bailey, D. H. and López de Prado, M. (2014). The Deflated Sharpe Ratio. Journal of Portfolio Management 40(5).
- Politis, D. N. and Romano, J. P. (1994). The Stationary Bootstrap. JASA 89(428).
- Politis, D. N. and White, H. (2004). Automatic Block-Length Selection for the Dependent Bootstrap. Econometric Reviews 23(1); Patton, Politis and White (2009) correction.
- López de Prado, M. (2018). Advances in Financial Machine Learning, §7.4 (purging and embargo).
- Acerbi, C. and Tasche, D. (2002). On the coherence of expected shortfall. Journal of Banking & Finance 26(7).
- Pardo, R. (2008). The Evaluation and Optimization of Trading Strategies, 2nd ed.
