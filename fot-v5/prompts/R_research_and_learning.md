# Track R — Research Validity and Learning Engine Prompts

Issue each prompt as: Global Preamble (`09 §3`) + prompt (re-baselined per `09 §4`) + Evidence Report (`09 §5`).
Baseline: commit `b61b08d`, 2026-12-18. Audit: `02_INTELLIGENCE_AND_RESEARCH_AUDIT.md`. Target design: `07_HISTORICAL_INTELLIGENCE_ARCHITECTURE.md §3–§8`.

Track R extends the existing research system: `SharedExecutionEngine`, `BacktestLabEngine`, `WalkForwardOptimizer`, `HypothesisEngine`, `ExperimentStore`, Run Cards and research memory, the V4 research loop and evolution gates, and `StrategyVersionStore`. No package may add a second execution kernel, experiment store, memory store or promotion path.

---

## R01 — Consolidate Duplicate Research Engines

**Track** R · **Depends on** — · **Owner decisions** — · **Size** M

### 1. Task objective
Leave exactly one Monte Carlo engine, one walk-forward engine, one hypothesis model and one cost model. Every other implementation becomes a deprecated adapter onto the canonical one, proved equivalent by parity tests.

### 2. Product context
Directive §10 ("prevent duplicates", "preserve architecture"). `02 §5`. Statistics added later (R02) must be added once, not four times. Roadmap `08` R01, Wave 0.

### 3. Existing architecture
| Concept | Canonical (keep) | Duplicates (adapt or deprecate) |
|---|---|---|
| Monte Carlo | `MonteCarloEngine.simulate` (`core/autonomous/execution/WalkForwardOptimizer.kt:551`, R-multiple IID bootstrap, runs capped at 2,000, result `MonteCarloResult` `:128`) | `ResearchEvolution.monteCarlo` (`core/p23/v3/ResearchEvolution.kt:187`, trials capped 10..20,000, own `MonteCarloResult` `:17`), called at `:119` |
| Walk-forward | `WalkForwardOptimizer.run` (`WalkForwardOptimizer.kt:221-225`; rolling/anchored `FoldPlan` `:46-56`; no embargo) | `InstitutionalBacktester.runWalkForward` (`core/p23/quant/InstitutionalResearch.kt:479`); terminal `SharedBacktestAdapter.runWalkForward` (`feature/workspace/terminal/SharedBacktestAdapter.kt:135`, uses legacy `SampleSplitter.rolling` `:164` and legacy report types); legacy `core/strategy/walkforward/WalkForward.kt` |
| Hypothesis | `core/autonomous` `Hypothesis` + `HypothesisStatus` (`HypothesisEngine.kt:43-50`) | `core/model` `Hypothesis` (`Trading.kt:124`); `V4Hypothesis` (`core/p23/v4/V4Hypothesis.kt:9`); `HypothesisStatus` in `OrderFlowAnalytics.kt:68` |
| Cost model | `ExecutionCosts` (`core/autonomous/execution/ExecutionModels.kt:19`, used by the shared kernel and paper engine) | `CostModel` (`core/p23/risk/RiskContext.kt:73`); `CostModelV4` (`core/p23/v4/V4Experiment.kt:11`); legacy `CostModel` (`core/strategy/backtest/BacktestEngine.kt:19`) |

Monte Carlo results expose `probabilityOfLoss`: the share of bootstrap runs ending negative.

### 4. Relevant files and modules
The files in the table; their tests `WalkForwardTest.kt` (two files with this name: `core/autonomous` and `core/strategy`), `V3IntelligenceTest.kt`, `InstitutionalStrategyResearchTest.kt`, `CrossEngineParityTest.kt`, `BacktestEngineTest.kt`, `HypothesisHardeningTest.kt`, `V4AgentIntelligenceTest.kt`, `TerminalControllerTest.kt`.

### 5. Current implementation evidence
```
grep -rn --include=*.kt "object MonteCarloEngine\|fun monteCarlo(" core
grep -rn --include=*.kt "fun runWalkForward\|object WalkForwardOptimizer\|object SampleSplitter" core feature
grep -rn --include=*.kt "data class Hypothesis(\|data class V4Hypothesis(\|enum class HypothesisStatus" core
grep -rn --include=*.kt "data class CostModel(\|data class CostModelV4(\|data class ExecutionCosts(" core
grep -rn --include=*.kt "import com.fot.core.strategy.walkforward\|import com.fot.core.strategy.backtest" feature app
```

### 6. Exact scope
1. **Monte Carlo:** `ResearchEvolution.monteCarlo` delegates to `MonteCarloEngine`. The canonical result gains the %-equity view that the v3 result has, so both callers' outputs are covered. The trial cap is one policy value (keep 2,000 as the default; V3's 20,000 upper bound becomes a documented setting that is off by default). `probabilityOfLoss` keeps its value but is renamed in all display text to "Share of resampled runs ending negative (historical resample, not a forecast)".
2. **Walk-forward:** `InstitutionalBacktester.runWalkForward` and `SharedBacktestAdapter.runWalkForward` build `WalkForwardOptimizationRequest`s and map the canonical report back to their current report types. `core/strategy/walkforward` is `@Deprecated` with a `ReplaceWith`. Fold-boundary parity is tested.
3. **Hypothesis:** `core/autonomous` `Hypothesis` is canonical. `core/model` `Hypothesis` and `V4Hypothesis` get mapping functions. `OrderFlowAnalytics.HypothesisStatus` is renamed `FlowHypothesisStatus`: it is a different concept (order-flow pattern state), and the rename removes the name collision.
4. **Cost model:** `ExecutionCosts` is canonical. Each other cost type gets `toExecutionCosts()` and is marked deprecated. All four must give identical fills for the parity fixtures.
5. **Parity tests** for every adapter (same inputs → same numbers within 1e-9 relative, or exact where integral).
6. Re-run `tools/phase2x` guard scans: no guard may need loosening.

