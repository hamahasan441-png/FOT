# Appendix — Integration Inventory (20 fields per integration)

## INT-HIST-01 — Dukascopy historical archive (bi5/S3/JForex) (A. Historical market data)

- **Purpose:** Optional long-history FX and CFD tick/candle source for research and backtesting; not a default commercial source.
- **External provider or library:** Dukascopy Bank / JForex public historical archive
- **Required capability:** Historical ticks and OHLCV by instrument and period; FX and CFD instruments only.
- **API or protocol:** S3 Requester Pays archive / HTTP downloads / JForex Java API; .bi5 LZMA records (20-byte big-endian ticks).
- **Data received:** Tick bid/ask/volumes and derived candles, instrument cover if licensed.
- **Data sent:** Read/list requests only; no account or order actions.
- **Authentication method:** Historical archive access pattern may require AWS Requester Pays; JForex requires account/API context.
- **Permissions:** Read-only data access; no trading permission required or requested.
- **Rate limits:** No published SLA; community reports throttling/503; adapter must back off and checkpoint.
- **Cost model:** Archive requester-pays egress/list costs + development/hourly test pulls; JForex account may be needed.
- **Licensing restrictions:** Public terms are personal/non-commercial and restrict redistribution/database use; written Dukascopy agreement required for commercial/internal shared use. Verify before enable.
- **Android compatibility:** Not on device; backend ingestion only.
- **Backend requirements:** Job worker + object storage + ingestion adapter; decode/scale rules per instrument; retries and coverage tracking.
- **Failure behavior:** Backoff/retry; mark missing hours unknown; do not fabricate zero-tick periods; disable adapter on sustained failure.
- **Fallback:** Use another licensed historical provider or cached licensed dataset for the asset class.
- **Security risks:** Unvalidated binary parsing, wrong price scaling, licence breach, requester-pays cost abuse, endpoint fragility.
- **Testing approach:** Golden bi5 fixtures, scaling/timestamp edge cases, licence-gate test, retry/checkpoint test, coverage samples.
- **Acceptance criteria:** Adapter passes format/scaling fixtures; licence evidence recorded; coverage report per instrument; no unlicensed redistribution path exists.

## INT-HIST-02 — Databento Historical API (A. Historical market data)

- **Purpose:** Licensed granular exchange-traded historical data for futures, equities, options, and indices.
- **External provider or library:** Databento
- **Required capability:** Historical trades, BBO, MBP/MBO, OHLCV, definitions, statistics depending on dataset; spot FX listed as coming soon at research time.
- **API or protocol:** HTTPS historical API; Python/C++/Rust clients; CSV/JSON/DBN output.
- **Data received:** Datasets, schemas, symbol definitions, historical bars/ticks/depth.
- **Data sent:** Dataset/schema/symbology queries.
- **Authentication method:** API key (backend-only) with dataset entitlements.
- **Permissions:** Read-only entitlement to purchased datasets; venue/redistribution terms may require additional agreements.
- **Rate limits:** Plan- and account-dependent; batch jobs should use job IDs/pacing.
- **Cost model:** Usage-based data + plan fees (Standard/Plus/Unlimited tiers); exchange fees may apply.
- **Licensing restrictions:** Internal business use by default; external redistribution and some exchange data require approval/licences. Review before display to third parties.
- **Android compatibility:** No; backend/batch only.
- **Backend requirements:** Python ingestion worker, object storage/Parquet, entitlement checks, cost guardrails.
- **Failure behavior:** Retry idempotent requests; preserve batch job IDs; mark missing ranges; surface entitlement errors.
- **Fallback:** Another licensed exchange-data provider or cached licensed dataset.
- **Security risks:** API key leakage, overspend, licensed dataset redistribution, symbol-definition misuse.
- **Testing approach:** Contract fixtures per schema, symbology mapping tests, entitlement failure test, batch reproducibility test.
- **Acceptance criteria:** Sample pull matches contract; symbol master and dataset lineage recorded; cost cap enforced; no unlicensed export.

## INT-HIST-03 — Twelve Data historical time series (A. Historical market data)

- **Purpose:** Multi-asset historical OHLCV candidate for prototypes and licensed commercial display.
- **External provider or library:** Twelve Data
- **Required capability:** Time series 1min-1month, reference data, FX/crypto/equities/indices depending on plan.
- **API or protocol:** HTTPS REST JSON/CSV.
- **Data received:** OHLCV, instrument metadata, coverage metadata.
- **Data sent:** Symbol/interval/date-range queries.
- **Authentication method:** API key via Authorization header (backend only).
- **Permissions:** Read-only market-data entitlement per plan; business plan needed for customer display.
- **Rate limits:** Plan-dependent credits/min and daily/WebSocket limits; free tier very limited.
- **Cost model:** Subscription tiers; business/redistribution add-ons.
- **Licensing restrictions:** Personal/internal plans not licensed for commercial display; business plan/redistribution rights needed; raw redistribution requires separate agreement.
- **Android compatibility:** No direct calls; backend proxy only.
- **Backend requirements:** Ingestion adapter, cache, quota manager, symbol mapping, licence flag per feed.
- **Failure behavior:** Respect 429/Retry-After; backoff; mark stale/gaps; pause job on quota exhaustion.
- **Fallback:** Another licensed provider; cached data with visible as-of label.
- **Security risks:** Key exposure, quota exhaustion, licence breach, incorrect symbol mapping.
- **Testing approach:** Mock 429/timeout, symbol/timezone fixtures, quota accounting test, licence-flag unit tests.
- **Acceptance criteria:** Sample coverage matches vendor; keys never appear client-side; quota/budget guard works; feed marked commercial/non-commercial correctly.

## INT-HIST-04 — Massive (formerly Polygon.io) historical data (A. Historical market data)

- **Purpose:** Licensed US equities/indices/options/FX historical data candidate.
- **External provider or library:** Massive (Polygon.io)
- **Required capability:** REST aggregates, quotes, trades, reference data; asset coverage plan-dependent; FX bars derived from quotes.
- **API or protocol:** HTTPS REST JSON; S3 flat files on supported plans.
- **Data received:** OHLCV aggregates, quotes/trades, tickers, corporate actions (per plan).
- **Data sent:** Ticker/date/range requests.
- **Authentication method:** API key/bearer token (backend only).
- **Permissions:** Plan entitlement; business terms required for organizational/commercial use.
- **Rate limits:** Plan-dependent; free tier very limited (5 calls/min at research time).
- **Cost model:** Individual/business subscription tiers; real-time and flat files priced higher.
- **Licensing restrictions:** Standard individual terms are personal/non-commercial; business terms and redistribution permissions required for FOT multi-user use.
- **Android compatibility:** No; backend only.
- **Backend requirements:** Python ingestion, flat-file processor, parquet/object storage, licence metadata.
- **Failure behavior:** Backoff on 429/5xx; resume by cursor/date; mark partial data; stop on auth/entitlement errors.
- **Fallback:** Another licensed provider for same asset class; cached licensed data.
- **Security risks:** Key leakage, licence breach, incorrect FX quote-derived bar semantics, large egress bills.
- **Testing approach:** Contract tests with recorded fixtures, pagination/cursor tests, business-licence gate test.
- **Acceptance criteria:** Data matches provider samples; business licence flag required for any multi-user feed; symbol/corporate-action mappings validated.

## INT-HIST-05 — EODHD historical API (A. Historical market data)

