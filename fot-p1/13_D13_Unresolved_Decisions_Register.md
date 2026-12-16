# D13 — Unresolved Decisions Register

| Field | Value |
|---|---|
| Deliverable | D13 — Unresolved Decisions Register |
| Date | 2026-12-15 |
| Canonical register | `registers/decision_register.csv`, `registers/decision_register.json`, `registers/decision_register.md` |
| Count | 20 decisions (D13-01 to D13-20) |
| Status | **All 20 are UNDECIDED.** Recommendations are architectural proposals, not approvals. |

> No item in this register is approved by appearing in the blueprint. Each decision stays `UNDECIDED` until the owner records a decision (choice, scope, date, owner, and any conditions) in an updated decision log. Options, costs, and provider facts were researched on 2026-12-15 and must be rechecked at procurement.

## 13.1 Decision governance

### 13.1.1 Status model

| Status | Meaning | Effect on blueprint/implementation |
|---|---|---|
| **UNDECIDED** | No owner approval recorded | Blueprint may design abstractions and recommendations; no selection is locked |
| **APPROVED** | Owner records a choice with scope/date | Only then may dependent phase work treat it as decided; record the decision ID/version |
| **DEFERRED** | Owner explicitly accepts a later decision point | Dependent feature stays disabled/limited; workaround/limitation recorded |
| **REJECTED** | Option/feature declined | Remove from scope or keep blocked; record reason and revisit trigger |

### 13.1.2 Gating summary

| ID | Decision | Gates | Recommended option (not approved) | Phase |
|---|---|---|---|---|
| D13-01 | Broker connectivity mode | Phase 11, broker UI, Play/legal scope | Local virtual first; add read-only broker later; demo as separate increment | 11 (conditional) |
| D13-02 | Initial broker/provider selection | Phase 11 | None now; evaluate cTrader read-only / Alpaca paper after read-only approval | 11 (conditional) |
| D13-03 | Initial live market-data providers | Phase 3, instruments, cost | One asset class, two providers behind adapters; commercial display rights before multi-user | 3 |
| D13-04 | Historical data providers and coverage | Phase 3, Phase 12, backtests | Provider-neutral adapter; no Dukascopy until written licence; validate coverage with samples | 3 |
| D13-05 | Chart renderer | Phase 2 spike, Phase 4 | Renderer-neutral contract; spike Vico, MPAndroidChart, Lightweight Charts; SciChart only if justified/budgeted | 2–4 |
| D13-06 | AI architecture: local, cloud, hybrid | Phases 7/8, privacy | Hybrid deterministic-first; cloud only for explanation/research/critique; deterministic final decision | 7 |
| D13-07 | AI provider routing and fallback | Phase 7 | Ordered per-task routes, at most one fallback, schema filtering, budgets, fail closed | 7 |
| D13-08 | Backend responsibilities and hosting | Phase 2+, all backend phases | Modular backend on managed container platform + managed Postgres + object storage, one region | 2 |
| D13-09 | Cloud synchronization scope | Phase 2 identity/sync, Phase 13 | Local-first + encrypted export; optional single-device non-secret backup; pairing later, never backup Keystore ciphertext | 2/13 |
| D13-10 | Custom indicator/formula language | Phase 4/12, UX | Closed catalog first; safe expression DSL later; heavy research in isolated backend | 4/12 |
| D13-11 | Advanced chart types | Phase 4, data cost | Core time-based candles/volume/overlays first; non-time and order-flow later with licensed data | 4 |
| D13-12 | Alert and notification channels | Phase 8, Play declarations | In-app + local notifications; add minimal FCM if background alerts needed; external channels disabled until approved | 8 |
| D13-13 | Phone/tablet layout priorities | Phases 2/4, UI scope | Phone-first with tablet/foldable in same design system before public beta | 2/4 |
| D13-14 | Exact pattern definitions | Phase 5, strategies | Versioned FOT reference presets + named user presets; built-ins immutable | 5 |
| D13-15 | User-defined ICT concepts (“ICT Adventure”, “ICT Madness”) | Phase 5, blocked requirements | Do not implement until written rules + labeled examples are supplied | 5 |
| D13-16 | Definition of referenced N pattern | Phase 5 | Do not guess; request diagram, rules, invalidation, 10+ labeled examples | 5 |
| D13-17 | Initial supported instrument list | Phase 3, vendors, tests | Small validated set (e.g., FX majors + XAU/USD + major indices), then expand | 3 |
| D13-18 | Data retention and backup policy | Phase 3/13/14, cost/privacy | Provider-licence-driven + balanced defaults (ticks 12 months, lifetime decisions, 90-day raw AI, daily encrypted backup 30-day versioning) | 3/14 |
| D13-19 | Initial paper-account model | Phase 10 | One default USD virtual account (e.g., $100,000) + optional cloned user accounts; specs from instrument master | 10 |
| D13-20 | Virtual execution assumptions | Phase 10/12 | Deterministic conservative baseline; tick-accurate mode when licensed; probabilistic only with seed/validation; broker demo separate | 10 |

