# D03 — System Architecture

| Field | Value |
|---|---|
| Deliverable | D03 — System Architecture |
| Date | 2026-12-15 |
| Status | Recommended architecture for review; unresolved choices remain in D13 |
| Related diagrams | `diagrams/00_system_context.mmd`, `diagrams/05_ai_agent_interaction.mmd`, `diagrams/06_data_flow.mmd`, `diagrams/13_erd.mmd` |

## 3.1 Architectural principles and constraints

1. **Safety is server-authoritative.** The Android client can calculate previews, but the backend owns risk approval, signal publication, virtual order validation, and execution simulation.
2. **Local-first, not local-authority.** Android caches charts, drawings, watchlists, signals, and positions. Safety-critical mutations go through the backend with idempotency keys and revalidation.
3. **One canonical domain.** Instruments, candles, ticks, decisions, signals, risk assessments, orders, and trades use one set of IDs, timestamps, precision rules, and state machines.
4. **No live execution path.** There is no live-order method on any read-only adapter. Demo adapters only target verified demo endpoints. Deployment rejects live broker endpoints and credentials.
5. **Replaceable edges.** Data feeds, AI providers, chart renderers, brokers, and push channels sit behind narrow contracts. Core domain logic does not import vendor SDK types.
6. **Deterministic core, probabilistic edge.** Indicators, structure detection, risk, decision policy, and virtual fills are deterministic and versioned. LLMs generate explanations, critiques, or research summaries under schema constraints.
7. **Event-sourced history.** Decisions, signals, risk assessments, orders, executions, and audit records are append-only. Mutable "current state" tables are projections that can be rebuilt.
8. **Modular first, distributed only on evidence.** Start with a modular backend and worker pool. Split into services when measured load, security isolation, or team ownership requires it.
9. **Offline honesty.** When a capability requires the network, it is shown as unavailable or stale, never simulated with fabricated data.
10. **Provider neutrality.** No single vendor is allowed to define the domain model or become an unexamined dependency.

### Fixed constraints from the brief

- Android primary client; phone and larger-screen layouts.
- No mandatory conventional login screen.
- No live trading; no real-money orders.
- Broker mode and broker/provider selection remain open.
- All timestamps stored in UTC; display in user-selected timezone.
- AI keys and broker secrets must never be embedded in the APK.
- All 36 Institutional Quant Chart System capabilities must be supported.
- External providers must not be assumed to have identical capabilities, coverage, or licences.

## 3.2 System context and deployment topology

### 3.2.1 Recommended logical topology

```mermaid
flowchart TB
    subgraph Client["Android Client (phone / tablet / foldable)"]
        UI["Jetpack Compose UI + Design System"]
        VM["ViewModels / UI state"]
        REPO["Repository layer: cache-first reads + outbox writes"]
        LOCAL[("Room + DataStore + Keystore")]
        CHART["Chart rendering engine (renderer chosen in Phase 2)"]
        UI --> VM --> REPO
        REPO <--> LOCAL
        UI --> CHART
    end

    subgraph Backend["FOT Backend (modular first)"]
        API["FOT Core API / BFF<br/>installs, sync, market data read models,<br/>signals, risk, virtual trading, brokers, AI gateway"]
        ING["Ingestion Workers<br/>feed adapters, validation, normalization"]
        QUANT["Quant/Backtest Workers<br/>event engine, walk-forward, Monte Carlo"]
        AIGW["AI Gateway Workers<br/>routing, validation, caching, cost control"]
        NOTIF["Notification Worker"]
        JOBS["Job Queue + Scheduler"]
        POLICY["Kill switches + policy config"]
        API --> JOBS
        JOBS --> ING
        JOBS --> QUANT
        JOBS --> AIGW
        JOBS --> NOTIF
        POLICY --> API
        POLICY --> AIGW
        POLICY --> JOBS
    end

    subgraph Data["Data Stores"]
        PG[("PostgreSQL / TimescaleDB<br/>canonical data, events, ledger, config")]
        OBJ[("Encrypted Object Storage<br/>Parquet history, backtest artifacts, redacted logs")]
        VAULT[("Secret Manager / KMS<br/>provider + broker secrets; never in APK")]
    end

    subgraph External["External Providers (backend egress only)"]
        MKT["Licensed market-data feeds"]
        BROKER["Approved broker READ_ONLY / DEMO endpoints only"]
        AI["Approved AI providers"]
        PUSH["FCM / push provider (optional)"]
        OBS["Observability / crash reporting"]
    end

    REPO -->|"HTTPS JSON, per-install token"| API
    API --> PG
    ING --> PG
    ING --> OBJ
    QUANT --> PG
    QUANT --> OBJ
    AIGW --> PG
    AIGW --> VAULT
    AIGW --> AI
    ING -->|"licensed feed credentials"| MKT
    API -->|"OAuth/consent, scoped tokens"| BROKER
    API --> VAULT
    NOTIF --> PUSH
    API --> OBS
    CHART -.->|"cache-first data"| REPO
```

### 3.2.2 Deployment units (recommended, hosting open)