- **Purpose:** Broad low-cost historical candidate for EOD and intraday research.
- **External provider or library:** EODHD
- **Required capability:** EOD 30+ years (vendor claim), intraday and FX/crypto coverage plan-dependent.
- **API or protocol:** HTTPS REST JSON/CSV.
- **Data received:** EOD/intraday OHLCV, fundamentals, corporate actions depending on plan.
- **Data sent:** Ticker/date/interval queries.
- **Authentication method:** API token (backend only).
- **Permissions:** Plan entitlement; commercial use requires business terms.
- **Rate limits:** Plan-dependent; free tier ~20 calls/day at research time.
- **Cost model:** Subscription tiers + commercial agreement.
- **Licensing restrictions:** Non-professional terms restrict resale/redistribution/display; professional/external use requires written approval.
- **Android compatibility:** No; backend only.
- **Backend requirements:** Adapter + cache + licence metadata + corporate-action normalizer.
- **Failure behavior:** Backoff, cursor resume, mark gaps/partial responses, quota guard.
- **Fallback:** Another licensed dataset or cached data.
- **Security risks:** Token leakage, licence breach, data quality variation, vendor coverage claims unverified.
- **Testing approach:** Sample pulls vs vendor values, quota tests, corporate-action fixtures, licence-gate test.
- **Acceptance criteria:** Coverage report validated per instrument; commercial-use flag required; no raw export of restricted datasets.

## INT-LIVE-01 — Twelve Data WebSocket (B. Live market data)

- **Purpose:** Real-time streaming candidate for multi-asset quotes/bars where licensed.
- **External provider or library:** Twelve Data
- **Required capability:** WebSocket price updates/streaming per plan; symbols and fields plan-dependent.
- **API or protocol:** WSS/WebSocket with subscribe messages.
- **Data received:** Live price/quote/candle events, timestamps.
- **Data sent:** Subscribe/unsubscribe messages.
- **Authentication method:** API key in WebSocket connection (backend only).
- **Permissions:** Plan entitlement + business/display rights.
- **Rate limits:** Plan-dependent; limited connections, symbols and client events.
- **Cost model:** Subscription + business/redistribution add-ons; overage rules plan-specific.
- **Licensing restrictions:** Business display rights required for app users; raw redistribution separately licensed.
- **Android compatibility:** No direct stream; backend terminates stream and serves FOT API.
- **Backend requirements:** Stream worker, canonical mapper, heartbeat, stale detector, Redis/queue not mandatory.
- **Failure behavior:** Reconnect with backoff, resubscribe, sequence gap detection, degrade to STALE/UNAVAILABLE.
- **Fallback:** Polling licensed REST at controlled interval or secondary provider; never fabricate ticks.
- **Security risks:** Key leakage, quota exhaustion, shared-feed data contamination, reconnect storms.
- **Testing approach:** Mock stream disconnect/out-of-order/duplicate, reconnect and gap tests, stale-detection timing test.
- **Acceptance criteria:** Reconnect/catch-up and no-silent-mix tests pass; feed labelled; key absent from client builds.

## INT-LIVE-02 — Massive (Polygon.io) WebSocket (B. Live market data)

- **Purpose:** Real-time US-market streaming candidate for equities/indices/options/FX where entitled.
- **External provider or library:** Massive (Polygon.io)
- **Required capability:** Real-time aggregates/trades/quotes by asset channel, plan-dependent.
- **API or protocol:** WSS WebSocket.
- **Data received:** Live aggregates/trades/quotes/reference events.
- **Data sent:** Auth and subscription messages.
- **Authentication method:** API key on connection (backend only).
- **Permissions:** Real-time plan entitlement + business terms.
- **Rate limits:** Plan/symbol/channel limits; connection limits per account.
- **Cost model:** Real-time plan and business/redistribution fees.
- **Licensing restrictions:** Commercial display/redistribution requires business agreement; exchange fees may apply.
- **Android compatibility:** No; backend only.
- **Backend requirements:** Stream worker, channel subscription manager, canonical normalization, gap/revision detection.
- **Failure behavior:** Reconnect/backoff, resubscribe, mark stale, buffer and recover via REST aggregates.
- **Fallback:** Licensed REST polling or secondary feed; cached data labelled stale.
- **Security risks:** Key leakage, entitlement breach, market-hours calendar errors, reconnect storm.
- **Testing approach:** Fixture replay, disconnect/gap tests, calendar/session tests, feed-label contract tests.
- **Acceptance criteria:** Stream data reconciles with REST sample; stale/reconnect tests pass; licence flags enforced.

## INT-LIVE-03 — Crypto venue native WebSocket adapters (B. Live market data)

- **Purpose:** Direct venue data for crypto instruments where permitted, with venue-specific symbols, fees, and microstructure.
- **External provider or library:** Selected crypto venues (for example Coinbase/Kraken), subject to jurisdiction and licence; one adapter per venue.
- **Required capability:** Trades, quotes, candles, and optional depth depending on venue API.
- **API or protocol:** WSS/WebSocket (REST snapshots for catch-up).
- **Data received:** Venue symbols, trades, quotes, candles, depth snapshots/deltas where subscribed.
- **Data sent:** Subscription/heartbeat messages.
- **Authentication method:** Public market data where offered; private/account use only if a later approved read-only need exists (not in scope now).
- **Permissions:** Public market-data access per venue terms; no trading/private keys.
- **Rate limits:** Venue-specific connection/channel/message limits; enforce adapter limits.
- **Cost model:** Usually public no-fee data, but infrastructure/egress/storage costs; account/API-tier rules vary.
- **Licensing restrictions:** Venue terms govern display/redistribution; legal review per venue; no assumption of global coverage.
- **Android compatibility:** No; backend only.
- **Backend requirements:** One connector per venue with canonical symbol map, sequencing, snapshot/delta handling, health monitor.
- **Failure behavior:** Reconnect, snapshot resync, drop depth on sequence gap, mark data stale.
- **Fallback:** Another venue for the same pair only as an explicit separate feed; never silently merge venue prices.
- **Security risks:** Untrusted public feed parsing, sequence gap, symbol collision, venue API changes.
- **Testing approach:** Recorded message replay, sequence-gap tests, symbol mapping tests, health/timeout tests.
- **Acceptance criteria:** Venue fixtures reproduce trades/candles; sequence gaps flagged; no mixing of venues under one feed ID.

## INT-BRK-01 — cTrader Open API (C. Broker connectivity)

- **Purpose:** Optional broker read-only account/market data and/or broker demo integration; mode remains undecided.
- **External provider or library:** Spotware cTrader Open API
- **Required capability:** OAuth app access; view-only `accounts` scope or full `trading` scope; demo and live use separate endpoints.
- **API or protocol:** OAuth 2.0 + Protobuf/JSON over TCP/WebSocket.
- **Data received:** Account list/details, symbols, prices, historical bars, demo order/position status where approved.
- **Data sent:** Auth/consent, read requests, and only in approved DEMO mode demo-order requests.
- **Authentication method:** OAuth 2.0 authorization code with PKCE-equivalent redirect via Custom Tab; tokens stored backend-side.
- **Permissions:** READ_ONLY: `accounts` view-only scope only. DEMO: demo endpoint + demo account; never request live trading scope.
- **Rate limits:** Published limits around 50 non-historical requests/s per connection and 5/s historical at research time; verify current docs.
- **Cost model:** API use free per public docs; pricing/terms can change without notice; data/exchange fees may apply.
- **Licensing restrictions:** Open API terms are app-use/GDPR-oriented; exchange data display/redistribution for public apps is not clearly granted. Confirm before enabling.
- **Android compatibility:** Client uses browser/Custom Tab for consent and FOT backend API; no native SDK assumed.
- **Backend requirements:** OAuth token exchange, encrypted token vault, demo/live endpoint allowlist, connection manager, audit.
- **Failure behavior:** Token expiry/revocation, reconnect/backoff, rate-limit backoff, map errors; disable demo adapter on repeated failures.
- **Fallback:** Read-only display unavailable; local virtual engine continues; no hidden fallback to another broker.
- **Security risks:** Scope escalation, live endpoint misconfiguration, token leakage, third-party data-display breach.
- **Testing approach:** Mock OAuth/redirect, scope/capability gate tests, endpoint-isolation tests, recorded protocol fixtures.
- **Acceptance criteria:** Only approved scopes requested; demo/live endpoints separated; zero order path in READ_ONLY; licence review recorded.