### 13.1.3 How to record a decision

Use this template in the project decision log (new file or register update) and change the status in `decision_register.json` only with the recorded approval:

```text
Decision ID: D13-XX
Status: APPROVED | DEFERRED | REJECTED
Choice: <option text>
Scope/conditions: <what is included/excluded; region; providers; asset classes>
Budget cap (if any): <amount/currency/period or N/A>
Decided by: <owner/role>
Decided at: <date/time UTC>
Revisit trigger: <event/date>
Consequences: <requirements/phase/test changes>
```

## 13.2 Full decision records

### D13-01 — Broker connectivity mode (UNDECIDED)

**Why it matters.** Read-only, broker demo/paper, and local virtual simulation have different credentials, permissions, data-isolation, legal, and support burdens. The choice determines Phase 11 scope and the security boundary.

**Available options.**
- A. Read-only broker integration only
- B. Broker demo/paper integration only
- C. Read-only + broker demo/paper
- D. Neither in initial release; local virtual engine + licensed market data only

**Advantages.** A: lowest execution risk, useful for own-account reconciliation. B: realistic broker order lifecycle in a sandbox. C: fullest broker coverage but highest scope and risk. D: fastest, safest launch and clean learning loop.

**Disadvantages.** A: limited demo-order realism. B: demo credentials/endpoints can still permit order submission if misconfigured. C: largest security/test matrix. D: no broker-specific behavior until later.

**Technical dependencies.** Broker selection (D13-02), backend secret storage, OAuth/consent UX, Play declarations, legal review of data use.

**Cost implications.** A/D low; B medium; C medium-high (adapter development, sandbox accounts, ongoing maintenance).

**Recommended option (NOT APPROVED).** Start with D (local virtual engine + licensed market data); add read-only (A) as the first optional broker mode when a broker is selected. Treat broker demo (B) as a separate, clearly labeled later increment.

**What the user must confirm.** Which mode(s) are approved for Phase 11; whether any broker link is required for first release.

### D13-02 — Initial broker/provider selection (UNDECIDED)

**Why it matters.** No broker is selected. Capabilities, scopes, endpoints, rate limits, data-display rights, account opening prerequisites, and Android/backend fit differ materially.

**Available options.**
- cTrader Open API (accounts read-only scope; separate demo/live endpoints)
- Alpaca (OAuth; paper-only account possible)
- Interactive Brokers TWS/Client Portal (desktop gateway; strongest TWS read-only switch)
- OANDA v20 (practice; no documented token-level read-only)
- MetaTrader 5 bridge (Windows terminal; investor password)
- No broker in initial release

**Advantages.** cTrader: explicit view-only scope and demo separation. Alpaca: easy paper-only onboarding and OAuth scopes. IBKR: strong read-only setting but desktop gateway. OANDA: liquid FX practice but token scope concern. MT5: broad broker reach but Windows dependency.

**Disadvantages.** cTrader: exchange-data display rights unclear. Alpaca: US-equity focus, data restrictions. IBKR: desktop gateway and account prerequisites. OANDA: no documented read-only personal token. MT5: Windows-only current Python wheels and operational burden.

**Technical dependencies.** D13-01, D13-03, backend hosting, legal/licence review, Android OAuth Custom Tab flow.

**Cost implications.** Development and compliance effort; broker data subscriptions/commissions may apply even for paper/demo access; no live trading spend is authorized.