| Unit | Responsibility | Scaling driver | Notes |
|---|---|---|---|
| **FOT Core API** | Client BFF, install auth, sync, market-data read models, decision/signal/risk/virtual-trading modules, broker connection manager, AI gateway entry | Concurrent requests, sync size, SSE/WebSocket connections | One deployable module set at first; single region; stateless instances behind load balancer |
| **Ingestion workers** | Provider adapters, streaming termination, catch-up, validation, normalization, DQ events | Feed count and tick/candle volume | Separate queue/worker from API; backpressure and per-provider isolation |
| **Quant workers** | Backtest, walk-forward, Monte Carlo, sensitivity, large feature builds | CPU/RAM, job length | Isolated from API; strict timeouts; bounded concurrency; no live provider calls during deterministic replay |
| **AI gateway workers** | Provider calls, schema validation, caching, cost accounting, fallback | AI request rate and provider latency | Only unit with AI egress and AI keys; kill switch can disable egress |
| **Notification worker** | Alert evaluation, delivery, retries, dedupe | Alert volume | Minimal payloads; delivery failure does not alter signal state |
| **PostgreSQL (+ optional TimescaleDB)** | Canonical relational/time-series store, event log, ledger, job queue initially | Storage, IOPS, connections | PITR/WAL archiving; read replica optional after measuring load |
| **Object storage** | Licensed raw/normalized Parquet, backtest artifacts, redacted AI payloads, encrypted backups | Storage/egress | Private buckets, lifecycle rules, encryption at rest, no public URLs |
| **Secret manager / KMS** | Provider, broker, signing, and backup keys | Access rate | Separate per environment; rotation; audit; KMS unavailable ⇒ privileged calls fail closed |
| **Android app** | Offline-first UI, local cache, drawings, chart rendering, preview calculations | Device | No provider keys; no direct DB/object-store access; no live broker endpoints |

Deployment choices (cloud vendor, region, single-tenant vs shared) are **UNDECIDED** (D13-08). The design does not require Kubernetes or microservices for the initial design partner/private stage.

### 3.2.3 External dependency boundary rules

- Market data, AI, broker, push, and observability traffic goes out from backend egress only. The exception is crash/error SDK traffic from the Android app, which is still governed by redaction and privacy policy.
- Egress allowlists restrict broker adapters to approved demo/read-only hosts. Live broker hosts are not resolvable/allowed in product environments.
- A provider failure is isolated per adapter/feed; it does not take down unrelated assets or the local workspace.
- No external service is added only because it is popular. Each entry in D08 states its value, failure behavior, fallback, and cost.

## 3.3 Subsystem responsibilities, boundaries, and data ownership

| # | Subsystem | Owns (source of truth) | Reads / consumes | Must not own |
|---|---|---|---|---|
| 1 | **Market Data Engine** | Provider registry, feed mappings, canonical candles/ticks/snapshots, market sessions, data-quality events | Licensed provider APIs, instrument master, calendars | Strategies, signals, orders, AI judgments |
| 2 | **Market Intelligence Engine** | Analysis records, feature snapshots, regime records, hypothesis evidence, detector outputs and their rule versions | Canonical market data, instrument metadata, sessions, cross-asset data | Raw provider payloads, final decisions, risk overrides |
| 3 | **Chart & Visual Intelligence** | View state, drawings, overlay presentation specs, chart layout config, annotation objects | Canonical data/read models, analysis overlays, signals, orders, replay snapshots | Raw data truth, signal state, risk rules |
| 4 | **Strategy Intelligence Engine** | Strategy identities, immutable versions, applicability decisions, reliability tracking, conflicts | Features/regimes, research results, policy config | Market data truth, live production edits without approval |
| 5 | **Quant Research Engine** | Experiment specs, backtest results, split manifests, Monte Carlo artifacts, cost scenarios | Canonical history, strategy versions, instrument specs, fill/cost models | Production signals, live account state |
| 6 | **AI Cognitive System** | Agent run records, prompts/schemas/versions, model routing state, validated AI outputs | Structured evidence packages, provider catalog/metadata, task policy | Canonical market data, risk outcomes, final decision authority |
| 7 | **Decision Intelligence Engine** | Decision snapshots, policy version references, outcomes, confidence components | Analysis, strategy selection, hypotheses, critic findings, risk assessments | Raw data, free-form model authority |
| 8 | **Risk Intelligence Engine** | Risk policy versions, deterministic assessments, limit calculations, veto outcomes | Trade plan, account/ledger projection, exposure, freshness/spread/calendar data | AI discretion, user convenience, signal promotion |
| 9 | **Signal Provider System** | Signal identity, immutable versions, status events, expiry/invalidation, publication records | Confirmed decisions, risk PASS/WARNING, data snapshots, notification preferences | Market data, execution fills, mutable history |
| 10 | **Virtual Trading Engine** | Virtual accounts, order intents, order state events, executions, positions projection, trades, simulated ledger, price/fill model declarations | Confirmed signal version, TradePlan, risk assessment, price/quote/candle feed, instrument specs, cost presets | Broker credentials, live endpoints, historical signal definitions |
| 11 | **Broker Integration System** | Broker registry, adapter capabilities, connection metadata, consent/scopes, health, broker demo state | Approved broker APIs, backend secret vault, instrument master | Shared market-data backbone, FOT virtual ledger, live execution |
| 12 | **Memory, Learning & Audit** | Episodic/semantic/strategy memory, decision-quality evaluations, audit event chains, model/run provenance | Decisions, outcomes, reviews, experiments, all subsystem events | Rewriting history, direct production strategy changes |