## INT-BRK-02 — Alpaca Trading/OAuth and Paper (C. Broker connectivity)

- **Purpose:** Optional US-equity read-only and/or paper-trading integration candidate with clear paper-only onboarding.
- **External provider or library:** Alpaca
- **Required capability:** Trading API, OAuth for third-party apps, separate paper and live environments; free paper-only account available.
- **API or protocol:** HTTPS REST + WebSocket (market data/streaming).
- **Data received:** Account, positions, orders, market data/paper fills depending on scope.
- **Data sent:** OAuth exchange (backend), read requests; in DEMO mode paper order requests if approved.
- **Authentication method:** OAuth 2.0 (preferred; scopes default read-only; `env=paper` limits consent); API key/secret alternative stored backend-only.
- **Permissions:** Read-only OAuth with no `trading`/`account:write` scopes; paper env only. Do not use retail key pair as read-only.
- **Rate limits:** Trading API about 200 requests/min/account at research time; market data plan limits.
- **Cost model:** Paper/API access may be free; market-data plans from free to paid; business data agreement for commercial display.
- **Licensing restrictions:** Retail market data personal/non-redistributable; standalone market-data agreement required for commercial app use.
- **Android compatibility:** Browser/Custom Tab OAuth + backend API; no first-party Android SDK assumed.
- **Backend requirements:** OAuth code exchange, backend token vault, paper-only guard, optional read-only account sync.
- **Failure behavior:** OAuth denied/expired, paper outage, rate limit: mark unavailable and never alter virtual account.
- **Fallback:** Local virtual engine; no automatic live environment fallback.
- **Security risks:** Scope creep, live key misuse, token leakage, confusion of paper vs live endpoints.
- **Testing approach:** OAuth scope tests, paper-only guard, simulated expired token, isolation from virtual ledger.
- **Acceptance criteria:** Scopes/env verified on every token; no live endpoint configured; demo results labelled BROKER_DEMO.

## INT-BRK-03 — Interactive Brokers TWS/Client Portal Web API (C. Broker connectivity)

- **Purpose:** Optional read-only/paper integration for IBKR account holders; heavier operational footprint.
- **External provider or library:** Interactive Brokers
- **Required capability:** TWS API with Read-Only API setting; Client Portal Web API via gateway; paper accounts separate from live.
- **API or protocol:** TCP socket to TWS/IB Gateway; HTTPS gateway API; streaming.
- **Data received:** Account/portfolio, contract details, market data, paper order status (if demo allowed).
- **Data sent:** Read requests; demo order requests only in explicit DEMO mode.
- **Authentication method:** Login in TWS/IB Gateway or OAuth for Client Portal; paper credentials separate; gateway/browser SSO.
- **Permissions:** TWS Read-Only API enabled; paper account; market data requires brokerage session for Client Portal (read-only session lacks market data).
- **Rate limits:** TWS approximately market-data-lines ÷ 2 requests/s (50/s with 100 lines); historical stricter; Client Portal ~10 req/s with endpoint-specific limits and 429/IP penalties.
- **Cost model:** API free with eligible account; data subscriptions and commissions/pricing vary; paper requires eligible account.
- **Licensing restrictions:** API market data limited to own-account use; third-party display/sharing/derived feeds prohibited without separate agreement.
- **Android compatibility:** No; requires backend/desktop gateway or TWS host; not on Android.
- **Backend requirements:** Gateway/TWS process, session supervision, connector service, allowlist; high operational burden.
- **Failure behavior:** Daily gateway restart/auth challenges; reconnect/backoff, health checks, mark unavailable; no automatic order retries.
- **Fallback:** Local virtual engine; read-only unavailable.
- **Security risks:** Desktop session exposure, gateway port exposure, credential storage, live/paper misconfiguration, data redistribution breach.
- **Testing approach:** Paper sandbox smoke tests, read-only setting verification, gateway restart test, pacing/429 test.
- **Acceptance criteria:** Verified Read-Only/TWS setting or no order capability; paper-only guard; own-account data-use review documented.

## INT-BRK-04 — OANDA v20 REST/Streaming (C. Broker connectivity)

- **Purpose:** Optional FX practice/account data integration candidate; read-only enforcement is weaker for personal tokens.
- **External provider or library:** OANDA
- **Required capability:** REST/streaming accounts, instruments, pricing, candles, and practice orders.
- **API or protocol:** HTTPS REST + HTTP streaming.
- **Data received:** Account summary, instruments, pricing/candles, practice order/position state.
- **Data sent:** Read requests; in approved DEMO mode practice order requests only.
- **Authentication method:** Bearer personal access token; separate practice token; no documented token-level read-only scope for personal tokens.
- **Permissions:** Use practice host/token only; do not use live token. Read-only cannot be guaranteed by scope for personal tokens, so read-only mode should not be enabled unless broker-side/enterprise control is confirmed.
- **Rate limits:** Research-time guide: ~120 requests/s per IP, 20 active streams/IP, 2 new connections/s; verify current docs.
- **Cost model:** API use subject to licence/account terms; practice vs live environment; market data/costs vary.
- **Licensing restrictions:** API licence internal-use only; no third-party access/publication of rates without written permission.
- **Android compatibility:** No; backend terminates streams.
- **Backend requirements:** Backend practice-only token vault, endpoint guard, health/reconnect, capability declaration READ_ONLY_UNPROVEN if no scope.
- **Failure behavior:** Token expiry/429/stream drop -> backoff, reconnect, mark unavailable; never fall back to live host.
- **Fallback:** Local virtual engine; another approved broker adapter if configured.
- **Security risks:** Personal token has broad admin/trading access; live/practice mix-up; licence breach; stream leakage.
- **Testing approach:** Practice-host allowlist test, scope declaration test, reconnect/backoff test, token redaction test.
- **Acceptance criteria:** Live hosts/tokens absent; adapter cannot claim proven read-only without verified broker control; no practice order in READ_ONLY mode.

## INT-BRK-05 — MetaTrader 5 Python bridge (C. Broker connectivity)

- **Purpose:** Optional broker read-only account/price integration for MT5 users; requires Windows terminal host.
- **External provider or library:** MetaQuotes MetaTrader 5 Python package + broker MT5 terminal
- **Required capability:** Drives local MT5 terminal via IPC for account/prices/history/orders; investor password can provide view-only login.
- **API or protocol:** Local IPC via Python package (Windows x86-64 wheels at research time).
- **Data received:** Account info, symbols, ticks, rates, positions/orders depending on login rights.
- **Data sent:** Read requests; demo order requests only if explicitly enabled on a demo account.
- **Authentication method:** MT5 account number/password/server or investor password; credentials held in backend/Windows host secret store.
- **Permissions:** Investor password (view-only) + external Python trading disabled; demo accounts only for any approved demo mode.
- **Rate limits:** No central published limit; broker/server-specific; adapter must throttle and monitor failures.
- **Cost model:** Package MIT/free; Windows host/VM and broker data terms apply.
- **Licensing restrictions:** Python package MIT; broker/exchange market-data terms apply and are broker-specific.
- **Android compatibility:** No; requires Windows host/VM/terminal bridge.
- **Backend requirements:** Dedicated Windows bridge service, secure tunnel to core backend, session health and auditing.
- **Failure behavior:** Terminal/broker outage: reconnect, mark unavailable, never retry orders blindly.
- **Fallback:** Local virtual engine; read-only unavailable.
- **Security risks:** Windows host compromise, credential exposure, trading enabled accidentally, broker terms breach.
- **Testing approach:** Broker demo/investor login fixture, trading-disabled setting check, disconnect/reconnect test, audit test.
- **Acceptance criteria:** Investor/read-only login proven; external trading disabled; live endpoints impossible; operational runbook tested.