**Recommended option (NOT APPROVED).** Do not select now. If read-only is approved, evaluate cTrader (accounts scope) and Alpaca (OAuth read-only, paper environment) first behind mock contract tests; select only after sandbox validation and licence confirmation.

**What the user must confirm.** Whether a broker is required now; if yes, which broker(s) and region/entity; acceptance of broker-specific constraints.

### D13-03 — Initial live market-data providers (UNDECIDED)

**Why it matters.** No single vendor was verified to cover all asset classes, and personal API plans often prohibit commercial display/redistribution. Live feeds drive cost, latency, instrument coverage, and legal obligations.

**Available options.**
- Twelve Data (multi-asset; Business plan for display)
- Massive (formerly Polygon.io; US equities/indices/options/FX; business agreement)
- Databento (exchange futures/equities/options/indices; no published spot FX)
- Alpaca market data (US equities; business agreement)
- Crypto venue native WebSockets per exchange/jurisdiction
- Broker data for own-account use only

**Advantages.** Twelve Data: broad multi-asset. Massive: strong US equities/FX technical fit. Databento: high-quality granular exchange data. Crypto native: direct venue data. Broker data: no extra vendor for own account.

**Disadvantages.** Coverage gaps, display/redistribution restrictions, exchange fees, vendor/plan changes, integration and egress costs. Broker data is not a shared backbone.

**Technical dependencies.** D13-04, D13-17, target user region, budget, commercial-use status, symbol master.

**Cost implications.** Plan-dependent monthly fees plus exchange/redistribution fees; crypto venue traffic/storage; requires quotes.

**Recommended option (NOT APPROVED).** For a private prototype, use a licensed research vendor per asset class with explicit trial terms; for any multi-user release, contract commercial display rights. Start with one asset class and two providers behind adapters before expanding.

**What the user must confirm.** Launch asset classes, target users (self/professional/commercial), monthly data budget, and who holds vendor contracts.

### D13-04 — Historical data providers and coverage (UNDECIDED)

**Why it matters.** Backtests and signals depend on point-in-time history. Coverage claims vary by instrument, resolution, and plan; Dukascopy's public terms do not grant commercial redistribution rights.

**Available options.**
- Dukascopy (FX/CFD history; written licence required)
- Databento Historical (exchange futures/equities/options/indices)
- Twelve Data historical
- Massive (formerly Polygon.io) historical
- EODHD historical
- Curated internal dataset assembled from licensed sources

**Advantages.** Dukascopy: long FX tick history with bi5 archive, but licence/edge-case risk. Databento: granular exchange data. Twelve Data/Massive/EODHD: broad catalogues at varying prices. Curated dataset: control and provenance.

**Disadvantages.** Dukascopy: non-commercial terms, requester-pays archive, no SLA, format/scaling edge cases, CFDs for non-FX. Others: plan-dependent depth, cost, display/redistribution restrictions, FX gaps.

**Technical dependencies.** D13-03, D13-17, legal review, storage/egress budget.

**Cost implications.** Usage/plan dependent; historical archive storage; egress; possible exchange fees.

**Recommended option (NOT APPROVED).** Use a provider-neutral historical adapter and validate coverage with sample pulls per instrument/timeframe. Do not enable Dukascopy until written licence confirmation. For exchange assets prefer Databento-class licensed data; for multi-asset prototypes evaluate Twelve Data/Massive with explicit terms.

**What the user must confirm.** Required history depth, tick vs 1-minute minimum, instruments, commercial-use status, and budget.

### D13-05 — Chart renderer (UNDECIDED)

**Why it matters.** The chart is the core workspace. Renderer choice affects performance, drawing tools, overlays, multi-pane layouts, offline behavior, Android integration, and licence obligations.

**Available options.**
- Native: Vico 3.4.x (Compose-first, Apache-2.0)
- Native: MPAndroidChart 4.0.1 (broad native chart set, Apache-2.0, Compose module)
- Native: SciChart Android 4.8.x (commercial, high performance/annotation tooling)
- Hybrid: TradingView Lightweight Charts Android wrapper (Apache-2.0, WebView)
- Hybrid: TradingView Advanced Charts (proprietary, under contract) or Highcharts/Highstock (paid)

