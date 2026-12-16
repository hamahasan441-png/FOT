# D12 — Implementation Roadmap

| Field | Value |
|---|---|
| Deliverable | D12 — Implementation Roadmap |
| Date | 2026-12-15 |
| Status | Planning baseline for review; P1 ends here and no implementation phase is authorized by this document |
| Phase count | 14 (Phase 1 = this P1 blueprint, completed for review only after D15/final gate) |

> **Boundary:** This roadmap does not authorize starting Phase 2. Phase 2+ begins only after the owner reviews P1, resolves or explicitly accepts the gating decisions in D13, and approves the next phase in writing. Estimates of effort are intentionally omitted until the owner sets team constraints.

## 12.1 Dependency map

```mermaid
flowchart TD
    P1["Phase 1<br/>Foundation & Architecture"] --> P2["Phase 2<br/>Android Foundation & Design System"]
    P1 --> P3["Phase 3<br/>Market Data Engine"]
    P1 --> P14["Phase 14<br/>Reliability, Security & Production Readiness"]
    P2 --> P4["Phase 4<br/>Chart & Workspace (vertical slice)"]
    P3 --> P4
    P4 --> P5["Phase 5<br/>Technical & Institutional Analysis"]
    P3 --> P5
    P2 --> P9["Phase 9<br/>Risk Engine & Trade Planning"]
    P5 --> P6["Phase 6<br/>Strategy Intelligence"]
    P5 --> P7["Phase 7<br/>AI Cognitive Architecture"]
    P6 --> P8["Phase 8<br/>Signal Provider"]
    P7 --> P8
    P9 --> P8
    P8 --> P10["Phase 10<br/>Local Virtual Trading"]
    P9 --> P10
    P2 --> P11["Phase 11<br/>Broker Read-only / Demo<br/>(only if approved)"]
    P3 --> P11
    P9 --> P11
    P3 --> P12["Phase 12<br/>Quant Research & Backtesting"]
    P5 --> P12
    P9 --> P12
    P10 --> P12
    P10 --> P13["Phase 13<br/>Learning, Memory & Decision Replay"]
    P8 --> P13
    P7 --> P13
    P12 --> P13
    P10 --> P14
    P11 --> P14
    P12 --> P14
    P13 --> P14
    P14 --> END["Production-readiness decision<br/>(separate owner approval)"]
```

**Parallelization notes:**

- Phase 3 (data) and Phase 2 (Android foundation/design system) can run in parallel after Phase 1; Phase 4 needs both for a real vertical slice (a fixture-backed UI shell can start earlier with synthetic data only).
- Phase 5 analysis can proceed alongside Phase 4 UI polish once data contracts exist.
- Phase 6 and Phase 7 can overlap after Phase 5, but both need the deterministic analysis schema and the evaluation harness.
- Phase 9 risk can start after Phase 2/Phase 5 contracts, but Gate 2 depends on Phase 8 signals and Phase 10 order commands; Phase 8 depends on Phase 9's Gate 1.
- Phase 11 is **conditional** on D13-01/02 approval. Phase 10 and the rest of the product must not be blocked by Phase 11.
- Phase 12 needs the virtual engine/cost/fill model (Phase 10) and historical data (Phase 3); some research scaffolding can begin earlier only if it does not fork the engine semantics.
- Phase 13 requires immutable logs (Phases 8–10) and model-run traceability (Phase 7).
- Phase 14 is continuous from Phase 2, with final hardening after Phases 10–13.

## 12.2 Phase overview

| Phase | Name | Primary requirement groups | Hard gate |
|---|---|---|---|
| 1 | Product Foundation and Architecture | FND, PLT, SRO, DAT, TST, INT governance | P1 reviewed; D13 accepted/resolved |
| 2 | Android Foundation and Visual Design System | PLT, UXS, CHT workspace foundations, SRO | Design system + buildable app shell + security baseline |
| 3 | Market Data Engine | MDE, INT historical/live | AT-01, AT-02, AT-03; licence decisions |
| 4 | Chart and Workspace | CHT, UXS-001..003, UXS-009 | Workspace vertical slice with offline cache |
| 5 | Technical and Institutional Analysis | MIE, CHT analytics overlays | Deterministic analysis golden tests |
| 6 | Strategy Intelligence | STR, QRE (selection/reliability) | Strategy registry/versioning, conflict handling |
| 7 | AI Cognitive Architecture | AIC, INT AI, MLA provider trace | Schema validation, orchestrator, failure tests |
| 8 | Signal Provider | SIG, DIN, UXS-004/005 | AT-04..09, AT-26; Gate 1 risk before publication |
| 9 | Risk Engine and Trade Planning | RSK, DIN-007, TradePlan | AT-10; no bypass path |
| 10 | Local Virtual Trading | VTE, UXS-011..015, UXS-025 (partial) | AT-11..16, AT-22; ledger integrity |
| 11 | Broker Read-only / Demo Integration (conditional) | BRK, UXS-018 | AT-17..19; only after approval |
| 12 | Quant Research and Backtesting | QRE, UXS-010/011 (research views) | AT-15, AT-20, AT-21; reproducibility |
| 13 | Learning, Memory and Decision Replay | MLA, CHT-024, Din replay, UXS-021/022 | AT-20, AT-25, AT-26 |
| 14 | Reliability, Security and Production Readiness | SRO, TST, PLT, OBS | AT-24; full gate; production-readiness review |