**Supporting platform capabilities** (not separate business subsystems): install identity and auth, sync/backup, notifications, observability, configuration/kill switches, and admin auditing.

### 3.3.1 The twelve subsystems as one pipeline

The system uses a staged pipeline with feedback loops:

`Market Data → Market Intelligence → Strategy Selection → Decision + Adversarial Review → Risk Gate → Signal Provider → Trade Plan + Risk Gate → Virtual Order → Position/Trade → Review + Learning → Strategy/Memory (versioned, controlled)`

The AI layer does not sit "above" the pipeline as an unrestricted controller. It supplies structured, schema-validated analysis to deterministic stages. The Risk Engine sits beside every publication/execution gate and holds veto authority. Learning writes proposals and memory candidates; it cannot directly edit production policy or history.

## 3.4 Android application architecture

### 3.4.1 Technology evaluation

| Area | Recommended baseline | Why | Constraints / alternatives |
|---|---|---|---|
| Language | **Kotlin** | Official Android language; coroutines/Flow; good Compose integration | Pin Kotlin/AGP/Compose versions together; verify at Phase 2 kickoff |
| UI | **Jetpack Compose** | Declarative responsive UI; easier design-system components; adaptive layouts | Use a custom FOT theme, not default Material styling. Compose is not a chart renderer by itself. |
| Navigation | **Navigation Compose with type-safe routes** | Deep links for notifications, state restoration, predictive back | Design back behavior per screen; avoid hidden nested navigation state. |
| Local structured data | **Room / SQLite** | Typed queries, migrations, Flow integration, offline cache/outbox/drawings | Not encrypted by default. Use SQLCipher only if local sensitive relational data is kept; evaluate licence/performance. |
| Key-value preferences | **DataStore** | Async, typed, transactional; avoid SharedPreferences for new state | Not encrypted by default. Small secret payload may use Keystore/Tink-backed encryption; never store broker/provider admin secrets. |
| Secure keys | **Android Keystore** | Non-exportable keys, hardware-backed when available; root of per-install credential | Do not rely on deprecated `EncryptedSharedPreferences`/Security Crypto for new work. Check hardware backing; handle key loss by reprovisioning. |
| Background work | **WorkManager** | Persistent, deferrable sync/retry jobs; OS-friendly | No continuous price-monitoring service. Android 16 job quotas/Doze apply. Use FCM wake-up for alerts if approved. |
| REST client | **Retrofit + OkHttp** | Mature, testable; interceptors for auth/redaction | Pin versions; certificate/transparency policy; never log tokens. |
| Realtime client | **OkHttp WebSocket/SSE to FOT backend only** | Optional live read-model updates from FOT API | Do not connect Android directly to provider feeds. Fallback to polling/WorkManager. |
| Offline-first | **Cache-first repositories + durable outbox** | Stored charts/drawings/notes work offline; writes survive temporarily offline | Safety-critical writes are never executed locally; they queue for revalidation. |
| Background streaming | **Not used for trading** | OS limits and battery make always-on monitoring unreliable; prevents implied live protection | Short user-initiated foreground refresh only if needed; design not dependent on it. |
| Chart renderer | **Renderer-neutral contract; spike before selection** | Avoid locking the product to a library before measured tests | Candidates: Vico, MPAndroidChart, SciChart, Lightweight Charts WebView. See §3.7. |

### 3.4.2 Application layers and state flow

```mermaid
flowchart LR
    Compose["Compose Screen"] --> State["UiState (sealed states: Loading, Content, Empty, Error, Offline, Warning)"]
    Compose --> Intent["User intents"]
    Intent --> VM["ViewModel"]
    VM --> UC["Use cases (pure Kotlin)"]
    UC --> Repo["Repositories"]
    Repo --> Local[("Room / DataStore")]
    Repo -->|"cache-first read"| Remote["FOT Core API (Retrofit)"]
    Repo -->|"durable outbox"| Outbox[("Outbox table")]
    Outbox --> Worker["Sync Worker (WorkManager)"]
    Worker --> Remote
    Remote -->|"server events / pages"| Repo
```

**Rules**

1. Every screen exposes explicit `Loading`, `Empty`, `Error`, `Offline`, `Warning`, and `Content` states (or a documented subset where a state cannot apply).
2. Read paths are cache-first. The UI displays the cache's `as_of` and `quality_state`.
3. Mutation paths that affect signals, risk, orders, or sync are submitted as idempotent commands to the backend. If offline, they are stored in an outbox with state `QUEUED_OFFLINE` and shown as pending. On reconnect, they are revalidated; stale commands are rejected with reasons.
4. Small preview calculations (for example an indicative position-size preview or chart indicator preview) may run locally in Kotlin. They are labeled **Indicative** and never become the authoritative decision. Server contract vectors keep them aligned.
5. No provider keys, broker secrets, or AI keys exist in the app package, resources, logs, or build configuration.
6. Suggested initial packaging is feature-oriented (`feature/workspace`, `feature/signals`, `feature/virtual`, `feature/research`, `feature/risk`, `feature/settings`) with shared `core/model`, `core/network`, `core/database`, `core/designsystem`, `core/chart`. Do not split into many Gradle modules until build times or team ownership justify it.

