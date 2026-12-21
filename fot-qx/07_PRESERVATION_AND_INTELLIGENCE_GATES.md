# 07 — QX preservation and intelligence quality gates

**Owner requirement:** Preserve the existing working FOT implementation and make improvements through measured, evidence-backed additions. No wholesale rewrite or deletion of working features. This plan augments the 67-role registry and V5/QX roadmap; it does not claim that all roles are implemented or that FOT is objectively superior to competing apps.

## Verified baseline before this amendment

GitHub tree comparison: base `5247b18f49f80fdde0851d0fa1968abc5f71b78b`, PR #26 head `78b7614854edb07ed071b708f17d0dffe60440ae`. Both recursive trees complete. All **883** pre-existing tracked files retained with identical blob SHA. Zero changed, zero removed, nine additive planning files. This is source-preservation evidence, not proof of runtime parity. PR #25 remains separate pending reconciliation.

## Gate P0 — Preserve, extend, verify

- Work in a branch and never force-push, reset, auto-merge, or overwrite owner work. Pin current main and compare with PR #25 and other pending changes. Preserve all working V5 behavior, existing 55-indicator/strategy capabilities where verified, chart layers, user layouts, historical datasets, experiments, memory, strategy versions, tests, and paper-risk controls.
- Planning PR must add files only. Run `python3 tools/qx/check_preservation.py --base 5247b18f49f80fdde0851d0fa1968abc5f71b78b` in a full Git checkout. An exit 0 means no baseline paths deleted or unexpectedly modified, not that the app runs.
- For runtime PRs, require exact reviewed modified paths via `--allow-modify`, reason for each change, API/route/schema compatibility and tests. The guard deliberately rejects baseline-path deletions and renames; any exceptional retirement needs an explicit owner-reviewed migration and separately reviewed baseline/policy change. Do not edit the guard to bypass a failure.
- Keep old public interfaces through adapters. Add new engine behavior behind opt-in or default-compatible settings until parity and acceptance pass. Do not duplicate the execution kernel, market-data pipeline, evidence ledger or model registry.
- Before and after every package: canonical existing Gradle tests/lint/guard checks, same deterministic fixtures and seeds, parity of old outputs (including replay and paper simulation), migration and corruption tests. No screenshot tests per V5-DEC-08. A failure is investigated, not hidden by skipping a test or relaxing a threshold.
- Version every schema and algorithm; migration must be atomic, backed up and tested on prior formats. Rollback must preserve research artifacts and strategy lineage. New incompatible data never silently overwrites original evidence.

## Gate P1 — Make the intelligence genuinely stronger

Measure improvement, not number of model calls. Each specialist has typed capabilities, explicit evidence and test gates. Add these cross-cutting abilities within existing 67 roles, not extra competing brains:

| Ability | Implementation principle | Acceptance |
|---|---|---|
| Evidence arbitration | Master compares independent evidence, checks shared ancestry to avoid double counting, records contradictions | Conflicting or stale critical input -> WAIT; no risk override |
| Context-aware reasoning | Use market regime, selected venue, point-in-time cross-market context and memory retrieval | Historical as-of replay cannot access later observations |
| Adaptive research | Select next experiment by expected information gain under trial/time/cost budget; record all attempts | Compare to simple search baseline on separate development folds |
| Scientific skepticism | Counterfactual hypotheses, placebo/negative controls, alternative explanations, independent critic | Reject known false or future-leaking candidates; no correlation-as-causation |
| Prediction quality | Baseline forecast, OOS calibration, uncertainty intervals, abstention and drift checks | Report calibration and error against naive baseline; insufficient sample -> unknown |
| Strategy creation | Versioned restricted DSL for strategy/indicator/formula/template, lineage, bounded evolution | No arbitrary generated code; immutable drafts and explicit promotion |
| Execution realism | Spread, slippage, fees, latency and venue constraints | Conservative cost stress; no simulated profit guarantees |
| Learning discipline | Negative knowledge, duplicate trial detection, protected holdout, degradation alerts | No repeated failed experiment without changed premise; no silent strategy replacement |
| Mobile efficiency | Invoke only required deterministic/AI roles; incremental tick aggregation, bounded caches and checkpointed jobs | Measure CPU/RAM/thermal/battery, latency and API budget on real device |

## Gate P2 — Stronger than baseline, without unsupported claims

Benchmark old vs new on the same immutable dataset, split, costs, seed, device and task. Record sample counts, error/precision where applicable, coverage and abstention, latency, peak memory, battery/thermal, costs, reproducibility, historical replay consistency, and failure cases. Never choose or tune on final holdout. Define acceptable regression tolerance before testing (existing V5 budgets/policies first); no universal numeric improvement promised. Compare market strategies only after realistic costs and validation. If evidence does not establish improvement, mark INCONCLUSIVE or REJECTED and retain prior behavior.

## Gate P3 — Release policy

QX-00 source and test audit remains incomplete. QX-01 begins with a narrow typed integration (Data Integrity, Price Action, Structure, Risk Guardian, Master). Deliver each subsequent roadmap package in a small reviewable PR; protect all legacy functionality. Keep Android standalone, explicitly selected AI models, no silent fallback, honest data capabilities, no real-money orders, deterministic risk veto and explicit strategy promotion. Real provider rights, physical device tests and signing remain separate acceptance gates. No claim of world's best, strongest, profitability, or production readiness without corresponding evidence.