## 12.3 Phases

### Phase 1 — Product Foundation and Architecture

- **Objectives:** Produce the reviewed P1 blueprint (D01–D15, registers, diagrams, visual designs, final quality gate); obtain decisions on gating items.
- **Prerequisites:** P1 prompt; owner availability for decisions/review.
- **Deliverables:** D01–D15, registers (`requirements`, `tests`, `decisions`, `screens`, `chart_capabilities`, `entities`, `integrations`), diagrams, visual design artifacts, traceability matrix, independent completeness review, final handoff.
- **Dependencies:** None (this phase).
- **Risks:** Unresolved D13 items block downstream choices (chart renderer, backend hosting, broker mode, market-data licences, AI policy); visual mockups may be design artifacts rather than validated production UI; research is dated 2026-12-15 and provider terms must be rechecked at procurement.
- **Testing requirements:** Register validation; requirement coverage/traceability check; placeholder/consistency scan; no-live-boundary design review; independent D15 review. No software tests are expected in P1.
- **Acceptance criteria:** All 15 deliverables exist and are cross-linked; 245 requirements mapped in D14; 33 integrations × 20 fields; 32 entities; 36 chart capabilities; 25 screens; 26 scenarios; 20 D13 items; all 22 final gate questions answered with evidence or explicit limitations; no claim of implementation.
- **Exit conditions:** Owner reviews P1, resolves/accepts gating decisions, and authorizes Phase 2. P1 is not considered approved merely because the files exist.

### Phase 2 — Android Foundation and Visual Design System

- **Objectives:** Establish the Android app shell, offline-first architecture, silent install identity, secure storage baseline, design tokens/components, navigation, and the reference-device/test harness. Spike the chart renderer per D13-05.
- **Prerequisites:** Phase 1 exit; chosen Android baseline (research suggests minSdk 24 but confirm); confirmation of the recommended Kotlin/Compose toolkit baseline (PLT-012 is a recommendation, not yet approved); backend host decision or a local/dev backend runtime; install-identity threat review; D13-13 layout priority; Play signing/deployment plan.
- **Deliverables:** Kotlin/Compose project skeleton (recommended baseline per PLT-012; confirm at kickoff); navigation graph; theme/tokens/component library (including chart colors, signal/risk/status badges); Room/DataStore schemas and migrations harness; Keystore install-identity client + backend registration; WorkManager/outbox skeleton; API client with TLS/error envelope; observability hooks; accessibility test setup; chart-renderer spike report (Vico vs MPAndroidChart vs hybrid/LW Chart) with a go/no-go recommendation; synthetic fixtures for screen states.
- **Dependencies:** Phase 1 decisions on platform baseline/hosting; chart spike may depend on licence review for commercial options.
- **Risks:** Replacing deprecated `EncryptedSharedPreferences`; Auto Backup leaking credentials; Compose chart performance; silent identity recovery confusion; scope creep into trading features before data/risk exist. Chart spike may fail performance/overlay needs and require hybrid/paid option.
- **Testing requirements:** Build/typecheck/lint; unit tests for credential wrapper and outbox; instrumented tests for Keystore/backup exclusion; UI smoke/accessibility; startup/performance baseline; chart spike benchmark with 100k bars/multi-pane; mock API contract tests.
- **Acceptance criteria:** App builds and launches on reference phone and tablet; no conventional login screen and no secret in APK/storage/logs/backups; synthetic Dashboard/Workspace render with tokens and states; install provisioning/refresh/revocation works; renderer spike has measured evidence and a recommendation; no-live code boundary skeleton compiles.
- **Exit conditions:** Owner approves design system, toolkit baseline, renderer direction (or explicitly defers), Android baseline, and identity flow; security baseline checks pass; Phase 3 contracts ready.

### Phase 3 — Market Data Engine