### 7. Required behaviour
No user-visible numeric change, except where parity tests expose an existing divergence. Each such case is listed in the evidence report with which result was kept and why, and is resolved only with owner sign-off.

### 8. UI/UX requirements
Text only: the Monte Carlo "probability of loss" wording changes in every screen that shows it (Quant OS backtest lab, V3/V4 panels). No layout change.

### 9. Data and API contracts
Persisted reports that embed the v3 `MonteCarloResult` must still load (migration or a tolerant deserializer, plus a test). Deprecated types keep their serialized form.

### 10. Security requirements
Global invariants; no behaviour of the Risk Engine or paper engine changes (`PaperEntryRiskBoundaryTest`, `HardeningRiskTest` green).

### 11. Performance requirements
Adapters add ≤ 5% run time to the existing walk-forward and Monte Carlo test suites (compare `./gradlew :core:autonomous:test` and `:core:p23:test` task durations before and after on the same machine; report both).

### 12. Dependencies
None.

### 13. Edge cases
Empty trade list; one trade; NaN or infinite R-multiples (already filtered: keep that); folds smaller than warm-up; anchored vs rolling; costs with zero tick size; hypothesis records serialized under the old types; seed equality across adapters.

### 14. Failure behaviour
If parity cannot be reached for a case, stop and report the case. Never "fix" the parity test to pass.

### 15. Testing requirements
Parity tests per adapter (named `*ParityTest`); deserialization tests for old payloads; all listed existing suites green.

### 16. Visual verification requirements
G01 baselines: text diff only on screens showing the Monte Carlo loss figure; review and approve.

### 17. Acceptance criteria
1. One `MonteCarloEngine`; `ResearchEvolution.monteCarlo` delegates (test plus grep).
2. Three walk-forward callers delegate to `WalkForwardOptimizer`; legacy module deprecated (tests plus grep).
3. One canonical `Hypothesis`; mapping tests pass; no two enums named `HypothesisStatus`.
4. One canonical cost model; parity tests for all four.
5. No screen shows the phrase "probability of loss" (Robolectric text search).
6. All existing tests and guard scans green with no test weakened.

### 18. Explicit exclusions
No new statistics (R02), no embargo yet (R02), no regime changes (R05), no dataset wiring (H02), no UI redesign.

### 19. Documentation updates
`02 §5` statuses; `fot-p2.2` and `fot-v4` limitation notes that mention two MC engines; delivery record.

### 20. Final evidence report
Per `09 §5`, with the parity table (adapter, cases, max deviation).

---

## R02 — Statistical Validation Suite

**Track** R · **Depends on** R01 · **Owner decisions** V5-DEC-06 (thresholds) · **Size** L

### 1. Task objective
Add the statistics that separate a real edge from an overfit one: purged and embargoed splits, CSCV/PBO, deflated Sharpe with a trial registry, stationary block bootstrap, cost and slippage stress, tail metrics, walk-forward consistency and parameter stability. Each statistic returns a deterministic verdict, including INCONCLUSIVE.

### 2. Product context
Directive §1 step 8 (overfitting and leakage), §2 metrics (tail risk, slippage and fee sensitivity, OOS stability, WFO consistency). `02 §3` and `§6.1` (MISSING and PARTIAL rows). `07 §5`. Roadmap `08` R02.

### 3. Existing architecture
- `MetricsSnapshot` (`core/autonomous/execution/Metrics.kt:79-111`), with the annualisation limitation recorded at `:117`.
- `WalkForwardOptimizer` folds (`:46-56`, contiguous, no embargo), training-only sensitivity (`:219`), `overfitWarning` (`:544`).
- Canonical `MonteCarloEngine` after R01 (`:551`, IID).
- `SensitivityPoint` (`ResearchEvolution.kt:30`).
- V4 gates `SENSITIVITY`, `MONTE_CARLO`, `WALK_FORWARD`, `OUT_OF_SAMPLE` (`V4Evolution.kt:35-48`).

### 4. Relevant files and modules
**NEW** `core/autonomous/src/main/kotlin/com/fot/core/autonomous/stats/` (`PurgedSplits.kt`, `Cscv.kt`, `DeflatedSharpe.kt`, `TrialRegistry.kt`, `BlockBootstrap.kt`, `CostStress.kt`, `TailMetrics.kt`, `WfoConsistency.kt`, `ParameterStability.kt`, `StatPolicy.kt`); `Metrics.kt`; `WalkForwardOptimizer.kt`; `V4Evolution.kt` (gate evidence only).

### 5. Current implementation evidence
```
grep -rni --include=*.kt "cvar\|expectedShortfall\|deflated\|pbo\|cscv\|embargo\|purge\|blockBootstrap" core      # expect no match
sed -n 79,119p core/autonomous/src/main/kotlin/com/fot/core/autonomous/execution/Metrics.kt
sed -n 46,56p core/autonomous/src/main/kotlin/com/fot/core/autonomous/execution/WalkForwardOptimizer.kt
```

