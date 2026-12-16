# D08 — Integration Master Plan

| Field | Value |
|---|---|
| Deliverable | D08 — Integration Master Plan |
| Research date | 2026-12-15. Vendor features, prices, and terms change quickly; re-verify before any contract or implementation. |
| Canonical inventory | `registers/integration_inventory.csv`, `registers/integration_inventory.md`, `registers/integration_inventory.json` |
| Inventory size | 33 integrations in 10 categories, each specified with 20 fields |
| Status | Blueprint for review. No integration is installed, procured, or credentialed. All selections that the brief leaves open remain in D13. |

## 8.1 Integration governance

### 8.1.1 Rules

1. **Need first.** An integration is added only when it supplies a required capability that FOT cannot reasonably provide itself. Each integration states its value, failure behavior, fallback, cost, and what happens if the provider disappears.
2. **No shared assumptions.** A provider's coverage, rate limits, schemas, licences, and demo behavior are verified per integration. "OpenAI-compatible" is treated as an ingress format, not a guarantee of structured outputs, tools, vision, or caching.
3. **Backend-mediated.** Market-data, broker, AI, push, and secret traffic terminates at the FOT backend. Android does not hold provider/broker/AI keys and does not connect directly to provider feeds.
4. **Licence gate before enablement.** Each market-data or broker feed has a licence/entitlement record. If commercial display, storage, or redistribution rights are not confirmed in writing, the integration is disabled or limited to private evaluation with explicit approval.
5. **Research-date disclaimer.** Capabilities below reflect official documentation reviewed on 2026-12-15. Prices are indicative list snapshots, not quotes. Legal conclusions are engineering notes, not legal advice.
6. **No credential requests in P1.** This plan does not require, accept, or test any real API key, broker credential, or account.
7. **Same schema, different adapters.** Provider payloads are kept only inside adapter modules. The canonical domain receives normalized records with provenance and feed identity.
8. **Failure is local.** One failing provider must not take down unrelated assets, stored charts, risk calculations, or local virtual trading.
9. **Observability and security are integrations too.** Crash reporting, secret management, attestation, and dependency scanning are evaluated with the same discipline as data providers.
10. **Decisions stay open.** Dukascopy, live-data vendors, brokers, AI providers, chart renderer, quant engine, hosting, notification channels, and sync scope are not selected here.

### 8.1.2 Integration layering

```mermaid
flowchart TB
    APP["Android App<br/>no provider/broker/AI keys"] --> CORE["FOT Core API<br/>per-install auth, validation, policy"]
    CORE --> DATA["Market Data module<br/>snapshots, provenance, DQ"]
    CORE --> AI["AI Gateway<br/>routing, schemas, budgets, logging"]
    CORE --> BRK["Broker Integration module<br/>mode + capability gate, egress allowlist"]
    CORE --> TRADE["Signals + Virtual Trading<br/>FOT_VIRTUAL"]
    CORE --> SYNC["Sync / Backup / Notifications"]
    DATA --> ADP1["Historical adapters<br/>Dukascopy · Databento · Twelve Data · Massive · EODHD"]
    DATA --> ADP2["Live stream adapters<br/>Twelve Data WS · Massive WS · crypto venue WS"]
    AI --> ADP3["AI adapters<br/>OpenRouter · DeepSeek · OpenAI · Anthropic · Gemini · local"]
    BRK --> ADP4["Broker adapters<br/>cTrader · Alpaca · IBKR · OANDA · MT5<br/>READ_ONLY or DEMO only"]
    TRADE --> DB[("PostgreSQL + object storage")]
    SYNC --> DB
    SYNC --> PUSH["FCM / optional UnifiedPush"]
    CORE --> VAULT[("Secret manager / KMS")]
    APP --> OBS["Sentry / Crashlytics (redacted)"]
```

### 8.1.3 Integration readiness and activation states

| State | Meaning |
|---|---|
| `EVALUATED` | Researched in P1; not integrated. |
| `PROPOSED` | Recommended for a later phase; still needs user approval and contract/licence verification. |
| `CONDITIONAL` | Usable only if a licence/coverage/approval gate passes (for example Dukascopy). |
| `BLOCKED` | Cannot use without missing user input (broker mode, blocked ICT labels). |
| `ENABLED` | Later-phase state only after implementation, tests, and approvals. No integration is `ENABLED` in P1. |

## 8.2 A. Historical market data

### 8.2.1 What the research established

- **Dukascopy** exposes historical data through a website export widget, JForex, and an S3 archive documented in its wiki (`s3://cfg-public-proper-wallaby`, `eu-west-1`, Requester Pays). The `.bi5` files are raw LZMA streams with 20-byte big-endian records; older files can use different timestamp fields, and price scaling varies by instrument. These are real integration edge cases. Dukascopy's public terms are personal/non-commercial, prohibit redistribution and third-party database access, and require written consent for automated access; JForex API terms also require a supplementary agreement for commercial use. No standalone licence/SLA for the S3 archive was found. Non-FX instruments are CFDs, not necessarily exchange tapes.
- **Databento** provides historical API/batch data for exchange-traded futures, equities, options, and indices, with CSV/JSON/DBN outputs and paid plans. Its published catalogue listed spot FX as "coming soon" at research time. Internal business use is the default; external redistribution and some exchange data require additional agreements.
- **Twelve Data** offers broad multi-asset time series; individual plans are personal/internal, while customer display requires a Business plan and raw redistribution needs additional rights. Coverage and intraday depth are plan-dependent.
- **Massive (formerly Polygon.io)** covers US equities/options/indices and FX (FX aggregates derived from quotes) with REST/flat files/WebSocket. Standard consumer terms are personal/non-commercial; business terms are required for organizational/commercial use. Coverage/plan details vary.
- **EODHD** offers broad EOD/intraday coverage at low cost, but non-professional terms restrict resale/redistribution/display; professional/external use needs approval.
- **Yahoo Finance and Alpha Vantage** were not selected as platform dependencies: Yahoo has no official general market-data API and its terms prohibit automated collection/redistribution without permission; Alpha Vantage's terms are personal/non-commercial for many uses. Unofficial libraries do not grant rights.

### 8.2.2 Architectural consequences

1. Build one `HistoricalDataAdapter` contract with capabilities, symbol mappings, format decoder, timezone/precision rules, coverage inventory, licence record, and export policy.
2. Never treat a public file or community downloader as a commercial licence. Dukascopy requires a written agreement covering internal/commercial use, storage, derived datasets, and user access before it can be enabled beyond private evaluation.
3. Validate each candidate with sample pulls across instruments/timeframes before committing: value accuracy, timestamp conventions, price scaling, missing-file vs no-tick distinction, coverage depth, and revision behavior.
4. Keep raw bytes, source metadata, parsed canonical records, and revisions. A parser bug must never silently corrupt stored prices; quarantine and report.
5. Use licensed providers per asset class. Databento-class data for exchange-traded assets; a multi-asset vendor with commercial display rights for app views; Dukascopy only if licensed.
6. Do not promise spot FX from Databento until its catalogue actually offers it. Do not use CFDs as exchange-level data without labeling.

### 8.2.3 Historical integration candidates (summary)

| ID | Provider | Best role | Main gate / limitation | P1 verdict |
|---|---|---|---|---|
| INT-HIST-01 | Dukascopy archive/bi5 | Optional long-history FX/CFD research | Written commercial licence; format/scaling edge cases; no SLA | CONDITIONAL; not default |
| INT-HIST-02 | Databento | Exchange-traded futures/equities/options/indices | No published spot FX; internal-use/redistribution terms; cost | PROPOSED for exchange assets after approval |
| INT-HIST-03 | Twelve Data | Multi-asset prototype/commercial display candidate | Business plan for display; plan-dependent depth/limits | PROPOSED after licence + coverage validation |
| INT-HIST-04 | Massive (Polygon.io) | US equities/options/indices/FX candidate | Business terms required; FX bars quote-derived; cost | PROPOSED after licence + coverage validation |
| INT-HIST-05 | EODHD | Low-cost EOD/multi-asset research | Professional/external-use approval required | EVALUATED alternative |

**Decision status:** historical providers and coverage are **UNDECIDED** (D13-04). Dukascopy enablement is gated by `MDE-017`.

## 8.3 B. Live market data

### 8.3.1 What the research established

- Live data coverage is fragmented by asset class and plan. Twelve Data and Massive provide REST + WebSocket tiers; crypto venues expose native public WebSocket feeds with venue-specific symbols, sequencing, and terms.
- Broker feeds are generally limited to the account holder's own use and cannot be redistributed as a shared app feed. A broker demo API is not a general market-data licence.
- Real-time data often requires higher plans and exchange/display entitlements. Delayed data may be acceptable for some screens only if clearly labeled; it is not acceptable for execution-sensitive risk checks on a live trigger.
- Feed reliability requires server-side stream termination, heartbeat, sequence/duplicate detection, reconnect, catch-up, and stale detection. Android should receive normalized read models from FOT, not raw vendor streams.

### 8.3.2 Live adapter requirements

- Per-feed `capabilities` (asset classes, symbols, bar/quote/tick/depth support, delayed vs real-time, entitlements).
- Subscription plan reconciled against actual entitled symbols; no subscription spam.
- Sequence/cursor tracking; dedupe and out-of-order handling; catch-up via REST snapshot/history after reconnect.
- Heartbeat/latency monitor; `STALE` after threshold; UI and risk gates react.
- Rate-limit/cost guard; provider-specific error mapping; circuit breaker.
- Backpressure: buffer per feed, drop/aggregate display ticks safely, never block the ingestion worker indefinitely.
- Feed label everywhere; no silent mixing of venues (especially crypto) or providers.

### 8.3.3 Live candidates (summary)

| ID | Provider | Best role | Main gate / limitation | P1 verdict |
|---|---|---|---|---|
| INT-LIVE-01 | Twelve Data WebSocket | Multi-asset streaming candidate | Business display rights; plan-specific symbols/connections | PROPOSED after approval |
| INT-LIVE-02 | Massive WebSocket | US equity/index/option/FX real-time candidate | Real-time plan + business terms + exchange fees | PROPOSED after approval |
| INT-LIVE-03 | Crypto venue native WebSocket adapters | Direct crypto venue data | Venue-specific APIs/terms; jurisdiction; no cross-venue mixing | PROPOSED per approved venue |

**Decision status:** live providers are **UNDECIDED** (D13-03). The first release should use the smallest asset set with verified licences and coverage (D13-17).

## 8.4 C. Broker connectivity

### 8.4.1 Research findings (official docs, December 2026)

| Broker/API | Read-only model | Demo/paper | API/rate notes | Data/legal constraints | Android/backend fit |
|---|---|---|---|---|---|
| **cTrader Open API** (INT-BRK-01) | OAuth `accounts` scope is explicitly view-only; `trading` grants full access | Demo and live use **separate endpoints**; demo recommended for development | OAuth access token ~30 days; research-time limits ~50 non-historical req/s per connection and 5/s historical | App-use terms; public exchange-data display/redistribution rights not clearly granted; confirm before enabling | Backend connector; client consent via Custom Tab/browser; no native SDK assumed |
| **Alpaca** (INT-BRK-02) | OAuth defaults read-only; write needs `trading`/`account:write`; `env=paper` limits consent; retail key pairs are not documented read-only | Free Paper Only account; paper endpoint/keys separate; simulator simplifications documented | Trading API ~200 req/min/account at research time; data plan limits | Retail data personal/non-redistributable; standalone data agreement for commercial use | Backend OAuth exchange + API; no first-party Android SDK assumed |
| **Interactive Brokers** (INT-BRK-03) | TWS API Read-Only API setting blocks orders; Client Portal "read-only session" does **not** include market data | Paper account separate; may share live market-data subscriptions or delayed data | TWS pacing approx. market-data-lines ÷ 2 req/s (50/s with 100 lines); Client Portal ~10 req/s with endpoint limits/429 penalties | Own-account data only; third-party display/derived feeds prohibited without agreement | Requires backend/desktop TWS or Client Portal Gateway; poor fit for a pure cloud Android backend |
| **OANDA v20** (INT-BRK-04) | Personal access token gives broad access; **no token-level read-only scope documented**; do not claim proven read-only | Separate practice host/token; broker-hosted simulation | Research-time guide ~120 req/s/IP, 20 streams/IP; public docs have had discrepancies—verify | Internal-use licence; no third-party access/publication of rates without permission | Backend practice-only connector; read-only mode not approvable on personal token alone |
| **MetaTrader 5 Python** (INT-BRK-05) | Investor password gives view-only terminal login; Python trading disabled by default | Broker-hosted demo accounts via terminal | No central published rate limit; Windows-only current Python wheels (at research time); broker-specific limits | Python package MIT; broker/exchange data terms broker-specific | Requires a Windows terminal host/VM + bridge service; not on Android; heavy ops |

**Key finding:** a broker "demo" is usually a broker-hosted simulated account with an API that can also trade. It is **not** read-only and **not** the same as FOT's local simulator. Read-only enforcement varies: broker-side scopes/settings (cTrader, Alpaca OAuth, TWS Read-Only, MT5 investor password) are stronger than hoping a generic API key will not trade (OANDA personal token).

### 8.4.2 Broker adapter architecture

```mermaid
flowchart TB
    UI["Broker Connections UI<br/>mode-specific, no live controls"] --> CORE["FOT Core Broker Module<br/>capability gate + mode policy + audit"]
    CORE --> CONSENT["Consent / OAuth flow<br/>Custom Tab/browser, backend callback"]
    CORE --> VAULT[("Backend secret vault<br/>tokens; never in APK/DB rows")]
    CORE --> READ["ReadOnlyBrokerPort<br/>account · symbols · quotes · health"]
    CORE --> DEMO["DemoBrokerPort<br/>explicit DEMO env only"]
    READ --> A1["Read-only adapters<br/>no submit_order method exists"]
    DEMO --> A2["Demo adapters<br/>demo endpoint allowlist + capability check"]
    A1 --> EXT1["Broker READ_ONLY APIs"]
    A2 --> EXT2["Broker DEMO endpoints"]
    CORE -. "not present" .-> X["Live order endpoints / live credentials<br/>excluded by config, code, egress"]
    CORE --> NORM["Normalized read models<br/>BROKER_READ_ONLY / BROKER_DEMO"]
    NORM --> LEDGER["FOT_VIRTUAL ledger<br/>isolated; never shares venue state"]
```