- **Objectives:** Acquire, validate, normalize, store, and serve licensed historical and live market data across asset classes and providers without mixing feeds.
- **Prerequisites:** Phase 1 data/integration blueprint; D13-03/04 provider selections and licences; hosting/storage decision; instrument master/calendar versioning; provider credentials in vault (when approved).
- **Deliverables:** Provider adapter interface and registry; Dukascopy adapter (conditional on written licence/technical validation) and selected live adapters; instrument mapping/symbol normalization; UTC/session/calendar service; raw ingestion + canonical candles/ticks/quotes; dedupe/gap/stale/outlier validation; quality scoring/DQ events; revision/known-at/provenance model; partitioning/retention jobs; import/export (policy-gated); local Room cache/outbox sync; feed health endpoint and stale UI payload; fixture suites and replay tools.
- **Dependencies:** Phase 1; credential vault from Phase 2; approved provider licences.
- **Risks:** Dukascopy terms/format edge cases; coverage gaps across asset classes; live-feed latency/reconnect; wrong scaling/DST; storage cost; licence restrictions on retention/export; provider outages.
- **Testing requirements:** Unit/contract tests for each adapter; parser fixtures (`.bi5` etc.); AT-01/02/03; timezone/DST suite; as-of/revision queries; stale detection fault injection; load/throughput test; restart recovery; licence-policy export tests.
- **Acceptance criteria:** AT-01, AT-02, AT-03 pass; no silent feed mixing; every canonical row has feed/provenance/validation status; data-quality score visible; reconnect/backfill produces no duplicates/gaps beyond declared limits; stale feed blocks dependent risk decisions; licence-gated data cannot be exported outside policy.
- **Exit conditions:** At least one licensed feed for each initially approved asset class works end-to-end; remaining asset classes are explicitly flagged unavailable/undecided; provider contracts and cost monitoring are in place; DQ dashboard/tests pass.

### Phase 4 — Chart and Workspace

- **Objectives:** Deliver the Full Trading Workspace shell and institutional chart with the approved renderer, multi-chart layouts, drawings persistence, overlays contract, offline mode, and phone/tablet layouts.
- **Prerequisites:** Phase 2 design system/renderer direction; Phase 3 data/cache APIs; D13-05/10/11/13 decisions.
- **Deliverables:** Workspace regions (Global Header, Market Watch, Main Chart, Intelligence/Planning containers, Bottom tabs/rail); chart renderer adapter; candlestick/OHLC, sessions/calendar, data-quality overlay; multi-chart sync/layouts; drawing tools and persistence (as scoped); indicators/fibonacci/S-R/trendlines framework; signal/trade/evidence overlay contract (populated in later phases with fixtures first); offline cache/as-of watermark; export (policy-gated); note: advanced chart types/custom formula language are separate D13 decisions—implement only approved subset with explicit unavailability for the rest.
- **Dependencies:** Phases 2, 3; CHT-001..036 contract coverage staged, with full analytics populated in later phases.
- **Risks:** Renderer limitations (drawings/overlays/performance), cross-chart feed mismatch, WebView bridge security if hybrid, offline cache consistency after reconnect, scope creep across 36 chart capabilities.
- **Testing requirements:** UI tests on phone/tablet; snapshot/golden states; chart performance benchmark (100k bars, multi-pane, O(n) overlays); drawing persistence across restart; offline AT-22 subset; feed-label/quality overlay tests; renderer adapter conformance suite.
- **Acceptance criteria:** Workspace loads with real fixture data, shows instrument/feed/freshness/connection, never mixes feeds, drawings persist, offline mode works, and phone/tablet layouts comply with D07; chart performance within D11 targets or a documented approved waiver; unavailable CHT items are visibly disabled with a D13 link.
- **Exit conditions:** Chart adapter contract is stable; workspace skeleton accepted by owner; subsequent phases can plug analysis/signal/order overlays without renderer changes.

### Phase 5 — Technical and Institutional Analysis