## INT-AI-01 — OpenRouter (D. AI providers)

- **Purpose:** Primary multi-model gateway candidate for cloud reasoning/structured tasks with provider routing controls.
- **External provider or library:** OpenRouter
- **Required capability:** OpenAI-compatible Chat Completions/Responses; model/provider-dependent structured outputs, tools, vision; provider routing.
- **API or protocol:** HTTPS REST; optional streaming.
- **Data received:** Model catalog, completion/structured JSON, usage, errors.
- **Data sent:** Redacted prompt/context, schema, images only when task requires, routing preferences.
- **Authentication method:** API key stored backend-only; per-key budgets/limits.
- **Permissions:** Account-level API access; provider allow/deny and data-collection controls where available.
- **Rate limits:** Credit/budget/rate classes; free models limited; account-specific limits; handle 402/403/429.
- **Cost model:** Model usage + platform fee (~5.5% standard at research time); varies by model.
- **Licensing restrictions:** Commercial API terms; model/provider terms flow through; some providers train on inputs unless zero-data-retention/deny controls applied.
- **Android compatibility:** No direct calls; backend AI gateway only.
- **Backend requirements:** AI gateway adapter, schema validator, cost/usage accounting, caching, provider allow/deny, fallback router.
- **Failure behavior:** Classify 401/402/403/429/5xx/timeouts; retry only idempotent within budget; fail closed on unusable output.
- **Fallback:** Task-specific secondary provider/model if policy allows; otherwise UNAVAILABLE.
- **Security risks:** Sensitive data sent to third-party models, provider logging/training, prompt injection via external content, key leakage, cost runaway.
- **Testing approach:** Mock provider contract tests, schema tests, budget cap tests, data-policy routing tests, fallback tests.
- **Acceptance criteria:** Only approved models reachable per task; data-collection policy enforced; invalid output blocked; spend tracked and capped.

## INT-AI-02 — DeepSeek API (D. AI providers)

- **Purpose:** Cost-effective reasoning/explanation provider candidate; use only if data terms acceptable.
- **External provider or library:** DeepSeek
- **Required capability:** OpenAI/Anthropic-compatible APIs; JSON output; tools; vision on selected models; large context depending on model.
- **API or protocol:** HTTPS REST.
- **Data received:** Model completions/structured output, usage, errors.
- **Data sent:** Redacted prompt/context; images on vision-capable models only.
- **Authentication method:** API key stored backend-only.
- **Permissions:** Account-level API access; no special scopes.
- **Rate limits:** Account/model concurrency and 429 limits; verify current pricing/limits page.
- **Cost model:** Token pricing with cache-hit/off-peak variations; model-dependent.
- **Licensing restrictions:** Provider terms/privacy policy control; research indicates inputs/outputs may be used for model improvement unless separately agreed; confirm DPA/ZDR availability.
- **Android compatibility:** No; backend only.
- **Backend requirements:** Adapter with schema validation, data-policy gate, budget caps, audit.
- **Failure behavior:** Backoff on 429; no retry storm; fail closed if data policy unmet.
- **Fallback:** Approved alternate provider or UNAVAILABLE.
- **Security risks:** Data-training/retention exposure, jurisdiction/privacy concerns, model capability mismatch, key leakage.
- **Testing approach:** Mock API fixtures, schema tests, data-policy gate tests, cost/latency logging tests.
- **Acceptance criteria:** Data-policy approval recorded per task; no sensitive fields sent; invalid outputs rejected.

## INT-AI-03 — OpenAI API (D. AI providers)

- **Purpose:** High-quality reasoning/explanation/vision provider candidate with strict structured outputs.
- **External provider or library:** OpenAI
- **Required capability:** Chat Completions/Responses; strict JSON Schema structured outputs; tools; vision; model-specific context limits.
- **API or protocol:** HTTPS REST; native SDK/API.
- **Data received:** Structured output/completions, usage, refusals, errors.
- **Data sent:** Redacted prompt/context, schema, images where needed.
- **Authentication method:** API key in backend secret store; project-scoped keys preferred.
- **Permissions:** Project/account API access; model availability by tier.
- **Rate limits:** Tier-based RPM/RPD/TPM/TPD; check account limits; 429 handling.
- **Cost model:** Per-token pricing varying by model/context/caching; organization budgets recommended.
- **Licensing restrictions:** Commercial API terms; default abuse logs may retain content up to 30 days; eligible orgs can request modified monitoring/ZDR; store=false where applicable.
- **Android compatibility:** No; backend only.
- **Backend requirements:** AI gateway adapter, strict schema validator, org budget monitor, redaction, audit.
- **Failure behavior:** Timeouts/429/refusal/schema errors -> bounded retries, approved fallback, or UNAVAILABLE.
- **Fallback:** Secondary approved provider/model; deterministic analysis continues where policy allows.
- **Security risks:** Prompt injection via untrusted content, PII in prompts, data retention, key leakage, cost spikes.
- **Testing approach:** Schema fuzz tests, refusal handling, timeout/429, redaction tests, replay trace tests.
- **Acceptance criteria:** Strict schema enforced; refusals/errors never enter decision; data controls and budget verified.

## INT-AI-04 — Anthropic Claude API (D. AI providers)

- **Purpose:** High-quality critique/reasoning/vision provider candidate with structured outputs and long context.
- **External provider or library:** Anthropic
- **Required capability:** Messages API; structured JSON outputs; strict tools; vision; long context depending on model; OpenAI compatibility layer has gaps.
- **API or protocol:** HTTPS REST native Messages API (preferred over compatibility layer).
- **Data received:** Structured outputs/tool results, usage, errors.
- **Data sent:** Redacted prompt/context, schema/tools, images when required.
- **Authentication method:** API key in backend secret store.
- **Permissions:** Workspace/account API access; model access per organization.
- **Rate limits:** Per-model/tier RPM/ITPM/OTPM; 429/529 handling.
- **Cost model:** Per-token pricing, cache write/read tiers, long-context multipliers depending on model.
- **Licensing restrictions:** Commercial terms; default input/output deletion within ~30 days; ZDR available by arrangement for eligible orgs; some models/features may be excluded.
- **Android compatibility:** No; backend only.
- **Backend requirements:** Native adapter (not OpenAI-compat layer for strict features), schema validator, budget/caching, audit.
- **Failure behavior:** Retry per policy with jitter; degrade to fallback/UNAVAILABLE; do not silently coerce invalid strict output.
- **Fallback:** Approved secondary provider/model or UNAVAILABLE.
- **Security risks:** Data retention, prompt injection, tool misuse, key leakage, model-specific output constraints.
- **Testing approach:** Native contract fixtures, strict-tool/schema tests, refusal/error paths, fallback test.
- **Acceptance criteria:** Native structured output validated; no unsupported compat assumptions; retention policy recorded; history traceable.

## INT-AI-05 — Google Gemini API (D. AI providers)

