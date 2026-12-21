# FOT QX — Implementation Roadmap / Delivery Gates

> **QX v2 revision:** the authoritative 67-role specification is [03_BRAIN_REGISTRY_67.md](03_BRAIN_REGISTRY_67.md), [brain_registry_v2.json](brain_registry_v2.json), [04_PRODUCT_UI_DATA_SPEC.md](04_PRODUCT_UI_DATA_SPEC.md), and [05_EXECUTION_BACKLOG_V2.md](05_EXECUTION_BACKLOG_V2.md). One Master + 66 specialist roles. This earlier document describes functional groupings and is retained for engineering context. QX-00 initial audit is in progress; no runtime delivery is implied.

**Status: planning only; no runtime source changed by this proposal.**
Designed as an extension of [V5 roadmap](../fot-v5/08_MASTER_ROADMAP.md), [V5 evidence](../fot-v5/delivery/) and [brain blueprint](01_BRAIN_ARCHITECTURE_BLUEPRINT.md). Owner-selected providers/models remain owner-controlled. Avoid duplicate work already completed in V5.

## 0. Grounded baseline (2026-12-20, repository inspection)

- Android/Kotlin Compose modules, unified terminal N03, saved workspace N05, chart and order-flow engines, an existing research loop, BacktestLab, walk-forward, a shared execution kernel, AI gateway/router contracts and historical import/replay code are present.
- V5 H01–H03 and R01–R06 have evidence files. Evidence does **not** establish currently active/entitled genuine live data or configured production AI models.
- `core/marketdata/MarketDataProviders.kt` explicitly reports live feed `NOT CONFIGURED` and has a synthetic provider. `core/p23/ai/GatewayTransport.kt` describes an optional remote gateway; the Android-standalone preference requires an additional optional direct BYO provider path.
- `core/p23/ai/ModelRouter.kt` defaults `allowFallback=true`, which must be reconciled with the explicit manual-only fallback requirement.
- PR #25 (C03 and R07) was open/draft when inspected; reconcile its eventual merge before modifying those areas.
- Historical readme and V5 docs may be stale relative to today's commits. Fresh tests and Android device validation were **not** performed as part of this planning exercise.
- Owner decision V5-DEC-08 removes screenshot tests; do not reintroduce them.

## 1. Priority and dependency packages

| ID | Priority | Delivery | Dependencies | Acceptance gate |
|---|---|---|---|---|
| QX-00 | P0 | Current-main audit: one source-of-truth inventory of 8 domains + master, test coverage, duplicates, PR #25 state, provider/data gates | none | status matrix with file + test refs; zero unsupported % estimates |
| QX-01 | P0 | `BrainRegistry`, `BrainRequest`, `BrainResult`, `MasterDecision` and provenance/abstention contracts | QX-00 | schema tests, all 8 domains mapped without duplicate engines |
| QX-02 | P0 | User-owned BYO AI provider + exact model selection; settings and secure key store; no-silent-fallback | QX-01 | direct HTTPS provider test on Android; explicit model identity; no automatic replacement |
| QX-03 | P0 | Data provider capability/quality gate; ZIP/CSV import, catalog-backed research path, instrument/timeframe selection and per-source freshness/licence | QX-00 | one owner-imported file goes through quality + fingerprint → real catalog → research; OHLC-only never produces genuine order flow |
| QX-04 | P1 | Master Brain orchestration and typed decision/evidence arbitration using existing `AutonomousOrchestrator` / V4 protocol | QX-01,02,03 | 1 chat command → bounded task DAG → evidenced result/WAIT; failure typed |
| QX-05 | P1 | Historical/live observation integration + market/order-flow state vectors; actual source connectors only where configured and legally available | QX-03,04 | availability/latency/clock test; genuine, inferred, stale and unavailable displayed correctly |
| QX-06 | P1 | Chart evidence overlays + compact visual explanation; work with existing N03/N05 and coordinate with C03 PR #25 | QX-04,05; PR #25 reconciliation | chart-only readability; no duplicate panel; no fabricated depth/delta; evidence opens its source |
| QX-07 | P1 | Autonomous strategy/indicator/template discovery through validated DSL, provenance-aware experiment registry, Strategy DNA, critic | QX-04,03 | user prompt and user-supplied idea create separate frozen candidates; every candidate and failure recorded |
| QX-08 | P1 | Scientific pipeline hardening: purged/embargoed folds, multiple tests, PBO/DSR, holdout guardian, execution-cost stress, replay parity | QX-07; reuse R01–R06 | no look-ahead; untouched holdout; rejected strategies reported, not silently discarded |
| QX-09 | P1 | Durable run checkpoints, pause/resume, process-death recovery; local state and constrained scheduling | QX-04,07 | kill/restart mid-run → same hashes/seed and next step; explicit incompatible-resume error |
| QX-10 | P2 | Richer domain intelligence: causal/counterfactual evaluation, sentiment/macro when licensed, cross-venue comparisons, scenario quality, calibration | QX-05,08 | each new specialist has dataset provenance and falsifiable test; no unsupported causal claim |
| QX-11 | P2 | Android optimization, security/release certification, signed APK, 1-year dataset stress, real-device battery/performance and accessibility | QX-02..10 | reproducible release build and install; measured device budgets; no leaked keys, zero unsafe order routes |