### 3.4.3 Offline and background constraints

- Assets, icons, fonts, and WebView chart bundles (if hybrid) are packaged locally and served via approved loaders (for example `WebViewAssetLoader`), never from `file://` or remote script injection.
- The app uses edge-to-edge layout and predictive back (Android 16+ behavior). Larger screens (sw ≥ 600dp) must be resizable and support adaptive layouts; orientation lock is not a design strategy.
- No exact-alarm permission and no continuous foreground service are assumed for market alerts. Push wake-up is optional and uses a minimal payload that triggers a server fetch.

## 3.5 Backend architecture

### 3.5.1 Why a backend is required

An Android-only app cannot safely or legally satisfy the full scope:

- Provider and broker secrets cannot live in the APK.
- Licensed feeds must be terminated, cached, normalized, and access-controlled server-side.
- Heavy backtests/walk-forward/Monte Carlo jobs exceed phone limits and must be reproducible.
- AI provider keys and budgets require server-side mediation and auditing.
- Multi-provider orchestration, global dedupe, rate limits, and egress control require a trusted server boundary.
- Encrypted backups, sync, notifications, and observability need server components.

### 3.5.2 Recommended backend shape

**Recommendation (not approved): a modular monolith with isolated worker pools.** One codebase, one primary deployable for the API, and separate worker processes for ingestion, quant, AI gateway, and notifications. Modules communicate through explicit in-process interfaces and database transactions; async work uses a durable job queue (initially PostgreSQL-backed, upgraded to a dedicated queue if measurements justify it).

| Module | Main responsibilities | Important boundaries |
|---|---|---|
| Install & Auth | Silent install registration, per-install credentials, token rotation/revocation, role/kill-switch authorization, optional attestation signal | Secrets never returned to client; no conventional login screen required |
| Market Data | Provider/feed registry, instrument mapping, ingestion contracts, canonical store, DQ events, snapshot manifests | Provider SDK types never leave adapter modules |
| Intelligence & Strategy | Feature/detector registry, runs, regime, strategy versions, eligibility, hypotheses | Deterministic code versions recorded; no AI direct mutation |
| Decision & Risk | Deterministic decision policy, risk policy engine, confidence components | Risk is a pure module with golden vectors; no I/O to AI/broker |
| Signals & Virtual Trading | Signal versions/events, TradePlan, virtual accounts, order state machine, fills, ledger, trades | All append-only; idempotent command endpoints |
| Broker Integration | Adapter registry, capability discovery, consent, connection manager, health, endpoint guards | READ_ONLY adapters have no submit method; DEMO adapters are demo-allowlisted |
| AI Gateway | Provider adapters, routing, redaction, schema validation, caching, budgets, run logs | Only module with AI keys; no raw chain-of-thought storage; kill switch |
| Research Jobs | Backtest engine, datasets, split manifests, Monte Carlo, artifacts | Cannot call live broker/AI; reads immutable snapshots |
| Memory & Audit | Event chain, decision quality, memory promotion, retention, audit queries | AI has no write access to audit history |
| Sync & Notification | Paginated sync/feed, outbox command handling, alert evaluation, push worker | Minimal push payloads; delivery failure decoupled from signal state |
| Config & Operations | Versioned policies, kill switches, provider activation, feature flags | Role-gated, audited, no secrets in config API |

### 3.5.3 API style and contracts

- **Transport:** HTTPS/TLS for client↔backend; JSON with explicit schema versions for external contracts. Internal worker messages may use JSON or Protobuf, but every message has a schema version and correlation ID.
- **Authentication:** per-install credential (see D10 §10.2) for app requests; service-to-service credentials from secret manager; admin/kill-switch actions need a separate role/device-auth gate.
- **Commands:** idempotent mutation endpoints accept `Idempotency-Key`, return the resulting resource and canonical version. Retries return the same result.
- **Reads:** paginated, ETag/version based, with explicit `as_of`, `data_quality`, and `source_feed` metadata. No endpoint hides staleness.
- **Error envelope:** stable error code, human-readable message, retryable flag, correlation ID, and details that do not leak secrets.
- **Versioning:** additive changes preferred; breaking changes require a new API/schema major version and a migration window.

### 3.5.4 Backend alternatives considered

| Option | Advantages | Disadvantages | Verdict |
|---|---|---|---|
| One modular monolith + workers | Simple deploy/transactions; one domain model; enough for private/small user base; easy audit | Scaling is coarser; failure domain larger until modules isolated | **Recommended first** |
| Microservices per subsystem | Independent scaling/ownership | Network/transactions/ops/debug complexity; more failure modes; premature for an unvalidated product | Not recommended initially |
| Serverless functions only | Elastic, low idle cost | Poor fit for long backtests, stream ingestion, stateful ledger transactions, local model workers | Not suitable as sole backend |
| Android-only, no backend | Simplest | Cannot protect secrets, meet licensed data/AI/backtest/backup requirements | Rejected |