- **Objectives:** Build the Market Intelligence Engine: structure, trend/range, volatility, liquidity, S/R, supply/demand, price action, breakouts/reversals/continuations, sessions, MTF alignment, regime, cross-asset context, volume/order flow where supported; detect when each method is inapplicable.
- **Prerequisites:** Phase 3 canonical data (multi-timeframe, sessions, quality), Phase 4 overlay contracts; D13-14/15/16 definitions for pattern/ICT terms.
- **Deliverables:** Deterministic feature/indicator library with golden vectors; market-structure/BOS/CHoCH/swing detector (only defined terms); ICT/SMC modules only for approved definitions (Adventure/Madness/N-pattern blocked until defined); support/resistance, supply/demand, liquidity, volatility, session, regime, correlation/relationship hypotheses; applicability matrix; multi-timeframe alignment; AnalysisRecord persistence/provenance; overlay renderers; evidence & invalidation outputs; evaluation datasets and unknown/insufficient-data states.
- **Dependencies:** Phases 3; design from Phase 4 for overlays; D13 definitions.
- **Risks:** Undefined ICT/pattern terms (do not invent); repainting/MTF look-ahead; brittle heuristics; overfitting detector thresholds; correlation mistaken for causation; volume/order-flow claims on feeds that lack the data.
- **Testing requirements:** Golden-vector quant tests; repaint tests (confirmed bar values stable; provisional labelled); multi-timeframe as-of tests; AT-21 support; regime UNKNOWN tests; overlay tests; calibration/fixture review by a domain reviewer where available.
- **Acceptance criteria:** Each implemented detector has a written definition/version, applicable market/data conditions, and tests; unavailable methods return NOT_APPLICABLE/INSUFFICIENT_DATA instead of a fake signal; analysis record reproducible from snapshot/hash; blocked terms are absent, visibly marked future/blocked in docs/config.
- **Exit conditions:** Analysis schema and evaluation suite are accepted; at least the initial approved asset classes/patterns work; open definitions remain tracked in D13.

### Phase 6 — Strategy Intelligence

- **Objectives:** Implement the modular strategy framework, version registry, applicability/regime selection, candidate comparison, reliability/conflict tracking, deterioration detection, experiments, and production/candidate lifecycle.
- **Prerequisites:** Phase 5 analysis; strategy definitions with owners; D13-14 definitions; backtest evaluation hooks planned with Phase 12.
- **Deliverables:** Strategy interface (`StrategySpec`, parameter schema, required features/data, applicability, entry/exit/SL/TP proposal contract); immutable `StrategyVersion` registry and state machine (PRODUCTION/CANDIDATE/SHADOW/RETIRED); selection engine with deterministic scoring and explanation; conflict detection; reliability/rolling metrics; drift/deterioration alerts (SRO-005 style); experiment records linked to lifecycle gates; fixture strategies (for tests only) plus initial approved families (trend, reversal, breakout, range, momentum, mean reversion, liquidity, ICT/SMC only if defined, statistical, MTF).
- **Dependencies:** Phase 5; Phase 9 risk schema for candidate trade plans; Phase 12 for full walk-forward/OOS evidence.
- **Risks:** Strategy selection overfitting; too many strategies producing contradictory outputs; undefined strategy rules; version drift; performance metrics computed inconsistently with backtest/paper.
- **Testing requirements:** Contract tests per strategy; version-immutability tests; conflict/selection explanation tests; walk-forward lifecycle state-machine tests (using Phase 12 harness when ready); AT-25; AT-07 support; determinism tests.
- **Acceptance criteria:** Every strategy in the registry has a version, owner, spec, required data, and test suite; selection rejects inapplicable strategies with reasons; conflicting strategies are surfaced, never averaged silently; no AI can modify production rules; lifecycle transitions require validation evidence.
- **Exit conditions:** Strategy registry and selection API stable; production strategy set explicitly approved; candidate promotion workflow documented and tested.

### Phase 7 — AI Cognitive Architecture

- **Objectives:** Implement the AI gateway, model router, typed agent roles (deterministic, local, statistical, cloud, vision, critic), structured contracts, orchestration, budget/cost control, caching, provenance, failure handling, and privacy/data-policy controls.
- **Prerequisites:** Phase 5 analysis and Phase 6 strategy schemas; D13-06/07 AI architecture and routing decisions; approved provider data policies/budgets; backend hosting.
- **Deliverables:** AgentRole registry and output JSON Schemas; deterministic Final Decision Engine skeleton (risk consultation wired in Phase 8/9); local/statistical agent implementations; AI Model Router with task categories (T0–T6) and fallback chains from D04; AI gateway with provider adapters (OpenAI/Anthropic/Gemini/DeepSeek/OpenRouter/local as approved); request/response validation, retry/timeout/circuit breaker, dedupe/cache, budgets/quotas, rate limits, cost/latency metering; AgentRun/AIRequest provenance; redaction and prompt-injection defenses; critic independence checks; consent/data-policy gate; evals for schema validity and numeric traceability.
- **Dependencies:** Phases 5, 6; approved AI providers and data-processing terms; backend secrets.
- **Risks:** Provider API drift/model deprecation; structured-output incompatibility; cost overruns; data-policy changes/training-on-inputs; hallucinated citations/numbers; prompt injection through external content; local model hardware constraints; overreliance on one provider.
- **Testing requirements:** AT-07/08/09/26; mock provider contract tests; invalid-schema fuzzing; timeout/429/5xx fallback; critic-unavailable behavior; budget cap; prompt-injection suite; numeric consistency check; model/prompt version trace tests; local-model hardware profile tests (if approved).
- **Acceptance criteria:** No unvalidated AI output reaches decisions; every AgentRun stores model/prompt/schema versions and hashes; failures yield UNAVAILABLE or approved fallback only; deterministic Final Decision Engine works without cloud AI; cost/budget caps enforced; no secrets/sensitive fields sent to disallowed tiers; evals show citations/numbers traceable to inputs.
- **Exit conditions:** Orchestrator runs on fixtures with all required roles; provider agreements and fallback chain approved; evals meet agreed quality thresholds (or cloud AI is explicitly disabled and deterministic mode is the approved baseline).