**Pragmatic vertical slice first:** QX-00/01/02/03/04/07/08/09 with **one owner-provided historical instrument dataset**. Genuine live provider-specific order flow in QX-05/06 stays gated by coverage/rights, not by an invented timeline.

## 2. QX-00: audit before implementation

1. Check `main`, latest merged commits and PR #25; inspect current V5 docs vs code, especially lifecycle and duplicates.
2. Produce a machine-readable traceability table: `Brain ID → existing file → public API → data requirements → test → UI hook → status`.
3. Separate `PRESENT`, `PARTIAL`, `FIXTURE-ONLY`, `DUPLICATED`, `MISSING`, `BLOCKED`, `NOT VERIFIED`. Do not infer completion from file names.
4. Preserve current passing behavior, old routes, persisted layouts and strategy version migrations. Do not remove legacy contracts until parity tests pass.
5. Validate owner decisions: 20 older D13 decisions remain formally undecided; do not silently select licenced data vendors or activate real-money brokerage.

**Exit:** one approved baseline + gaps + test log + no duplicate delivery of C03/R07.

## 3. QX-01 and QX-04: foundation and Master Brain

- Create canonical data classes in a small shared module or existing model module, not a second orchestration stack. Put adapters around existing engines.
- Domain registry is static/versioned; LLM prompts cannot invent unregistered brain IDs or call unapproved tools.
- Deterministic analyzer computes metrics, AI proposes interpretations and hypotheses; independent critic checks them; evidence arbitration may abstain.
- Model identity, dataset provenance, method hashes, time cutoff and reason for abstention flow through every execution/visual layer.
- Add a test fixture with contradictory domain outputs; Master Brain returns `WAIT`/conflict instead of hallucinating consensus.
- Cap tasks, token spend, CPU/RAM, retries, generated candidates and concurrent jobs per session.

## 4. QX-02: AI settings and connectivity

- Add per-provider normalized adapters with only supported capabilities and verified JSON shape. Android device HTTPS client is mandatory for BYO path; self-hosted gateway stays optional.
- Settings offer explicit provider/model field, provider-specific key, verify connection/model call, per-brain assignment, estimated costs and retry/timeout.
- Default `allowFallback=false` at the **effective** routing layer and in tests; auto-switch blocked when user has chosen a fixed model.
- No secrets in commits, debug output, exported evidence, crash telemetry or plain preference files.
- If model unavailable: local quant engines remain usable; user sees correct connection error, not simulated AI output.

## 5. QX-03 and QX-05: credible market data

- Keep H01/H02/H03 catalog, point-in-time replay and one canonical event model. Add ZIP file support safely, dataset storage quotas and explicit data-quality diagnostics.
- Implement source adapters only for vetted protocols, permissions and licences. Mark each selected instrument/venue's capability matrix and measured freshness.
- Real spot FX quote ticks are not actual exchange trades. Where aggressor side/L2 is absent, limit footprint, signed delta, big-trade and heatmap semantics accordingly.
- Distinguish `HISTORICAL`, `LIVE_CONNECTED`, `DELAYED`, `REPLAY`, `SYNTHETIC_DEMO`, `NOT_CONFIGURED`, `UNAVAILABLE`; never silently fall back.
- Verify timestamps, market hours and clock drift, partial L2 update sequence, duplicate ticks, gaps and resubscription after connection loss.

## 6. QX-06: chart-first UI (no duplicate workspaces)

- Preserve the N03 unified terminal and N05 layout store. Reuse C01/C02 and integrate C03 after PR #25 merge review.
- Chart annotation contract: `dataPointTime`, `price`, `sourceEvidenceId`, `dataQualityClass`, `confidenceKind`, `scenarioId`; a click opens explainable evidence.
- Default compact display: candles + only relevant zones, marked entry/stop/target and small BUY/SELL/WAIT indicator. Opt-in footprint, CVD, profiles and DOM panes only when data permits.
- Research result must be visual: history windows, trade marks, equity/underwater curves, fold verdicts, parameter stability and replay markers.
- Preserve accessibility via semantics/TalkBack, dynamic size classes, safe touch targets, text size and reduced motion.
- No screenshot or baseline tests; use deterministic UI semantics, layout geometry and device validation.

## 7. QX-07 and QX-08: reproducible discovery/validation