- **Purpose:** Multimodal/vision and long-context provider candidate for chart-image notes and research summarization.
- **External provider or library:** Google Gemini API (Google AI Studio/Gemini API)
- **Required capability:** Multimodal inputs (text/image/video/audio/PDF), JSON Schema structured output, function calling; native Interactions/Generate Content endpoints; OpenAI-compatible endpoint exists but feature parity differs.
- **API or protocol:** HTTPS REST native API (preferred).
- **Data received:** Structured/text/vision output, usage, safety blocks, errors.
- **Data sent:** Redacted prompt/context, chart images/chart metadata where approved.
- **Authentication method:** API key in backend secret store (project-scoped).
- **Permissions:** Project API access; model availability/quota by tier.
- **Rate limits:** Per-project RPM/TPM/RPD; 429 RESOURCE_EXHAUSTED; paid/free quotas differ.
- **Cost model:** Token pricing by model/mode (standard/batch/flex/priority); free vs paid limits.
- **Licensing restrictions:** Paid services generally not used for product improvement and covered by DPA; unpaid services may use inputs; logging policy differs by project date. Confirm at integration time.
- **Android compatibility:** No direct cloud calls; local LiteRT-LM is separate; backend gateway only.
- **Backend requirements:** Native adapter, image handling with size/hash controls, PII redaction, paid-tier policy gate, schema validator.
- **Failure behavior:** Safety block/400/429/timeout -> explicit error/fallback/UNAVAILABLE; images never used as sole decision evidence.
- **Fallback:** Approved text/vision provider or UNAVAILABLE; structured quantitative analysis unchanged.
- **Security risks:** Unpaid-tier training/logging, image data leakage, safety blocks, key leakage, hallucinated visual claims.
- **Testing approach:** Vision fixtures with known chart facts, safety-block tests, schema tests, paid-tier policy test.
- **Acceptance criteria:** Vision claims flagged unverified vs structured truth; paid-tier/retention recorded; structured output validated.

## INT-AI-06 — Local model runtime (LiteRT-LM / llama.cpp) (D. AI providers)

- **Purpose:** Optional local-first/offline lightweight classification and redaction/explanation without sending data to a cloud provider.
- **External provider or library:** Google AI Edge LiteRT-LM (Android/Kotlin) or llama.cpp (backend/operator)
- **Required capability:** On-device/backend local inference; JSON-schema/grammar-constrained output; vision on supported models; hardware/model dependent.
- **API or protocol:** In-process Kotlin/C++ API (LiteRT-LM) or local llama-server OpenAI-compatible HTTP (llama.cpp).
- **Data received:** Local prompts/features; model files/config.
- **Data sent:** None off-device; local IPC only.
- **Authentication method:** No network auth; model integrity/hash verification; operator-controlled local endpoint if used.
- **Permissions:** App-local compute; downloaded models must respect licences; no extra Android permissions for local inference.
- **Rate limits:** Hardware-bound; enforce concurrency/timeouts/memory caps; no provider rate limit.
- **Cost model:** No token fees; device/battery/backend compute and model distribution/storage cost.
- **Licensing restrictions:** Runtime licences (LiteRT-LM Apache-2.0; llama.cpp MIT at research time) plus separate model weights licences; verify each model.
- **Android compatibility:** LiteRT-LM is Kotlin/Android-oriented; device memory/thermal limits require benchmarking and fallback. Android 24 baseline; native 16KB page-size compliance if .so included.
- **Backend requirements:** Optional; model registry, integrity hashes, resource limits, evaluation harness.
- **Failure behavior:** OOM/thermal/timeout -> disable local task and mark unavailable; never silently send private data to cloud unless policy allows.
- **Fallback:** Deterministic algorithm or approved cloud provider only if data policy permits; otherwise UNAVAILABLE.
- **Security risks:** Model supply-chain tampering, prompt injection, memory/battery drain, local data remanence, licence breach.
- **Testing approach:** Device matrix benchmarks, schema/constrained decoding tests, thermal/OOM tests, model hash checks.
- **Acceptance criteria:** Benchmarks meet latency/memory budget on target devices; model hash verified; no network egress by default; quality threshold recorded.

## INT-CHT-01 — Vico 3.4.x (native Compose chart library) (E. Chart technology)

- **Purpose:** Recommended native-first renderer candidate for Compose-based candlestick/indicator charts.
- **External provider or library:** Vico (open source)
- **Required capability:** Compose-first Cartesian charts, candlestick layer, custom layers, scrolling/zoom; smaller built-in catalogue than full trading suites.
- **API or protocol:** Library dependency (Kotlin/Compose).
- **Data received:** Canonical candle series, overlays, axes config from FOT chart contract.
- **Data sent:** None; in-process rendering.
- **Authentication method:** Not applicable.
- **Permissions:** No extra runtime permissions.
- **Rate limits:** Not applicable; measure frame time/memory.
- **Cost model:** No licence fee; engineering/benchmark cost.
- **Licensing restrictions:** Apache-2.0 (verify pinned release); no paid tier required for core.
- **Android compatibility:** Native Jetpack Compose; minSdk 24 at research time for v3.4.0; verify current release compatibility.
- **Backend requirements:** None; optional server downsampling/aggregation.
- **Failure behavior:** Render/data errors isolated per chart pane; fall back to table/simple view or reduce panes.
- **Fallback:** MPAndroidChart, Lightweight Charts WebView, or SciChart after spike, behind chart contract.
- **Security risks:** Dependency vulnerabilities/updates; custom drawing bugs; no data-egress risk.
- **Testing approach:** Golden chart screenshots, pan/zoom gesture tests, 30k-100k bar benchmarks on low/mid/high devices, overlay/drawing tests, accessibility table.
- **Acceptance criteria:** Meets D11 frame-time/memory targets for 2-pane/4-pane fixtures; supports all core overlay types; license/security scan clean.

## INT-CHT-02 — MPAndroidChart 4.0.1 (native chart library) (E. Chart technology)

- **Purpose:** Native renderer candidate with broad chart types and a new Compose wrapper.
- **External provider or library:** MPAndroidChart (open source)
- **Required capability:** Candlestick/combined and multiple chart types; Compose module wraps Android Views; v4.x is a recent rewrite.
- **API or protocol:** Library dependency (Kotlin/Android Views + Compose wrapper).
- **Data received:** Canonical series/datasets and annotations.
- **Data sent:** None; in-process.
- **Authentication method:** Not applicable.
- **Permissions:** No extra runtime permissions.
- **Rate limits:** Not applicable.
- **Cost model:** No licence fee; engineering/benchmark cost.
- **Licensing restrictions:** Apache-2.0.
- **Android compatibility:** Native Android Views inside Compose via MPChartCompose; minSdk/compileSdk constraints at research time: minSdk 23, Java 17, Kotlin 2.0; Compose module compileSdk 37.
- **Backend requirements:** None.
- **Failure behavior:** View-level errors isolated; degrade pane to table or fallback renderer.
- **Fallback:** Vico or Lightweight Charts after spike.
- **Security risks:** Fresh rewrite maturity risk, dependency updates, custom marker bugs.
- **Testing approach:** Pin version; golden screenshots; large-series benchmark; drawing/marker tests; lifecycle/Compose interop tests.
- **Acceptance criteria:** Passes spike criteria and regression suite; pinned version has no known critical advisories; drawing/overlay contract tests pass.

## INT-CHT-03 — TradingView Lightweight Charts Android wrapper (E. Chart technology)