### Phase 8 — Signal Provider

- **Objectives:** Implement Decision → Signal lifecycle, Gate 1 risk, publication, versioning/amendments, expiry/invalidation, dedupe, history/performance, notifications, Signal Center/Detail, and replay hooks.
- **Prerequisites:** Phases 6, 7; Phase 9 risk Gate 1 contract (can be built in parallel; publication blocked until risk integration); D13-12 alert channels; approved signal policy.
- **Deliverables:** Signal aggregate (`CANDIDATE→VALIDATING→ACTIVE/TRIGGERED→EXPIRED/CANCELLED/INVALIDATED/COMPLETED`), `SignalVersion`/`SignalEvent`; decision snapshot sealing; preliminary vs confirmed rules; Gate 1 RiskAssessment (PASS/WARNING/BLOCKED/UNKNOWN); auto-publication policy (ENTER requires PASS + critic + no open conflicts); manual confirm for WARNING; amendments as new versions; expiry/invalidation rules; immutable history; signal performance vs outcomes; dedupe/idempotency; Signal Center/Detail; push/in-app notification rules; audit.
- **Dependencies:** Phases 6, 7, 9; finalized notification decision.
- **Risks:** Silent rewriting; duplicate publication; expired/stale signal publication; conflict handling; notification failure misread as signal cancellation; auto-publication threshold disputes; overloading users with alerts.
- **Testing requirements:** AT-04/05/06/07/08/09/26; state-machine/transition tests; publication concurrency/idempotency; WARNING/UNKNOWN gates; amendment hash chain; restart/offline notification tests; performance metric tests.
- **Acceptance criteria:** Only sealed decisions produce signals; every published signal passes Gate 1 and has complete fields; no rewrite after publication; expiry/invalidation visible; duplicates prevented; historical signals remain queryable/replayable; announcements never claim real execution.
- **Exit conditions:** Lifecycle and audit tests pass; owner approves signal policy/auto-publication boundaries; alerts and privacy declarations configured.

### Phase 9 — Risk Engine and Trade Planning

- **Objectives:** Build deterministic Risk Engine (Gate 1 publication, Gate 2 pre-order) and TradePlan builder/sizing/costs; design risk dashboard; ensure veto authority and UNKNOWN fail-closed.
- **Prerequisites:** Phase 2 contracts; Phase 3 freshness/conditions; instrument specs/account rules; D13-19/20 paper-account and execution assumptions; D13-17 instruments.
- **Deliverables:** Risk rule engine with versioned policy pack (`PASS/WARNING/BLOCKED/UNKNOWN`); checks for max risk/trade, daily loss, drawdown, portfolio/correlated exposure, position size, SL validity, R:R constraints, spread limits, data freshness, duplicate orders, trading conditions, session/news restrictions (if enabled), account limits; TradePlan object (all fields in D05) with version/hashing; position sizing and cost calculations; RiskAssessment persistence/audit; order-preview contract; Risk Dashboard UI; risk explanations/limits per rule; Gate 1/Gate 2 APIs; deterministic tests.
- **Dependencies:** Phases 2, 3, 5; Phase 8 consumes Gate 1; Phase 10 consumes Gate 2.
- **Risks:** Rounding/lot constraints differ per instrument; stale/unavailable inputs must not pass; policy ambiguity; correlated exposure oversimplification; users treating WARNING as recommendation; bypass via direct API; policy version drift.
- **Testing requirements:** AT-10 and risk-specific unit/property tests; every rule PASS/WARNING/BLOCKED/UNKNOWN; stale/unknown inputs; limit/boundary values; decimal rounding; concurrency; policy version immutability; bypass attempts; Risk Dashboard state tests.
- **Acceptance criteria:** All rules are deterministic/versioned and independently testable; UNKNOWN never passes; AI/UI cannot override BLOCKED; assessments include rule traces; Gate 2 required before order; TradePlan is complete, versioned, hash-verified; no-live boundary unaffected.
- **Exit conditions:** Risk policy pack approved by owner; AT-10 passes; Gate 1/2 contracts stable for Phases 8/10/11.

### Phase 10 — Local Virtual Trading