**Advantages.** Vico: Compose-native and active. MPAndroidChart: broad chart types. SciChart: strongest native financial annotation/performance option. Lightweight Charts: excellent financial UX with low licensing risk. Advanced Charts/Highstock: rich features but restrictive/paid.

**Disadvantages.** Vico/MPAndroidChart: must validate 30k-100k bars and complex drawing/multi-pane performance. SciChart: per-developer cost and runtime licence key. WebView options: JS bridge, memory/battery, offline asset and security overhead. Advanced Charts/Highstock: legal cost and less native integration.

**Technical dependencies.** D13-11, D13-13, chart spike results, legal review, Compose/Android baseline.

**Cost implications.** Vico/MPAndroidChart/Lightweight Charts free; SciChart ~$1,349/developer/year listed at research time; Highstock/Advanced Charts commercial/legal review.

**Recommended option (NOT APPROVED).** Keep truth/persistence renderer-neutral. Run Phase 2 spike with Vico and MPAndroidChart on 30k-100k bars and a Lightweight Charts WebView fallback; choose SciChart only if measured native performance/drawing requirements cannot be met and budget is approved.

**What the user must confirm.** Acceptable WebView use, budget for commercial licence, target minimum device performance, and final renderer after spike.

### D13-06 — AI architecture: local, cloud, or hybrid (UNDECIDED)

**Why it matters.** Determines data exposure, cost, latency, offline behavior, and model quality. Provider keys cannot live in the APK.

**Available options.**
- Local-only on-device models
- Cloud-only via backend AI gateway
- Hybrid: deterministic/local first, selective cloud escalation
- Hybrid with backend-hosted local/open-weight models

**Advantages.** Local-only: privacy/offline but limited capability on phones. Cloud-only: quality but cost/data-egress/latency. Hybrid: best control and graceful degradation. Backend local models: data stays in FOT infrastructure but adds GPU/ops cost.

**Disadvantages.** Local: model size, battery, memory, quality variability, Android device fragmentation. Cloud: provider terms, fees, rate limits, network dependency. Hybrid: routing complexity and evaluation overhead.

**Technical dependencies.** D13-07, privacy/data-retention decisions, backend hosting (D13-08), device baseline, cost budget.

**Cost implications.** Cloud token fees; backend compute/GPU if self-hosted; higher engineering/testing effort for hybrid.

**Recommended option (NOT APPROVED).** Hybrid, local/deterministic-first: deterministic detectors and statistics for all quantitative work; cloud LLM only for explanation/research/critique; no LLM for final decision. Keep local models optional for lightweight classification after benchmarking.

**What the user must confirm.** Whether market/account context may leave the device to third-party AI providers; allowed providers; monthly AI budget; offline expectations.

### D13-07 — AI provider routing and fallback policy (UNDECIDED)

**Why it matters.** Fallback can reduce outages but may change quality, data handling, latency, and cost. Not all providers support identical structured outputs, tools, or vision.

**Available options.**
- Single approved provider
- Ordered primary + fallback provider list
- Quality/cost-aware multi-provider router with provider allow/deny lists and strict data policy
- No automatic fallback; fail closed to UNAVAILABLE

**Advantages.** Single: simplest. Ordered: predictable. Router: resilient/cost-aware. Fail-closed: strongest data control.

**Disadvantages.** Single: outage risk. Ordered: limited optimization. Router: more complex, harder to evaluate. Fail-closed: reduced availability.

**Technical dependencies.** D13-06, provider contracts/data terms, task classes, evaluation dataset, budget caps.

**Cost implications.** Engineering cost; provider usage; evaluation runs.

**Recommended option (NOT APPROVED).** Task-specific ordered routes with at most one automatic fallback, data-collection denial where available, schema-required parameter filtering, caching/dedup, budget caps, and fail-closed behavior when no approved provider succeeds. Final decision never depends on fallback text.

**What the user must confirm.** Approved providers per task, whether zero-data-retention terms are required, and whether automatic cross-provider fallback is allowed.

### D13-08 — Backend responsibilities and hosting (UNDECIDED)

**Why it matters.** The backend is needed for secret management, licensed data ingestion, heavy backtests, notifications, sync, and AI routing. Hosting affects cost, latency, privacy, and operational load.

