# 04 — FOT QX product, interaction and data specification (v2)

**Owner direction:** Advanced Intelligence, Live Analysis + Autonomous Strategy Discovery, Android standalone. 67 logical roles (one Master and 66 specialists); 8 functional domains; 7 conceptual layers; 4 working modes. No real-money execution. This is a proposed target, not a feature-completion claim. Existing V5 navigation and its accepted decisions remain authoritative until owner-approved migration.

## A. Product outcome

FOT is one evidence-driven environment that observes a selected market, reasons about it, proposes scenarios and simulated setups, generates new strategies and indicators, tests/falsifies them, and retains reproducible research. It must not pretend to know the future, invent data, promise profit, or confuse an LLM narrative with a quantitative result.

The user chooses ONE research-target instrument/timeframe per run. Other instruments can serve as licensed explanatory inputs with aligned availability times. The user can change the target explicitly. No indiscriminate scan of all markets. Catalog supports FX, metals, crypto, indices, futures when source rights and actual coverage permit.

## B. One smart chart; four visible working surfaces

These are proposed primary UX surfaces, not four newly duplicated activities. Map them onto the existing V5 shell/workspaces and preserve all routes, capabilities, saved layouts, and accessibility. Do not silently override V5-DEC-02/03 navigation.

| Surface | Main actions | Evidence/empty states |
|---|---|---|
| Chart / Quantum Terminal | Symbol, timeframe, source, live/replay switch, layers, annotation, scenario, paper-only setup, ask Master AI | Real/inferred/approximated/stale/demo/unavailable provenance visible |
| Master AI / AI Monitor | Natural-language chat, active task timeline, evidence conflict, model ID, cost, role inspector, STOP | No configuration, unsupported input, rate limit, invalid result, abstention |
| Research Lab | Select instrument/dataset, user idea or autonomous discovery, trial budget, run/pause/resume/cancel, compare candidates, visual backtest and WFO | Blocked/missing data, rejected/inconclusive candidates, no viable strategy |
| History / Memory | Runs, experiment and failed hypothesis history, strategy/indicator/template versions, evidence ledger, replay, filter/export/backup | Corrupt data quarantined; old evidence not erased or relabelled |

Settings is a global control center, not a competing primary workflow. On Compact the chart receives visual priority; bottom sheets/expandable panels instead of simultaneous dense cards. On larger Android screens use persistent panes. Keep V5 Obsidian/Graphite/Gold identity, existing tokens, readable text, keyboard/TalkBack, reduced motion and semantic accessibility. No screenshot tests or baselines per V5-DEC-08; verify behavior/layout and physical device performance.

### Chart viewing modes

1. **Clean:** candles, time/price axes, volume when available; minimal chrome.
2. **AI Analysis:** confirmed structure, support/resistance, sweep and regime overlays, small evidence markers, selected scenarios, conflicts.
3. **Order Flow:** footprint, bid/ask, delta/CVD, profile, POC/VAH/VAL, Dual HVN A/B, big-trade markers, Time & Sales, DOM/heatmap ONLY when available with appropriate provenance.
4. **Trade Setup:** simulated entry, stop, target, risk, invalidation, trade replay; WAIT if insufficient or conflicting evidence.

These are chart views; independent **work modes** are Live Intelligence, Deep Analysis, Autonomous Research and Scientific Validation. Switching mode does not silently alter the selected provider, model, timeframe, dataset, or existing strategy. AI can propose chart commands via an allowlisted typed interface (zoom, set timeframe, toggle layer, draw/clear its own annotation), with reversible UI changes and no destructive changes by default. Persist user layers separately from AI annotations. Never execute arbitrary generated code.

### Chart evidence semantics

Every mark has stable annotation ID, source evidence ID, instrument/venue/timeframe, observation timestamp, confirmation timestamp, value/unit, data capability class, method version and invalidation/expiry. An observed point in the past can be marked at that time, but the actionable signal timestamp must be the later confirmation time. Historical replay reveals only information available as of replay time. Tap a marker for concise evidence and optional deeper details. Show risk/SL/TP lines only for valid simulated proposals. No unsupported win-rate/confidence percentage.

## C. Interaction and job state

User command e.g. "Analyze XAUUSD M5 and explain support liquidity" or "Study one year XAUUSD M5, invent and test two distinct candidates." Master parses a structured intent, validates source/time/rights, estimates work, then invokes only needed roles. No 67-model broadcast. Live analysis refreshes deterministic calculations on new data; AI requests are bounded and event-driven, not sent for every tick. Conflicting evidence -> WAIT with reasons. Paper actions never bypass deterministic Risk Guardian.

Run phases: CREATED, INPUT_VALIDATION, DATA_RESOLVE, PLAN, OBSERVE, HYPOTHESIZE, GENERATE, BACKTEST, ADVERSARIAL_TEST, WALK_FORWARD, FINAL_GATE, DOSSIER, COMPLETED; side states PAUSED, CANCELLED, BLOCKED, FAILED, RESUMABLE. Persist each atomic transition with artifacts/checkpoint hash and immutable input/model/seed. Show measured step status, not fabricated percent. User can pause/resume/cancel and view failed steps. OS force-stop may prevent execution; resume from checkpoint on next permissible launch.

## D. Data architecture

Use one canonical event pipeline, reusing H01/H02/H03, DatasetSource, MarketDataRouter, DataQualityEngine and EventReplayer.