- **Objectives:** Implement the FOT Local Virtual Trading Engine, virtual accounts, order lifecycle, fills/costs, positions, ledger, trade history, reviews, notifications, and Virtual Trading UI.
- **Prerequisites:** Phases 3, 4, 9; D13-18/19/20 decisions; virtual order state machine spec D05; instrument specs/contracts.
- **Deliverables:** VirtualAccount setup/funding (simulation currency/amount), VirtualOrder command/state machine, Gate 2 Risk check, fill engine (candle OHLC entry + tick/quote spread model; adverse-first ambiguous intrabar rule with `AMBIGUOUS_INTRABAR` flag), order types (market/limit/stop; partial fills per rule), SL/TP/multiple TP/partial closes/break-even/trailing/adjustments, costs (spread/commission/slippage/swap), rejects/expiry/cancel, VirtualExecution/VirtualPosition/VirtualTrade, double-entry ledger, idempotency, restart recovery, offline queue revalidation, Virtual Trading/Virtual Order Detail/Virtual Position Management/Trade History screens, performance hooks, trade review seed, audit.
- **Dependencies:** Phase 9 Gate 2; Phase 4 workspace overlays; Phase 3 price data and sessions.
- **Risks:** Intrabar ambiguity misrepresented as certainty; fill/cost model inconsistency; double orders; ledger drift; stale data fills; restart/offline duplication; symbol precision/pip/contract-size errors; positions open across sessions/weekends.
- **Testing requirements:** AT-11..16, AT-22, AT-23; state-machine transition coverage; golden ledgers; golden fill/cost examples; concurrency/idempotency; property tests; ambiguous bar cases; gap/slippage cases; restart recovery; UI state tests.
- **Acceptance criteria:** State transitions and ledger invariants hold; no duplicate orders/fills; ambiguous bars flagged; results clearly labelled `FOT_VIRTUAL` (not broker); costs/spread/slippage modeled and auditable; queued orders revalidated; history/trade reviews complete.
- **Exit conditions:** All virtual trading acceptance scenarios pass; owner approves fill/cost assumptions; reconciliation report (orders vs executions vs positions vs ledger) balances to zero.

### Phase 11 — Broker Read-only / Demo Integration (conditional)

- **Objectives:** If and only if approved (D13-01/02), implement broker adapters with read-only and/or demo/paper capability sets under the no-live boundary; keep local virtual trading independent.
- **Prerequisites:** Phase 1 broker design; explicit owner approval of mode/provider; sandbox/demo account designated for testing; provider API access and terms; legal/regulatory review; Phase 2 secret/identity foundation; Phase 3 market-data mapping; Phase 9 Gate 2; Phase 10 isolation contracts.
- **Deliverables:** `ReadOnlyBrokerPort` and capability discovery; `DemoBrokerPort` (if approved) with demo-only base URLs/allowlist and separate module; connection manager/OAuth/token vault (server-side); symbol/instrument mapping; account/quote/spread read adapters; demo order/status adapter isolated from virtual ledger; connection health/reconnect/rate-limit/error mapping; Broker Connections UI; egress allowlist and guard; audit events; kill switches; sandbox verification reports; capability matrix/disclosure.
- **Dependencies:** Phases 3, 9, 10 (isolation); approved D13-01/02; provider-specific terms and API access.
- **Risks:** Broker API changes/unsupported capabilities; scope escalation; live endpoint accidentally configured; credentials/tokens leaked; demo != local virtual semantics; rate limits; account data privacy; provider restrictions on redistribution; OAuth review delays; MT5 Windows-only constraints. If not approved, avoid dead code except interface/guard test.
- **Testing requirements:** AT-17/18/19; contract tests against recorded/sandbox fixtures; OAuth scope tests; endpoint/mode guard tests; egress deny tests; demo/virtual isolation; reconnect/rate-limit/error tests; secret storage/revocation tests; static/release gate for live paths.
- **Acceptance criteria:** Only approved broker mode is enabled; live credentials/endpoints rejected; read-only adapters cannot submit; demo orders carry `BROKER_DEMO` and cannot touch virtual ledger; capabilities are declared/tested; disconnect/kill switch works; At-17..19 pass.
- **Exit conditions:** Owner approves activation; independent security review signs off; sandbox evidence retained; broker mode availability clearly shown in UI/health.

### Phase 12 — Quant Research and Backtesting