## 3.6 Quant engine architecture

### 3.6.1 Comparison

| Option | Strengths | Weaknesses | Fit |
|---|---|---|---|
| Native Kotlin engine on Android | Offline, fast UI previews, one language | Hard to share with Python data/quant stack; device limits; duplicated rules risk drift; updates require app release | Use only for non-authoritative preview calculations |
| Python research service/worker | Best ecosystem (pandas, NumPy, SciPy, statsmodels, TA-Lib, Polars, DuckDB, PyArrow); fast research iteration; easy statistical validation | Runtime performance needs care; GIL/async constraints; packaging/supply-chain discipline; separate service | **Recommended for canonical quant/backtest workers** |
| C++/Rust extension | Maximum performance | Higher development and maintenance cost; fewer quant libraries | Add only for a measured hotspot |
| Full external engine (for example LEAN) | Multi-asset event-driven engine, active, Apache-2.0 | Operationally heavier; contains live-trading concepts we must exclude; custom rules/fill state machine integration effort; Docker/desktop footprint | Evaluate as alternative for research; not initial default |

### 3.6.2 Recommended hybrid split

- **Canonical deterministic engines (backend, Python):** virtual order state machine, fill/cost models, risk engine, decision policy, and backtest event clock. Sharing one Python kernel between research and virtual trading reduces semantic drift.
- **Android:** read-only presentation, chart overlays, and clearly labeled indicative previews. Any preview calculation that matters is covered by shared golden vectors generated by the backend.
- **Quant jobs:** immutable dataset snapshots + strategy version + cost/fill model + seed ⇒ reproducible result manifest. Workers cannot read data newer than the simulated clock.
- **Look-ahead guard:** every feature series and lookup returns data keyed by `known_at`/`available_at`; the backtest clock exposes only events at or before the current decision time. Access to future rows raises an error and is logged.

Detailed quant correctness and bias-prevention requirements are in D05 §5.11 and D11 (AT-21).

## 3.7 Chart engine and rendering strategy

### 3.7.1 Renderer-neutral contract

The chart is split into two layers:

1. **Chart truth and data model** (backend + shared Kotlin domain): canonical candles, feeds, quality flags, annotations, signals, orders, replay snapshots, coordinate transforms, session bands, and persistence rules.
2. **Chart renderer adapter**: draws the view model and returns user interaction events (crosshair, drawing edits, zoom/pan). It never owns raw data, signal state, or history.

This lets FOT replace or combine renderers without corrupting history (requirement `CHT-038`).

### 3.7.2 Renderer comparison

Facts below were checked in December 2026 via official repositories/docs; versions and prices must be re-validated at Phase 2 kickoff.

| Option | Licence / cost | Android fit | Strengths | Limitations / risks |
|---|---|---|---|---|
| **Vico 3.4.x** | Apache-2.0, free | Compose-first; native; minSdk 24 in v3.4.0 | Clean Compose API, candlestick layer, custom layers, active maintenance | Smaller built-in chart catalogue; must benchmark high bar counts and drawing/multi-pane UX |
| **MPAndroidChart 4.0.1** | Apache-2.0, free | Native Android Views with Compose wrapper; recent v4 rewrite | Broad chart types, candlestick/combined, revived maintenance | 4.x rewrite is new; View interoperability; markers/drawing layer custom work |
| **SciChart Android 4.8.x** | Commercial; listed around $1,349/developer/year at research time | Native OpenGL ES View | Strong performance, financial annotations/drawing tools | Cost; licence key handling; vendor lock-in; no community edition |
| **TradingView Lightweight Charts Android wrapper** | Apache-2.0, free (verify versions) | WebView + JS bundle | Strong financial chart UX, streaming, Apache-2.0 | WebView memory/battery/lifecycle; JS bridge and CSP security; wrapper version lags core |
| **TradingView Advanced Charts** | Proprietary; free only under specific contract/branding terms | WebView | Full TradingView feature set | Not open source; free-use restrictions (public/free offerings); legal review required |
| **Highcharts/Highstock** | Commercial (personal/education free; business paid) | WebView wrapper | Mature stock features, accessibility/export | Licence cost + hybrid wrapper overhead; commercial/internal use requires paid licence |
| **Custom Compose Canvas** | No library fee | Native Compose | Full control | You own axes, zoom, gestures, accessibility, performance, drawing tools; not recommended for full institutional chart scope |

### 3.7.3 Recommendation (not a final selection)

- Keep the chart contract renderer-neutral.
- Run the Phase 2 spike (`CHT-039`) with **Vico**, **MPAndroidChart**, and **Lightweight Charts WebView** on 30k–100k bars, drawings, overlays, 2/4 panes, low-end Android device, offline assets, and accessibility table mode.
- Choose a native renderer by default if it meets measured targets. Consider **SciChart** only if measured native gaps are material and the licence budget is approved. Consider **Lightweight Charts** if TradingView-like behavior and WebView are acceptable.
- **Final renderer choice is UNDECIDED (D13-05).** This blueprint does not lock it.

## 3.8 Integration boundaries and interface contracts

Every interface below is versioned. "Timeout" values are proposed defaults; they must be tuned per deployment and covered by tests. All error responses use the stable error envelope and correlation ID.