### 6. Exact scope
Implement as pure, seeded, deterministic Kotlin (no new library). Each item below has known-answer tests.
1. **Purged and embargoed splits**: purge training samples whose trade horizon overlaps the test window; embargo = max holding period in bars (policy). `WalkForwardOptimizer` applies them to every fold; folds made too small become INCONCLUSIVE.
2. **CSCV / PBO** (Bailey, Borwein, López de Prado, Zhu 2017): S partitions (default 16) over the configuration × time performance matrix; PBO and the logit distribution. INCONCLUSIVE when there are fewer than 2 configurations or fewer than S·2 observations.
3. **Deflated Sharpe Ratio** (Bailey and López de Prado 2014), using trial count, skew, kurtosis and sample length. Shown beside raw Sharpe, never instead of it.
4. **Trial registry**: append-only count of configurations tried per hypothesis family (family = strategy family + hypothesis ID), persisted with schema version. Feeds DSR and the T2 multiple-testing adjustment.
5. **Stationary block bootstrap** (Politis and Romano 1994), mean block length from data (Politis–White automatic selection), as the default Monte Carlo. IID stays as a labelled comparison.
6. **Cost and slippage stress**: costs × {0.5, 1, 1.5, 2, 3}, slippage + {0, 1, 2, 4} ticks; reports the break-even cost multiple.
7. **Tail metrics** added to `MetricsSnapshot`: CVaR 95 and 99 (per trade and per period), skew, excess kurtosis, worst-5 trades, Ulcer index, plus trade frequency per period (closes the `§6.1` PARTIAL row).
8. **Walk-forward consistency**: share of positive OOS folds, walk-forward efficiency (OOS ÷ IS annualised return), fold dispersion.
9. **Parameter-stability surface**: neighbourhood performance at ±1 and ±2 grid steps; FRAGILE if the chosen point beats its neighbourhood median by more than a policy margin.
10. **`StatPolicy`**: versioned thresholds (PBO ≤ 0.2, DSR ≥ 0.95, minimum trades, minimum folds, embargo rule, fragility margin) marked PROVISIONAL until V5-DEC-06. The policy version is recorded in every verdict.
11. Gate evidence: V4 gates `WALK_FORWARD`, `OUT_OF_SAMPLE`, `SENSITIVITY`, `MONTE_CARLO` cite R02 verdicts. Gate logic changes only by adding evidence references. Thresholds come from `StatPolicy`; no gate becomes easier to pass.

### 7. Required behaviour
- Every statistic returns `StatVerdict(PASS | FAIL | INCONCLUSIVE, value, policyVersion, sampleSize, reason)`.
- Insufficient sample → INCONCLUSIVE, never PASS.
- The same seed and inputs → identical outputs (test).

### 8. UI/UX requirements
N/A in this package beyond exposing verdicts in existing report text (W02 builds the visuals). Existing report screens show new metrics as rows with D04 formatting if merged.

### 9. Data and API contracts
`MetricsSnapshot` gains nullable fields (null = not computed, never 0). `WalkForwardOptimizationReport` gains `consistency`, `purgeEmbargo` and `pbo` sections. `TrialRegistry` file has `schemaVersion = 1`. Old reports still deserialize (test).

### 10. Security requirements
Global invariant 5: no verdict or statistic is labelled a probability of profit. PBO is labelled "Probability of backtest overfitting" with its definition in the disclosure.

### 11. Performance requirements
CSCV with S = 16 on a 50-configuration × 2,000-observation matrix ≤ 3 s on JVM; block bootstrap 2,000 runs × 500 trades ≤ 2 s on JVM; reported as JVM (median of 5).

### 12. Dependencies
R01. No new libraries (implement from the cited papers; cite equations in KDoc).

### 13. Edge cases
Zero-variance returns (Sharpe undefined → INCONCLUSIVE); all trades positive; a single configuration; trades overlapping fold boundaries; holding period longer than the test window; heavy tails (kurtosis > 20); fewer folds than policy minimum; NaN inputs.

### 14. Failure behaviour
Any numeric failure (NaN, overflow) → INCONCLUSIVE with reason; never PASS, never a fabricated value. Trial registry write failure → the run is marked "trial count unverified" and DSR is INCONCLUSIVE.

### 15. Testing requirements
Known-answer tests: DSR against the worked example in Bailey and López de Prado (2014); PBO on a constructed matrix where the answer is known (pure noise → PBO ≈ 0.5 within tolerance over seeds; a dominant configuration → PBO ≈ 0); CVaR against closed-form normal; block bootstrap preserving lag-1 autocorrelation on an AR(1) series (statistical test with fixed seed); purge/embargo index tests; determinism tests; existing `WalkForwardTest`, `SharedKernelTest` and `V4AgentIntelligenceTest` green.

### 16. Visual verification requirements
Text-only changes on existing report screens; G01 diff review.

### 17. Acceptance criteria
1. All nine methods implemented with known-answer tests passing.
2. Every verdict carries `policyVersion` and `sampleSize`; insufficient samples return INCONCLUSIVE (tests).
3. WFO folds apply purge and embargo (index tests).
4. `MetricsSnapshot` tail fields present and null when not computable (tests).
5. V4 gates cite R02 verdicts; no gate threshold lowered (diff review plus tests).
6. JVM performance figures reported against §11.
7. Existing tests and guard scans green.