### 8.4.3 Security and operational requirements

1. **Two different ports:** `ReadOnlyBrokerPort` has no order-submission method. `DemoBrokerPort` can submit only under explicit `DEMO` mode and only to a verified demo host/account. A generic `BrokerPort` with `submit_order` is not allowed.
2. **Live endpoints/credentials are absent.** Config schema accepts only `READ_ONLY` or `DEMO`; deployment rejects live hostnames, live account IDs, and live credentials. Egress allowlists reinforce the rule. AT-19 checks all paths.
3. **Capability declaration:** adapter manifest states read-only proof, scopes, order capability, market-data capability, account access, demo support. A capability mismatch blocks enablement.
4. **Backend custody:** OAuth/token exchange and refresh happen server-side. Access/refresh tokens are encrypted in the secret manager, never stored in plain tables, logs, or the APK. The app gets a scoped install token, not broker tokens.
5. **Consent UX:** OAuth uses Android Custom Tabs/browser, not an embedded WebView (Google blocks sign-in in embedded WebViews). "No in-app login screen" does not remove the broker's own consent requirement.
6. **No data laundering:** broker market data is for the account holder's own view unless a commercial agreement permits more. It cannot silently feed shared/other users' analysis.
7. **Operational cost:** IBKR/MT5 require desktop/Windows hosts and session supervision; treat them as separate operational units if ever enabled. Prefer HTTP/WebSocket broker APIs with explicit scopes for a backend-only deployment.
8. **No broker selected in P1.** If read-only is approved, evaluate cTrader (view-only scope) and Alpaca (OAuth read-only/paper) behind mock contract tests and sandbox verification; do not infer support from marketing pages.

## 8.5 D. AI providers

### 8.5.1 Research findings

| Provider | Structured/tool/vision capability | Data/retention note (as researched; verify contract) | Cost/limit notes | Adapter implication |
|---|---|---|---|---|
| **OpenRouter** | OpenAI-style gateway; structured outputs/tools/vision depend on model/provider; provider allow/deny and routing controls | Does not store prompts unless opted in; underlying provider policies vary; some train on inputs; use data-collection deny/ZDR controls where available | Model prices + platform fee (~5.5% standard at research time); 429/402/403 limit classes | Normalize per-model capability; filter providers by required parameters; don't assume every model supports strict schema/vision |
| **DeepSeek** | OpenAI/Anthropic-compatible APIs; JSON output, tools, Responses JSON schema; vision only on selected models; large context on some models | Official Chinese privacy policy says inputs/outputs may be used for model improvement unless separately agreed; DPA/ZDR/English equivalent unverified | Token pricing with cache/off-peak variations; account/model concurrency limits | Use native/Responses adapter; strict data-policy gate; avoid sensitive data unless approved |
| **OpenAI** | Native Chat/Responses; strict JSON-schema structured outputs; strict tools; vision | Abuse logs may retain content up to ~30 days by default; eligible organizations can get modified monitoring/ZDR | Tier-based limits; per-token pricing; budget controls | Native adapter; enforce strict schema; validate refusals; org budget monitoring |
| **Anthropic** | Native Messages API; structured JSON outputs; strict tools; vision; long context on current models; OpenAI compatibility layer has strict-feature gaps | Default deletion within ~30 days; ZDR by arrangement; some models/features excluded | Per-model/tier RPM/ITPM/OTPM; cache pricing | Use native API for strict features; do not rely on compat layer for critical structured tasks |
| **Google Gemini** | Native Interactions/Generate Content; multimodal (text/image/video/audio/PDF); JSON Schema structured output; function calling; OpenAI-compatible endpoint exists with differences | Paid tier generally not used for product improvement and has DPA; unpaid tier may use inputs; logging defaults vary by call/project date | Per-project RPM/TPM/RPD; standard/batch/flex/priority pricing | Native adapter; pay-tier gate for restricted data; image size/hash controls |
| **Local runtimes** (LiteRT-LM, llama.cpp) | Constrained JSON/grammar output, tools/vision on supported models; hardware/model dependent | Data stays local; runtime + model-weight licences separate | No token fees; device/backend compute, battery, memory, model storage | Optional local task tier; benchmark memory/latency; verify model hashes; no silent cloud fallback for private data |

### 8.5.2 Routing and policy architecture

- Task classes T1–T9 and routing criteria are in D04 §4.6.
- Provider/model catalog metadata is dynamic and verified: `supports_json_schema`, `supports_strict_schema`, `supports_tools`, `supports_vision`, `context_window`, `max_output`, `data_policy_class`, `pricing_ref`, `status`. Do not hard-code a single "OpenAI-compatible" capability assumption.
- Use an adapter per provider family (native API where needed, OpenAI-style gateway where appropriate). A shared normalization layer sits above adapters; provider-specific quirks stay inside the adapter.
- Default: deterministic/local first; cloud only for T2/T3/T5/T6/T7 explanation/critique/research/vision; final decision remains deterministic.
- Fallbacks require pre-approval per task and same data-policy class. If no approved provider succeeds → UNAVAILABLE. No fabricated answer, no automatic downgrade from a private/paid tier to an unpaid/training tier.
- Budgets: per-run, per-install, per-provider; 429/5xx backoff with jitter; circuit breaker; cache/dedupe; kill switch.

### 8.5.3 Recommendation (not final selection)

Use a backend AI gateway with **at most two approved providers per task** for initial reliability, plus an optional local model tier for lightweight classification. Candidate task mapping after approval:
- Explanation/summary: a low-cost capable model behind an approved primary + one fallback.
- Critic: a different provider/model family from the thesis explainer where feasible; deterministic checklist always runs.
- Vision: a vision-capable model; image notes never override structured data.
- Research: async strong model with strict budget, optional.
**No AI provider is selected in P1** (D13-06/07).

## 8.6 E. Chart technology

### 8.6.1 Findings (researched December 2026; verify versions at Phase 2)

| Candidate | Licence/cost | Native/WebView | Financial features | Trade-offs |
|---|---|---|---|---|
| **Vico 3.4.x** | Apache-2.0; free | Native Compose-first (minSdk 24 at research time) | Candlestick layer, custom layers, scroll/zoom | Compose-friendly, active; smaller built-in catalogue; benchmark large data/drawing tools |
| **MPAndroidChart 4.0.1** | Apache-2.0; free | Native Android Views + Compose wrapper | Broad chart types, candlestick/combined | Recent v4 rewrite; View interop; drawing/annotation extensions custom |
| **SciChart Android 4.8.x** | Commercial; ~$1,349/developer/year listed at research time; 30-day trial with watermark | Native OpenGL ES View | High-performance series, financial annotations, freehand tools | Cost, runtime licence key, lock-in; adopt only if measured need |
| **TradingView Lightweight Charts Android wrapper** | Apache-2.0; free | WebView + JS canvas | Strong financial chart UX, streaming, custom primitives | WebView memory/battery/security; wrapper may lag core; CSP/no remote scripts required |
| **TradingView Advanced Charts** | Proprietary; free under specific contract/logo conditions; not redistributable | WebView | Full TradingView-style library | Legal review; free-use restricted; not open source |
| **Highcharts/Highstock** | Commercial (personal/education free; business paid); listed ~$366/seat core + stock add-on at research time | WebView wrapper (community-maintained Android wrapper) | Mature stock/export/accessibility | Licence cost + hybrid overhead; wrapper maintenance risk |
| **Native Compose Canvas** | No extra library fee | Native | Anything you build | You own all axes, gestures, drawings, accessibility, performance; too costly for full scope |

### 8.6.2 Recommendation

Renderer-neutral contract + Phase 2 spike (`CHT-039`) with Vico, MPAndroidChart, and Lightweight Charts WebView. Default to native if targets are met; SciChart only with measured justification and approved budget; WebView only if CSP/JS-bridge/security tests pass. **Renderer remains UNDECIDED (D13-05).**

## 8.7 F. Quantitative libraries

### 8.7.1 Findings