**Available options.**
- Managed cloud (container service + managed Postgres + object storage)
- Single VPS with containers
- Serverless functions + managed database/queues
- Self-hosted on-premises
- No backend for an offline-only prototype

**Advantages.** Managed: lower ops, regional deployment, backups/scaling. VPS: low fixed cost/control. Serverless: elastic but stateful/stream workloads awkward. On-prem: data control but high ops. Offline-only: simplest but loses core cloud requirements.

**Disadvantages.** Managed: recurring cost/vendor coupling. VPS: you own patching/backups. Serverless: vendor limits/cold starts. On-prem: costly and slow. Offline-only: cannot meet broker/AI/data requirements.

**Technical dependencies.** D13-03, D13-06, D13-09, data residency, expected traffic.

**Cost implications.** Hosting, database, object storage/egress, monitoring; estimate only after usage assumptions are confirmed.

**Recommended option (NOT APPROVED).** One modular backend (Kotlin/Android client + Python/FastAPI core and workers) on a managed container platform with managed PostgreSQL and encrypted object storage, in one region close to primary users. Re-evaluate after measured load.

**What the user must confirm.** Hosting provider/region, budget, data-residency constraints, and whether the backend is single-user/private or multi-user.

### D13-09 — Cloud synchronization scope (UNDECIDED)

**Why it matters.** With no login screen, multi-device identity and recovery are not automatic. Syncing encrypted Keystore-bound secrets is unsafe.

**Available options.**
- Local-only user data (manual export/import)
- Single-device installation with backend backup
- Multi-device sync via explicit pairing/recovery code
- Multi-device sync via optional sign-in (changes D13/auth constraint)

**Advantages.** Local-only: simplest/privacy. Single-device backup: basic recovery. Pairing: multi-device without conventional login. Sign-in: easiest identity/recovery but violates the no-login preference.

**Disadvantages.** Local-only: loss on wipe. Backup: restore limitations. Pairing: UX/security complexity and key management. Sign-in: scope/policy overhead.

**Technical dependencies.** FND-007, SRO-002, SRO-015, D13-08.

**Cost implications.** Backend storage, encryption/key recovery design, pairing support effort.

**Recommended option (NOT APPROVED).** Default: local-first data plus encrypted user-initiated export; optional single-device cloud backup for non-secret data once backend exists. Add multi-device sync later via explicit QR/pairing code, never by backing up Keystore ciphertext.

**What the user must confirm.** Whether backup/sync is required for first release, acceptable recovery UX, and whether an optional sign-in may ever be offered.

### D13-10 — Custom indicator/formula language (UNDECIDED)

**Why it matters.** User formulas are requested, but arbitrary code execution, performance, cross-platform parity, and sandboxing are major risks.

**Available options.**
- Closed catalog of built-in indicators only
- Safe expression DSL (restricted functions, no loops/I/O)
- Visual block/strategy builder compiled to safe IR
- Python-subset on backend sandbox only
- Full scripting (not recommended)

**Advantages.** Closed: safest. Safe DSL: user extensibility with bounded risk. Visual builder: accessible. Backend Python: powerful research. Full scripting: maximum flexibility.

**Disadvantages.** Closed: no custom formulas. DSL: parser/sandbox/versioning effort. Visual: limited expressiveness. Python: latency/security/isolation. Full scripting: unacceptable attack surface on device.

**Technical dependencies.** CHT-007, STR-001, security sandbox, indicator parity tests.

**Cost implications.** DSL design/parser/interpreter/testing effort; backend compute for complex formulas.

**Recommended option (NOT APPROVED).** Stage it: start with a closed, versioned indicator catalog; add a safe expression DSL with no loops, I/O, network, or reflection; keep heavy research formulas in isolated backend jobs. Never eval arbitrary strings.

**What the user must confirm.** Required formula expressiveness, whether formulas run offline on device, and whether third-party formula sharing is planned.

### D13-11 — Advanced chart types (UNDECIDED)

**Why it matters.** Renko, Kagi, point-and-figure, market profile, footprint, and order-book heatmaps have different data needs and rendering/aggregation complexity.

**Available options.**
- Start with time-based candles + line/area + basic profiles
- Add non-time chart types (Renko/Kagi/P&F)
- Add order-flow/footprint/heatmap (requires tick/quote/depth)
- Full advanced set later

