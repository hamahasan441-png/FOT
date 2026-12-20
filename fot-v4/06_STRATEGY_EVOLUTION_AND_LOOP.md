# 06 — Strategy Evolution and Bounded Research Loop (W8, W11)

## 1. Strategy lifecycle and immutability (W8)

- `V4StrategyLifecycle` adds explicit research stages: `DRAFT`, `RESEARCH`, `BACKTESTED`, `WALK_FORWARD_VALIDATED`, `OOS_VALIDATED`, `ROBUSTNESS_REVIEWED`, `APPROVED_FOR_PAPER`, `PAPER_MONITORING`, `REJECTED`, `ARCHIVED`.
- `PromotionGateReport` includes `currentLifecycle` and `evidenceSupportedLifecycle`. The evidence-supported lifecycle advances sequentially only when the corresponding gates PASS: DRAFT → RESEARCH → BACKTESTED → WALK_FORWARD_VALIDATED → OOS_VALIDATED → ROBUSTNESS_REVIEWED → APPROVED_FOR_PAPER (only with non-synthetic eligible evidence and human approval); REJECTED/ARCHIVED remain terminal/negative. Missing WFO evidence cannot skip directly to OOS (tested).
- Existing `StrategyVersionStore` remains immutable and authoritative. Added `@Serializable` defaulted V4 metadata: `parameterHash`, `logicHash`, `changeDescription`, `experimentReferences`, `validationStatus`, `approvalStatus`, `archived`, `archivedReason`; draft creation populates them; `archiveVersion` protects the active version; `verifyIntegrity` includes V4 fields. Existing `submitCandidate`, `recordBacktest/WalkForward/OutOfSample/PaperForward/RiskReview/CriticReview`, `submitForHumanApproval`, `promoteApprovedVersion` (requires explicit confirmation phrase), `rejectVersion`, `quarantineVersion`, `rollbackTo` are preserved.
- Every modification creates a new version record; historical versions are never overwritten. `BoundedStrategyOptimizer.createDraftCandidate` requires a distinct new version string, rejects existing IDs, preserves parent definition/lifecycle, and creates only `DRAFT`; parent hash unchanged is tested. `V4StrategyEvolutionProposalFactory` computes parameter/logic hashes and summary.
- Existing `StrategyVersionStore` tests and controller version flows pass regression.

## 2. Twelve promotion gates

`V4PromotionGateEvaluator` evaluates exactly 12 gates and never mutates versions or promotes automatically (`autoPromotionApplied=false`; `eligibleForHumanReview` only indicates readiness for explicit human review):

1. `DATA_QUALITY` — non-synthetic VALID data with fingerprint/provenance and no data issues; synthetic/stale/degraded/invalid fail or missing.
2. `BACKTEST_VALIDITY` — status OK, look-ahead guard, point-in-time data, positive sample.
3. `MIN_SAMPLE_SIZE` — default ≥30 trades.
4. `REALISTIC_COSTS` — explicit, complete, finite non-negative costs with at least one non-zero spread/commission/slippage/swap component (tickSize is not counted as a cost after security fix F1); all-zero costs fail.
5. `WALK_FORWARD` — supported verdict with point-in-time OOS, min OOS trades (10).
6. `OUT_OF_SAMPLE` — OOS evidence passed and min OOS trades.
7. `DRAWDOWN_POLICY` — max drawdown within policy (20%).
8. `SENSITIVITY` — at least 3 points, ≥2 positive and stable/no cliff (per evaluator policy).
9. `MONTE_CARLO` — present, trials ≥200, seed, PASS.
10. `INDEPENDENT_CRITIC` — V4 critic present, ACCEPT_FOR_FURTHER_TESTING, deterministic, not external-model-only, evidence refs.
11. `RISK_REVIEW` — risk audit PASS with verified precedence/complete inputs; BLOCKED otherwise; synthetic/unknown contexts fail/block.
12. `HUMAN_APPROVAL` — explicit OwnerApproval with nonblank approver/reason.

Statuses: `PASS`, `FAIL`, `MISSING`, `BLOCKED`. Any missing/failing gate prevents eligibility. Cycle readiness reports use actual cycle evidence only: synthetic data → DATA_QUALITY FAIL; risk UNKNOWN → RISK_REVIEW not PASS; no WFO/OOS/MC/sensitivity executed in cycle → those gates MISSING; human approval MISSING; critic acceptance never production approval. Tests cover complete evidence (12 PASS, eligibleForHumanReview=true, autoPromotion=false, lifecycle APPROVED_FOR_PAPER when no version), empty evidence (0 PASS), and each gate failure/missing path.