| Library/tool | Licence (verify pinned release) | Maintenance (research date) | Role | Caveat |
|---|---|---|---|---|
| pandas | BSD-3-Clause | Active | Research/ETL dataframes, ecosystem | Less efficient than Polars for large/lazy workloads |
| NumPy | BSD-3-Clause | Active | Array/compute foundation | None major; pin wheels/SBOM |
| SciPy | BSD-3-Clause | Active | Optimization, statistics, interpolation, signals | Not a backtester |
| statsmodels | BSD-3-Clause | Active | Econometrics/time-series inference | Slower/statistically oriented; not execution sim |
| TA-Lib (C + Python wrapper) | BSD-3-Clause (C), BSD-2-Clause (wrapper) | Revived/active after quiet period | Indicator/candlestick calculation | C dependency/ABI/build considerations; wrap in conformance tests |
| Polars | MIT | Active | Fast columnar/lazy processing | Different API/ecosystem vs pandas |
| DuckDB | MIT | Active (LTS releases) | In-process OLAP/SQL over Parquet/CSV | Not a strategy engine; limit user SQL surface |
| PyArrow | Apache-2.0 | Active | Parquet/columnar interchange | Version alignment with pandas/Polars/DuckDB |
| QuantConnect LEAN | Apache-2.0 | Active | Full multi-asset event-driven engine (C#/Python) | Operationally heavy (Docker/CLI); contains live-trading engine we must exclude; evaluate as alternative |
| vectorbt | Apache-2.0 + Commons Clause | Active; PRO proprietary | Fast vectorized backtests/parameter sweeps | Commons Clause restricts selling products/services deriving substantial value; legal review required |
| backtesting.py | AGPL-3.0-or-later | Active but slower cadence | Simple backtesting library | AGPL network-use copyleft is a major issue for a commercial backend |
| Backtrader | GPL-3.0 | Effectively frozen (last PyPI release 2023 at research time) | Mature event-driven engine | GPL + stale for a new commercial build |

### 8.7.2 Recommendation

- **Core stack:** pandas + NumPy + SciPy + statsmodels + TA-Lib for approved deterministic research/indicator work; Polars + DuckDB + PyArrow for larger columnar ETL/query and Parquet artifacts.
- **Backtest engine:** FOT's own event-driven kernel aligned with the virtual-trading engine, avoiding AGPL/GPL/Commons Clause dependencies and keeping fill semantics shared. Re-evaluate LEAN (Apache-2.0) if multi-asset breadth/ops trade-off changes; if used, isolate it from live-trading features and review every dependency.
- **Avoid:** vectorbt unless counsel accepts Commons Clause or a PRO licence is purchased; backtesting.py AGPL for the backend; Backtrader for new work.
- Pin exact versions, generate an SBOM, scan licences/vulnerabilities, avoid unsafe deserialization (pickle), and keep deterministic numerical conformance fixtures.

## 8.8 G. Notifications

### 8.8.1 Findings

- **FCM** is no-cost at research time and works with Google Play services on Android 7+ (research docs). Android 13+ requires runtime `POST_NOTIFICATIONS`. Data messages are limited to ~4 KB; FCM TLS is point-to-point, not end-to-end, so notifications should carry a minimal wake-up and the app fetches details from FOT over authenticated TLS. Play Data safety must disclose SDK data.
- **UnifiedPush + ntfy** is an optional self-hosted/open alternative. It requires a user-installed distributor/persistent connection; battery and setup trade-offs make it unsuitable as a silent drop-in for mainstream Play users. ntfy server is Apache-2.0; client licences vary.
- In-app and local notifications remain available even when push is not.
- Background limits (Doze, Android 16 job quotas, foreground-service restrictions) mean FOT must not depend on a resident background service for trading or signal evaluation; alerts should be evaluated server-side and delivered by push wake-up where approved.

### 8.8.2 Recommendation

Start with **in-app + Android local notifications** for foreground/periodic checks. Add **FCM minimal wake-up** only if background alerts are approved and notification permission UX is designed. Keep **UnifiedPush/ntfy** optional and documented, not a default. External channels (email/webhook/Telegram) are out of scope until D13-12 approval. Notification payloads never include secrets; delivery failure never changes signal/order state.

## 8.9 H. Persistence and synchronization

### 8.9.1 Findings: Android

- **Room** is the right structured local store for offline caches, outbox, drawings, and read models. It is not encrypted by default; SQLCipher is an optional integration (Community licence BSD-style with attribution; commercial licence from ~$999/app/year at research time for smaller organizations). Use only if sensitive relational data must live on-device.
- **DataStore** is stable/typed and transactional; standard DataStore is not encrypted. DataStore 1.3+ offers a Tink `AeadSerializer` (new; no independent audit verified in research). Do not use deprecated `EncryptedSharedPreferences`/Security Crypto for new work.
- **Android Keystore** is the root for a per-install key. Hardware backing is device-dependent. Keys are non-exportable; a restored backup cannot decrypt Keystore-bound ciphertext. Auto Backup (default, up to 25 MB) and device transfer must exclude credential files, tokens, and FCM registration data.
- **WorkManager** (minSdk 24 at research time) is the right deferrable job mechanism for sync/retry. Do not put credentials in WorkRequest data. Android 16 enforces job runtime quotas by standby bucket; design for occasional sync, not continuous background polling.
- **Restoring an app on a new device cannot recover Keystore-bound secrets automatically.** With no login screen, multi-device sync needs an explicit pairing/recovery code or acceptance of non-recoverability. Never back up credential ciphertext.

### 8.9.2 Findings: backend and sync

- Backend persistence is recommended as **PostgreSQL (optionally TimescaleDB for time-series) + encrypted object storage** with PITR/WAL archiving, lifecycle rules, versioning, and private buckets.
- No-login does not mean no identity: a silent per-install credential (Keystore-generated key → backend-issued short-lived token) supports scoped, revocable access. Backups include user workspace/data per policy but never provider/broker secrets.
- Sync uses cursors, per-entity versions, idempotency keys, and conflict envelopes. Outbox mutations are revalidated by domain rules before execution.
- Cloud sync scope (local only vs backup vs multi-device pairing) is **UNDECIDED** (D13-09).

## 8.10 I. Observability

### 8.10.1 Findings

| Option | Licence/cost | Strength | Caveat |
|---|---|---|---|
| **Sentry** | SDKs MIT; SaaS free developer/paid tiers; self-hosted FSL-1.1-Apache-2.0 (not OSI; converts after two years) | Error/performance tracing, SDK-side scrubbing, self-host option | Data scrubbing must be tested; self-hosted is heavy; SaaS transmits telemetry |
| **Firebase Crashlytics** | No-cost product at research time; proprietary | Low-effort Android crash/ANR reporting | Google ecosystem; 90-day retention/identifiers; data disclosure; no self-host |
| **OpenTelemetry** | Apache-2.0 | Vendor-neutral traces/metrics/logs; Android agent with buffering/redaction | Not a hosted UI/backend; instrumentation maturity varies; needs OTLP backend |
| **Self-hosted alternatives** (GlitchTip, SigNoz, etc.) | Mixed licences/costs | Data control | Operational burden; feature gaps |

### 8.10.2 Recommendation

- Android crash/error reporting: choose **Sentry** if SDK-side redaction/cross-platform or self-host flexibility matters; choose **Crashlytics** only if the Google/Firebase data terms are accepted and Play disclosure is updated. Do not enable both by default.
- Backend: structured JSON logs with correlation IDs + OpenTelemetry-compatible traces/metrics exported to the chosen backend; Sentry for exceptions if approved.
- **Redaction first:** never send API keys, broker tokens, account numbers, raw provider payloads, full prompts with sensitive account data, or raw market-data files as telemetry. A synthetic-secret red-team test is required (D11).
- Telemetry failure must never block app/backend operation. Offline telemetry is buffered with a bounded queue and dropped safely.

## 8.11 J. Security

### 8.11.1 Secret storage and identity

- Backend secret manager/KMS (cloud vendor **UNDECIDED**, D13-08) for provider API keys, broker OAuth client secrets/tokens, FCM service account, backup keys, DB credentials.
- Per-install identity: Android Keystore generates a non-exportable key; registration includes public key and optional Play Integrity/App Check signal; backend issues a short-lived scoped install token; refresh token is stored encrypted or via Keystore-wrapped storage and is revocable. No mandatory login UI.
- App integrity (Play Integrity / Firebase App Check) is an abuse signal, not authentication. It does not prove which user is calling, and it must gracefully handle service outage and devices without Play services. Use layered enforcement: attestation + rate limits + install credentials + anomaly detection.
- Android 16/target-37+ requirements (research date) include mandatory edge-to-edge and predictive back; if any native `.so` is included, 16 KB page-size compliance is required for updates from 1 Feb 2027. Pin/verify at implementation time.

### 8.11.2 Why these integrations are necessary and what happens if unavailable

| Integration | Why necessary | If unavailable |
|---|---|---|
| Secret manager/KMS | Keeps provider/broker/backup secrets off devices and out of DB rows | Privileged broker/AI/backup operations fail closed; local cached workspace still opens read-only |
| Play Integrity/App Check | Raises abuse cost for tampered clients; risk signal | Apply tiered rate limits/read-only mode; do not lock out all users; log anomaly |
| Sentry/Crashlytics | Detect crashes/ANRs/regressions in real devices | App continues; local logs/diagnostics remain; optional alternative provider if policy permits |
| Dependency scanning/SBOM | Prevent supply-chain and licence surprises | Release gate blocks new dependencies until reviewed |
| Egress allowlists | Enforce no-live broker boundary and approved AI/data endpoints | Outbound calls outside allowlist fail closed; alert ops |

## 8.12 Complete integration inventory (33 integrations × 20 fields)

Each integration below includes the 20 fields required by the brief. Fields 1–2 (integration name and category) are in each record heading; fields 3–20 are numbered in the card. A compact overview precedes the full cards. The same data is in `registers/integration_inventory.csv` for sorting/filtering by implementation teams.

### 8.12.1 Overview

| ID | Integration | Category | Primary role | Key licence/cost gate |
|---|---|---|---|---|
| INT-HIST-01 | Dukascopy historical archive (bi5/S3/JForex) | Historical market data | Optional long-history FX and CFD tick/candle source for research and backtesting | Public terms are personal/non-commercial and restrict redistribution/database use |
| INT-HIST-02 | Databento Historical API | Historical market data | Licensed granular exchange-traded historical data for futures, equities, options, and indices | Internal business use by default |
| INT-HIST-03 | Twelve Data historical time series | Historical market data | Multi-asset historical OHLCV candidate for prototypes and licensed commercial display | Personal/internal plans not licensed for commercial display |
| INT-HIST-04 | Massive (formerly Polygon.io) historical data | Historical market data | Licensed US equities/indices/options/FX historical data candidate | Standard individual terms are personal/non-commercial |
| INT-HIST-05 | EODHD historical API | Historical market data | Broad low-cost historical candidate for EOD and intraday research | Non-professional terms restrict resale/redistribution/display |
| INT-LIVE-01 | Twelve Data WebSocket | Live market data | Real-time streaming candidate for multi-asset quotes/bars where licensed | Business display rights required for app users |
| INT-LIVE-02 | Massive (Polygon.io) WebSocket | Live market data | Real-time US-market streaming candidate for equities/indices/options/FX where entitled | Commercial display/redistribution requires business agreement |
| INT-LIVE-03 | Crypto venue native WebSocket adapters | Live market data | Direct venue data for crypto instruments where permitted, with venue-specific symbols, fees, and microstructure | Venue terms govern display/redistribution |
| INT-BRK-01 | cTrader Open API | Broker connectivity | Optional broker read-only account/market data and/or broker demo integration | Open API terms are app-use/GDPR-oriented |
| INT-BRK-02 | Alpaca Trading/OAuth and Paper | Broker connectivity | Optional US-equity read-only and/or paper-trading integration candidate with clear paper-only onboarding | Retail market data personal/non-redistributable |
| INT-BRK-03 | Interactive Brokers TWS/Client Portal Web API | Broker connectivity | Optional read-only/paper integration for IBKR account holders | API market data limited to own-account use |
| INT-BRK-04 | OANDA v20 REST/Streaming | Broker connectivity | Optional FX practice/account data integration candidate | API licence internal-use only |
| INT-BRK-05 | MetaTrader 5 Python bridge | Broker connectivity | Optional broker read-only account/price integration for MT5 users | Python package MIT |
| INT-AI-01 | OpenRouter | AI providers | Primary multi-model gateway candidate for cloud reasoning/structured tasks with provider routing controls | Commercial API terms |
| INT-AI-02 | DeepSeek API | AI providers | Cost-effective reasoning/explanation provider candidate | Provider terms/privacy policy control |
| INT-AI-03 | OpenAI API | AI providers | High-quality reasoning/explanation/vision provider candidate with strict structured outputs | Commercial API terms |
| INT-AI-04 | Anthropic Claude API | AI providers | High-quality critique/reasoning/vision provider candidate with structured outputs and long context | Commercial terms |
| INT-AI-05 | Google Gemini API | AI providers | Multimodal/vision and long-context provider candidate for chart-image notes and research summarization | Paid services generally not used for product improvement and covered by DPA |
| INT-AI-06 | Local model runtime (LiteRT-LM / llama.cpp) | AI providers | Optional local-first/offline lightweight classification and redaction/explanation without sending data to a cloud provider | Runtime licences (LiteRT-LM Apache-2.0 |
| INT-CHT-01 | Vico 3.4.x (native Compose chart library) | Chart technology | Recommended native-first renderer candidate for Compose-based candlestick/indicator charts | Apache-2.0 (verify pinned release) |
| INT-CHT-02 | MPAndroidChart 4.0.1 (native chart library) | Chart technology | Native renderer candidate with broad chart types and a new Compose wrapper | Apache-2.0 |
| INT-CHT-03 | TradingView Lightweight Charts Android wrapper | Chart technology | Lower-licence-risk hybrid option for TradingView-like financial chart UX | Apache-2.0 core and wrapper (verify pinned versions |
| INT-CHT-04 | SciChart Android | Chart technology | Premium native renderer candidate if native performance/annotation needs exceed open-source options and budget is approved | Proprietary |
| INT-QNT-01 | Python quantitative core (pandas, NumPy, SciPy, statsmodels, TA-Lib) | Quantitative libraries | Deterministic research/indicator/statistics foundation for backend quant services | pandas/NumPy/SciPy/statsmodels BSD-3 |
| INT-QNT-02 | Polars + DuckDB + PyArrow | Quantitative libraries | Scalable columnar ETL/query layer for large market datasets and backtest artifacts | Polars MIT |
| INT-NOT-01 | Firebase Cloud Messaging (FCM) | Notifications | Optional push wake-up for Android signal/risk alerts | Firebase/Google API terms |
| INT-NOT-02 | UnifiedPush + ntfy (optional self-hosted path) | Notifications | Optional non-FCM push alternative for users/devices without Google Play services | ntfy server Apache-2.0 |
| INT-PRS-01 | Android local persistence stack (Room, DataStore, Keystore, WorkManager) | Persistence & synchronization | Offline-first local cache, versioned local data, secure per-install keys, and bounded background sync | AndroidX Apache-2.0 |
| INT-PRS-02 | Backend persistence, sync, and backup (PostgreSQL + object storage) | Persistence & synchronization | Authoritative store for market data, event-sourced records, virtual ledger, quant artifacts, AI logs, and encrypted backups | Open-source PostgreSQL/TimescaleDB licence (verify Timescale edition terms) + managed provider terms |
| INT-OBS-01 | Sentry (error tracking and performance) | Observability | Privacy-aware crash/error monitoring and performance traces for Android and backend | SDKs MIT |
| INT-OBS-02 | Firebase Crashlytics | Observability | Low-effort Android crash/ANR reporting alternative if Google ecosystem is acceptable | Proprietary Google SDK/terms |
| INT-SEC-01 | Backend secret manager + per-install identity | Security | Protect provider/broker secrets and authenticate the no-login app installation without exposing keys in the APK | Cloud provider terms |
| INT-SEC-02 | Play Integrity / Firebase App Check | Security | Anti-abuse and app/device integrity signal for backend requests | Google APIs terms |

### 8.12.2 Full integration records

#### INT-HIST-01 — Dukascopy historical archive (bi5/S3/JForex)
*Category: A. Historical market data*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Optional long-history FX and CFD tick/candle source for research and backtesting; not a default commercial source. |
| 4 | **External provider or library** | Dukascopy Bank / JForex public historical archive |
| 5 | **Required capability** | Historical ticks and OHLCV by instrument and period; FX and CFD instruments only. |
| 6 | **API or protocol** | S3 Requester Pays archive / HTTP downloads / JForex Java API; .bi5 LZMA records (20-byte big-endian ticks). |
| 7 | **Data received** | Tick bid/ask/volumes and derived candles, instrument cover if licensed. |
| 8 | **Data sent** | Read/list requests only; no account or order actions. |
| 9 | **Authentication method** | Historical archive access pattern may require AWS Requester Pays; JForex requires account/API context. |
| 10 | **Permissions** | Read-only data access; no trading permission required or requested. |
| 11 | **Rate limits** | No published SLA; community reports throttling/503; adapter must back off and checkpoint. |
| 12 | **Cost model** | Archive requester-pays egress/list costs + development/hourly test pulls; JForex account may be needed. |
| 13 | **Licensing restrictions** | Public terms are personal/non-commercial and restrict redistribution/database use; written Dukascopy agreement required for commercial/internal shared use. Verify before enable. |
| 14 | **Android compatibility** | Not on device; backend ingestion only. |
| 15 | **Backend requirements** | Job worker + object storage + ingestion adapter; decode/scale rules per instrument; retries and coverage tracking. |
| 16 | **Failure behavior** | Backoff/retry; mark missing hours unknown; do not fabricate zero-tick periods; disable adapter on sustained failure. |
| 17 | **Fallback** | Use another licensed historical provider or cached licensed dataset for the asset class. |
| 18 | **Security risks** | Unvalidated binary parsing, wrong price scaling, licence breach, requester-pays cost abuse, endpoint fragility. |
| 19 | **Testing approach** | Golden bi5 fixtures, scaling/timestamp edge cases, licence-gate test, retry/checkpoint test, coverage samples. |
| 20 | **Acceptance criteria** | Adapter passes format/scaling fixtures; licence evidence recorded; coverage report per instrument; no unlicensed redistribution path exists. |

#### INT-HIST-02 — Databento Historical API
*Category: A. Historical market data*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Licensed granular exchange-traded historical data for futures, equities, options, and indices. |
| 4 | **External provider or library** | Databento |
| 5 | **Required capability** | Historical trades, BBO, MBP/MBO, OHLCV, definitions, statistics depending on dataset; spot FX listed as coming soon at research time. |
| 6 | **API or protocol** | HTTPS historical API; Python/C++/Rust clients; CSV/JSON/DBN output. |
| 7 | **Data received** | Datasets, schemas, symbol definitions, historical bars/ticks/depth. |
| 8 | **Data sent** | Dataset/schema/symbology queries. |
| 9 | **Authentication method** | API key (backend-only) with dataset entitlements. |
| 10 | **Permissions** | Read-only entitlement to purchased datasets; venue/redistribution terms may require additional agreements. |
| 11 | **Rate limits** | Plan- and account-dependent; batch jobs should use job IDs/pacing. |
| 12 | **Cost model** | Usage-based data + plan fees (Standard/Plus/Unlimited tiers); exchange fees may apply. |
| 13 | **Licensing restrictions** | Internal business use by default; external redistribution and some exchange data require approval/licences. Review before display to third parties. |
| 14 | **Android compatibility** | No; backend/batch only. |
| 15 | **Backend requirements** | Python ingestion worker, object storage/Parquet, entitlement checks, cost guardrails. |
| 16 | **Failure behavior** | Retry idempotent requests; preserve batch job IDs; mark missing ranges; surface entitlement errors. |
| 17 | **Fallback** | Another licensed exchange-data provider or cached licensed dataset. |
| 18 | **Security risks** | API key leakage, overspend, licensed dataset redistribution, symbol-definition misuse. |
| 19 | **Testing approach** | Contract fixtures per schema, symbology mapping tests, entitlement failure test, batch reproducibility test. |
| 20 | **Acceptance criteria** | Sample pull matches contract; symbol master and dataset lineage recorded; cost cap enforced; no unlicensed export. |

#### INT-HIST-03 — Twelve Data historical time series
*Category: A. Historical market data*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Multi-asset historical OHLCV candidate for prototypes and licensed commercial display. |
| 4 | **External provider or library** | Twelve Data |
| 5 | **Required capability** | Time series 1min-1month, reference data, FX/crypto/equities/indices depending on plan. |
| 6 | **API or protocol** | HTTPS REST JSON/CSV. |
| 7 | **Data received** | OHLCV, instrument metadata, coverage metadata. |
| 8 | **Data sent** | Symbol/interval/date-range queries. |
| 9 | **Authentication method** | API key via Authorization header (backend only). |
| 10 | **Permissions** | Read-only market-data entitlement per plan; business plan needed for customer display. |
| 11 | **Rate limits** | Plan-dependent credits/min and daily/WebSocket limits; free tier very limited. |
| 12 | **Cost model** | Subscription tiers; business/redistribution add-ons. |
| 13 | **Licensing restrictions** | Personal/internal plans not licensed for commercial display; business plan/redistribution rights needed; raw redistribution requires separate agreement. |
| 14 | **Android compatibility** | No direct calls; backend proxy only. |
| 15 | **Backend requirements** | Ingestion adapter, cache, quota manager, symbol mapping, licence flag per feed. |
| 16 | **Failure behavior** | Respect 429/Retry-After; backoff; mark stale/gaps; pause job on quota exhaustion. |
| 17 | **Fallback** | Another licensed provider; cached data with visible as-of label. |
| 18 | **Security risks** | Key exposure, quota exhaustion, licence breach, incorrect symbol mapping. |
| 19 | **Testing approach** | Mock 429/timeout, symbol/timezone fixtures, quota accounting test, licence-flag unit tests. |
| 20 | **Acceptance criteria** | Sample coverage matches vendor; keys never appear client-side; quota/budget guard works; feed marked commercial/non-commercial correctly. |

#### INT-HIST-04 — Massive (formerly Polygon.io) historical data
*Category: A. Historical market data*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Licensed US equities/indices/options/FX historical data candidate. |
| 4 | **External provider or library** | Massive (Polygon.io) |
| 5 | **Required capability** | REST aggregates, quotes, trades, reference data; asset coverage plan-dependent; FX bars derived from quotes. |
| 6 | **API or protocol** | HTTPS REST JSON; S3 flat files on supported plans. |
| 7 | **Data received** | OHLCV aggregates, quotes/trades, tickers, corporate actions (per plan). |
| 8 | **Data sent** | Ticker/date/range requests. |
| 9 | **Authentication method** | API key/bearer token (backend only). |
| 10 | **Permissions** | Plan entitlement; business terms required for organizational/commercial use. |
| 11 | **Rate limits** | Plan-dependent; free tier very limited (5 calls/min at research time). |
| 12 | **Cost model** | Individual/business subscription tiers; real-time and flat files priced higher. |
| 13 | **Licensing restrictions** | Standard individual terms are personal/non-commercial; business terms and redistribution permissions required for FOT multi-user use. |
| 14 | **Android compatibility** | No; backend only. |
| 15 | **Backend requirements** | Python ingestion, flat-file processor, parquet/object storage, licence metadata. |
| 16 | **Failure behavior** | Backoff on 429/5xx; resume by cursor/date; mark partial data; stop on auth/entitlement errors. |
| 17 | **Fallback** | Another licensed provider for same asset class; cached licensed data. |
| 18 | **Security risks** | Key leakage, licence breach, incorrect FX quote-derived bar semantics, large egress bills. |
| 19 | **Testing approach** | Contract tests with recorded fixtures, pagination/cursor tests, business-licence gate test. |
| 20 | **Acceptance criteria** | Data matches provider samples; business licence flag required for any multi-user feed; symbol/corporate-action mappings validated. |

#### INT-HIST-05 — EODHD historical API
*Category: A. Historical market data*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Broad low-cost historical candidate for EOD and intraday research. |
| 4 | **External provider or library** | EODHD |
| 5 | **Required capability** | EOD 30+ years (vendor claim), intraday and FX/crypto coverage plan-dependent. |
| 6 | **API or protocol** | HTTPS REST JSON/CSV. |
| 7 | **Data received** | EOD/intraday OHLCV, fundamentals, corporate actions depending on plan. |
| 8 | **Data sent** | Ticker/date/interval queries. |
| 9 | **Authentication method** | API token (backend only). |
| 10 | **Permissions** | Plan entitlement; commercial use requires business terms. |
| 11 | **Rate limits** | Plan-dependent; free tier ~20 calls/day at research time. |
| 12 | **Cost model** | Subscription tiers + commercial agreement. |
| 13 | **Licensing restrictions** | Non-professional terms restrict resale/redistribution/display; professional/external use requires written approval. |
| 14 | **Android compatibility** | No; backend only. |
| 15 | **Backend requirements** | Adapter + cache + licence metadata + corporate-action normalizer. |
| 16 | **Failure behavior** | Backoff, cursor resume, mark gaps/partial responses, quota guard. |
| 17 | **Fallback** | Another licensed dataset or cached data. |
| 18 | **Security risks** | Token leakage, licence breach, data quality variation, vendor coverage claims unverified. |
| 19 | **Testing approach** | Sample pulls vs vendor values, quota tests, corporate-action fixtures, licence-gate test. |
| 20 | **Acceptance criteria** | Coverage report validated per instrument; commercial-use flag required; no raw export of restricted datasets. |

#### INT-LIVE-01 — Twelve Data WebSocket
*Category: B. Live market data*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Real-time streaming candidate for multi-asset quotes/bars where licensed. |
| 4 | **External provider or library** | Twelve Data |
| 5 | **Required capability** | WebSocket price updates/streaming per plan; symbols and fields plan-dependent. |
| 6 | **API or protocol** | WSS/WebSocket with subscribe messages. |
| 7 | **Data received** | Live price/quote/candle events, timestamps. |
| 8 | **Data sent** | Subscribe/unsubscribe messages. |
| 9 | **Authentication method** | API key in WebSocket connection (backend only). |
| 10 | **Permissions** | Plan entitlement + business/display rights. |
| 11 | **Rate limits** | Plan-dependent; limited connections, symbols and client events. |
| 12 | **Cost model** | Subscription + business/redistribution add-ons; overage rules plan-specific. |
| 13 | **Licensing restrictions** | Business display rights required for app users; raw redistribution separately licensed. |
| 14 | **Android compatibility** | No direct stream; backend terminates stream and serves FOT API. |
| 15 | **Backend requirements** | Stream worker, canonical mapper, heartbeat, stale detector, Redis/queue not mandatory. |
| 16 | **Failure behavior** | Reconnect with backoff, resubscribe, sequence gap detection, degrade to STALE/UNAVAILABLE. |
| 17 | **Fallback** | Polling licensed REST at controlled interval or secondary provider; never fabricate ticks. |
| 18 | **Security risks** | Key leakage, quota exhaustion, shared-feed data contamination, reconnect storms. |
| 19 | **Testing approach** | Mock stream disconnect/out-of-order/duplicate, reconnect and gap tests, stale-detection timing test. |
| 20 | **Acceptance criteria** | Reconnect/catch-up and no-silent-mix tests pass; feed labelled; key absent from client builds. |

#### INT-LIVE-02 — Massive (Polygon.io) WebSocket
*Category: B. Live market data*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Real-time US-market streaming candidate for equities/indices/options/FX where entitled. |
| 4 | **External provider or library** | Massive (Polygon.io) |
| 5 | **Required capability** | Real-time aggregates/trades/quotes by asset channel, plan-dependent. |
| 6 | **API or protocol** | WSS WebSocket. |
| 7 | **Data received** | Live aggregates/trades/quotes/reference events. |
| 8 | **Data sent** | Auth and subscription messages. |
| 9 | **Authentication method** | API key on connection (backend only). |
| 10 | **Permissions** | Real-time plan entitlement + business terms. |
| 11 | **Rate limits** | Plan/symbol/channel limits; connection limits per account. |
| 12 | **Cost model** | Real-time plan and business/redistribution fees. |
| 13 | **Licensing restrictions** | Commercial display/redistribution requires business agreement; exchange fees may apply. |
| 14 | **Android compatibility** | No; backend only. |
| 15 | **Backend requirements** | Stream worker, channel subscription manager, canonical normalization, gap/revision detection. |
| 16 | **Failure behavior** | Reconnect/backoff, resubscribe, mark stale, buffer and recover via REST aggregates. |
| 17 | **Fallback** | Licensed REST polling or secondary feed; cached data labelled stale. |
| 18 | **Security risks** | Key leakage, entitlement breach, market-hours calendar errors, reconnect storm. |
| 19 | **Testing approach** | Fixture replay, disconnect/gap tests, calendar/session tests, feed-label contract tests. |
| 20 | **Acceptance criteria** | Stream data reconciles with REST sample; stale/reconnect tests pass; licence flags enforced. |

#### INT-LIVE-03 — Crypto venue native WebSocket adapters
*Category: B. Live market data*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Direct venue data for crypto instruments where permitted, with venue-specific symbols, fees, and microstructure. |
| 4 | **External provider or library** | Selected crypto venues (for example Coinbase/Kraken), subject to jurisdiction and licence; one adapter per venue. |
| 5 | **Required capability** | Trades, quotes, candles, and optional depth depending on venue API. |
| 6 | **API or protocol** | WSS/WebSocket (REST snapshots for catch-up). |
| 7 | **Data received** | Venue symbols, trades, quotes, candles, depth snapshots/deltas where subscribed. |
| 8 | **Data sent** | Subscription/heartbeat messages. |
| 9 | **Authentication method** | Public market data where offered; private/account use only if a later approved read-only need exists (not in scope now). |
| 10 | **Permissions** | Public market-data access per venue terms; no trading/private keys. |
| 11 | **Rate limits** | Venue-specific connection/channel/message limits; enforce adapter limits. |
| 12 | **Cost model** | Usually public no-fee data, but infrastructure/egress/storage costs; account/API-tier rules vary. |
| 13 | **Licensing restrictions** | Venue terms govern display/redistribution; legal review per venue; no assumption of global coverage. |
| 14 | **Android compatibility** | No; backend only. |
| 15 | **Backend requirements** | One connector per venue with canonical symbol map, sequencing, snapshot/delta handling, health monitor. |
| 16 | **Failure behavior** | Reconnect, snapshot resync, drop depth on sequence gap, mark data stale. |
| 17 | **Fallback** | Another venue for the same pair only as an explicit separate feed; never silently merge venue prices. |
| 18 | **Security risks** | Untrusted public feed parsing, sequence gap, symbol collision, venue API changes. |
| 19 | **Testing approach** | Recorded message replay, sequence-gap tests, symbol mapping tests, health/timeout tests. |
| 20 | **Acceptance criteria** | Venue fixtures reproduce trades/candles; sequence gaps flagged; no mixing of venues under one feed ID. |

#### INT-BRK-01 — cTrader Open API
*Category: C. Broker connectivity*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Optional broker read-only account/market data and/or broker demo integration; mode remains undecided. |
| 4 | **External provider or library** | Spotware cTrader Open API |
| 5 | **Required capability** | OAuth app access; view-only `accounts` scope or full `trading` scope; demo and live use separate endpoints. |
| 6 | **API or protocol** | OAuth 2.0 + Protobuf/JSON over TCP/WebSocket. |
| 7 | **Data received** | Account list/details, symbols, prices, historical bars, demo order/position status where approved. |
| 8 | **Data sent** | Auth/consent, read requests, and only in approved DEMO mode demo-order requests. |
| 9 | **Authentication method** | OAuth 2.0 authorization code with PKCE-equivalent redirect via Custom Tab; tokens stored backend-side. |
| 10 | **Permissions** | READ_ONLY: `accounts` view-only scope only. DEMO: demo endpoint + demo account; never request live trading scope. |
| 11 | **Rate limits** | Published limits around 50 non-historical requests/s per connection and 5/s historical at research time; verify current docs. |
| 12 | **Cost model** | API use free per public docs; pricing/terms can change without notice; data/exchange fees may apply. |
| 13 | **Licensing restrictions** | Open API terms are app-use/GDPR-oriented; exchange data display/redistribution for public apps is not clearly granted. Confirm before enabling. |
| 14 | **Android compatibility** | Client uses browser/Custom Tab for consent and FOT backend API; no native SDK assumed. |
| 15 | **Backend requirements** | OAuth token exchange, encrypted token vault, demo/live endpoint allowlist, connection manager, audit. |
| 16 | **Failure behavior** | Token expiry/revocation, reconnect/backoff, rate-limit backoff, map errors; disable demo adapter on repeated failures. |
| 17 | **Fallback** | Read-only display unavailable; local virtual engine continues; no hidden fallback to another broker. |
| 18 | **Security risks** | Scope escalation, live endpoint misconfiguration, token leakage, third-party data-display breach. |
| 19 | **Testing approach** | Mock OAuth/redirect, scope/capability gate tests, endpoint-isolation tests, recorded protocol fixtures. |
| 20 | **Acceptance criteria** | Only approved scopes requested; demo/live endpoints separated; zero order path in READ_ONLY; licence review recorded. |

#### INT-BRK-02 — Alpaca Trading/OAuth and Paper
*Category: C. Broker connectivity*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Optional US-equity read-only and/or paper-trading integration candidate with clear paper-only onboarding. |
| 4 | **External provider or library** | Alpaca |
| 5 | **Required capability** | Trading API, OAuth for third-party apps, separate paper and live environments; free paper-only account available. |
| 6 | **API or protocol** | HTTPS REST + WebSocket (market data/streaming). |
| 7 | **Data received** | Account, positions, orders, market data/paper fills depending on scope. |
| 8 | **Data sent** | OAuth exchange (backend), read requests; in DEMO mode paper order requests if approved. |
| 9 | **Authentication method** | OAuth 2.0 (preferred; scopes default read-only; `env=paper` limits consent); API key/secret alternative stored backend-only. |
| 10 | **Permissions** | Read-only OAuth with no `trading`/`account:write` scopes; paper env only. Do not use retail key pair as read-only. |
| 11 | **Rate limits** | Trading API about 200 requests/min/account at research time; market data plan limits. |
| 12 | **Cost model** | Paper/API access may be free; market-data plans from free to paid; business data agreement for commercial display. |
| 13 | **Licensing restrictions** | Retail market data personal/non-redistributable; standalone market-data agreement required for commercial app use. |
| 14 | **Android compatibility** | Browser/Custom Tab OAuth + backend API; no first-party Android SDK assumed. |
| 15 | **Backend requirements** | OAuth code exchange, backend token vault, paper-only guard, optional read-only account sync. |
| 16 | **Failure behavior** | OAuth denied/expired, paper outage, rate limit: mark unavailable and never alter virtual account. |
| 17 | **Fallback** | Local virtual engine; no automatic live environment fallback. |
| 18 | **Security risks** | Scope creep, live key misuse, token leakage, confusion of paper vs live endpoints. |
| 19 | **Testing approach** | OAuth scope tests, paper-only guard, simulated expired token, isolation from virtual ledger. |
| 20 | **Acceptance criteria** | Scopes/env verified on every token; no live endpoint configured; demo results labelled BROKER_DEMO. |

#### INT-BRK-03 — Interactive Brokers TWS/Client Portal Web API
*Category: C. Broker connectivity*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Optional read-only/paper integration for IBKR account holders; heavier operational footprint. |
| 4 | **External provider or library** | Interactive Brokers |
| 5 | **Required capability** | TWS API with Read-Only API setting; Client Portal Web API via gateway; paper accounts separate from live. |
| 6 | **API or protocol** | TCP socket to TWS/IB Gateway; HTTPS gateway API; streaming. |
| 7 | **Data received** | Account/portfolio, contract details, market data, paper order status (if demo allowed). |
| 8 | **Data sent** | Read requests; demo order requests only in explicit DEMO mode. |
| 9 | **Authentication method** | Login in TWS/IB Gateway or OAuth for Client Portal; paper credentials separate; gateway/browser SSO. |
| 10 | **Permissions** | TWS Read-Only API enabled; paper account; market data requires brokerage session for Client Portal (read-only session lacks market data). |
| 11 | **Rate limits** | TWS approximately market-data-lines ÷ 2 requests/s (50/s with 100 lines); historical stricter; Client Portal ~10 req/s with endpoint-specific limits and 429/IP penalties. |
| 12 | **Cost model** | API free with eligible account; data subscriptions and commissions/pricing vary; paper requires eligible account. |
| 13 | **Licensing restrictions** | API market data limited to own-account use; third-party display/sharing/derived feeds prohibited without separate agreement. |
| 14 | **Android compatibility** | No; requires backend/desktop gateway or TWS host; not on Android. |
| 15 | **Backend requirements** | Gateway/TWS process, session supervision, connector service, allowlist; high operational burden. |
| 16 | **Failure behavior** | Daily gateway restart/auth challenges; reconnect/backoff, health checks, mark unavailable; no automatic order retries. |
| 17 | **Fallback** | Local virtual engine; read-only unavailable. |
| 18 | **Security risks** | Desktop session exposure, gateway port exposure, credential storage, live/paper misconfiguration, data redistribution breach. |
| 19 | **Testing approach** | Paper sandbox smoke tests, read-only setting verification, gateway restart test, pacing/429 test. |
| 20 | **Acceptance criteria** | Verified Read-Only/TWS setting or no order capability; paper-only guard; own-account data-use review documented. |

#### INT-BRK-04 — OANDA v20 REST/Streaming
*Category: C. Broker connectivity*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Optional FX practice/account data integration candidate; read-only enforcement is weaker for personal tokens. |
| 4 | **External provider or library** | OANDA |
| 5 | **Required capability** | REST/streaming accounts, instruments, pricing, candles, and practice orders. |
| 6 | **API or protocol** | HTTPS REST + HTTP streaming. |
| 7 | **Data received** | Account summary, instruments, pricing/candles, practice order/position state. |
| 8 | **Data sent** | Read requests; in approved DEMO mode practice order requests only. |
| 9 | **Authentication method** | Bearer personal access token; separate practice token; no documented token-level read-only scope for personal tokens. |
| 10 | **Permissions** | Use practice host/token only; do not use live token. Read-only cannot be guaranteed by scope for personal tokens, so read-only mode should not be enabled unless broker-side/enterprise control is confirmed. |
| 11 | **Rate limits** | Research-time guide: ~120 requests/s per IP, 20 active streams/IP, 2 new connections/s; verify current docs. |
| 12 | **Cost model** | API use subject to licence/account terms; practice vs live environment; market data/costs vary. |
| 13 | **Licensing restrictions** | API licence internal-use only; no third-party access/publication of rates without written permission. |
| 14 | **Android compatibility** | No; backend terminates streams. |
| 15 | **Backend requirements** | Backend practice-only token vault, endpoint guard, health/reconnect, capability declaration READ_ONLY_UNPROVEN if no scope. |
| 16 | **Failure behavior** | Token expiry/429/stream drop -> backoff, reconnect, mark unavailable; never fall back to live host. |
| 17 | **Fallback** | Local virtual engine; another approved broker adapter if configured. |
| 18 | **Security risks** | Personal token has broad admin/trading access; live/practice mix-up; licence breach; stream leakage. |
| 19 | **Testing approach** | Practice-host allowlist test, scope declaration test, reconnect/backoff test, token redaction test. |
| 20 | **Acceptance criteria** | Live hosts/tokens absent; adapter cannot claim proven read-only without verified broker control; no practice order in READ_ONLY mode. |

#### INT-BRK-05 — MetaTrader 5 Python bridge
*Category: C. Broker connectivity*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Optional broker read-only account/price integration for MT5 users; requires Windows terminal host. |
| 4 | **External provider or library** | MetaQuotes MetaTrader 5 Python package + broker MT5 terminal |
| 5 | **Required capability** | Drives local MT5 terminal via IPC for account/prices/history/orders; investor password can provide view-only login. |
| 6 | **API or protocol** | Local IPC via Python package (Windows x86-64 wheels at research time). |
| 7 | **Data received** | Account info, symbols, ticks, rates, positions/orders depending on login rights. |
| 8 | **Data sent** | Read requests; demo order requests only if explicitly enabled on a demo account. |
| 9 | **Authentication method** | MT5 account number/password/server or investor password; credentials held in backend/Windows host secret store. |
| 10 | **Permissions** | Investor password (view-only) + external Python trading disabled; demo accounts only for any approved demo mode. |
| 11 | **Rate limits** | No central published limit; broker/server-specific; adapter must throttle and monitor failures. |
| 12 | **Cost model** | Package MIT/free; Windows host/VM and broker data terms apply. |
| 13 | **Licensing restrictions** | Python package MIT; broker/exchange market-data terms apply and are broker-specific. |
| 14 | **Android compatibility** | No; requires Windows host/VM/terminal bridge. |
| 15 | **Backend requirements** | Dedicated Windows bridge service, secure tunnel to core backend, session health and auditing. |
| 16 | **Failure behavior** | Terminal/broker outage: reconnect, mark unavailable, never retry orders blindly. |
| 17 | **Fallback** | Local virtual engine; read-only unavailable. |
| 18 | **Security risks** | Windows host compromise, credential exposure, trading enabled accidentally, broker terms breach. |
| 19 | **Testing approach** | Broker demo/investor login fixture, trading-disabled setting check, disconnect/reconnect test, audit test. |
| 20 | **Acceptance criteria** | Investor/read-only login proven; external trading disabled; live endpoints impossible; operational runbook tested. |

#### INT-AI-01 — OpenRouter
*Category: D. AI providers*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Primary multi-model gateway candidate for cloud reasoning/structured tasks with provider routing controls. |
| 4 | **External provider or library** | OpenRouter |
| 5 | **Required capability** | OpenAI-compatible Chat Completions/Responses; model/provider-dependent structured outputs, tools, vision; provider routing. |
| 6 | **API or protocol** | HTTPS REST; optional streaming. |
| 7 | **Data received** | Model catalog, completion/structured JSON, usage, errors. |
| 8 | **Data sent** | Redacted prompt/context, schema, images only when task requires, routing preferences. |
| 9 | **Authentication method** | API key stored backend-only; per-key budgets/limits. |
| 10 | **Permissions** | Account-level API access; provider allow/deny and data-collection controls where available. |
| 11 | **Rate limits** | Credit/budget/rate classes; free models limited; account-specific limits; handle 402/403/429. |
| 12 | **Cost model** | Model usage + platform fee (~5.5% standard at research time); varies by model. |
| 13 | **Licensing restrictions** | Commercial API terms; model/provider terms flow through; some providers train on inputs unless zero-data-retention/deny controls applied. |
| 14 | **Android compatibility** | No direct calls; backend AI gateway only. |
| 15 | **Backend requirements** | AI gateway adapter, schema validator, cost/usage accounting, caching, provider allow/deny, fallback router. |
| 16 | **Failure behavior** | Classify 401/402/403/429/5xx/timeouts; retry only idempotent within budget; fail closed on unusable output. |
| 17 | **Fallback** | Task-specific secondary provider/model if policy allows; otherwise UNAVAILABLE. |
| 18 | **Security risks** | Sensitive data sent to third-party models, provider logging/training, prompt injection via external content, key leakage, cost runaway. |
| 19 | **Testing approach** | Mock provider contract tests, schema tests, budget cap tests, data-policy routing tests, fallback tests. |
| 20 | **Acceptance criteria** | Only approved models reachable per task; data-collection policy enforced; invalid output blocked; spend tracked and capped. |

#### INT-AI-02 — DeepSeek API
*Category: D. AI providers*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Cost-effective reasoning/explanation provider candidate; use only if data terms acceptable. |
| 4 | **External provider or library** | DeepSeek |
| 5 | **Required capability** | OpenAI/Anthropic-compatible APIs; JSON output; tools; vision on selected models; large context depending on model. |
| 6 | **API or protocol** | HTTPS REST. |
| 7 | **Data received** | Model completions/structured output, usage, errors. |
| 8 | **Data sent** | Redacted prompt/context; images on vision-capable models only. |
| 9 | **Authentication method** | API key stored backend-only. |
| 10 | **Permissions** | Account-level API access; no special scopes. |
| 11 | **Rate limits** | Account/model concurrency and 429 limits; verify current pricing/limits page. |
| 12 | **Cost model** | Token pricing with cache-hit/off-peak variations; model-dependent. |
| 13 | **Licensing restrictions** | Provider terms/privacy policy control; research indicates inputs/outputs may be used for model improvement unless separately agreed; confirm DPA/ZDR availability. |
| 14 | **Android compatibility** | No; backend only. |
| 15 | **Backend requirements** | Adapter with schema validation, data-policy gate, budget caps, audit. |
| 16 | **Failure behavior** | Backoff on 429; no retry storm; fail closed if data policy unmet. |
| 17 | **Fallback** | Approved alternate provider or UNAVAILABLE. |
| 18 | **Security risks** | Data-training/retention exposure, jurisdiction/privacy concerns, model capability mismatch, key leakage. |
| 19 | **Testing approach** | Mock API fixtures, schema tests, data-policy gate tests, cost/latency logging tests. |
| 20 | **Acceptance criteria** | Data-policy approval recorded per task; no sensitive fields sent; invalid outputs rejected. |

#### INT-AI-03 — OpenAI API
*Category: D. AI providers*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | High-quality reasoning/explanation/vision provider candidate with strict structured outputs. |
| 4 | **External provider or library** | OpenAI |
| 5 | **Required capability** | Chat Completions/Responses; strict JSON Schema structured outputs; tools; vision; model-specific context limits. |
| 6 | **API or protocol** | HTTPS REST; native SDK/API. |
| 7 | **Data received** | Structured output/completions, usage, refusals, errors. |
| 8 | **Data sent** | Redacted prompt/context, schema, images where needed. |
| 9 | **Authentication method** | API key in backend secret store; project-scoped keys preferred. |
| 10 | **Permissions** | Project/account API access; model availability by tier. |
| 11 | **Rate limits** | Tier-based RPM/RPD/TPM/TPD; check account limits; 429 handling. |
| 12 | **Cost model** | Per-token pricing varying by model/context/caching; organization budgets recommended. |
| 13 | **Licensing restrictions** | Commercial API terms; default abuse logs may retain content up to 30 days; eligible orgs can request modified monitoring/ZDR; store=false where applicable. |
| 14 | **Android compatibility** | No; backend only. |
| 15 | **Backend requirements** | AI gateway adapter, strict schema validator, org budget monitor, redaction, audit. |
| 16 | **Failure behavior** | Timeouts/429/refusal/schema errors -> bounded retries, approved fallback, or UNAVAILABLE. |
| 17 | **Fallback** | Secondary approved provider/model; deterministic analysis continues where policy allows. |
| 18 | **Security risks** | Prompt injection via untrusted content, PII in prompts, data retention, key leakage, cost spikes. |
| 19 | **Testing approach** | Schema fuzz tests, refusal handling, timeout/429, redaction tests, replay trace tests. |
| 20 | **Acceptance criteria** | Strict schema enforced; refusals/errors never enter decision; data controls and budget verified. |

#### INT-AI-04 — Anthropic Claude API
*Category: D. AI providers*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | High-quality critique/reasoning/vision provider candidate with structured outputs and long context. |
| 4 | **External provider or library** | Anthropic |
| 5 | **Required capability** | Messages API; structured JSON outputs; strict tools; vision; long context depending on model; OpenAI compatibility layer has gaps. |
| 6 | **API or protocol** | HTTPS REST native Messages API (preferred over compatibility layer). |
| 7 | **Data received** | Structured outputs/tool results, usage, errors. |
| 8 | **Data sent** | Redacted prompt/context, schema/tools, images when required. |
| 9 | **Authentication method** | API key in backend secret store. |
| 10 | **Permissions** | Workspace/account API access; model access per organization. |
| 11 | **Rate limits** | Per-model/tier RPM/ITPM/OTPM; 429/529 handling. |
| 12 | **Cost model** | Per-token pricing, cache write/read tiers, long-context multipliers depending on model. |
| 13 | **Licensing restrictions** | Commercial terms; default input/output deletion within ~30 days; ZDR available by arrangement for eligible orgs; some models/features may be excluded. |
| 14 | **Android compatibility** | No; backend only. |
| 15 | **Backend requirements** | Native adapter (not OpenAI-compat layer for strict features), schema validator, budget/caching, audit. |
| 16 | **Failure behavior** | Retry per policy with jitter; degrade to fallback/UNAVAILABLE; do not silently coerce invalid strict output. |
| 17 | **Fallback** | Approved secondary provider/model or UNAVAILABLE. |
| 18 | **Security risks** | Data retention, prompt injection, tool misuse, key leakage, model-specific output constraints. |
| 19 | **Testing approach** | Native contract fixtures, strict-tool/schema tests, refusal/error paths, fallback test. |
| 20 | **Acceptance criteria** | Native structured output validated; no unsupported compat assumptions; retention policy recorded; history traceable. |

#### INT-AI-05 — Google Gemini API
*Category: D. AI providers*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Multimodal/vision and long-context provider candidate for chart-image notes and research summarization. |
| 4 | **External provider or library** | Google Gemini API (Google AI Studio/Gemini API) |
| 5 | **Required capability** | Multimodal inputs (text/image/video/audio/PDF), JSON Schema structured output, function calling; native Interactions/Generate Content endpoints; OpenAI-compatible endpoint exists but feature parity differs. |
| 6 | **API or protocol** | HTTPS REST native API (preferred). |
| 7 | **Data received** | Structured/text/vision output, usage, safety blocks, errors. |
| 8 | **Data sent** | Redacted prompt/context, chart images/chart metadata where approved. |
| 9 | **Authentication method** | API key in backend secret store (project-scoped). |
| 10 | **Permissions** | Project API access; model availability/quota by tier. |
| 11 | **Rate limits** | Per-project RPM/TPM/RPD; 429 RESOURCE_EXHAUSTED; paid/free quotas differ. |
| 12 | **Cost model** | Token pricing by model/mode (standard/batch/flex/priority); free vs paid limits. |
| 13 | **Licensing restrictions** | Paid services generally not used for product improvement and covered by DPA; unpaid services may use inputs; logging policy differs by project date. Confirm at integration time. |
| 14 | **Android compatibility** | No direct cloud calls; local LiteRT-LM is separate; backend gateway only. |
| 15 | **Backend requirements** | Native adapter, image handling with size/hash controls, PII redaction, paid-tier policy gate, schema validator. |
| 16 | **Failure behavior** | Safety block/400/429/timeout -> explicit error/fallback/UNAVAILABLE; images never used as sole decision evidence. |
| 17 | **Fallback** | Approved text/vision provider or UNAVAILABLE; structured quantitative analysis unchanged. |
| 18 | **Security risks** | Unpaid-tier training/logging, image data leakage, safety blocks, key leakage, hallucinated visual claims. |
| 19 | **Testing approach** | Vision fixtures with known chart facts, safety-block tests, schema tests, paid-tier policy test. |
| 20 | **Acceptance criteria** | Vision claims flagged unverified vs structured truth; paid-tier/retention recorded; structured output validated. |

#### INT-AI-06 — Local model runtime (LiteRT-LM / llama.cpp)
*Category: D. AI providers*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Optional local-first/offline lightweight classification and redaction/explanation without sending data to a cloud provider. |
| 4 | **External provider or library** | Google AI Edge LiteRT-LM (Android/Kotlin) or llama.cpp (backend/operator) |
| 5 | **Required capability** | On-device/backend local inference; JSON-schema/grammar-constrained output; vision on supported models; hardware/model dependent. |
| 6 | **API or protocol** | In-process Kotlin/C++ API (LiteRT-LM) or local llama-server OpenAI-compatible HTTP (llama.cpp). |
| 7 | **Data received** | Local prompts/features; model files/config. |
| 8 | **Data sent** | None off-device; local IPC only. |
| 9 | **Authentication method** | No network auth; model integrity/hash verification; operator-controlled local endpoint if used. |
| 10 | **Permissions** | App-local compute; downloaded models must respect licences; no extra Android permissions for local inference. |
| 11 | **Rate limits** | Hardware-bound; enforce concurrency/timeouts/memory caps; no provider rate limit. |
| 12 | **Cost model** | No token fees; device/battery/backend compute and model distribution/storage cost. |
| 13 | **Licensing restrictions** | Runtime licences (LiteRT-LM Apache-2.0; llama.cpp MIT at research time) plus separate model weights licences; verify each model. |
| 14 | **Android compatibility** | LiteRT-LM is Kotlin/Android-oriented; device memory/thermal limits require benchmarking and fallback. Android 24 baseline; native 16KB page-size compliance if .so included. |
| 15 | **Backend requirements** | Optional; model registry, integrity hashes, resource limits, evaluation harness. |
| 16 | **Failure behavior** | OOM/thermal/timeout -> disable local task and mark unavailable; never silently send private data to cloud unless policy allows. |
| 17 | **Fallback** | Deterministic algorithm or approved cloud provider only if data policy permits; otherwise UNAVAILABLE. |
| 18 | **Security risks** | Model supply-chain tampering, prompt injection, memory/battery drain, local data remanence, licence breach. |
| 19 | **Testing approach** | Device matrix benchmarks, schema/constrained decoding tests, thermal/OOM tests, model hash checks. |
| 20 | **Acceptance criteria** | Benchmarks meet latency/memory budget on target devices; model hash verified; no network egress by default; quality threshold recorded. |

#### INT-CHT-01 — Vico 3.4.x (native Compose chart library)
*Category: E. Chart technology*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Recommended native-first renderer candidate for Compose-based candlestick/indicator charts. |
| 4 | **External provider or library** | Vico (open source) |
| 5 | **Required capability** | Compose-first Cartesian charts, candlestick layer, custom layers, scrolling/zoom; smaller built-in catalogue than full trading suites. |
| 6 | **API or protocol** | Library dependency (Kotlin/Compose). |
| 7 | **Data received** | Canonical candle series, overlays, axes config from FOT chart contract. |
| 8 | **Data sent** | None; in-process rendering. |
| 9 | **Authentication method** | Not applicable. |
| 10 | **Permissions** | No extra runtime permissions. |
| 11 | **Rate limits** | Not applicable; measure frame time/memory. |
| 12 | **Cost model** | No licence fee; engineering/benchmark cost. |
| 13 | **Licensing restrictions** | Apache-2.0 (verify pinned release); no paid tier required for core. |
| 14 | **Android compatibility** | Native Jetpack Compose; minSdk 24 at research time for v3.4.0; verify current release compatibility. |
| 15 | **Backend requirements** | None; optional server downsampling/aggregation. |
| 16 | **Failure behavior** | Render/data errors isolated per chart pane; fall back to table/simple view or reduce panes. |
| 17 | **Fallback** | MPAndroidChart, Lightweight Charts WebView, or SciChart after spike, behind chart contract. |
| 18 | **Security risks** | Dependency vulnerabilities/updates; custom drawing bugs; no data-egress risk. |
| 19 | **Testing approach** | Golden chart screenshots, pan/zoom gesture tests, 30k-100k bar benchmarks on low/mid/high devices, overlay/drawing tests, accessibility table. |
| 20 | **Acceptance criteria** | Meets D11 frame-time/memory targets for 2-pane/4-pane fixtures; supports all core overlay types; license/security scan clean. |

#### INT-CHT-02 — MPAndroidChart 4.0.1 (native chart library)
*Category: E. Chart technology*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Native renderer candidate with broad chart types and a new Compose wrapper. |
| 4 | **External provider or library** | MPAndroidChart (open source) |
| 5 | **Required capability** | Candlestick/combined and multiple chart types; Compose module wraps Android Views; v4.x is a recent rewrite. |
| 6 | **API or protocol** | Library dependency (Kotlin/Android Views + Compose wrapper). |
| 7 | **Data received** | Canonical series/datasets and annotations. |
| 8 | **Data sent** | None; in-process. |
| 9 | **Authentication method** | Not applicable. |
| 10 | **Permissions** | No extra runtime permissions. |
| 11 | **Rate limits** | Not applicable. |
| 12 | **Cost model** | No licence fee; engineering/benchmark cost. |
| 13 | **Licensing restrictions** | Apache-2.0. |
| 14 | **Android compatibility** | Native Android Views inside Compose via MPChartCompose; minSdk/compileSdk constraints at research time: minSdk 23, Java 17, Kotlin 2.0; Compose module compileSdk 37. |
| 15 | **Backend requirements** | None. |
| 16 | **Failure behavior** | View-level errors isolated; degrade pane to table or fallback renderer. |
| 17 | **Fallback** | Vico or Lightweight Charts after spike. |
| 18 | **Security risks** | Fresh rewrite maturity risk, dependency updates, custom marker bugs. |
| 19 | **Testing approach** | Pin version; golden screenshots; large-series benchmark; drawing/marker tests; lifecycle/Compose interop tests. |
| 20 | **Acceptance criteria** | Passes spike criteria and regression suite; pinned version has no known critical advisories; drawing/overlay contract tests pass. |

#### INT-CHT-03 — TradingView Lightweight Charts Android wrapper
*Category: E. Chart technology*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Lower-licence-risk hybrid option for TradingView-like financial chart UX. |
| 4 | **External provider or library** | TradingView Lightweight Charts + Android wrapper |
| 5 | **Required capability** | HTML5 canvas charts with streaming, crosshair, series, custom primitives; Android wrapper uses WebView. |
| 6 | **API or protocol** | JS library + WebView bridge; packaged local assets via WebViewAssetLoader. |
| 7 | **Data received** | OHLCV JSON/series and overlay commands from native chart contract. |
| 8 | **Data sent** | Events/selection back to native; no secrets in JS bridge. |
| 9 | **Authentication method** | Not applicable (local assets, no TradingView account). |
| 10 | **Permissions** | No extra runtime permissions; WebView requires ES2020-capable updated WebView. |
| 11 | **Rate limits** | Not applicable. |
| 12 | **Cost model** | Apache-2.0 no licence fee; WebView engineering/performance cost. |
| 13 | **Licensing restrictions** | Apache-2.0 core and wrapper (verify pinned versions; wrapper may lag core). |
| 14 | **Android compatibility** | WebView + Compose AndroidView; minSdk 23 at research time; WebView update fragmentation; offline assets via WebViewAssetLoader. |
| 15 | **Backend requirements** | None; optional downsampling. |
| 16 | **Failure behavior** | WebView crash/bridge timeout -> replace pane with native error/table; reload asset safely; no file:// or remote scripts. |
| 17 | **Fallback** | Native renderer; table view. |
| 18 | **Security risks** | WebView JS bridge, XSS via untrusted data strings, remote asset injection, WebView memory/battery. |
| 19 | **Testing approach** | WebView matrix tests, bridge contract tests, offline asset test, CSP/origin tests, JS injection fuzzing, large-series benchmark. |
| 20 | **Acceptance criteria** | No remote scripts or secrets in WebView; CSP/origin allowlist verified; 30k+ bars at target frame rate; bridge messages schema-validated. |

#### INT-CHT-04 — SciChart Android
*Category: E. Chart technology*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Premium native renderer candidate if native performance/annotation needs exceed open-source options and budget is approved. |
| 4 | **External provider or library** | SciChart |
| 5 | **Required capability** | OpenGL ES native Android charts with high-performance series and financial drawing/annotation tooling. |
| 6 | **API or protocol** | Proprietary Android library; runtime licence key. |
| 7 | **Data received** | Series, annotations, drawing data from FOT chart contract. |
| 8 | **Data sent** | None; in-process. |
| 9 | **Authentication method** | Commercial licence key required at runtime; secure key delivery/licence compliance. |
| 10 | **Permissions** | No extra runtime permissions. |
| 11 | **Rate limits** | Not applicable. |
| 12 | **Cost model** | Commercial per-developer/year (~$1,349 listed at research time); requires budget approval. |
| 13 | **Licensing restrictions** | Proprietary; 30-day trial with watermark; paid licence required for production. |
| 14 | **Android compatibility** | Native Android View (OpenGL ES) embedded via AndroidView; strong performance/drawing features. |
| 15 | **Backend requirements** | None. |
| 16 | **Failure behavior** | Licence/key failure stops chart rendering; pane shows explicit licence error; never bypass watermark/licence. |
| 17 | **Fallback** | Open-source renderer or table view. |
| 18 | **Security risks** | Licence key exposure if embedded badly; proprietary dependency/vendor lock-in. |
| 19 | **Testing approach** | Spike benchmark, licence failure test, annotation compatibility tests, dependency/legal review. |
| 20 | **Acceptance criteria** | Only adopted if measured open-source gap justifies cost; licence procurement approved; performance target met. |

#### INT-QNT-01 — Python quantitative core (pandas, NumPy, SciPy, statsmodels, TA-Lib)
*Category: F. Quantitative libraries*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Deterministic research/indicator/statistics foundation for backend quant services. |
| 4 | **External provider or library** | Open-source Python ecosystem |
| 5 | **Required capability** | Dataframes/arrays, statistics/econometrics, optimization, 200+ indicators, indicator conformance. |
| 6 | **API or protocol** | In-process Python libraries in quant/research worker. |
| 7 | **Data received** | Canonical parquet/DB series, feature definitions, strategy configs. |
| 8 | **Data sent** | Metrics/artifacts/signal feature outputs to FOT Core. |
| 9 | **Authentication method** | Not applicable; dependency integrity via lockfile/hash. |
| 10 | **Permissions** | Backend process only; no external network during deterministic calculations. |
| 11 | **Rate limits** | CPU/memory-bound; implement job timeouts and quotas. |
| 12 | **Cost model** | No licence fees; compute/storage cost. |
| 13 | **Licensing restrictions** | pandas/NumPy/SciPy/statsmodels BSD-3; TA-Lib C BSD-3 and wrapper BSD-2 (verify pinned releases). |
| 14 | **Android compatibility** | Not on Android; backend only. |
| 15 | **Backend requirements** | Python worker with pinned wheels/containers, golden-vector tests, deterministic data snapshots. |
| 16 | **Failure behavior** | Job failure recorded with stage/log; partial results quarantined; version mismatch blocks promotion. |
| 17 | **Fallback** | Pure deterministic Kotlin indicators only for display previews; research jobs retried on isolated worker. |
| 18 | **Security risks** | Supply-chain dependency compromise, unsafe pickle usage, numerical drift, resource exhaustion. |
| 19 | **Testing approach** | Pin/lock dependencies, SBOM scan, golden indicator/stat tests, job timeout/OOM tests, no-pickle policy. |
| 20 | **Acceptance criteria** | Indicator fixtures match references; SBOM clean; jobs reproducible by hash; no unsafe deserialization. |

#### INT-QNT-02 — Polars + DuckDB + PyArrow
*Category: F. Quantitative libraries*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Scalable columnar ETL/query layer for large market datasets and backtest artifacts. |
| 4 | **External provider or library** | Open-source data stack |
| 5 | **Required capability** | Lazy/streaming dataframes, in-process OLAP SQL over Parquet/CSV, columnar interchange, parquet I/O. |
| 6 | **API or protocol** | In-process libraries; files in object storage/local worker cache. |
| 7 | **Data received** | Canonical Parquet datasets, manifests, queries. |
| 8 | **Data sent** | Aggregated datasets/result artifacts. |
| 9 | **Authentication method** | Storage credentials via backend secret manager/instance role; no credentials in code. |
| 10 | **Permissions** | Scoped object-store read/write; read-only for research queries. |
| 11 | **Rate limits** | CPU/IO quotas; DuckDB concurrency limits. |
| 12 | **Cost model** | No licence fees; compute/storage/egress. |
| 13 | **Licensing restrictions** | Polars MIT; DuckDB MIT; PyArrow Apache-2.0 (verify pinned releases). |
| 14 | **Android compatibility** | Not on Android; backend only. |
| 15 | **Backend requirements** | Worker containers, versioned dataset layout, schema registry, file integrity hashes. |
| 16 | **Failure behavior** | Query timeout/OOM -> cancel and record; corrupt file -> quarantine; never silently fallback to partial dataset. |
| 17 | **Fallback** | pandas/pyarrow batch processing at smaller scale; job retry with resource bump within cap. |
| 18 | **Security risks** | SQL/file path injection if queries built unsafely, supply-chain, object-store credential leakage. |
| 19 | **Testing approach** | Parquet round-trip tests, SQL parameterization tests, scale benchmark, corruption/recovery tests. |
| 20 | **Acceptance criteria** | Dataset hash matches manifest; queries parameterized; benchmark meets job budgets; no direct user SQL on shared DB. |

#### INT-NOT-01 — Firebase Cloud Messaging (FCM)
*Category: G. Notifications*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Optional push wake-up for Android signal/risk alerts; minimal payload design keeps sensitive data server-side. |
| 4 | **External provider or library** | Google Firebase Cloud Messaging |
| 5 | **Required capability** | Android push delivery via Play services; data messages up to 4 KB; topic/device targeting. |
| 6 | **API or protocol** | FCM HTTP v1 from backend; FCM SDK on Android. |
| 7 | **Data received** | Registration/installation ID; delivery receipts/errors; minimal wake-up data. |
| 8 | **Data sent** | Backend sends device token/FID and minimal notification signal (no secrets). |
| 9 | **Authentication method** | Service account on backend secret store; Android uses FID/token; Play Integrity/App Check optional. |
| 10 | **Permissions** | Android 13+ `POST_NOTIFICATIONS` runtime permission; Google Play services required. |
| 11 | **Rate limits** | FCM quotas account-dependent; handle retries and token rotation; Doze may delay non-urgent delivery. |
| 12 | **Cost model** | No-cost service per Firebase pricing at research time; data disclosure obligations. |
| 13 | **Licensing restrictions** | Firebase/Google API terms; Play Data safety disclosure required for SDK data. |
| 14 | **Android compatibility** | Requires Play services (Android 7+ at research); FCM SDK adds dependencies; notifications permission required. |
| 15 | **Backend requirements** | FCM sender worker, FID/token registry, topic/install mapping, retry/dedup, audit, no sensitive payloads. |
| 16 | **Failure behavior** | Token invalid -> deactivate; transient error -> retry with backoff; delivery failure never changes signal state. |
| 17 | **Fallback** | In-app/local notifications on next open; optional UnifiedPush path if approved. |
| 18 | **Security risks** | Payload leakage via notification shade/third party, token spoofing, Google dependency, permission denial UX. |
| 19 | **Testing approach** | Mock FCM errors, token rotation, permission denied/Android 13, payload-sensitivity scan, dedupe tests. |
| 20 | **Acceptance criteria** | Payload contains no secrets/sensitive account data; delivery failure decoupled from signal state; Data safety updated. |

#### INT-NOT-02 — UnifiedPush + ntfy (optional self-hosted path)
*Category: G. Notifications*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Optional non-FCM push alternative for users/devices without Google Play services; not a transparent FCM replacement. |
| 4 | **External provider or library** | UnifiedPush ecosystem / ntfy |
| 5 | **Required capability** | User-selected push distributor; ntfy server Apache-2.0; persistent connection/battery tradeoffs. |
| 6 | **API or protocol** | UnifiedPush/ntfy HTTP/WebSocket push; self-hosted server. |
| 7 | **Data received** | Minimal wake-up payload; subscription endpoint. |
| 8 | **Data sent** | Backend publishes wake-up to configured topic/endpoint. |
| 9 | **Authentication method** | Topic/endpoint secret or backend-generated token; TLS; no secrets in payload. |
| 10 | **Permissions** | User installs/configures distributor; Android notification permission; persistent background connection may affect battery. |
| 11 | **Rate limits** | Self-hosted server limits; configure topic rate/abuse controls. |
| 12 | **Cost model** | Software no licence fee; hosting/ops/battery cost. |
| 13 | **Licensing restrictions** | ntfy server Apache-2.0; UnifiedPush components vary; Android app GPL/Apache mix per docs. |
| 14 | **Android compatibility** | Requires user-installed UnifiedPush distributor (e.g., ntfy); not seamless for mainstream Play users. |
| 15 | **Backend requirements** | Publisher adapter, endpoint registry, retries, TLS, abuse limits. |
| 16 | **Failure behavior** | No distributor/connection -> mark channel unavailable; user sees in-app alerts; no silent delivery claim. |
| 17 | **Fallback** | FCM if user allows; in-app notifications. |
| 18 | **Security risks** | Topic leakage, self-hosted server compromise, battery drain, missed messages, endpoint abuse. |
| 19 | **Testing approach** | Distributor absence test, offline endpoint test, TLS/auth tests, abuse-rate test. |
| 20 | **Acceptance criteria** | Optional path works only with configured distributor; no false delivery guarantee; payload minimal; docs explain tradeoffs. |

#### INT-PRS-01 — Android local persistence stack (Room, DataStore, Keystore, WorkManager)
*Category: H. Persistence & synchronization*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Offline-first local cache, versioned local data, secure per-install keys, and bounded background sync. |
| 4 | **External provider or library** | AndroidX/Jetpack platform libraries |
| 5 | **Required capability** | Room SQLite DB, DataStore typed prefs, Android Keystore AES keys, WorkManager persistent deferrable jobs. |
| 6 | **API or protocol** | In-process APIs; encrypted files/DB; local SQLite. |
| 7 | **Data received** | Synced candles/drawings/signals/positions read models, local user actions/outbox. |
| 8 | **Data sent** | Outbox events/mutations to backend when online. |
| 9 | **Authentication method** | Per-install key generated in Android Keystore; backend-issued scoped install credential; biometric/device credential optional for high-risk actions. |
| 10 | **Permissions** | No extra dangerous permissions for storage; notifications only if enabled; no continuous streaming FGS. |
| 11 | **Rate limits** | WorkManager/job quotas and Doze apply; design for deferrable sync, not real-time background trading. |
| 12 | **Cost model** | No licence fees; engineering/device storage cost. |
| 13 | **Licensing restrictions** | AndroidX Apache-2.0; SQLCipher optional BSD-style (+attribution/commercial licence if used); verify versions. |
| 14 | **Android compatibility** | minSdk 24 recommended (WorkManager 2.12+); Compose; Room 2.8.x/Room3 choice; DataStore encrypted via Tink/Keystore; avoid deprecated EncryptedSharedPreferences. |
| 15 | **Backend requirements** | Sync API with idempotency keys, cursors, conflict metadata, per-install auth; backup service. |
| 16 | **Failure behavior** | DB/cache corruption -> integrity check, rebuild rebuildable caches, preserve outbox, surface unsynced state; Keystore key lost -> reprovision install, no retry loop. |
| 17 | **Fallback** | Read-only cached workspace; manual export/import; server unavailable mode. |
| 18 | **Security risks** | Device compromise (unlocked/rooted), Keystore key loss, backup exfiltration, outbox containing sensitive data, SQL injection via raw queries. |
| 19 | **Testing approach** | Migration tests, process-kill/DB recovery, backup exclusion tests, Keystore invalidation, WorkManager retry tests, offline matrix. |
| 20 | **Acceptance criteria** | AT-22/23/24 pass; no secrets in Auto Backup/device transfer; encrypted credential file excluded; WorkManager jobs idempotent. |

#### INT-PRS-02 — Backend persistence, sync, and backup (PostgreSQL + object storage)
*Category: H. Persistence & synchronization*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Authoritative store for market data, event-sourced records, virtual ledger, quant artifacts, AI logs, and encrypted backups. |
| 4 | **External provider or library** | Managed PostgreSQL (with optional TimescaleDB extension) + encrypted object storage (S3-compatible); deployment undecided. |
| 5 | **Required capability** | Relational/transactional store, time-series partitioning, append-only events, Parquet object storage, sync cursors, backup/restore. |
| 6 | **API or protocol** | SQL/TLS from backend; S3 API private; FOT API to Android. |
| 7 | **Data received** | Canonical market data, events, user data, job artifacts, audit chain. |
| 8 | **Data sent** | Sync pages, snapshots, results, signed short-lived object URLs where needed. |
| 9 | **Authentication method** | Backend DB credentials/IAM roles in secret manager; app never connects directly to DB/object store; per-install scoped auth. |
| 10 | **Permissions** | Least-privilege service roles; read/write separation; no public buckets; no live broker credentials stored in DB. |
| 11 | **Rate limits** | Connection pooling, query timeouts, partition pruning, per-install API quotas; storage/egress budgets. |
| 12 | **Cost model** | Managed DB, storage/egress, backups, compute; scale with tick history and retention. |
| 13 | **Licensing restrictions** | Open-source PostgreSQL/TimescaleDB licence (verify Timescale edition terms) + managed provider terms; no redistribution of licensed market data beyond contracts. |
| 14 | **Android compatibility** | No direct access; backend API only. |
| 15 | **Backend requirements** | PostgreSQL primary + read replica optional, PITR/WAL archiving, object-store versioning/lifecycle, encryption at rest, migration runner. |
| 16 | **Failure behavior** | Failover/restore, transaction rollback, idempotent sync, dead-letter queues, audit verify; on outage app works offline with stale labels. |
| 17 | **Fallback** | Read-only cached client workspace; queue safe actions; no AI/live/broker features until restored. |
| 18 | **Security risks** | DB exposure, credential leakage, unencrypted backups, SQL injection, tenant/install data mixing, over-retention of licensed data. |
| 19 | **Testing approach** | PITR restore drill, migration up/down tests, concurrency/idempotency tests, row-level isolation tests, backup encryption and key-loss tests. |
| 20 | **Acceptance criteria** | AT-23/24 pass; restore within RTO/RPO targets (to be set); no public DB/bucket; per-install isolation verified. |

#### INT-OBS-01 — Sentry (error tracking and performance)
*Category: I. Observability*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Privacy-aware crash/error monitoring and performance traces for Android and backend. |
| 4 | **External provider or library** | Sentry (SaaS or self-hosted) |
| 5 | **Required capability** | Crash/ANR/error grouping, release health, performance traces, SDK-side scrubbing, release artifacts. |
| 6 | **API or protocol** | HTTPS ingestion (SDK); self-hosted Relay optional. |
| 7 | **Data received** | Stack traces, device/app metadata, breadcrumbs (redacted), performance spans, release version. |
| 8 | **Data sent** | Scrubbed error/performance events; no credentials/secrets/tokens; no raw user market data unless explicitly allowlisted. |
| 9 | **Authentication method** | Project DSN (write-only ingestion key, not a secret granting data access); org auth for dashboards. |
| 10 | **Permissions** | Android INTERNET; backend egress to Sentry; configure telemetry opt-in/notice per policy. |
| 11 | **Rate limits** | Plan quotas and sampling; client-side rate limits to prevent event storms. |
| 12 | **Cost model** | SaaS free tier/paid plans; self-hosted infrastructure/ops (FSL licence for self-hosted web app at research time). |
| 13 | **Licensing restrictions** | SDKs MIT; SaaS commercial terms; self-hosted Sentry FSL-1.1-Apache-2.0 (not OSI; converts after two years). |
| 14 | **Android compatibility** | Android SDK supported; initialize with release/build ID and redaction before send; watch for PII in breadcrumbs/WebView logs. |
| 15 | **Backend requirements** | Python SDK; send via async queue/sampling; scrub secrets; restrict dashboards/retention. |
| 16 | **Failure behavior** | Telemetry failure never blocks app/backend operation; buffer bounded; drop if offline. |
| 17 | **Fallback** | Local structured logs + user-exportable diagnostics; GlitchTip/self-hosted alternative if approved. |
| 18 | **Security risks** | Sensitive data in exceptions/breadcrumbs, DSN abuse, third-party data processing, source-map exposure. |
| 19 | **Testing approach** | Scrubbing tests with fake secrets/tokens, offline telemetry test, event-storm rate-limit test, dashboard access review. |
| 20 | **Acceptance criteria** | Zero secrets/PII in captured events in red-team fixture; telemetry opt-out/notice honored; app unaffected when endpoint blocked. |

#### INT-OBS-02 — Firebase Crashlytics
*Category: I. Observability*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Low-effort Android crash/ANR reporting alternative if Google ecosystem is acceptable. |
| 4 | **External provider or library** | Google Firebase Crashlytics |
| 5 | **Required capability** | Crash/ANR stack traces, release monitoring, custom keys/logs (size-limited), opt-in reporting. |
| 6 | **API or protocol** | Firebase SDK + Google services; backend Crashlytics export/BigQuery optional. |
| 7 | **Data received** | Crash stack traces, device/app state, installation UUID, custom logs/keys. |
| 8 | **Data sent** | Crash reports and metadata; no secrets or raw account data. |
| 9 | **Authentication method** | GoogleService config in app (not a secret); console access via Google account/IAM. |
| 10 | **Permissions** | INTERNET; Play services; Firebase data disclosure. |
| 11 | **Rate limits** | Not developer-configurable; sampling/collection controls; avoid logging sensitive data. |
| 12 | **Cost model** | No-cost product per Firebase pricing at research time. |
| 13 | **Licensing restrictions** | Proprietary Google SDK/terms; not open source. |
| 14 | **Android compatibility** | Android SDK with BoM; requires Google Play services for full function; Crashlytics data linked to installation UUID. |
| 15 | **Backend requirements** | Optional BigQuery export/symbol upload via CI; access control. |
| 16 | **Failure behavior** | Crash reporting failure never blocks app; no blocking calls at startup. |
| 17 | **Fallback** | Sentry or local diagnostics; do not dual-send without policy. |
| 18 | **Security risks** | PII in logs, Google data disclosure, UUID tracking, SDK dependency risks. |
| 19 | **Testing approach** | Crash fixture with synthetic tokens, custom key redaction tests, release mapping upload test, Data safety alignment. |
| 20 | **Acceptance criteria** | No secrets in crash logs; disclosure/consent config matches Play Data safety; release mapping verified. |

#### INT-SEC-01 — Backend secret manager + per-install identity
*Category: J. Security*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Protect provider/broker secrets and authenticate the no-login app installation without exposing keys in the APK. |
| 4 | **External provider or library** | Managed cloud secret manager/KMS (undecided hosting) + FOT auth service |
| 5 | **Required capability** | Secret storage/rotation, envelope encryption, scoped short-lived tokens, revocable installation registration, audit. |
| 6 | **API or protocol** | HTTPS OAuth-like install registration/refresh; mTLS/attestation optional; cloud KMS SDK from backend. |
| 7 | **Data received** | Install public key/attestation, refresh token, API requests. |
| 8 | **Data sent** | Short-lived access tokens, secret references (never values) to authorized services, audit events. |
| 9 | **Authentication method** | Device generates non-exportable Keystore key; registers public key + app integrity signal; backend issues scoped, revocable install credential; secrets never returned to app. |
| 10 | **Permissions** | Per-install scopes; role-gated admin/kill-switch actions; broker/AI/data scopes separately assigned. |
| 11 | **Rate limits** | Token issuance/refresh quotas, IP/device anomaly limits, secret access throttling. |
| 12 | **Cost model** | Managed KMS/secret-manager fees (low) + engineering; audit storage. |
| 13 | **Licensing restrictions** | Cloud provider terms; envelope encryption; no third-party secret sharing. |
| 14 | **Android compatibility** | Keystore-backed key; no key material in APK/shared storage; optional device-biometric gate for high-risk actions; encrypted credential file excluded from backups. |
| 15 | **Backend requirements** | Secret manager, KMS, token service, rotation jobs, audit, egress allowlists, separation of environments. |
| 16 | **Failure behavior** | Secret manager/KMS unavailable -> privileged operations fail closed; install token invalid -> reprovision with audit; no plaintext fallback. |
| 17 | **Fallback** | Local-only viewer mode; existing cached data; no broker/AI privileged actions until restored. |
| 18 | **Security risks** | Backend compromise, confused deputy, token replay, device attestation spoofing, insider access, lost-device credential misuse. |
| 19 | **Testing approach** | Secret scanning, IRSA/least-privilege tests, token replay/revocation tests, rotation drill, backup exclusion, kill-switch auth tests. |
| 20 | **Acceptance criteria** | No secret values in APK/repo/logs; revocation takes effect within policy window; KMS outage fails closed; access audit complete. |

#### INT-SEC-02 — Play Integrity / Firebase App Check
*Category: J. Security*

| # | Field | Specification |
|---|---|---|
| 3 | **Purpose** | Anti-abuse and app/device integrity signal for backend requests; not user authentication. |
| 4 | **External provider or library** | Google Play Integrity / Firebase App Check |
| 5 | **Required capability** | Standard integrity verdicts for genuine app/device; App Check tokens for backend enforcement. |
| 6 | **API or protocol** | Play Integrity API via Play services; App Check SDK -> backend verification endpoint. |
| 7 | **Data received** | Integrity verdicts/tokens (app recognition, device integrity, account details) or App Check token. |
| 8 | **Data sent** | Backend sends token to Google verification service; app sends token in request header. |
| 9 | **Authentication method** | Google service account on backend; Play Console/API enablement; request hash/nonce for standard requests. |
| 10 | **Permissions** | Play services/Play Store; no extra dangerous runtime permission. |
| 11 | **Rate limits** | Google quotas; cache verdicts briefly; do not call per every analytics event. |
| 12 | **Cost model** | No direct fee; Play/Firebase dependencies and engineering. |
| 13 | **Licensing restrictions** | Google APIs terms; Play policy; privacy disclosures. |
| 14 | **Android compatibility** | Requires Google Play services/Play-distributed builds; degrades on AOSP/de-Googled devices; design graceful tiered enforcement. |
| 15 | **Backend requirements** | Token verification service, nonce/request hash validation, replay protection, allowlist/rate-limit policy. |
| 16 | **Failure behavior** | Verification service outage: do not lock out all users permanently; apply tiered read-only/rate-limited mode per policy; log anomaly. |
| 17 | **Fallback** | Rate limits + per-install credentials; manual revocation; no attestation on unsupported devices with reduced privileges. |
| 18 | **Security risks** | False sense of identity, token replay if nonce/hash wrong, lockout of legitimate devices, privacy disclosure. |
| 19 | **Testing approach** | Mock verdicts (genuine/tampered/emulator/outage), replay tests, degraded-mode tests, Play Data safety review. |
| 20 | **Acceptance criteria** | Attestation used only as risk signal, never sole auth; replay protections verified; outage mode keeps safe core functions available. |


### 8.12.3 Integration sequencing (recommended, not approved)

| Phase | Integrations to prepare | Gate before enablement |
|---|---|---|
| 3 — Market Data Engine | INT-HIST-01..05, INT-LIVE-01..03, INT-PRS-02 | Written licence/entitlement, coverage sample, adapter contract tests, rate-limit/cost guard, DQ tests |
| 7 — AI Cognitive System | INT-AI-01..06 | Provider data-policy approval, schema/capability verification, budget/kill switch, fallback tests |
| 4 — Chart & Workspace | INT-CHT-01..04, INT-PRS-01 | Renderer spike, licence decision, performance/accessibility tests |
| 12 — Quant Research | INT-QNT-01..02 | Licence/SBOM review, deterministic conformance, look-ahead tests |
| 8 / 10 — Signals & Virtual | INT-NOT-01..02 (notifications optional), INT-HIST/LIVE feeds | Signal/order isolation, payload minimality, offline tests |
| 11 — Broker (only if approved) | INT-BRK-01..05 (selected subset only) | D13-01/02 approved, broker sandbox tests, scope/capability verification, egress allowlist, zero-live-path audit |
| 14 — Security & Production | INT-SEC-01..02, INT-OBS-01..02 | Secret scanning, rotation/revocation drill, redaction/red-team, backup/restore, Play declarations |

## 8.13 Key official sources consulted (2026-12-15)

**Historical & live market data:** Dukascopy terms https://www.dukascopy.com/swiss/english/legal-pages/terms-of-use · Dukascopy data export wiki https://www.dukascopy.com/wiki/en/development/data-export · JForex API terms https://www.dukascopy.com/media-storage/10000000491/o · Databento historical API https://databento.com/docs/api-reference-historical · Databento datasets https://databento.com/datasets · Databento pricing https://databento.com/pricing · Massive currencies https://massive.com/currencies · Massive market data terms https://massive.com/legal/market-data-terms-of-service · Twelve Data docs https://twelvedata.com/docs/market-data · Twelve Data business https://twelvedata.com/pricing-business · EODHD intraday docs https://eodhd.com/financial-apis/intraday-historical-data-api · EODHD terms https://eodhd.com/financial-apis/terms-conditions · Yahoo terms https://legal.yahoo.com/us/en/yahoo/terms/otos/index.html.

**Broker APIs:** cTrader authentication https://help.ctrader.com/open-api/account-authentication · cTrader endpoints https://help.ctrader.com/open-api/proxies-endpoints · Alpaca OAuth https://docs.alpaca.markets/docs/using-oauth2-and-trading-api · Alpaca paper https://alpaca.markets/docs/trading/paper-trading/ · IBKR Web API sessions https://www.interactivebrokers.com/docs/web-api/authentication/trading · IBKR TWS API settings https://www.interactivebrokers.com/docs/tws-api/doc/api-settings · IBKR pacing https://www.interactivebrokers.com/docs/web-api/trading/usage-and-availability/pacing-limitations · OANDA auth https://developer.oanda.com/rest-live-v20/authentication · OANDA dev guide https://developer.oanda.com/rest-live-v20/development-guide · OANDA API licence https://legal.oanda.com/oc/api_license_agreement_oc/en · MetaTrader 5 Python https://www.mql5.com/en/docs/python_metatrader5 · MT5 authorization https://www.metatrader5.com/en/terminal/help/startworking/authorization.

**AI providers:** OpenRouter compatibility https://openrouter.ai/docs/guides/features/compatibility · OpenRouter structured outputs https://openrouter.ai/docs/features/structured-outputs · OpenRouter pricing https://openrouter.ai/pricing · DeepSeek API docs https://api-docs.deepseek.com/ · DeepSeek JSON mode https://api-docs.deepseek.com/guides/json_mode · DeepSeek privacy https://cdn.deepseek.com/policies/zh-CN/deepseek-open-platform-privacy-policy.html · OpenAI structured outputs https://developers.openai.com/api/docs/guides/structured-outputs · OpenAI data controls https://developers.openai.com/api/docs/guides/your-data · Anthropic compatibility https://platform.claude.com/docs/en/api/openai-sdk · Anthropic structured outputs https://platform.claude.com/docs/en/build-with-claude/structured-outputs · Anthropic retention https://platform.claude.com/docs/en/manage-claude/api-and-data-retention · Gemini OpenAI compatibility https://ai.google.dev/gemini-api/docs/openai · Gemini structured output https://ai.google.dev/gemini-api/docs/interactions/structured-output · Gemini terms https://ai.google.dev/gemini-api/terms · LiteRT-LM Android https://ai.google.dev/edge/litert-lm/android · llama.cpp server https://github.com/ggml-org/llama.cpp/blob/master/tools/server/README.md.

**Chart & quant libraries:** Vico https://github.com/patrykandpatrick/vico · MPAndroidChart https://github.com/PhilJay/MPAndroidChart · SciChart shop/licensing https://www.scichart.com/shop/ · Lightweight Charts Android https://tradingview.github.io/lightweight-charts/docs/android · TradingView Advanced Charts agreement https://s3.amazonaws.com/tradingview/charting_library_license_agreement.pdf · Highcharts EULA https://shop.highcharts.com/license-eula-1.0.pdf · pandas https://github.com/pandas-dev/pandas · TA-Lib https://github.com/TA-Lib/ta-lib · Polars https://github.com/pola-rs/polars · DuckDB releases https://duckdb.org/release_calendar · QuantConnect LEAN https://github.com/QuantConnect/Lean · vectorbt licence https://vectorbt.dev/terms/license · backtesting.py https://github.com/kernc/backtesting.py · Backtrader https://github.com/mementum/backtrader.

**Android, security, observability, Play:** Keystore https://developer.android.com/privacy-and-security/keystore · Cryptography https://developer.android.com/privacy-and-security/cryptography · Security release notes https://developer.android.com/jetpack/androidx/releases/security · DataStore https://developer.android.com/topic/libraries/architecture/datastore · Auto Backup https://developer.android.com/guide/topics/data/autobackup · WorkManager https://developer.android.com/develop/background-work/background-tasks/persistent · FCM Android https://firebase.google.com/docs/cloud-messaging/android/get-started · FCM encryption guidance https://firebase.google.com/docs/cloud-messaging/encryption · Play Integrity https://developer.android.com/google/play/integrity/overview · Play Financial Services policy https://support.google.com/googleplay/android-developer/answer/9876821 · Play Data safety https://support.google.com/googleplay/android-developer/answer/10787469 · Play target API https://developer.android.com/google/play/requirements/target-sdk · Sentry pricing https://sentry.io/pricing · Firestore/Firebase privacy https://firebase.google.com/support/privacy · OpenTelemetry Android https://opentelemetry.io/docs/platforms/client-apps/android.

## 8.14 P1 acceptance criteria for D08

- Ten integration categories (A–J) are evaluated with necessity, alternatives, failure behavior, and fallback.
- Dukascopy is investigated and not assumed suitable; licensing, format, and coverage gates are explicit.
- No single live-data provider is assumed to cover every asset class.
- Broker read-only, demo, and local virtual simulation are kept separate; actual broker capabilities and limits are documented; no broker/mode is selected.
- AI providers are evaluated with real December 2026 capability and data-policy differences; no provider is assumed identical.
- Chart, quant, notification, persistence, observability, and security options include licence/maintenance/compatibility/cost trade-offs.
- All 33 inventory items include the 20 required fields.
- No integration is installed, credentialed, or claimed enabled in P1.
- Open selections remain in D13.