- **Objectives:** Deliver independent quant research: event-driven backtesting, candle-by-candle replay, walk-forward/OOS, parameter sensitivity, Monte Carlo, statistical validation, cost/execution modeling, performance analytics, and research UI.
- **Prerequisites:** Phases 3, 5, 6, 9, 10; D13-05/20; historical dataset manifests/licences; approved metrics/cost models; compute/storage budget.
- **Deliverables:** Research job service (Python/approved compute) with pinned environment; dataset manifests/splits (purge/embargo, point-in-time universe, survivorship handling where relevant); event-driven simulator reusing virtual-engine semantics where consistent; walk-forward/OOS; sensitivity; Monte Carlo; metrics (equity curve, drawdown, expectancy, profit factor, win/loss and R/R distributions, breakdowns by instrument/timeframe/session/regime, strategy comparison); trial registry; reproducibility hashes; look-ahead/leakage/repaint guards; backtest visualization; Quant Research/Backtesting Workspace UI; report export.
- **Dependencies:** Phase 10 engine/cost semantics; Phase 3 historical data; Phase 6 strategies.
- **Risks:** Look-ahead/leakage; overfitting/data mining; compute cost/time; dataset licence/quality issues; inconsistent engine semantics between backtest and virtual trading; Monte Carlo misinterpretation; survivorship bias; corporate actions/futures rolls.
- **Testing requirements:** AT-15/20/21; golden backtests; future-row access detector; split/embargo tests; trial registry tests; deterministic seed/reproducibility; performance/cost benchmarks; leakage red-team.
- **Acceptance criteria:** Backtests are reproducible from manifest hash; no decision uses unavailable data; results use the same cost/fill assumptions as virtual trading or declare differences; all trials recorded; visual reports show sample size/uncertainty; research code isolated from production strategy writes.
- **Exit conditions:** Reproducibility audit passes; compute budget approved; a strategy can traverse walk-forward/OOS to candidate promotion with evidence; owner accepts research UI.

### Phase 13 — Learning, Memory and Decision Replay

- **Objectives:** Implement episodic/semantic/strategy memory, decision-quality review vs outcome, controlled strategy evolution, calibration checks, drift detection, and complete historical decision replay/visualization.
- **Prerequisites:** Phases 6, 7, 8, 10, 12; immutable decision/signal/order/trade logs; D13-14/15/16 terminology; approved learning policy.
- **Deliverables:** MemoryRecord store (episodic/semantic/strategy) with provenance/confidence/version; learning pipeline (outcome evaluation, process-quality scoring, calibration/uncertainty, failure clustering); StrategyExperiment linkage; candidate promotion workflow (backtest → walk-forward → OOS → paper/forward → human review → promote/reject → rollback); drift/deterioration monitors; Decision Replay service (as-of snapshot, agent outputs, hypotheses, strategy, risk, decision, signal, order events, later outcome strictly separated by cutoff); replay UI with step timeline/as-of banner/no-future-data proof; Learning & Memory Center; audit exports.
- **Dependencies:** Phases 7, 8, 10, 12; replay data contract; approved memory retention (D13-18).
- **Risks:** Future leakage in replay; hindsight bias in reviews; memory pollution/hallucinated “lessons”; AI mutating production strategy; correlation/causation confusion; replay storage growth; immutability vs privacy deletion conflicts.
- **Testing requirements:** AT-20/25/26; replay-leak tests with future spikes; hash/rebuild tests; memory provenance tests; promotion/rollback state-machine tests; calibration tests (≥200 OOS outcomes before probability claims; uncertainty intervals); process-vs-outcome tests.
- **Acceptance criteria:** Replay shows only data known at cutoff (verified by access logs/tests); memory records trace to evidence and cannot overwrite history; promotion requires validation evidence + human approval; rollback works; calibration gate enforced; drift UNKNOWN states handled.
- **Exit conditions:** AT-20/25/26 pass; owner approves learning/promotion thresholds and memory policy; replay reviewed by independent reviewer.

### Phase 14 — Reliability, Security and Production Readiness

- **Objectives:** Harden and prove the system for release: security, privacy, resilience, observability, performance, backup/restore, operations, store compliance, documentation, and final acceptance.
- **Prerequisites:** Phases 2–13 as approved (Phase 11 conditional); production hosting/ops model; monitoring/on-call owner; privacy/legal review; store listing/declarations.
- **Deliverables:** Threat model validation/pen test (independent where possible); secret rotation drills; dependency/SBOM/licence audit; egress allowlist/guard verification; kill-switch drills; load/performance tuning; AT-23/24 recovery/restore evidence; audit-chain verification job; monitoring dashboards/alerts/runbooks; incident response contact/process; privacy policy/data-safety/Play financial & AI declarations; backup/retention jobs operational; disaster recovery plan; release checklist and staged rollout/rollback plan; user documentation/disclaimers; final traceability update and D15 re-review.
- **Dependencies:** All approved phases; hosting/ops decisions; store account and release process.
- **Risks:** Production-only misconfigurations; secret leakage at deploy; Play rejection; cost spikes; unowned alerts; restore failure discovered late; licence violations; live-boundary regression; unresolved S1/S2 defects.
- **Testing requirements:** Full regression + required AT suite on release candidate; load/soak; recovery/failover/DR; security/pen test remediation; backup exclusion test; accessibility manual audit; store pre-launch report; no-live boundary check in release artifact; observability alert tests.
- **Acceptance criteria:** No open S0/S1; S2 fixes or explicit owner waivers; AT-01..26 pass for approved scope (Phase 11 scenarios may be marked N/A only if broker mode not approved); release artifact static scan clean; restore verified; kill switches exercised; Play pre-launch report critical issues resolved; privacy/data-safety declarations accurate; performance targets met or approved waivers recorded; final D15 review closed.
- **Exit conditions:** Owner grants production-readiness sign-off for a defined release scope; all unresolved decisions for that scope are resolved or explicitly accepted with risk owner; rollback plan ready. This is separate from P2 authorization and occurs only after prior phases are approved.