- **Purpose:** Lower-licence-risk hybrid option for TradingView-like financial chart UX.
- **External provider or library:** TradingView Lightweight Charts + Android wrapper
- **Required capability:** HTML5 canvas charts with streaming, crosshair, series, custom primitives; Android wrapper uses WebView.
- **API or protocol:** JS library + WebView bridge; packaged local assets via WebViewAssetLoader.
- **Data received:** OHLCV JSON/series and overlay commands from native chart contract.
- **Data sent:** Events/selection back to native; no secrets in JS bridge.
- **Authentication method:** Not applicable (local assets, no TradingView account).
- **Permissions:** No extra runtime permissions; WebView requires ES2020-capable updated WebView.
- **Rate limits:** Not applicable.
- **Cost model:** Apache-2.0 no licence fee; WebView engineering/performance cost.
- **Licensing restrictions:** Apache-2.0 core and wrapper (verify pinned versions; wrapper may lag core).
- **Android compatibility:** WebView + Compose AndroidView; minSdk 23 at research time; WebView update fragmentation; offline assets via WebViewAssetLoader.
- **Backend requirements:** None; optional downsampling.
- **Failure behavior:** WebView crash/bridge timeout -> replace pane with native error/table; reload asset safely; no file:// or remote scripts.
- **Fallback:** Native renderer; table view.
- **Security risks:** WebView JS bridge, XSS via untrusted data strings, remote asset injection, WebView memory/battery.
- **Testing approach:** WebView matrix tests, bridge contract tests, offline asset test, CSP/origin tests, JS injection fuzzing, large-series benchmark.
- **Acceptance criteria:** No remote scripts or secrets in WebView; CSP/origin allowlist verified; 30k+ bars at target frame rate; bridge messages schema-validated.

## INT-CHT-04 — SciChart Android (E. Chart technology)

- **Purpose:** Premium native renderer candidate if native performance/annotation needs exceed open-source options and budget is approved.
- **External provider or library:** SciChart
- **Required capability:** OpenGL ES native Android charts with high-performance series and financial drawing/annotation tooling.
- **API or protocol:** Proprietary Android library; runtime licence key.
- **Data received:** Series, annotations, drawing data from FOT chart contract.
- **Data sent:** None; in-process.
- **Authentication method:** Commercial licence key required at runtime; secure key delivery/licence compliance.
- **Permissions:** No extra runtime permissions.
- **Rate limits:** Not applicable.
- **Cost model:** Commercial per-developer/year (~$1,349 listed at research time); requires budget approval.
- **Licensing restrictions:** Proprietary; 30-day trial with watermark; paid licence required for production.
- **Android compatibility:** Native Android View (OpenGL ES) embedded via AndroidView; strong performance/drawing features.
- **Backend requirements:** None.
- **Failure behavior:** Licence/key failure stops chart rendering; pane shows explicit licence error; never bypass watermark/licence.
- **Fallback:** Open-source renderer or table view.
- **Security risks:** Licence key exposure if embedded badly; proprietary dependency/vendor lock-in.
- **Testing approach:** Spike benchmark, licence failure test, annotation compatibility tests, dependency/legal review.
- **Acceptance criteria:** Only adopted if measured open-source gap justifies cost; licence procurement approved; performance target met.

## INT-QNT-01 — Python quantitative core (pandas, NumPy, SciPy, statsmodels, TA-Lib) (F. Quantitative libraries)

- **Purpose:** Deterministic research/indicator/statistics foundation for backend quant services.
- **External provider or library:** Open-source Python ecosystem
- **Required capability:** Dataframes/arrays, statistics/econometrics, optimization, 200+ indicators, indicator conformance.
- **API or protocol:** In-process Python libraries in quant/research worker.
- **Data received:** Canonical parquet/DB series, feature definitions, strategy configs.
- **Data sent:** Metrics/artifacts/signal feature outputs to FOT Core.
- **Authentication method:** Not applicable; dependency integrity via lockfile/hash.
- **Permissions:** Backend process only; no external network during deterministic calculations.
- **Rate limits:** CPU/memory-bound; implement job timeouts and quotas.
- **Cost model:** No licence fees; compute/storage cost.
- **Licensing restrictions:** pandas/NumPy/SciPy/statsmodels BSD-3; TA-Lib C BSD-3 and wrapper BSD-2 (verify pinned releases).
- **Android compatibility:** Not on Android; backend only.
- **Backend requirements:** Python worker with pinned wheels/containers, golden-vector tests, deterministic data snapshots.
- **Failure behavior:** Job failure recorded with stage/log; partial results quarantined; version mismatch blocks promotion.
- **Fallback:** Pure deterministic Kotlin indicators only for display previews; research jobs retried on isolated worker.
- **Security risks:** Supply-chain dependency compromise, unsafe pickle usage, numerical drift, resource exhaustion.
- **Testing approach:** Pin/lock dependencies, SBOM scan, golden indicator/stat tests, job timeout/OOM tests, no-pickle policy.
- **Acceptance criteria:** Indicator fixtures match references; SBOM clean; jobs reproducible by hash; no unsafe deserialization.

## INT-QNT-02 — Polars + DuckDB + PyArrow (F. Quantitative libraries)

- **Purpose:** Scalable columnar ETL/query layer for large market datasets and backtest artifacts.
- **External provider or library:** Open-source data stack
- **Required capability:** Lazy/streaming dataframes, in-process OLAP SQL over Parquet/CSV, columnar interchange, parquet I/O.
- **API or protocol:** In-process libraries; files in object storage/local worker cache.
- **Data received:** Canonical Parquet datasets, manifests, queries.
- **Data sent:** Aggregated datasets/result artifacts.
- **Authentication method:** Storage credentials via backend secret manager/instance role; no credentials in code.
- **Permissions:** Scoped object-store read/write; read-only for research queries.
- **Rate limits:** CPU/IO quotas; DuckDB concurrency limits.
- **Cost model:** No licence fees; compute/storage/egress.
- **Licensing restrictions:** Polars MIT; DuckDB MIT; PyArrow Apache-2.0 (verify pinned releases).
- **Android compatibility:** Not on Android; backend only.
- **Backend requirements:** Worker containers, versioned dataset layout, schema registry, file integrity hashes.
- **Failure behavior:** Query timeout/OOM -> cancel and record; corrupt file -> quarantine; never silently fallback to partial dataset.
- **Fallback:** pandas/pyarrow batch processing at smaller scale; job retry with resource bump within cap.
- **Security risks:** SQL/file path injection if queries built unsafely, supply-chain, object-store credential leakage.
- **Testing approach:** Parquet round-trip tests, SQL parameterization tests, scale benchmark, corruption/recovery tests.
- **Acceptance criteria:** Dataset hash matches manifest; queries parameterized; benchmark meets job budgets; no direct user SQL on shared DB.

## INT-NOT-01 — Firebase Cloud Messaging (FCM) (G. Notifications)

- **Purpose:** Optional push wake-up for Android signal/risk alerts; minimal payload design keeps sensitive data server-side.
- **External provider or library:** Google Firebase Cloud Messaging
- **Required capability:** Android push delivery via Play services; data messages up to 4 KB; topic/device targeting.
- **API or protocol:** FCM HTTP v1 from backend; FCM SDK on Android.
- **Data received:** Registration/installation ID; delivery receipts/errors; minimal wake-up data.
- **Data sent:** Backend sends device token/FID and minimal notification signal (no secrets).
- **Authentication method:** Service account on backend secret store; Android uses FID/token; Play Integrity/App Check optional.
- **Permissions:** Android 13+ `POST_NOTIFICATIONS` runtime permission; Google Play services required.
- **Rate limits:** FCM quotas account-dependent; handle retries and token rotation; Doze may delay non-urgent delivery.
- **Cost model:** No-cost service per Firebase pricing at research time; data disclosure obligations.
- **Licensing restrictions:** Firebase/Google API terms; Play Data safety disclosure required for SDK data.
- **Android compatibility:** Requires Play services (Android 7+ at research); FCM SDK adds dependencies; notifications permission required.
- **Backend requirements:** FCM sender worker, FID/token registry, topic/install mapping, retry/dedup, audit, no sensitive payloads.
- **Failure behavior:** Token invalid -> deactivate; transient error -> retry with backoff; delivery failure never changes signal state.
- **Fallback:** In-app/local notifications on next open; optional UnifiedPush path if approved.
- **Security risks:** Payload leakage via notification shade/third party, token spoofing, Google dependency, permission denial UX.
- **Testing approach:** Mock FCM errors, token rotation, permission denied/Android 13, payload-sensitivity scan, dedupe tests.
- **Acceptance criteria:** Payload contains no secrets/sensitive account data; delivery failure decoupled from signal state; Data safety updated.

