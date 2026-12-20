# 05 — Execution backlog and start plan (QX v2)

This is the detailed delivery contract for the proposed 67-brain registry. Read 03, 04, the original 01/02 documents and existing V5 roadmap. No duplicate engines. Status on this branch: **QX-00 partial inventory; QX-01 opt-in initial source slice and QX-02 fixed-model boundary started, both unverified; QX-03..11 NOT STARTED**. Main pinned to 5247b18f49f80fdde0851d0fa1968abc5f71b78b. PR #25 remains draft; reconcile before C03/R07-dependent work. This document does not approve provider entitlements or resolve undecided D13 decisions.

## 1. Delivery order and gates

| Milestone | Work packages | Exit gate |
|---|---|---|
| M0 Trust | QX-00 → QX-01 → QX-02 + QX-03 | Verified baseline; shared role contracts; explicit model selection; local data import works |
| M1 Minimal vertical slice | QX-04 → QX-07 → QX-08 → QX-09 | One command, one selected dataset, one reproducible experiment, one dossier, resumable |
| M2 Visual market intelligence | QX-05 → QX-06, after relevant V5/C03 merge checks | One chart, truthful data semantics, live only when provider proven, replay/overlays consistent |
| M3 Expanded intelligence | QX-10 | Falsifiable advanced quant/macro/sentiment work under capability gates |
| M4 Certification | QX-11 | Existing V5 W/Q packages reconciled; on-device QA and signed installable APK |

QX-03 local dataset path need not wait for live-provider authorization; optional network adapters remain gated. QX-09 persistence foundations must be introduced before long-duration research, even if its final acceptance occurs after QX-08. QX-05 observation can be developed on replay data before live rights exist. Never treat a missing provider as a reason to synthesize live data.

## 2. Package-level checklist

### QX-00 — audit and non-regression baseline [STARTED]
- Map B00..B66 to exact existing entry point, caller, UI route, model/data policy, test and known limitation; registry preliminary candidate path matches are NOT verification.
- Reconcile 39 V5 packages with existing evidence; N03/N05 merged, C03/R07 open #25 at baseline, W01–W09/Q01–Q04 statuses must be verified; do not reimplement pending work.
- Read source and tests; detect duplicate implementation and legacy adapters; identify actual coverage, configuration and blockers.
- Run the repo's canonical Gradle/guard commands on correct branch, record exact environment and actual failures/skips. Do not reintroduce screenshot testing.
- Exit: reviewed matrix (SPECIFIED/CODE_CANDIDATE/CODE_VERIFIED/WIRED/TESTED/DEVICE_VERIFIED/DATA_VERIFIED/BLOCKED), no unsupported % complete.

### QX-01 — shared brain/evidence contract
- Stable registry IDs, typed BrainRequest/BrainResult/MasterDecision and capability tags, schema version, model assignment policy, dependencies, cost/resource limits.
- Add adapters to existing engines, not duplicate orchestrators or a second model registry. Reject unknown roles, stale input and invalid schema.
- Minimal integration: Price Action, Structure, Data Integrity, Risk Guardian; others may return typed unavailable until wired.
- Exit: unique IDs and dependency-cycle checks; contradictory evidence or missing data -> WAIT/NO_DATA; deterministic outputs; migration and existing route regression tests.

### QX-02 — AI Provider / Model Hub
- Effective routing fallback default OFF; retain explicit per-role chosen model and optional manually configured alternate. Test that primary failure does not silently select another model.
- Direct Android BYO HTTPS adapter with provider-specific auth, capabilities and JSON validation; optional existing gateway untouched.
- Keystore secrets, exact model ID, token/cost budgets, cancellation, rate limits, redaction, privacy checks. No external API tests without user-owned configured access.
- Exit: deterministic provider fake tests and one actual user-configured provider handshake when authorized; unavailable honest otherwise.

### QX-03 — Data intelligence
- Reuse H01/H02/H03; safe ZIP/file importer, dataset picker, manifest, quality/fingerprint and point-in-time access. Extend supported formats only with measured memory bounds.
- Canonical instrument mapping and provider capability registry; timestamps, volume semantics, gap/dedupe, source provenance and live freshness.
- Exit: valid owner file -> catalog -> research; corrupted/unsupported data -> quarantine; OHLC-only cannot produce genuine delta/DOM; no implicit synthetic substitution.

### QX-04 — Master Brain and chat
- One auditable bounded task DAG on existing AutonomousOrchestrator/MasterTrader/V4 protocol; shared evidence arbitration, conflicts, user objective, chart command allowlist.
- Exact outputs: observation, evidence references, scenario, limitations, BUY_CANDIDATE/SELL_CANDIDATE/WAIT/NO_DATA/RESEARCH_ONLY. Risk Guardian veto.
- UI chat and step monitor, role state; model IDs and source freshness. Local analysis survives provider outage.
- Exit: one command selects correct role subset, handles conflict, costs, cancel and provider failure; no order route.