| Data input | Required capability | Honest outputs |
|---|---|---|
| OHLC | CANDLE | Price structure, OHLC volatility, price levels |
| OHLCV | CANDLE, volume semantics | Per-bar volume; explicitly approximated volume distribution |
| Tick/bid/ask quotes | QUOTE | Quote flow, spread, price changes, approximation of microstructure only |
| Trades without side | TRADE | Actual venue trade size/volume; inferred side if justified and labelled |
| Trades with aggressor side | TRADE + SIDE | Genuine signed-volume delta/footprint of this venue |
| L2 snapshots + sequence updates | ORDER_BOOK | Observable depth/heatmap, with resync and gap flags |
| Macro/news/sentiment | point-in-time release/availability and rights | Historical contextual features; source-specific sentiment; not universal positioning |

Crypto venue feeds, FX/metals quotes and exchange-traded futures depth are distinct. Example: XAUUSD quotes and GC futures trade/book data cannot be silently merged as the same market. They can be separately labelled cross-market inputs with timestamp alignment, venue/basis caveats and validation. Spot FX is decentralized. No source provides all global order flow by default.

Provider settings: source/venue, symbol mapping, resolution, event kinds, entitlements/licence, quality, last event age, clock drift, gap count, historical coverage, rate limits, credentials (secret store), state, cost and connection test. No auto-switch, no silent synthetic fallback. Approved provider endpoints only; retries/backoff and book resync are observable. Dukascopy/Bitfinex code presence is not proof of configured access; selection and network/rights decisions remain open.

Import ZIP/CSV/JSON/BI5 where decoder and terms permit; optional Parquet only after Android memory test. Use Storage Access Framework, streamed decompression/parsing, archive traversal and decompression-bomb guards, type limits, UTC normalization, symbol mapping, duplicate/gap quarantine and SHA-256 manifest. Data fingerprint immutable; derived windows reference parent fingerprint. Allow user-controlled storage and export; D13-18 retention/deletion remains owner decision. No raw-data redistribution without rights.

## E. AI Provider Hub and model settings

User enters provider and exact model: OpenRouter, direct OpenAI, Anthropic, Gemini, DeepSeek, Groq, Mistral, xAI, custom compatible APIs are proposed extensibility targets, not claims of supported live integrations. Implement one verified adapter at a time, capability-dependent. Direct HTTPS where provider terms support user-owned keys; existing optional gateway remains supported, not mandatory. Provider credentials never embedded in APK, Git or exports. Android Keystore-backed secure storage, TLS, redacted audit, bounded network timeouts. Custom host validation and explicit destination consent before sending user data.

Global selected model and optional per-AI-assisted-role overrides; deterministic calculations have no model requirement. Test connection and model capabilities; show exact model actually used, rate limit, tokens/estimated and actual cost when available. Budget per request and run; no hidden fallback. Default fallback OFF; manual alternate must be explicit, auditable and permitted. On unavailable model local deterministic work can continue; AI results are unavailable. Structured outputs validated against allowlisted contracts and tool permissions; reject unknown role IDs and arbitrary code. Optional vision interprets a chart only as an aid, never replaces underlying numerical data.

## F. Research and creators

Natural-language user idea or autonomously generated falsifiable hypotheses. Create versioned bounded Strategy DSL, Indicator/Feature DSL, Formula candidate, Chart Template, experiment specification. Each draft has explicit requirements, objective, baseline, entry/exit conditions, stop/risk rules, invalidation, method/version and acceptance/rejection criteria frozen before testing. No arbitrary Kotlin/Python execution on Android. Templates cannot add fabricated data. Model-generated ideas are draft, not verified claims.

Single execution kernel across historical backtest, replay and paper, with source-correct fees/spread/slippage/latency/funding assumptions. Walk-forward (purged and embargoed), trial registry, PBO/CSCV, deflated Sharpe, block-bootstrap Monte Carlo, tail metrics, parameter stability, regime-conditioned tests, adversarial/falsification, negative controls and untouched final holdout. Apply thresholds from versioned existing StatPolicy; no new numerical performance guarantees. Keep rejected/failed/inconclusive trials and all attempts. If none pass, return NO_VALIDATED_CANDIDATE. User approves strategy promotion explicitly; no live orders.

Research visuals: candle chart trade markers and replay, equity/underwater, fold-by-fold results, sample counts, cost stress, confidence intervals, parameter stability, distribution, baseline comparison, rejected candidates and limitation cards. Distinguish hypothesis, observed pattern and validated evidence. Causal discovery/counterfactual experiments state assumptions and cannot prove causality from correlation alone.

## G. Local persistence and Android release

One canonical existing evidence store, dataset catalog and experiment registry; do not duplicate them. Extend storage for role outputs and checkpoints as needed with schema-versioned migration, atomic writes, checksums and recovery. Room/DataStore/WorkManager where suitable. On-device bounded queues, resource sampling, streaming data, memory caps, user-configurable Wi-Fi/battery/network budget, foreground notification only when permitted. Protect user control and cancellation. No mandatory PC, VPS, Docker or FOT server; remote provider internet is optional for local deterministic work and required for remote AI/live network functions.

Release acceptance: reproducible signed APK, existing CI unit/integration/static guard tests, semantics and instrumentation (not screenshots), physical Android install, chart frame time and memory, one-year licensed XAUUSD data test, process-death/resume, battery/thermal, no credential leakage, no broker/order route. Report actual results and failures; no fake completion percentages. Signing keys remain owner-controlled.