## INT-NOT-02 — UnifiedPush + ntfy (optional self-hosted path) (G. Notifications)

- **Purpose:** Optional non-FCM push alternative for users/devices without Google Play services; not a transparent FCM replacement.
- **External provider or library:** UnifiedPush ecosystem / ntfy
- **Required capability:** User-selected push distributor; ntfy server Apache-2.0; persistent connection/battery tradeoffs.
- **API or protocol:** UnifiedPush/ntfy HTTP/WebSocket push; self-hosted server.
- **Data received:** Minimal wake-up payload; subscription endpoint.
- **Data sent:** Backend publishes wake-up to configured topic/endpoint.
- **Authentication method:** Topic/endpoint secret or backend-generated token; TLS; no secrets in payload.
- **Permissions:** User installs/configures distributor; Android notification permission; persistent background connection may affect battery.
- **Rate limits:** Self-hosted server limits; configure topic rate/abuse controls.
- **Cost model:** Software no licence fee; hosting/ops/battery cost.
- **Licensing restrictions:** ntfy server Apache-2.0; UnifiedPush components vary; Android app GPL/Apache mix per docs.
- **Android compatibility:** Requires user-installed UnifiedPush distributor (e.g., ntfy); not seamless for mainstream Play users.
- **Backend requirements:** Publisher adapter, endpoint registry, retries, TLS, abuse limits.
- **Failure behavior:** No distributor/connection -> mark channel unavailable; user sees in-app alerts; no silent delivery claim.
- **Fallback:** FCM if user allows; in-app notifications.
- **Security risks:** Topic leakage, self-hosted server compromise, battery drain, missed messages, endpoint abuse.
- **Testing approach:** Distributor absence test, offline endpoint test, TLS/auth tests, abuse-rate test.
- **Acceptance criteria:** Optional path works only with configured distributor; no false delivery guarantee; payload minimal; docs explain tradeoffs.

## INT-PRS-01 — Android local persistence stack (Room, DataStore, Keystore, WorkManager) (H. Persistence & synchronization)

- **Purpose:** Offline-first local cache, versioned local data, secure per-install keys, and bounded background sync.
- **External provider or library:** AndroidX/Jetpack platform libraries
- **Required capability:** Room SQLite DB, DataStore typed prefs, Android Keystore AES keys, WorkManager persistent deferrable jobs.
- **API or protocol:** In-process APIs; encrypted files/DB; local SQLite.
- **Data received:** Synced candles/drawings/signals/positions read models, local user actions/outbox.
- **Data sent:** Outbox events/mutations to backend when online.
- **Authentication method:** Per-install key generated in Android Keystore; backend-issued scoped install credential; biometric/device credential optional for high-risk actions.
- **Permissions:** No extra dangerous permissions for storage; notifications only if enabled; no continuous streaming FGS.
- **Rate limits:** WorkManager/job quotas and Doze apply; design for deferrable sync, not real-time background trading.
- **Cost model:** No licence fees; engineering/device storage cost.
- **Licensing restrictions:** AndroidX Apache-2.0; SQLCipher optional BSD-style (+attribution/commercial licence if used); verify versions.
- **Android compatibility:** minSdk 24 recommended (WorkManager 2.12+); Compose; Room 2.8.x/Room3 choice; DataStore encrypted via Tink/Keystore; avoid deprecated EncryptedSharedPreferences.
- **Backend requirements:** Sync API with idempotency keys, cursors, conflict metadata, per-install auth; backup service.
- **Failure behavior:** DB/cache corruption -> integrity check, rebuild rebuildable caches, preserve outbox, surface unsynced state; Keystore key lost -> reprovision install, no retry loop.
- **Fallback:** Read-only cached workspace; manual export/import; server unavailable mode.
- **Security risks:** Device compromise (unlocked/rooted), Keystore key loss, backup exfiltration, outbox containing sensitive data, SQL injection via raw queries.
- **Testing approach:** Migration tests, process-kill/DB recovery, backup exclusion tests, Keystore invalidation, WorkManager retry tests, offline matrix.
- **Acceptance criteria:** AT-22/23/24 pass; no secrets in Auto Backup/device transfer; encrypted credential file excluded; WorkManager jobs idempotent.

## INT-PRS-02 — Backend persistence, sync, and backup (PostgreSQL + object storage) (H. Persistence & synchronization)

- **Purpose:** Authoritative store for market data, event-sourced records, virtual ledger, quant artifacts, AI logs, and encrypted backups.
- **External provider or library:** Managed PostgreSQL (with optional TimescaleDB extension) + encrypted object storage (S3-compatible); deployment undecided.
- **Required capability:** Relational/transactional store, time-series partitioning, append-only events, Parquet object storage, sync cursors, backup/restore.
- **API or protocol:** SQL/TLS from backend; S3 API private; FOT API to Android.
- **Data received:** Canonical market data, events, user data, job artifacts, audit chain.
- **Data sent:** Sync pages, snapshots, results, signed short-lived object URLs where needed.
- **Authentication method:** Backend DB credentials/IAM roles in secret manager; app never connects directly to DB/object store; per-install scoped auth.
- **Permissions:** Least-privilege service roles; read/write separation; no public buckets; no live broker credentials stored in DB.
- **Rate limits:** Connection pooling, query timeouts, partition pruning, per-install API quotas; storage/egress budgets.
- **Cost model:** Managed DB, storage/egress, backups, compute; scale with tick history and retention.
- **Licensing restrictions:** Open-source PostgreSQL/TimescaleDB licence (verify Timescale edition terms) + managed provider terms; no redistribution of licensed market data beyond contracts.
- **Android compatibility:** No direct access; backend API only.
- **Backend requirements:** PostgreSQL primary + read replica optional, PITR/WAL archiving, object-store versioning/lifecycle, encryption at rest, migration runner.
- **Failure behavior:** Failover/restore, transaction rollback, idempotent sync, dead-letter queues, audit verify; on outage app works offline with stale labels.
- **Fallback:** Read-only cached client workspace; queue safe actions; no AI/live/broker features until restored.
- **Security risks:** DB exposure, credential leakage, unencrypted backups, SQL injection, tenant/install data mixing, over-retention of licensed data.
- **Testing approach:** PITR restore drill, migration up/down tests, concurrency/idempotency tests, row-level isolation tests, backup encryption and key-loss tests.
- **Acceptance criteria:** AT-23/24 pass; restore within RTO/RPO targets (to be set); no public DB/bucket; per-install isolation verified.

## INT-OBS-01 — Sentry (error tracking and performance) (I. Observability)