| ID | Interface & owner | Inputs → outputs | Data format & validation | Error handling, timeout, retry | Versioning & security |
|---|---|---|---|---|---|
| **IF-01** | **Android UI → FOT Core API** (Core API owner) | User commands/queries → read models, command results, sync pages | HTTPS JSON + schema version; request validation; idempotency key on commands; pagination/ETag | 4xx not retried (except 409/429 per policy); 5xx/timeouts retried with jitter only for idempotent reads/commands; default request timeout 15 s (long jobs return job ID) | API major/minor version; per-install bearer token; TLS; no secrets in payloads; rate limits |
| **IF-02** | **Market Data → Intelligence/Strategy/Quant** (Market Data owner) | Canonical candles/ticks/snapshots/quality DQ metadata → snapshot ID + manifest hash | Immutable snapshot contract; decimal strings for prices; UTC timestamps; completeness/quality required | If snapshot missing/degraded: consumer returns NO_DECISION/UNAVAILABLE, no "best effort" data; synchronous read with 2 s timeout | Schema/version on snapshot; feed-scoped data; backend-only read; no mixing feeds |
| **IF-03** | **Market Intelligence → Chart overlays** (Intelligence owner) | Detections/hypotheses/evidence → overlay objects | Overlay JSON schema (anchor time/price, style enum, evidence ref, rule version) validated; no executable style/code | If an overlay fails validation, reject it and keep chart usable; no timeout (stored read model) | Overlay schema version; analysis/rule version; read-only rendering; size caps |
| **IF-04** | **Strategy Engine → Quant Research** (Strategy owner / Quant owner) | Strategy version + parameters + dataset manifest + cost model → experiment/backtest results | Immutable `StrategyVersion` spec JSON + Parquet dataset refs; schema + hash validation; parameter schema check | Invalid spec fails fast; job timeout by budget; retries only infra failures, never a completed result; 24 h job cap proposed | Strategy semver/spec hash; dataset hash; code version; isolated worker; no live calls |
| **IF-05** | **AI Orchestrator → Agent/Provider Router** (AI Gateway owner) | Task class, evidence package, schema, budget/caps, data-policy context → validated structured output + run metadata | JSON Schema per task; input redaction allowlist; size/token limit; no raw credentials/account secrets | Schema/timeout/429/5xx errors mapped; max 2 attempts; no retry on non-idempotent over-budget; timeout 30–90 s per task class | Prompt/schema/model versions; provider allowlist; backend-only; secrets in vault; kill switch |
| **IF-06** | **AI Provider Router → External AI providers** (AI Gateway owner) | Prompt/messages + schema + parameters → provider response + usage/errors | Provider-native or normalized JSON; no tools with side effects; redaction before send; image size limits | Backoff with jitter on 429/5xx; honor Retry-After; max 1 fallback; circuit breaker; fail closed to UNAVAILABLE | Provider API versions/model snapshots pinned; egress allowlist; cost/budget guard; audit every call |
| **IF-07** | **Decision Engine ↔ Risk Engine** (Risk Engine owns assessment) | Decision candidate (levels, size inputs, strategy, costs, data snapshot) → deterministic RiskAssessment | Pure JSON/struct contract; decimals/units explicit; policy inputs versioned; golden-vector tests | Risk must return within 1 s or UNKNOWN; UNKNOWN blocks; no retry with altered inputs except fresh assessment | Risk policy version + hash; no AI inputs to risk verdict; role-free internal module; full audit |
| **IF-08** | **Signal Provider → Virtual Trading** (Signal provider owns versions) | Confirmed SignalVersion + TradePlan + fresh RiskAssessment → validated virtual order command | Signed/versioned IDs + content hash; plan must reference exact signal version; instrument specs; idempotency key | Reject if signal expired/invalidated/not PASS or plan hash mismatch; DB transaction; no automatic retry of rejected business rules | Signal/plan/risk version IDs; backend-only; idempotency; append-only events; venue label |
| **IF-09** | **Virtual Trading ↔ Market Data / Price source** (Virtual engine owner; feed owner) | Feed ID, quote/candle/tick reference, fill model ID → price events/fill evidence | Canonical price event schema; bid/ask/last/mid labeled; tick coverage flag; timestamp/known-at validation | If stale/gapped: order rejected or parked per policy; ambiguous intrabar flagged; default fill timeout/expiry; no silent synthetic price | Model/config hash + feed provenance; backend-only; immutable execution evidence |
| **IF-10** | **Broker Adapters ↔ Core / Credential Vault** (Broker Integration owner) | Scoped credentials, consent, capability manifest, read/demo requests → normalized account/broker read models and demo events | Adapter DTOs only inside adapter; canonical normalized DTOs outward; capability declaration required; demo endpoint check | Connection failures mapped; backoff/reconnect for reads; demo order errors never auto-retried blindly; read timeout 10 s, stream idle 30 s | Adapter version + capability set; mode READ_ONLY/DEMO encoded; egress allowlist; audit; no live creds |
| **IF-11** | **Memory/Audit ↔ All subsystems** (Audit owner) | Domain events (decision, signal, order, fill, AI run, policy change, broker event) → append-only audit records | Event envelope schema (event ID, type, actor, entity, occurred_at, recorded_at, payload hash, prev_hash); validation of required fields | Critical mutation fails if audit append fails where policy requires; async audit for non-critical with outbox; no retry that duplicates event IDs | Event schema version; hash chain; append-only DB role; redaction; retention/legal hold |
| **IF-12** | **Sync/Backup ↔ Android & Core** (Sync owner) | Outbox commands, cursor/page requests, backup manifests → accepted/rejected commands, pages, restore results | Versioned sync envelope; per-entity versions; idempotency keys; backup manifest hashes; encrypted keys excluded | Conflict returns conflict envelope with both versions; retry safe; wrong backup key fails closed with no partial restore | Sync/backup schema version; per-install auth; TLS; backup encryption; retention policy |
| **IF-13** | **Quant Worker ↔ Core job API** (Quant owner) | Job request (experiment/run config hash) → status/artifacts/metrics | Job spec JSON + immutable dataset refs; result manifest JSON + Parquet artifact refs; validation of hashes | Queue retries only transient infra failures; deterministic job errors returned as failure; cancellation propagates; 24 h cap | Job schema version; code/dataset/model hashes; isolated credentials; no live provider/broker egress |
| **IF-14** | **Chart Renderer Adapter ↔ Chart data/overlay contract** (Chart owner) | Chart view model (bars, overlays, sessions, markers, viewport) ↔ renderer draw commands + UI events | Renderer-neutral JSON/spec; coordinate anchors validated against instrument/timeframe; no raw provider payloads passed to WebView | Renderer failure isolated per pane; fallback table view; bridge message timeout 2 s; reject unknown commands | Contract version independent of renderer; WebView CSP/no remote scripts; no secrets in JS bridge |
| **IF-15** | **Notification Service ↔ Android/Push providers** (Notification owner) | Alert rule + approved minimal payload → push delivery / in-app notification record | Notification schema; payload max 4 KB and no secrets; required deep link IDs validated | Provider errors classified; exponential backoff for transient; token invalid deactivated; failure never changes signal/order state | Provider adapter version; per-install mapping; TLS; permission/data-safety compliance; audit attempts |