User journey example: “Research XAUUSD M5 over one year; invent two different liquidity-sweep hypotheses; test and challenge them.”

1. Select the catalog dataset; verify time interval and capability. Never infer missing data from synthetic.
2. Create and preregister frozen hypotheses and candidate Strategy DSL with valid entry/exit and costs.
3. Record parent DNA, code/version hash, chosen model, seed, dataset fingerprint, experiment plan and objective.
4. Test baseline vs candidates with one execution kernel.
5. Apply time-ordered purge/embargo, walk-forward, multiple-testing correction, bootstrap, parameter stress, realistic spread/slippage and critical red-team cases.
6. Protect final holdout; if it is opened, record precisely when/by whom/under which final-gate rule; do not reuse it for optimization.
7. Produce a signed/hash-verifiable Research Dossier with PASS/FAIL/INCONCLUSIVE, failure memory and limitations. Any change creates a **new draft version**; user must explicitly approve promotion.
8. Optionally compare out-of-sample paper observations later; never promise profitability from historical performance.

## 8. QX-09: exact Android checkpoint semantics

- Make `runId` and all step outputs durable with atomic write + validated version schema; reuse `LayoutStore` for layouts **only**, not research truth, and existing experiment stores for experiment truth.
- Persist queue, progress, paused state, source/provider/model snapshot, seed and intermediate artifact references.
- UI gives `Start / Pause / Resume / Cancel`, step timeline, errors, resource use and final dossier.
- On process-death resume, inspect fingerprint/algorithm/schema versions first. Resume only if compatible; otherwise offer a new fork preserving old evidence.
- WorkManager constraints for network/battery/Wi-Fi with one active foreground research action as user permitted. Never claim ongoing guaranteed execution while Android has force-stopped the app.

## 9. Acceptance matrix (must be demonstrated, not assumed)

| Scenario | Expected evidence |
|---|---|
| Android standalone, no remote server running | Research on imported data and deterministic quant engines work; BYO API can be optional |
| Missing AI key | Explicit NOT_CONFIGURED, no phantom assistant answer |
| Fixed selected AI model fails | Explicit failure; no silent model fallback |
| OHLC-only feed | True footprint/Delta/DOM hidden/unavailable, not invented |
| Trade feed with aggressor side | Genuine venue-level signed-volume calculations match controlled fixture |
| One-year XAUUSD M5 local dataset | Import fingerprint, quality report, reproducible backtest and fold charts |
| Repainting/leakage attempt | Closed-bar/point-in-time tests reject a future-looking signal |
| 100 candidate strategies | All trials count toward overfit/multiple-testing policy, including failures |
| Corrupt store / process death | Recovery from last valid committed checkpoint, no silent data loss |
| Cross-regime performance collapse | Explicit inconclusive/rejection or degradation; no forced trade |
| Invalid AI JSON or dangerous generated code | Schema rejection and no arbitrary code execution |
| App release | CI and on-device checks green, secure signing config, real APK install tested |

## 10. Evidence contract for each delivery PR

Every implementation PR should contain: objective; reused code paths; non-duplicated APIs; exact changed files; test commands and **real** results; provenance/data-licence evidence; screenshots **not required** per V5-DEC-08; benchmark on named device if performance claimed; failures/limits; migration plan; exit gate verdict; and links to the requirement registry. Do not auto-merge or switch production model/provider.

## 11. Proposed milestones and release order

- **M0 — Trustworthy foundation:** QX-00–03, contracts, user selection, dataset truth and baseline tests.
- **M1 — Research vertical slice:** QX-04,07,08,09; the user can launch and resume a one-instrument, evidence-based discovery experiment.
- **M2 — Visual intelligence:** QX-05,06; live visual order flow only for sources actually supporting it.
- **M3 — Expanded intelligence + verified Android release:** QX-10,11; mobile/device, privacy, accessibility and performance gates.

**Not scheduled:** exact delivery dates or percent-complete figures until QX-00 audits code/tests and provider/device dependencies. **Not authorized:** running a broker/real-money trading system or promoting a strategy without the user's confirmation.

## 12. First engineering issue after this plan

**Title:** `QX-00: Verified capability inventory + typed BrainRegistry interface spike`.

**Checklist:**
- [ ] Check current `main` and PR #25 status.
- [ ] Map one Master Brain and eight logical domains to existing Kotlin entry points and tests.
- [ ] Record real vs synthetic/provider entitlements and every missing capability.
- [ ] Define shared `BrainRequest` / `BrainResult` / `MasterDecision` in a backward-compatible Kotlin prototype.
- [ ] Prove deterministic `WAIT` when evidence conflicts or data is unavailable.
- [ ] Preserve no-live-order, human promotion and default no-silent-provider-fallback requirements.
- [ ] Run CI tests and document exact passed/failed/skipped counts; do not invent device evidence.