### QX-07 — Autonomous creation and discovery
- User idea and independently generated hypotheses, preregister frozen baseline/criteria, Strategy/Indicator/Formula/Template DSLs, typed creation, budgeted evolution and composition.
- Strategy DNA, deduplication, failed trial ledger, immutable drafts and explicit promotion policy. No runtime arbitrary generated code.
- Exit: two distinct candidate strategies produced and fully tested on supplied data, with all attempts recorded; no valid candidate is legitimate output.

### QX-08 — Scientific validation
- Canonical shared execution, costs, point-in-time guard, purged/embargoed folds, R01–R06 validation, PBO/DSR, block bootstrap, tail/cost stress, falsification and holdout guardian.
- Formalize final holdout access policy, all attempts accounting and reproducibility manifest. Existing StatPolicy thresholds; no opportunistic change after tests.
- Exit: causality/look-ahead traps fail, hidden holdout inaccessible to training; rerun deterministic results; true rejection and inconclusive paths visible.

### QX-09 — Memory & durable research
- Checkpoints for task state, run inputs, hashes, RNG, budget, artifacts; atomic writes and compatibility checks. Reuse existing stores and ledger, LayoutStore for UI only.
- Temporal retrieval with as-of cutoff, negative knowledge, strategy lineage and degradation recommendations, no auto-promotion. Resource-aware scheduling and pause/resume.
- Exit: simulate process death between steps; resume exact committed state without double-counting experiments; network failure and storage corruption safe.

### QX-05 — Market / order-flow integration
- MarketStateVector and event-level capability gates; causal structure, SNR, liquidity/sweeps, MTF, regimes and volatility, footprint, signed delta/CVD, profile/HVN, big trades, imbalance, book reconstruction only on proper feed.
- Data adapters based on rights, actual configured source and documented event semantics; otherwise replay, approximated or unavailable. No fake live.
- Exit: closed-bar and prefix invariance, data gap and venue semantics tests, replay/batch parity; real live tests only if provider authorized.

### QX-06 — Unified chart and visual intelligence
- Build on existing terminal, N05 persistence, C01/C02; reconcile #25 before C03 overlap. Chart overlays linked to evidence, replay, compact mode and visual results. Four chart views, four working modes, preserve V5 routes.
- Accessibility and layout semantics; no screenshot tests. No fake confidence/volume.
- Exit: chart evidence matches dossier/replay; visible provenance, clean compact layout, measured performance; no duplicate chart screens.

### QX-10 — Advanced quant
- Bayesian/uncertainty, calibrated forecasts, causal/counterfactual hypotheses, information gain, adaptive sampling, feature attribution, symbolic regression, cross-market lead-lag, market impact and alpha decay with actual capability-aware datasets.
- Each method has point-in-time baseline, assumptions, cost, falsifiable test and OOS performance comparison. Macro/news/sentiment only with licensed timestamps.
- Exit: only empirically justified claims; unknown where missing data; no guaranteed profitability.

### QX-11 — device optimization and release
- Review all 67 role gates and V5 W/Q workspaces/certification; physical Android memory, thermal, battery, startup, chart frame times and long research resume. Security audit, secret redaction, dependency/SBOM, signing.
- Full regression, deterministic no-live-order guard, app install on actual device, versioned APK release with limitations.
- Exit: signed reproducible build and device validation; do not claim verified data or released APK until evidence.

## 3. First vertical-slice demo

User: "Research XAUUSD M5 for a year; test my support-sweep idea and invent a different candidate; favor low drawdown." Preconditions: owner-supplied licensed historical dataset, manifest and actual model config if AI needed. Quant-only fallback is not simulated AI. Pipeline: dataset integrity → causal market state → frozen hypotheses → candidate DSLs → shared backtest → costs and WFO → falsification → protected final holdout → visual dossier → negative knowledge/Strategy DNA → checkpoint. On insufficient data show BLOCKED; on no passing candidate show NO_VALIDATED_CANDIDATE. Neither is a software failure.

## 4. Implementation policy and definition of done

Every package PR: exact base SHA, changed files, existing reused APIs, migration/backward compatibility, code/test evidence, actual command results, data/provider constraints, known failures, owner decisions and exit verdict. No auto-merge, no live trading, no credential storage in source, no screenshot tests. Avoid new dependencies unless documented and tested. Keep existing features intact. No dates or completion percentages without real evidence. If an engine exists but is unwired or only synthetic, classify separately.

## 5. Start task for Claude Code

See [06_CLAUDE_START_PROMPT.md](06_CLAUDE_START_PROMPT.md). The QX-00 initial audit and registry are committed; a narrow opt-in QX-01 spike and QX-02 boundary have been written at the owner's request while the full QX-00 gate remains incomplete. See [runtime evidence](QX-01_INITIAL_RUNTIME_EVIDENCE.md). Verify build, full audit and parity before further integration. Work incrementally on a separate feature branch, not directly on main.