### 3.8.1 Canonical identifiers and data conventions

- Internal IDs: UUIDv7 (time-ordered) for new records; natural unique constraints for dedupe and scientific reproducibility.
- Prices/quantities: decimal strings in APIs and decimal types in storage; never binary floating point for money or order quantities. Floating point is allowed only inside numerical research models where precision requirements are declared.
- Timestamps: ISO 8601 UTC at API boundaries; `timestamptz` or UTC-normalized storage; explicit `event_time`, `known_at`, `ingested_at`, `recorded_at` as relevant.
- Enums: lowercase snake_case with explicit `UNKNOWN`/`UNAVAILABLE` where honest uncertainty is possible. Do not overload `null` to mean both "none" and "not known".
- Event envelope: `event_id`, `event_type`, `schema_version`, `occurred_at`, `recorded_at`, `actor`, `entity_type`, `entity_id`, `correlation_id`, `causation_id`, `payload`, `payload_hash`.
- Every API and schema has a version; backwards-incompatible changes require a new major version.

## 3.9 Runtime flows and failure handling

### 3.9.1 Core analysis-to-signal flow

1. **Data ready check:** market-data snapshot is sealed with feed IDs, quality state, gaps, and known-at manifest.
2. **Deterministic analysis:** features, structure, regime, volatility, sessions, and applicable detector versions run in workers/core.
3. **Strategy applicability:** Strategy Engine filters candidates by instrument, timeframe, regime, data quality, health, and conflict rules.
4. **Hypotheses:** scenario set is built with evidence, contradictions, missing evidence, invalidation, and confidence; UNKNOWN is allowed.
5. **Selective AI review:** orchestrator calls only the agents/tasks needed. The critic runs for ENTER candidates or borderline conflicts. Each output is schema-validated and logged.
6. **Decision policy:** deterministic Final Decision Engine produces ENTER/WAIT/REJECT/NO_DECISION.
7. **Risk gate 1:** if ENTER, Risk Engine validates publication-level constraints. Only PASS may publish an ACTIVE signal; WARNING is review-only or blocked per policy; BLOCKED/UNKNOWN stop publication.
8. **Signal publication:** immutable `SignalVersion` + events + overlay + optional notification.
9. **Human review + trade plan:** user reviews confirmed signal, enters/accepts TradePlan, calls risk gate 2.
10. **Virtual order:** idempotent command → state machine → fills per declared model → ledger/position → trade close → review → learning.

### 3.9.2 Subsystem failure behavior summary