- **Purpose:** Privacy-aware crash/error monitoring and performance traces for Android and backend.
- **External provider or library:** Sentry (SaaS or self-hosted)
- **Required capability:** Crash/ANR/error grouping, release health, performance traces, SDK-side scrubbing, release artifacts.
- **API or protocol:** HTTPS ingestion (SDK); self-hosted Relay optional.
- **Data received:** Stack traces, device/app metadata, breadcrumbs (redacted), performance spans, release version.
- **Data sent:** Scrubbed error/performance events; no credentials/secrets/tokens; no raw user market data unless explicitly allowlisted.
- **Authentication method:** Project DSN (write-only ingestion key, not a secret granting data access); org auth for dashboards.
- **Permissions:** Android INTERNET; backend egress to Sentry; configure telemetry opt-in/notice per policy.
- **Rate limits:** Plan quotas and sampling; client-side rate limits to prevent event storms.
- **Cost model:** SaaS free tier/paid plans; self-hosted infrastructure/ops (FSL licence for self-hosted web app at research time).
- **Licensing restrictions:** SDKs MIT; SaaS commercial terms; self-hosted Sentry FSL-1.1-Apache-2.0 (not OSI; converts after two years).
- **Android compatibility:** Android SDK supported; initialize with release/build ID and redaction before send; watch for PII in breadcrumbs/WebView logs.
- **Backend requirements:** Python SDK; send via async queue/sampling; scrub secrets; restrict dashboards/retention.
- **Failure behavior:** Telemetry failure never blocks app/backend operation; buffer bounded; drop if offline.
- **Fallback:** Local structured logs + user-exportable diagnostics; GlitchTip/self-hosted alternative if approved.
- **Security risks:** Sensitive data in exceptions/breadcrumbs, DSN abuse, third-party data processing, source-map exposure.
- **Testing approach:** Scrubbing tests with fake secrets/tokens, offline telemetry test, event-storm rate-limit test, dashboard access review.
- **Acceptance criteria:** Zero secrets/PII in captured events in red-team fixture; telemetry opt-out/notice honored; app unaffected when endpoint blocked.

## INT-OBS-02 — Firebase Crashlytics (I. Observability)

- **Purpose:** Low-effort Android crash/ANR reporting alternative if Google ecosystem is acceptable.
- **External provider or library:** Google Firebase Crashlytics
- **Required capability:** Crash/ANR stack traces, release monitoring, custom keys/logs (size-limited), opt-in reporting.
- **API or protocol:** Firebase SDK + Google services; backend Crashlytics export/BigQuery optional.
- **Data received:** Crash stack traces, device/app state, installation UUID, custom logs/keys.
- **Data sent:** Crash reports and metadata; no secrets or raw account data.
- **Authentication method:** GoogleService config in app (not a secret); console access via Google account/IAM.
- **Permissions:** INTERNET; Play services; Firebase data disclosure.
- **Rate limits:** Not developer-configurable; sampling/collection controls; avoid logging sensitive data.
- **Cost model:** No-cost product per Firebase pricing at research time.
- **Licensing restrictions:** Proprietary Google SDK/terms; not open source.
- **Android compatibility:** Android SDK with BoM; requires Google Play services for full function; Crashlytics data linked to installation UUID.
- **Backend requirements:** Optional BigQuery export/symbol upload via CI; access control.
- **Failure behavior:** Crash reporting failure never blocks app; no blocking calls at startup.
- **Fallback:** Sentry or local diagnostics; do not dual-send without policy.
- **Security risks:** PII in logs, Google data disclosure, UUID tracking, SDK dependency risks.
- **Testing approach:** Crash fixture with synthetic tokens, custom key redaction tests, release mapping upload test, Data safety alignment.
- **Acceptance criteria:** No secrets in crash logs; disclosure/consent config matches Play Data safety; release mapping verified.

## INT-SEC-01 — Backend secret manager + per-install identity (J. Security)

- **Purpose:** Protect provider/broker secrets and authenticate the no-login app installation without exposing keys in the APK.
- **External provider or library:** Managed cloud secret manager/KMS (undecided hosting) + FOT auth service
- **Required capability:** Secret storage/rotation, envelope encryption, scoped short-lived tokens, revocable installation registration, audit.
- **API or protocol:** HTTPS OAuth-like install registration/refresh; mTLS/attestation optional; cloud KMS SDK from backend.
- **Data received:** Install public key/attestation, refresh token, API requests.
- **Data sent:** Short-lived access tokens, secret references (never values) to authorized services, audit events.
- **Authentication method:** Device generates non-exportable Keystore key; registers public key + app integrity signal; backend issues scoped, revocable install credential; secrets never returned to app.
- **Permissions:** Per-install scopes; role-gated admin/kill-switch actions; broker/AI/data scopes separately assigned.
- **Rate limits:** Token issuance/refresh quotas, IP/device anomaly limits, secret access throttling.
- **Cost model:** Managed KMS/secret-manager fees (low) + engineering; audit storage.
- **Licensing restrictions:** Cloud provider terms; envelope encryption; no third-party secret sharing.
- **Android compatibility:** Keystore-backed key; no key material in APK/shared storage; optional device-biometric gate for high-risk actions; encrypted credential file excluded from backups.
- **Backend requirements:** Secret manager, KMS, token service, rotation jobs, audit, egress allowlists, separation of environments.
- **Failure behavior:** Secret manager/KMS unavailable -> privileged operations fail closed; install token invalid -> reprovision with audit; no plaintext fallback.
- **Fallback:** Local-only viewer mode; existing cached data; no broker/AI privileged actions until restored.
- **Security risks:** Backend compromise, confused deputy, token replay, device attestation spoofing, insider access, lost-device credential misuse.
- **Testing approach:** Secret scanning, IRSA/least-privilege tests, token replay/revocation tests, rotation drill, backup exclusion, kill-switch auth tests.
- **Acceptance criteria:** No secret values in APK/repo/logs; revocation takes effect within policy window; KMS outage fails closed; access audit complete.

## INT-SEC-02 — Play Integrity / Firebase App Check (J. Security)

- **Purpose:** Anti-abuse and app/device integrity signal for backend requests; not user authentication.
- **External provider or library:** Google Play Integrity / Firebase App Check
- **Required capability:** Standard integrity verdicts for genuine app/device; App Check tokens for backend enforcement.
- **API or protocol:** Play Integrity API via Play services; App Check SDK -> backend verification endpoint.
- **Data received:** Integrity verdicts/tokens (app recognition, device integrity, account details) or App Check token.
- **Data sent:** Backend sends token to Google verification service; app sends token in request header.
- **Authentication method:** Google service account on backend; Play Console/API enablement; request hash/nonce for standard requests.
- **Permissions:** Play services/Play Store; no extra dangerous runtime permission.
- **Rate limits:** Google quotas; cache verdicts briefly; do not call per every analytics event.
- **Cost model:** No direct fee; Play/Firebase dependencies and engineering.
- **Licensing restrictions:** Google APIs terms; Play policy; privacy disclosures.
- **Android compatibility:** Requires Google Play services/Play-distributed builds; degrades on AOSP/de-Googled devices; design graceful tiered enforcement.
- **Backend requirements:** Token verification service, nonce/request hash validation, replay protection, allowlist/rate-limit policy.
- **Failure behavior:** Verification service outage: do not lock out all users permanently; apply tiered read-only/rate-limited mode per policy; log anomaly.
- **Fallback:** Rate limits + per-install credentials; manual revocation; no attestation on unsupported devices with reduced privileges.
- **Security risks:** False sense of identity, token replay if nonce/hash wrong, lockout of legitimate devices, privacy disclosure.
- **Testing approach:** Mock verdicts (genuine/tampered/emulator/outage), replay tests, degraded-mode tests, Play Data safety review.
- **Acceptance criteria:** Attestation used only as risk signal, never sole auth; replay protections verified; outage mode keeps safe core functions available.