**Advantages.** Core-first: faster and reliable. Non-time: technical analysis breadth. Order-flow: institutional depth if data licensed.

**Disadvantages.** Non-time bars create alignment/backtest ambiguity. Footprint/heatmap need expensive granular data and storage. Full set delays core workspace.

**Technical dependencies.** D13-05, data granularity, chart renderer capabilities, extra storage.

**Cost implications.** Renderer custom work; granular data and storage costs.

**Recommended option (NOT APPROVED).** Core-first: time-based candles, volume, indicators, drawings, overlays, multi-pane. Add non-time chart types as a separate later module with declared aggregation semantics. Add footprint/heatmap only when tick/quote/depth feeds are licensed.

**What the user must confirm.** Which advanced chart types are must-have for first release and whether the required granular data is licensed.

### D13-12 — Alert and notification channels (UNDECIDED)

**Why it matters.** Alerts can wake the user and may carry sensitive signal data; external channels add provider dependencies, data handling, and possible subscription scope.

**Available options.**
- In-app notifications only
- Android local notifications
- FCM push (minimal payload, server fetch)
- Optional external channels (email/webhook/Telegram/etc.)
- UnifiedPush/ntfy self-hosted path

**Advantages.** In-app: simplest/private. Local: works without server push. FCM: reliable wake-up on Play devices. External: convenience. UnifiedPush: avoids Google dependency.

**Disadvantages.** In-app: no background alert. Local: limited by OS background restrictions. FCM: Google dependency, data disclosure. External: more secrets/abuse surface. UnifiedPush: user setup and battery tradeoffs.

**Technical dependencies.** D13-08, Play data safety, notification permission UX, signal volume.

**Cost implications.** FCM no-cost but data disclosure; external channels may have fees; self-hosted requires ops.

**Recommended option (NOT APPROVED).** Start with in-app + Android local notifications for foreground/periodic checks; add FCM minimal wake-up messages if background alerts are required; keep external delivery disabled until approved.

**What the user must confirm.** Required alert latency (background vs foreground), whether push via Google is acceptable, and whether external channels are in scope.

### D13-13 — Phone/tablet layout priorities (UNDECIDED)

**Why it matters.** Phone is the primary platform, but a dense full workspace benefits from tablet/foldable space; design and performance effort must be ordered.

**Available options.**
- Phone-first, tablet parity later
- Both phone and tablet in first release
- Tablet-first for workspace, phone companion

**Advantages.** Phone-first: fastest user reach. Both: complete responsive promise. Tablet-first: better pro workspace but conflicts with Android primary-phone intent.

**Disadvantages.** Phone-first: larger screens may lag. Both: more layouts/tests. Tablet-first: narrower reach.

**Technical dependencies.** FND-006, UXS-003-004, chart renderer, device performance targets.

**Cost implications.** Additional layout/design/test effort for tablet and foldables.

**Recommended option (NOT APPROVED).** Phone-first with a tablet/foldable layout shipped as part of the same design system before public beta; make the core workspace usable on both, with multi-pane/multi-chart only on larger screens.

**What the user must confirm.** Target device mix, minimum supported screen widths, and whether tablet support is required for first public release.

### D13-14 — Exact pattern definitions (UNDECIDED)

**Why it matters.** Pattern names such as double top, head-and-shoulders, W/M, and order blocks have no universal numeric thresholds; ambiguous definitions make signals irreproducible.

**Available options.**
- Adopt a documented FOT reference rule set with fixed defaults
- Make every threshold user-configurable with named presets
- Support both FOT defaults and user presets/versioned custom patterns

**Advantages.** Fixed: consistent and testable. Configurable: flexibility. Both: transparency plus flexibility.

**Disadvantages.** Fixed: may not match user's method. Configurable: complexity/overfitting risk. Both: needs strong versioning and UI labeling.

**Technical dependencies.** MIE-011, STR-001, backtesting, pattern documentation.

**Cost implications.** Design/spec effort for each pattern; UI for rule presets.

**Recommended option (NOT APPROVED).** Ship FOT reference definitions as versioned presets with explicit parameters and diagrams; allow advanced users to create named, versioned presets without mutating built-ins.

**What the user must confirm.** Which pattern families are required first and which rule parameters the user expects (swing length, close vs wick, minimum size, confirmation).