### 18. Explicit exclusions
No knowledge ledger (R03), no orchestrator (R04), no UI charts (W02), no threshold decision (V5-DEC-06 is the owner's).

### 19. Documentation updates
`02 §3`, `§6.1` statuses; `07 §5` if parameters changed; a methods note citing the papers; delivery record.

### 20. Final evidence report
Per `09 §5`, with the known-answer test table (method, reference, expected, observed).

---

## R03 — Knowledge Ledger (Seven Tiers)

**Track** R · **Depends on** R01 · **Owner decisions** D13-18 (retention) · **Size** M

### 1. Task objective
Turn research memory into a tiered knowledge ledger. Every claim carries one of the directive's seven tiers, the evidence that put it there, and an append-only history of transitions and invalidations.

### 2. Product context
Directive §1 ("distinguish clearly between" the seven kinds of knowledge). `02 §4` (tiers partly present across two vocabularies). `07 §3`. Roadmap `08` R03.

### 3. Existing architecture
- `ResearchMemoryStore` (`core/p23/agent/RunCards.kt:169`), `ResearchMemoryFile(entries, runCards)` (`:160`, **no schema version**), `ResearchMemoryEntry` (`:129`, has `evidenceRefs`, `datasetFingerprint`, `runCardReferences`), `ResearchMemoryCategory` (8 values, `:103-112`), `MemoryQuery` (`:115`).
- VERIFIED_FINDING requires evidence and a stored, hash-verified, completed Run Card (fail-closed, `:166` KDoc and checks at `:251-254`).
- `ExperimentStore` (`core/autonomous/research/ExperimentStore.kt`, append-only, SHA-256).
- `StrategyVersionStore` promotion (`StrategyVersionStore.kt:307`).

### 4. Relevant files and modules
`core/p23/agent/RunCards.kt`, **NEW** `core/p23/agent/knowledge/` (`KnowledgeTier.kt`, `KnowledgeLedger.kt`, `TierTransition.kt`), `ExperimentStore.kt` (read), `StrategyVersionStore.kt` (read; mirrored events), tests `AiLearningTest.kt`, `V3IntelligenceTest.kt`, `V4AgentIntelligenceTest.kt`.

### 5. Current implementation evidence
```
sed -n 103,112p core/p23/src/main/kotlin/com/fot/core/p23/agent/RunCards.kt         # 8 categories
sed -n 158,163p core/p23/src/main/kotlin/com/fot/core/p23/agent/RunCards.kt         # ResearchMemoryFile, no schemaVersion
grep -rn --include=*.kt "KnowledgeTier\|KnowledgeLedger" core                       # no match
```

### 6. Exact scope
1. `KnowledgeTier { T1_HISTORICAL_OBSERVATION, T2_STATISTICAL_DISCOVERY, T3_RESEARCH_HYPOTHESIS, T4_BACKTEST_RESULT, T5_OOS_VALIDATED, T6_PRODUCTION_APPROVED, T7_LIVE_OBSERVATION }`, each with display name and the entry-evidence rule from `07 §3.1`.
2. Extend `ResearchMemoryEntry` (not a new store) with `tier`, `datasetIds`, `licenceCap`, `transitions[]` and `invalidations[]`. Add `schemaVersion` to `ResearchMemoryFile` (v1 = today's file without the field; v2 = ledger).
3. `KnowledgeLedger` API: `record(claim, tier, evidence)`, `propose(claimId, toTier, evidence)`, `invalidate(claimId, reason, evidence)`, `attachObservation(claimId, observation)` (T7), `query(...)` (extends `MemoryQuery` with tier filters).
4. **Transition rules** (`07 §3.2`) enforced in code:
   - one tier at a time, citing evidence IDs;
   - the ledger cannot write T6; T6 only mirrors a `StrategyVersionStore` promotion event;
   - T7 never upgrades a claim;
   - invalidation is append-only;
   - synthetic datasets or licence UNKNOWN cap the claim at T4.
5. **Migration v1 → v2** per the `07 §3.2` rule 6 mapping (all 8 categories). `VERIFIED_FINDING` and `REGIME_SPECIFIC_FINDING` become T5 only if their Run Card cites a non-synthetic dataset; otherwise T4 with a migration note. The migration logs counts before and after; the counts must match.
6. Experiment ↔ Run Card relationship: a Run Card references experiment IDs; a ledger entry references both. This is documented and enforced by `IntegrityGuardian.verifyResearchEvidence` (extend it rather than adding a verifier).

### 7. Required behaviour
- A claim cannot move from T3 to T5 in one step (test).
- A synthetic-only claim proposed for T5 is rejected with `TIER_CAP_SYNTHETIC` (test).
- No code path other than the promotion mirror writes T6 (test plus grep).
- After migration, every old entry is present with a tier; counts match.

### 8. UI/UX requirements
N/A here (W01 and W04 render the ledger). Existing memory panels show the tier label next to the category (text only).

### 9. Data and API contracts
`ResearchMemoryFile.schemaVersion` with migration v1 → v2 and a test that loads a committed v1 fixture. `TierTransition(fromTier, toTier, evidenceIds, actor, atMs, policyVersion)`. `Invalidation(reason, evidenceIds, atMs)`.

### 10. Security requirements
Global invariant 4: the ledger has no API to approve or promote. Tamper evidence: each transition is hashed into the entry, reusing the `ExperimentStore` SHA-256 pattern, and `IntegrityGuardian` verifies the chain.

### 11. Performance requirements
Migration of 10,000 entries ≤ 2 s on JVM; tier queries over 10,000 entries ≤ 50 ms on JVM (benchmark, reported as JVM).

### 12. Dependencies
R01. Retention (D13-18) stays UNDECIDED: keep everything, which is today's behaviour.

### 13. Edge cases
Entries without evidence refs (stay at their tier; a migration note); entries citing missing Run Cards; duplicate IDs; a claim invalidated then re-proposed (new transition, history kept); clock skew in `recordedAtMs`; process death mid-migration (atomic: old file kept until new file verified).

### 14. Failure behaviour
A rejected transition returns a typed error and leaves the claim unchanged. A migration failure keeps v1 untouched and reports, never a partial v2. Integrity chain failure marks the store "integrity failed" and blocks new transitions until a human reviews.

### 15. Testing requirements
Transition rule tests (one per rule), migration tests (count parity, each category mapping), integrity chain tests, existing memory tests green.

### 16. Visual verification requirements
Text-only diffs where tier labels appear; G01 review.

### 17. Acceptance criteria
1. Seven tiers defined with entry rules (tests).
2. All five transition rules enforced (tests).
3. Migration count parity on the fixture and on a generated 10,000-entry store.
4. No T6 write path outside the promotion mirror (test plus grep).
5. Integrity chain verified by `IntegrityGuardian` (test).
6. Existing tests and guard scans green.

### 18. Explicit exclusions
No orchestrator (R04), no applicability service (R06), no ledger UI (W01 and W04), no retention policy.

### 19. Documentation updates
`02 §4` statuses; `07 §3` if rules were refined; delivery record.

### 20. Final evidence report
Per `09 §5`, with migration counts per category.

---

## R04 — Research Protocol Orchestrator and Research Dossier

**Track** R · **Depends on** R02, R03, H02 · **Owner decisions** — · **Size** L

### 1. Task objective
Run the directive's 15-step backtest-as-learning loop as one auditable, resumable run over a selected dataset, producing a Research Dossier with every artefact, verdict and stop reason.

### 2. Product context
Directive §1 (15-step loop). `02 §3` mapping. `07 §4`. Roadmap `08` R04.

### 3. Existing architecture
- The bounded V4 research loop (`core/p23/v4/V4ResearchLoop.kt`: `maxCycles` 3, `maxExperiments` 2, `maxRuntimeMs` 15 s, and other caps at `:17-28`).
- `V4Hypothesis` and `HypothesisEngine` (frozen criteria `frozenBeforeValidation`, `HypothesisEngine.kt:69`).
- `SharedExecutionEngine`.
- Failure and success intelligence (`FailureIntelligence.kt`, 14 `FailureType`s at `:14-28`).
- `ExperimentStore`; Run Cards; markdown exporters (`BacktestLabExporter`, `BacktestLab.kt:324`).
- The R02 statistics, R03 ledger and H02 `DatasetSource`.

### 4. Relevant files and modules
`core/p23/v4/V4ResearchLoop.kt` (extend), **NEW** `core/p23/v4/protocol/` (`ResearchProtocol.kt`, `ResearchDossier.kt`, `DossierExporter.kt`), `HypothesisEngine.kt`, `FailureIntelligence.kt`, `ExperimentStore.kt`, `RunCards.kt`, the R02 stats package, the R03 ledger.

### 5. Current implementation evidence
```
sed -n 14,30p core/p23/src/main/kotlin/com/fot/core/p23/v4/V4ResearchLoop.kt
grep -n "frozenBeforeValidation" core/autonomous/src/main/kotlin/com/fot/core/autonomous/research/HypothesisEngine.kt
grep -rn --include=*.kt "ResearchDossier\|ResearchProtocol" core      # no match
```

### 6. Exact scope
1. `ResearchProtocol.run(spec)` executes steps 1–15 exactly as in `07 §4` (component, artefact and stop condition per step). It extends `V4ResearchLoop`, whose budget caps apply as the outer limit.
2. Each step writes a `ProtocolStepRecord(step, status ∈ {DONE, STOPPED, SKIPPED_WITH_REASON, INCONCLUSIVE}, artefactIds, hashes, reason)`.
3. Steps are **resumable**: process death resumes from the last committed step (records are persisted through `ExperimentStore`).
4. Step 8 (leakage and overfitting) aborts the run on detected look-ahead and records it. Step 14 proposes a ledger transition (at most T5) and never writes T6. Step 15 creates a V4 Evolution **draft** candidate only.
5. `ResearchDossier`: machine-readable (JSON, schema v1) and human-readable (Markdown through the existing export path), with a summary, every verdict with `policyVersion`, every stop or downgrade reason, dataset provenance and licence cap.
6. Entry points: the existing Quant OS research action and the Master Trader tool registry (read-only tool to start a protocol run within existing tool bounds).

### 7. Required behaviour
- Running the protocol on an imported dataset produces a dossier with 15 step records.
- A dataset lacking a required capability stops at step 2 with a capability-mismatch reason.
- Re-running with the same spec, seed and dataset reproduces identical hashes.

### 8. UI/UX requirements
N/A beyond a progress line in the existing research surface (W02 and W04 render dossiers).

### 9. Data and API contracts
`ResearchProtocolSpec` (hypothesis ID, `DatasetSource`, split plan, strategy version, cost model, seeds, policy version), `ResearchDossier` JSON schema v1 with a committed example and a schema test.

### 10. Security requirements
Global invariants 2, 4 and 5. The tool-registry entry stays within the existing bounded-input rules (`BoundedToolInputTest`, `ToolRegistryCallerSecurityTest`).

### 11. Performance requirements
A protocol run on 50,000 bars with a 20-configuration grid completes within the V4 runtime cap configured for the run, and the evidence report records the actual duration (JVM). The step records add ≤ 10% overhead over the same engines called directly (measured).

### 12. Dependencies
R02, R03, H02.

### 13. Edge cases
Hypothesis not frozen (stop at step 1); zero trades; all folds INCONCLUSIVE; ledger contradiction found at step 13; budget exhausted mid-run; resume after process death; dataset quarantined between steps.

### 14. Failure behaviour
Every stop is recorded with reason and the dossier still renders (partial dossier clearly marked INCOMPLETE). A persistence failure at step 12 aborts without proposing any tier change.

### 15. Testing requirements
End-to-end protocol test on a committed synthetic dataset (expect tier cap T4); capability-mismatch test; look-ahead abort test; resume test; reproducibility test; dossier schema test; existing V4 loop tests green.

### 16. Visual verification requirements
Progress-line text only; G01 review.

### 17. Acceptance criteria
1. A 15-step dossier is produced on the synthetic fixture with tier capped at T4 (test).
2. Look-ahead aborts at step 8 (test).
3. Resume after simulated process death completes with identical hashes (test).
4. No code path writes T6 or promotes (test plus grep).
5. Dossier JSON validates against schema v1; Markdown export renders.
6. Existing tests and guard scans green.

### 18. Explicit exclusions
No dossier UI (W02 and W04), no applicability service (R06), no degradation monitor (R07).

### 19. Documentation updates
`02 §3` (all 15 rows to PRESENT or PARTIAL with evidence); `07 §4`; delivery record.

### 20. Final evidence report
Per `09 §5`, with an example dossier (Markdown) from the synthetic fixture.

---

## R05 — Regime Engine Consolidation

**Track** R · **Depends on** R01, H02 · **Owner decisions** — · **Size** M

### 1. Task objective
Provide one versioned regime classifier interface with both existing vocabularies mapped, a transition matrix, transition-conditioned evaluation and minimum-sample rules, so "performance by regime" means the same thing everywhere.

### 2. Product context
Directive §1 (market regimes), §2 (performance by regime, regime changes). `02 §5` (two classifiers). Roadmap `08` R05.

### 3. Existing architecture
- `RegimeClassifier` (`core/autonomous/execution/Metrics.kt:263`): causal ADX(14), EMA(20) and EMA(50), labels `TRENDING_UP`, `TRENDING_DOWN`, `RANGE`, `TRANSITION`, `UNKNOWN`; `classifySeries` `:272`.
- `RegimeCategoryV4` (9 values: adds `HIGH_VOLATILITY`, `LOW_VOLATILITY`, `BREAKOUT`, `BREAKDOWN`; `core/p23/v4/V4Regime.kt:12-14`), `RegimeIntelligenceV4.assess` / `assessCandles` (`:46-69`).
- `MarketSeries.regimeByIndex` (`BacktestLab.kt:23`).

### 4. Relevant files and modules
`Metrics.kt`, `V4Regime.kt`, **NEW** `core/autonomous/regime/` (`RegimeModel.kt`, `RegimeTransitions.kt`), `BacktestLab.kt`, `MarketObserver.kt` (consumer), tests `V4AgentIntelligenceTest.kt`, `MarketObserverTest.kt`, `ExecutionBacktestTest.kt`.

### 5. Current implementation evidence
```
grep -n "object RegimeClassifier" -A 8 core/autonomous/src/main/kotlin/com/fot/core/autonomous/execution/Metrics.kt
sed -n 12,14p core/p23/src/main/kotlin/com/fot/core/p23/v4/V4Regime.kt
grep -rn --include=*.kt "RegimeClassifier\.\|RegimeIntelligenceV4\." core feature | grep -v /test/ | wc -l
```

### 6. Exact scope
1. `RegimeModel` interface: `id`, `version`, `vocabulary`, `classify(pointInTimeSeries, index)`. Both existing classifiers implement it unchanged (their outputs are identical before and after, by parity test).
2. `RegimeLabel` canonical vocabulary = `RegimeCategoryV4`'s nine values. The ADX/EMA labels map into it (`TRANSITION` → `TRANSITION`, etc.); the mapping is a documented table.
3. **Transition matrix** per dataset and model version: counts and empirical frequencies. Shown as historical frequencies, not forecasts.
4. **Transition-conditioned evaluation**: metrics for trades entered within N bars after a regime change versus in a stable regime.
5. **Minimum-sample rule** (policy, from R02 `StatPolicy`): regime buckets under the minimum show INSUFFICIENT SAMPLE, never a metric.
6. Every regime-tagged artefact records `modelId@version`.

### 7. Required behaviour
Regime tables in backtests and the observer use the same vocabulary and show the model version. Under-sampled buckets show "Insufficient sample (n = 4, minimum 30)".

### 8. UI/UX requirements
Text only in existing tables (W02 visualises). D04 label mapping for regime names.

### 9. Data and API contracts
`regimeByIndex` keeps `List<String>` for compatibility and adds `regimeModel: String?`. The transition matrix type is serializable for the dossier.

### 10. Security requirements
Global invariants; classifiers stay causal (a point-in-time test for each model).

### 11. Performance requirements
Classifying 1,000,000 bars ≤ 3 s on JVM per model (benchmark, reported as JVM).

### 12. Dependencies
R01, H02.

### 13. Edge cases
Warm-up bars (UNKNOWN); flat series; gaps; regimes that never occur; a single-regime dataset; label flapping (the hysteresis setting is documented, not changed).

### 14. Failure behaviour
Indicator failure → UNKNOWN for affected bars, counted and reported. Never a guessed label.

### 15. Testing requirements
Parity tests for both models; causality tests; transition-matrix tests on constructed series; minimum-sample tests; existing tests green.

### 16. Visual verification requirements
Text diffs in regime tables; G01 review.

### 17. Acceptance criteria
1. One `RegimeModel` interface implemented by both classifiers, outputs unchanged (parity).
2. Vocabulary mapping table documented and tested.
3. Transition matrix and transition-conditioned metrics available (tests).
4. Under-sampled buckets never show a metric (test).
5. Existing tests and guard scans green.

### 18. Explicit exclusions
No new regime algorithm (for example HMM). That would be a separate proposal with its own validation.

### 19. Documentation updates
`02 §5`; `07 §4` step 7; delivery record.

### 20. Final evidence report
Per `09 §5`, with the mapping table.

---

## R06 — Knowledge Applicability Interface (Historical ↔ Live)

**Track** R · **Depends on** R03, R05 · **Owner decisions** — · **Size** M

### 1. Task objective
Let live intelligence ask "which validated historical knowledge applies to the current market context, and how far outside its evidence is it?" and record live observations against claims, without ever upgrading a claim automatically.

### 2. Product context
Directive §1 ("historical research creates and validates knowledge; live intelligence evaluates whether that knowledge applies now", "through defined interfaces"). `02 §7` (no interface today). `07 §6`. Roadmap `08` R06.

### 3. Existing architecture
- `MarketObserver` (`core/autonomous/observer/MarketObserver.kt`), `MasterTraderOrchestrator` (`core/p23/agent/MasterTrader.kt:137`), the V4 coordinator (`core/p23/v4/V4IntelligenceCoordinator.kt`).
- The R03 ledger and the R05 regime model.
- `DataQualityState`, `DataFeedMode` (`MarketDataContracts.kt:14`, `:32`).

### 4. Relevant files and modules
**NEW** `core/p23/agent/knowledge/Applicability.kt`; `MasterTrader.kt` (evidence citation only); `V4IntelligenceCoordinator.kt` (optional consumer); `ToolRegistry.kt` (read-only tool).

### 5. Current implementation evidence
```
grep -rn --include=*.kt "Applicab\|MarketContextFingerprint\|outOfDistribution" core      # no match
grep -n "class MasterTraderOrchestrator\|evidence" core/p23/src/main/kotlin/com/fot/core/p23/agent/MasterTrader.kt | head
```

### 6. Exact scope
1. `MarketContextFingerprint`, `ApplicableKnowledge` and `KnowledgeApplicabilityService` as sketched in `07 §6`, with names aligned to the code's conventions.
2. Similarity: a documented, deterministic metric over the fingerprint fields (regime equality, volatility-percentile distance, session match, instrument and timeframe match). Range 0–1, labelled "context similarity", never a probability.
3. Out-of-distribution flag: the context lies outside the claim's evidence range (regime unseen in evidence, volatility percentile outside the evidence interval, different instrument class).
4. `recordObservation` appends T7 evidence only. Contradiction counts are tracked; crossing the policy threshold flags the claim `REVALIDATION_SUGGESTED` (consumed by R07). It never edits tier.
5. Master Trader may cite applicable knowledge in its rationale. A test asserts the Risk Engine verdict is identical with and without applicable knowledge present.
6. Works with `feedMode = HISTORICAL` (replay) today; with STREAMING later, without code changes on the knowledge side.

### 7. Required behaviour
In replay, querying the service at each bar returns T4–T6 claims ranked by similarity with OOD flags. Recorded observations appear on the claim as supporting or contradicting evidence.

### 8. UI/UX requirements
N/A here (W05 shows applicable knowledge in the decision card). Text in rationale uses "context similarity", never "probability" or "confidence of profit".

### 9. Data and API contracts
`LiveObservation(claimId, contextFingerprint, outcome ∈ {SUPPORTS, CONTRADICTS, NEUTRAL}, evidenceRef, atMs)` appended into the ledger (R03 v2 schema field `observations[]`, or a v3 bump if R03 did not include it).

### 10. Security requirements
Global invariants 2, 4 and 5; read-only toward tiers.

### 11. Performance requirements
`applicable(context, limit = 10)` over 10,000 claims ≤ 20 ms on JVM (benchmark, reported as JVM).

### 12. Dependencies
R03, R05.

### 13. Edge cases
No applicable claims; all claims OOD; claim invalidated while cited; data quality DEGRADED (similarity computed but flagged); synthetic feed (results labelled synthetic context); duplicate observations.

### 14. Failure behaviour
Service failure → the observer proceeds with "knowledge unavailable"; the Risk Engine is unaffected.

### 15. Testing requirements
Similarity determinism; OOD tests; "observation never upgrades" test; Risk-verdict invariance test; replay integration test.

### 16. Visual verification requirements
N/A (no UI); G01 zero diffs.

### 17. Acceptance criteria
1. Service returns ranked T4–T6 claims with OOD flags in replay (test).
2. Observations never change tier (test).
3. Risk verdict identical with and without knowledge (test).
4. No UI or log string presents similarity as probability (grep test on resources and code strings).
5. Existing tests and guard scans green.

### 18. Explicit exclusions
No degradation monitor (R07), no UI (W05), no live data connection.

### 19. Documentation updates
`02 §7`; `07 §6`; delivery record.

### 20. Final evidence report
Per `09 §5`.

---

## R07 — Adaptive Strategy Intelligence and Optimizer Governance

**Track** R · **Depends on** R02, R04, R06 · **Owner decisions** V5-DEC-07 (optimizer allowlist governance) · **Size** L

### 1. Task objective
Detect when a strategy degrades or meets an unfamiliar regime, turn that into a recommended draft candidate that must pass the full research protocol, all 12 gates and human approval, and put optimizer parameters and rollback under explicit governance. No optimization process may silently modify a production strategy.

### 2. Product context
Directive §2 (detect degradation, regime change, parameter stability, recommend and test modifications, roll back; "No optimization process should silently modify a production strategy"). `02 §6`. `07 §7`. Roadmap `08` R07.

### 3. Existing architecture
- `StrategyVersionStore` (`core/autonomous/evolution/StrategyVersionStore.kt:118`): `promoteApprovedVersion(versionId, explicitConfirmation)` (`:307`, checks `PROMOTE_CONFIRMATION` `:311`, `:503`); `rollbackTo(strategyId, targetVersionId, reason)` (`:363`, **no confirmation argument, no production caller**).
- The only promotion caller passes the constant from code (`feature/autonomous/AutonomousController.kt:583`).
- V4 bounded optimizer with `allowedKeys = setOf("valueAreaPct")` (`core/p23/v4/V4Evolution.kt:437`).
- 12 gates (`V4Evolution.kt:35-48`).
- `ContinuousLearningPipeline` (`core/autonomous/evolution/ContinuousLearningPipeline.kt`).
- Paper engine (`core/autonomous/paper/PaperTradingEngine.kt`).

### 4. Relevant files and modules
`StrategyVersionStore.kt`, `AutonomousController.kt`, `V4Evolution.kt`, `ContinuousLearningPipeline.kt`, `PaperTradingEngine.kt` (read), **NEW** `core/autonomous/evolution/DegradationMonitor.kt`, **NEW** `core/autonomous/evolution/HumanConfirmation.kt`, **NEW** policy file `core/p23/src/main/resources/policy/optimizer_allowlist.json`, D03 `FotConfirmationDialog` (if merged).

### 5. Current implementation evidence
```
grep -n "fun promoteApprovedVersion\|fun rollbackTo\|PROMOTE_CONFIRMATION =" core/autonomous/src/main/kotlin/com/fot/core/autonomous/evolution/StrategyVersionStore.kt
grep -rn --include=*.kt "\.rollbackTo(\|\.promoteApprovedVersion(" core feature app | grep -v /test/     # one promote caller, no rollback caller
grep -n "allowedKeys" core/p23/src/main/kotlin/com/fot/core/p23/v4/V4Evolution.kt
grep -rni --include=*.kt "cusum\|degradation" core/autonomous/src/main/kotlin | head
```

### 6. Exact scope
1. **Degradation monitor**: CUSUM on paper-forward R-multiples against the strategy version's OOS baseline distribution (stored with the version by R04). Threshold from the baseline (policy). It emits `DEGRADATION_SUSPECTED` with evidence; it never disables, edits or rolls back anything.
2. **Regime-shift flag**: when the current regime (R05) has fewer OOS trades than the policy minimum for this strategy, flag `REGIME_UNFAMILIAR`.
3. **Parameter stability**: store the R02 stability surface with each version; FRAGILE versions are flagged in promotion review (an evidence item on gate `SENSITIVITY`).
4. **Recommendation pipeline**: a flag creates a V4 Evolution draft candidate, which goes through the R04 protocol, then the 12 gates, then a human decision. Every step is recorded in the ledger. Nothing auto-advances past a gate.
5. **Human confirmation token**: `HumanConfirmation` can only be created by the confirmation dialog component (constructor internal to the designsystem/UI layer, with typed phrase entry or a two-step confirm per V5-DEC-07 default). `promoteApprovedVersion` and `rollbackTo` both require it. The `PROMOTE_CONFIRMATION` string path is deprecated and kept only for tests until removed.
6. **Rollback UI entry** in the existing Strategy Lab version list: target selection, reason (required) and confirmation dialog. It uses existing components or D03's if merged.
7. **Optimizer governance**: `allowedKeys` and bounds move into a versioned policy file (parameter, min, max, step, rationale, approvedBy, approvedAt). The optimizer refuses keys not in the policy. Changing the policy file requires owner approval (V5-DEC-07; default: only `valueAreaPct`, as today).
8. **Tests asserting no silent modification**: no code path in `core/autonomous/evolution`, `core/p23/v4` or the R07 monitor can call promote or rollback without a `HumanConfirmation` (compile-time through the constructor visibility, plus a reflection or grep test).

### 7. Required behaviour
- A paper-forward losing streak beyond the CUSUM threshold shows a "Degradation suspected" notice with evidence and a "Start review" action that creates a draft candidate. The active version is unchanged.
- Promotion and rollback are impossible without the dialog (test).
- An optimizer request for a key outside the policy fails with `PARAMETER_NOT_ALLOWED`.

### 8. UI/UX requirements
Degradation and regime flags appear in the existing strategy surfaces as `FotDecisionCard` notices (D03) if merged, otherwise existing card components. The confirmation dialog follows `06 §5.2` (destructive styling for rollback; explicit consequence text; no default focus on confirm).

### 9. Data and API contracts
Version records gain `oosBaseline` and `stabilitySurface` (nullable; schema bump plus migration). The policy file has `schemaVersion = 1`. `HumanConfirmation(actorLabel, phraseTyped, atMs, purpose ∈ {PROMOTE, ROLLBACK})` is recorded in the version history.

### 10. Security requirements
Global invariants 2 and 4. `HumanConfirmation` cannot be deserialized from external input (no `@Serializable` constructor path from tools or AI). AI and tool-registry paths cannot obtain one (test against `ToolRegistry`).

### 11. Performance requirements
The monitor update per paper trade is O(1) and ≤ 1 ms on JVM (benchmark, reported as JVM).

### 12. Dependencies
R02, R04, R06. D03 optional for the dialog.

### 13. Edge cases
No OOS baseline (monitor INACTIVE with reason); fewer than the minimum paper trades; strategy archived; rollback target is the active version; rollback target invalidated in the ledger (warn, still allowed with confirmation); concurrent promote and rollback; process death during confirmation.

### 14. Failure behaviour
Monitor failure → INACTIVE with reason, never a silent pass. Promotion or rollback errors leave the active version unchanged and are recorded.

### 15. Testing requirements
CUSUM known-answer tests; "monitor never mutates versions" test; confirmation-token tests (no token → error; token from a non-UI path impossible); policy enforcement tests; rollback UI Robolectric test; existing `StrategyLifecycleTest`, `V4AgentIntelligenceTest` and `PaperTradingTest` green.

### 16. Visual verification requirements
Baselines: degradation notice, rollback dialog, promotion dialog. Compact and Expanded; font 1.0 and 2.0.

### 17. Acceptance criteria
1. The degradation monitor emits flags and never mutates a version (tests).
2. `promoteApprovedVersion` and `rollbackTo` require `HumanConfirmation` (tests); no production code passes a code-supplied phrase (grep).
3. Rollback is reachable from the UI with confirmation (Robolectric).
4. The optimizer refuses keys outside the versioned policy (test).
5. No R07 path can promote or roll back without a human (test).
6. Existing tests and guard scans green.

### 18. Explicit exclusions
No automatic strategy changes of any kind. No widening of the optimizer allowlist (owner decision). No strategy group UI redesign (W03).

### 19. Documentation updates
`02 §6` statuses; `07 §7`; `fot-v4` evolution doc on the confirmation change; delivery record.

### 20. Final evidence report
Per `09 §5`, with the grep output proving no code-supplied confirmation remains.