## 12.4 Cross-phase quality gates

| Gate | When | Requirements |
|---|---|---|
| **G0 Blueprint acceptance** | End of Phase 1 | D13 gating decisions resolved/accepted; P1 reviewed; Phase 2 authorized |
| **G1 Design system & chart direction** | End of Phase 2 | Renderer spike evidence; identity/Keystore tests; no-live skeleton check; accessibility baseline |
| **G2 Data trust** | End of Phase 3 | AT-01..03; licensed feeds for approved asset classes; provenance/as-of queries; stale handling |
| **G3 Analysis correctness** | End of Phase 5 | Golden vectors; repaint/MTF as-of tests; blocked ICT terms not invented; applicability rules |
| **G4 AI safety & traceability** | End of Phase 7 | AT-07..09/26; schema rejection; budget/cost caps; deterministic fallback; provider policy approval |
| **G5 Signal integrity** | End of Phase 8 | AT-04..06; Gate 1 veto; no silent rewrite; duplicate prevention |
| **G6 Risk & virtual ledger** | End of Phase 10 | AT-10..16, AT-22/23; ledger balances; ambiguous intrabar flag; offline revalidation |
| **G7 Broker boundary** | End of Phase 11 (if approved) | AT-17..19; egress/credential/scope checks; demo/virtual isolation |
| **G8 Replay & evolution** | End of Phase 13 | AT-20/21/25; leak-free replay; promotion/rollback evidence |
| **G9 Production readiness** | End of Phase 14 | AT-24; security/DR/store/ops evidence; owner sign-off |

## 12.5 Roadmap risks and assumptions

| ID | Risk/assumption | Impact | Mitigation / trigger |
|---|---|---|---|
| R-01 | D13 gating decisions delayed (broker, data licences, AI policy, chart renderer, hosting) | Blocks phases 3/4/7/11 | Decide early; keep abstractions; build only unblocked vertical slices |
| R-02 | Dukascopy or other feed licence unavailable/restricted | Historical/live coverage gaps | Obtain written terms; keep provider-neutral schema; evaluate alternatives; mark asset class unavailable honestly |
| R-03 | Broker demo API semantics differ greatly or access denied | Phase 11 limited | Keep Phase 11 optional; local virtual remains primary; document capability gaps |
| R-04 | AI provider terms/capabilities change | Cost/compliance/quality | Router abstraction; re-evaluate at procurement; ZDR/paid-tier checks; deterministic fallback |
| R-05 | Chart renderer fails performance/overlay needs | UX rework | Early spike with hard benchmarks; hybrid/paid options with licence approval |
| R-06 | Undefined ICT/pattern terms | Cannot implement requested concepts | Blocked register; written user definitions required; do not guess |
| R-07 | Scope/cost of tick data/storage | Budget overrun | Asset-class/provider phasing; retention policy; sampled ticks where licensed |
| R-08 | Team lack of quant/Android depth | Quality/safety | Small vertical slices; golden tests; domain review; independent audits |
| R-09 | No-login identity recovery confusion | User data loss perception | Clear backup/reprovision UX; device verification; test restore flows |
| R-10 | Regulatory/Play policy changes | Release delay | Recheck terms at each phase; privacy/legal review; conservative claims |

## 12.6 P1 acceptance criteria for D12

- All 14 phases have objectives, prerequisites, deliverables, dependencies, risks, testing requirements, acceptance criteria, and exit conditions.
- Dependencies are explicit and match D03/D04/D05/D11.
- Phase 11 is conditional on owner approval; local virtual trading is not dependent on it.
- P1 boundary is explicit: no implementation has started; Phase 2 needs explicit approval.
- Gating decisions and cross-phase quality gates are traceable to D13/D11/D14.