| Failure | Immediate behavior | User-visible behavior | Recovery |
|---|---|---|---|
| Market data gap/stale feed | DQ event; dependent analysis/risk = UNKNOWN; block new ENTER/orders on that feed | STALE/DEGRADED badges; feed status; cached chart clearly labeled | Reconnect/backfill; revalidate; never overwrite history silently |
| Provider adapter outage | Isolate adapter; other feeds/assets continue; circuit breaker | Feed unavailable; related features disabled | Backoff/reconnect; adapter health check |
| AI provider timeout/invalid output | Reject output; optional approved fallback; record run error; no fabricated text | "AI analysis unavailable" or fallback model label | Retry per policy; capability resumes when healthy |
| Risk Engine unavailable | Return UNKNOWN/block; no publication or order | Risk unavailable banner; controls disabled | Fail closed until engine restored; never bypass |
| Signal expired/invalidated | Append status event; block new plan/order; existing orders handled by policy | Status change, reason, timestamp | New signal requires new decision; old record immutable |
| Virtual order rejected/ambiguous fill | State REJECTED/FAILED or flag AMBIGUOUS_INTRABAR; ledger unchanged or conservative fill recorded | Clear reason and model assumption | User can create a new plan; no mutation of history |
| Broker read-only/demo connection failure | Mark connection UNAVAILABLE; unrelated local virtual trading continues | Broker screen shows error/health; no retry loops visible | Reconnect/relink; audit |
| Backend/DB outage | API fails; Android uses cache; queued commands wait | Offline banner, as-of labels; queued vs blocked actions | Failover/restore; revalidate queue; sync |
| Crash mid-transaction | DB rollback; idempotent retry returns prior result if committed | No partial order/trade; recovered state shown | Integrity check; resubmit only if not committed |
| Audit append failure | Critical mutation rejected where policy requires; non-critical queued | Action fails with incident reference | Restore audit store; replay outbox safely |

### 3.9.3 Kill switches and degraded modes

Kill switches exist at the configuration/policy layer and are audited:

- `simulated_trading_enabled`: blocks new virtual order creation/approval; existing positions remain visible and manageable; pending orders parked/cancelled per policy.
- `signal_publication_enabled`: blocks new ACTIVE publication; existing signals and history remain viewable.
- `cloud_ai_enabled`: blocks AI egress; deterministic analysis continues where policy allows; AI panels show UNAVAILABLE.
- `data_provider_enabled:<feed>`: disables one feed; charts for that feed show unavailable; other feeds continue.
- `broker_adapter_enabled:<adapter>`: disables a broker adapter; read-only/demo features unavailable; local virtual continues.

Kill switches are server-side, role-gated, and cannot be overridden by the client or an AI agent.

## 3.10 Architecture decisions and trade-offs

| Decision | Status | Choice in this blueprint | Why | Alternative / revisit trigger |
|---|---|---|---|---|
| No live execution | CONFIRMED | Absent from architecture | Non-negotiable product boundary | None |
| Client/backend split | RECOMMENDED | Offline-first Android + modular backend | Secrets, licensed data, quant, AI, broker mediation | Revisit only if offline-only privacy mode becomes a separate product |
| Backend topology | RECOMMENDED | Modular monolith + isolated workers | Lowest ops for current scope; clear module boundaries | Split ingestion/quant/AI when load or security isolation demands |
| Backend language | RECOMMENDED | Python/FastAPI core + workers | Best quant/statistics ecosystem; shares deterministic kernel with backtests | Kotlin backend if a larger Kotlin team exists and quant stays in Python |
| Android | RECOMMENDED | Kotlin + Compose; Compose-first packages | Official, adaptive, testable | Native Views for renderer adapters only where needed |
| Quant engine | RECOMMENDED | Backend Python canonical; Android previews non-authoritative | Avoids dual-authority drift; research ecosystem | C++/Rust hotspot only if measured |
| Chart renderer | UNDECIDED | Renderer-neutral contract; spike Vico/MPAndroidChart/Lightweight Charts | Avoid premature lock-in; costs vary | D13-05 after measured spike |
| Broker integration | UNDECIDED | Provider-neutral adapters; modes separated; local virtual default | No broker selected; safety and licence clarity | D13-01/02 before Phase 11 |
| Market-data vendor | UNDECIDED | Per-asset licensed adapters; no single-provider assumption | Coverage/licence vary | D13-03/04/17 |
| AI deployment | UNDECIDED | Hybrid local/deterministic-first + backend cloud gateway recommended | Cost, privacy, availability | D13-06/07 |
| Credential model | RECOMMENDED | Backend secret manager + per-install Keystore-bound credential | No login screen but secure backend access | D13-09 if multi-device sync requires pairing |
| Sync/backup | UNDECIDED | Local-first + encrypted export; optional backup; pairing later | Avoid backing up Keystore secrets | D13-09/18 |
| Database | RECOMMENDED | PostgreSQL (+Timescale if needed) + object storage | Relational integrity + time-series + artifacts | Dedicated TSDB only after measurement |

## 3.11 P1 acceptance criteria for D03

- All twelve subsystems have an owner, data ownership, and explicit non-responsibilities.
- Android, backend, quant, chart, and interface boundaries are specified.
- Every technology named in prompt §10.1 is evaluated.
- The backend responsibilities in prompt §10.2 are assigned.
- The quant-engine comparison and chart-renderer comparison include trade-offs and do not make an unapproved final choice.
- At least the 15 required interfaces specify owner, inputs, outputs, format/validation, errors/timeouts/retries, versioning, and security.
- Failure behavior is defined for each major subsystem and for offline mode.
- No-live-execution and credential boundaries are explicit at the architecture level.