### D13-15 — User-defined ICT concepts ('ICT Adventure' and 'ICT Madness') (UNDECIDED)

**Why it matters.** No authoritative public definition was found for either label. Implementing an invented meaning would violate the no-fabrication rule and produce misleading signals.

**Available options.**
- Do not include until defined
- User provides written rules, examples, and invalidation for each
- Treat as custom user-defined presets built in the strategy builder

**Advantages.** Wait: protects correctness. Written rules: implementable. Custom presets: flexible.

**Disadvantages.** Wait: feature gap. Rules: effort and ambiguity. Presets: still need definitions.

**Technical dependencies.** D13-14, D13-16, safe formula/preset system.

**Cost implications.** Workshop/spec time and validation dataset effort.

**Recommended option (NOT APPROVED).** Do not implement now. Collect a one-page rule specification per concept with at least 10 labeled historical examples, negative examples, and invalidation; then implement as versioned custom presets with clear 'custom, unverified' labels.

**What the user must confirm.** Exact written definitions and example charts/datasets for 'ICT Adventure' and 'ICT Madness', and whether they are proprietary or from a specific educator.

### D13-16 — Definition of the user's referenced N pattern (UNDECIDED)

**Why it matters.** 'N pattern' is not a standard ICT/SMC term and public uses vary (for example three-leg A-B-C-D continuation/breakout with adjustable pivots).

**Available options.**
- Standard FOT N-pattern preset (to be defined)
- User-defined custom pattern
- Exclude initially

**Advantages.** Preset: faster. Custom: exact fit. Exclude: avoids wrong assumptions.

**Disadvantages.** Preset risks mismatch. Custom needs rules. Exclude leaves a requested concept open.

**Technical dependencies.** D13-14, D13-15.

**Cost implications.** Rule definition plus labeled examples and detector tests.

**Recommended option (NOT APPROVED).** Do not guess. Request a diagram, pivot/leg rules, entry trigger, invalidation, and 10+ labeled examples; implement as a versioned pattern definition and test it on those examples.

**What the user must confirm.** What the user means by N pattern, which timeframe(s), and whether it is the classic A-B-C-D structure or another rule.

### D13-17 — Initial supported instrument list (UNDECIDED)

**Why it matters.** You cannot promise every asset class on day one. Instrument coverage drives provider contracts, calendars, contract specs, tick sizes, and testing.

**Available options.**
- FX majors + gold only
- FX + metals + indices
- Add crypto (venue-specific)
- Add US equities/ETFs
- Add futures/commodities

**Advantages.** Narrow: achievable and testable. Broad: more value but more vendors/legal/ops.

**Disadvantages.** Narrow: limited market watch. Broad: coverage gaps and quality risk.

**Technical dependencies.** D13-03, D13-04, symbol master, market calendars, broker assets.

**Cost implications.** Data licences/exchange fees scale with coverage; testing effort scales with asset classes.

**Recommended option (NOT APPROVED).** Begin with a small, high-quality set (for example FX majors + XAU/USD + major indices) fully validated; then add crypto and equities/futures through adapters with provider-specific coverage matrices.

**What the user must confirm.** First-release instruments/asset classes and priority order; geographic restrictions for crypto/equities.

### D13-18 — Data retention and backup policy (UNDECIDED)

**Why it matters.** Retention affects storage cost, provider licence compliance, replay ability, privacy deletion, and audit obligations.

**Available options.**
- Minimal retention (short raw history, perpetual decisions/audit)
- Balanced (proposed defaults below)
- Long retention (years of granular data)
- Provider-licence-driven per dataset

**Advantages.** Minimal: privacy/cost. Balanced: replay and audit with controlled storage. Long: richer research, higher cost. Licence-driven: compliant.

**Disadvantages.** Short: limited replay. Long: expensive and higher breach impact.

**Technical dependencies.** MLA-012, D13-03/04, privacy policy, backup design, audit requirements.

**Cost implications.** Storage/egress/backup costs scale with tick and quote retention.

**Recommended option (NOT APPROVED).** Use provider-licence-driven retention with these proposed defaults: raw ticks/quotes 12 months hot + cold archive if licensed; 1-minute candles kept per licence; decisions/signals/risk/orders/trades/audit kept for the product lifetime; raw AI payloads redacted and kept 90 days unless needed for a recorded decision; daily encrypted backup with 30-day versioning. All defaults require approval.