## 3. Bounded optimizer

- `BoundedStrategyOptimizer.run` accepts only approved parameter ranges from a fixed allowlist (`valueAreaPct` currently); any other key returns `REJECTED_UNAPPROVED_PARAMETER` with 0 evaluations.
  - **V5 R07 change:** the allowlist now comes from the versioned policy file `core/p23/src/main/resources/policy/optimizer_allowlist.json` (bounds, step, rationale, approvedBy, approvedAt). The error names `PARAMETER_NOT_ALLOWED`; ranges outside the policy bounds are `REJECTED_INVALID_SPEC`; an unreadable policy is `REJECTED_POLICY_UNAVAILABLE`.
- Budget: `maxEvaluations`, `maxGridCandidates`, `maxBars` (dataset truncated to 240 bars max), `timeoutMs`; deterministic seed; `OptimizationCancellation` with atomic flag checked before/after candidates.
- Explicit cost model required (null/invalid → `REJECTED_INVALID_SPEC`); uses existing `InstitutionalBacktester`/SharedExecutionEngine kernel; no second backtest engine.
- Report includes total/sampled/evaluated grid candidates, per-candidate status/metrics/objective, best candidate, parameters/config hashes, status (`COMPLETED_BOUNDED`, `CANCELLED`, `TIMED_OUT`, rejection statuses), budget flags, `autoPromotionApplied=false`, errors.
- Tests: unapproved parameter rejected, null costs rejected, pre-cancelled returns CANCELLED with 0 evals, normal run samples ≤2 of 3 grid and evaluates ≤2, budgetExhausted true, best candidate present on controller active series, immutable draft parent preserved/duplicate rejected; controller test creates draft from parent and verifies state DRAFT and message "NOT promoted". UI shows optimizer results, best candidate, candidates and draft action, plus strategy versions parent/child/parameter diff.

## 4. Bounded autonomous research loop (W11)

- `V4AutonomousResearchLoop.run` operates only on the existing frozen hypothesis queue seeded by the existing orchestrator; never mutates criteria, never creates a new hypothesis engine, never sends orders, never promotes.
- Budgets (`ResearchLoopBudgets` sanitized to bounds): `maxCycles` 1..20, `maxExperiments` 0..20, `maxRuntimeMs` 100..300,000, `maxConsecutiveFailures` 1..10, `maxFollowUps` 0..20. Default controller/UI budgets: maxCycles 2, maxExperiments 1, maxRuntimeMs 20,000.
- Each iteration checks cancellation, runtime, cycle and experiment budgets; skips duplicate hypotheses already seen in loop or present in persisted `LearningStore`; runs existing HypothesisEngine experiment; evaluates deterministic critic and paper-safety risk context; records memory in truthful category; collects bounded follow-up questions.
- Structured stop reasons: `QUEUE_EXHAUSTED`, `NO_HYPOTHESES`, `EXPERIMENT_BUDGET_ZERO`, `MAX_CYCLES_REACHED`, `MAX_EXPERIMENTS_REACHED`, `TIME_BUDGET_REACHED`, `CANCELLED`, `MAX_CONSECUTIVE_FAILURES_REACHED`. Report includes loop id, timestamps, budgets, counts, outcomes, follow-up questions, memory refs, integrity problems, limitations, `autoPromotionApplied=false`, `realMoneyExecution=false`.
- Tests: 1-cycle fresh loop runs 1 experiment, writes memory; second loop skips duplicate with 0 experiments; pre-cancelled loop stops immediately; injected-clock time budget stops before experiment; MasterTrader delegation updates `latestV4LoopReport`; controller loop bounded, no versions created. Limitations: follow-up questions are not auto-executed (pre-registration preserved); sequential execution (no concurrency) keeps deterministic bounded behavior.


## V5 R07 — confirmation change

Promotion and rollback in `StrategyVersionStore` now require a `HumanConfirmation` token instead of the `PROMOTE_CONFIRMATION` string. Only the Strategy Lab confirmation panel can issue one: promotion after the typed phrase `PROMOTE`, rollback after a required reason and a two-step confirm. The token is single-use and bound to its target version. The string overload is deprecated and kept for tests only. See `fot-v5/delivery/R07_EVIDENCE.md`.