**What the user must confirm.** Retention periods, backup region, whether raw tick history is needed, and deletion vs audit-retention policy.

### D13-19 — Initial paper-account model (UNDECIDED)

**Why it matters.** Position sizing, risk percentages, lot sizes, and performance results depend on account currency, balance, leverage, and cost presets.

**Available options.**
- Single USD virtual account with preset balance
- Multiple base-currency accounts
- One account per strategy/experiment
- Flexible user-created accounts with resets

**Advantages.** Single: simple and comparable. Multi-currency: realistic FX. Per-strategy: clean attribution. Flexible: research friendly.

**Disadvantages.** Single: less realistic. Multi: FX conversion complexity. Per-strategy: many accounts. Flexible: UI/accounting complexity.

**Technical dependencies.** VTE-009, D13-20, instrument contract specs.

**Cost implications.** Engineering/accounting complexity; no real funding.

**Recommended option (NOT APPROVED).** Start with one default account in USD (for example $100,000) plus optional user-created accounts cloned from a template; store all account settings in versioned config. Do not hard-code leverage or contract specs; resolve from the instrument master.

**What the user must confirm.** Default balance/currency, whether users can create/reset accounts, and leverage/margin defaults.

### D13-20 — Virtual execution assumptions (UNDECIDED)

**Why it matters.** Fill realism, conservative ambiguity handling, costs, and latency must be explicit; otherwise virtual results can look better than achievable.

**Available options.**
- Deterministic conservative baseline (no ticks -> stop first, full fill unless volume model covers partials)
- Deterministic optimistic baseline (not recommended)
- Probabilistic fill model with recorded seed
- Tick-accurate mode where licensed data exists
- Broker demo fills (separate mode)

**Advantages.** Conservative: safe and reproducible. Optimistic: optimistic but misleading. Probabilistic: realism distribution but complexity. Tick-accurate: best where data exists. Broker demo: broker-specific realism.

**Disadvantages.** Conservative: may understate some outcomes. Probabilistic: seed/model validation burden. Tick: data cost. Broker demo: not local simulation.

**Technical dependencies.** VTE-005..VTE-007, QRE-007/008, D13-04, risk policy.

**Cost implications.** Engineering/testing for each fill model; tick storage for tick-accurate mode.

**Recommended option (NOT APPROVED).** Default to deterministic conservative baseline with declared spread/slippage/commission/latency presets; allow tick-accurate mode when data covers the full bar; probabilistic model only with versioned seed and validation. Keep broker-demo fills separate.

**What the user must confirm.** Default fill/cost/latency assumptions per asset class, whether partial fills are mandatory in phase 10, and acceptable conservatism.


## 13.3 Cross-decision themes

- **No-live boundary is not undecided.** It is a confirmed product rule (FND-003). D13-01/D13-02 only choose *which non-live* broker capabilities, if any, are enabled.
- **Security and risk constraints are not options.** For example, D13-06 cannot approve sending provider keys to the APK, and D13-20 cannot approve optimistic fills as the default to inflate performance.
- **Deferred decisions need visible product treatment.** If a feature depends on an undecided item, the UI must show UNAVAILABLE/NOT_CONFIGURED with a reason, not silently emulate it.
- **Provider research expiry.** Provider capabilities, prices, and licences were checked on 2026-12-15; they may change before procurement. Contracts/terms must be re-verified.
- **Blocked definitions remain blocked.** D13-15 and D13-16 cannot be resolved by implementation assumptions; they require user-supplied definitions/examples (and for ICT labels, explicit acknowledgement of custom/unverified status).

## 13.4 P1 acceptance criteria for D13

- Twenty decisions are listed with why it matters, options, advantages, disadvantages, technical dependencies, cost implications, recommended option, and what the user must confirm.
- Every decision is explicitly marked UNDECIDED; recommendations are not presented as approvals.
- Gating impact and phase mapping are clear.
- A decision-recording template and status model exist.
- Confirmed no-live rules and security constraints are separated from open choices.
- Blocked ICT/pattern items (D13-15, D13-16) remain blocked pending user definitions.
