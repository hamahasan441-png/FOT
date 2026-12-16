# D06 — Institutional Chart Specification

| Field | Value |
|---|---|
| Deliverable | D06 — Institutional Chart Specification |
| Date | 2026-12-15 |
| Canonical capability register | `registers/chart_capabilities.csv`, `registers/chart_capabilities.md` (36 items) |
| Status | Specification complete; renderer selection UNDECIDED (D13-05) |

## 6.1 Chart architecture and truth rules

### 6.1.1 Two-layer design

```mermaid
flowchart LR
    MD["Market Data Engine<br/>canonical bars/ticks/quotes + provenance + quality"]
    INT["Intelligence / Strategy / Decision<br/>versioned overlays + evidence"]
    SIG["Signal / Virtual Trading / Broker Demo<br/>immutable versions + order events"]
    TRUTH["Chart Truth Model (backend + shared Kotlin domain)<br/>feed IDs, precision, sessions, coordinate transforms,<br/>layer specs, versioned overlay objects, replay manifests"]
    ADP["Chart Renderer Adapter<br/>Vico / MPAndroidChart / Lightweight Charts / SciChart / custom"]
    UI["Chart Interaction Layer<br/>crosshair, zoom/pan, drawing tools, overlays, accessibility table"]
    MD --> TRUTH
    INT --> TRUTH
    SIG --> TRUTH
    TRUTH --> ADP --> UI
    UI -->|"interaction events only"| ADP
```

**Non-negotiable truth rules**

1. **Structured data is the source of truth.** Renderers draw the Chart Truth Model. They do not calculate signals, change levels, or merge feeds.
2. **Feed identity is always visible.** Every chart carries feed name/ID and data-quality status. A multi-feed comparison must show separate panes/series with labels; no silent feed mixing (`MDE-013`).
3. **No repainting.** Closed bars are immutable; engine overlays carry confirmation time and rule version. A forming pattern is explicitly labeled "forming".
4. **Engine objects vs user drawings are separate layers.** An engine zone has analysis/rule versions; a user drawing has user identity/versions. Neither overwrites the other.
5. **Historical objects are version-pinned.** Signals, overlays, drawings-at-time, and replay objects render from their original versions on their original chart coordinates after restarts or strategy changes.
6. **Renderer-neutral persistence.** Drawings, layouts, annotations, and overlay visibility live outside the renderer; replacing the renderer does not lose history.
7. **Scale and precision:** price axes use instrument tick size/precision; time axes use UTC + session calendar + user display timezone; gaps/session breaks are explicit.
8. **Uncertainty is visible.** Stale, gap, revision, unsupported analytics, ambiguous intrabar fills, and estimated vs measured fields are shown with text/icon + color.
9. **AI chart analysis is supplementary.** Any image-model note is marked "AI visual note — unverified" unless each claim links to structured evidence (`CHT-019`, `CHT-037`).

### 6.1.2 Chart data contracts

| Contract | Producer | Consumer | Required content |
|---|---|---|---|
| `ChartSeries` | Market Data read model | Renderer adapter | instrument, feed, timeframe, candles/ticks with open/close time, OHLC/bid/ask, volume if present, revision, quality flags, timezone/session calendar |
| `ChartOverlayLayer` | Intelligence/Strategy engine read model | Renderer adapter | layer type, objects with anchors (time, price), style token/enum, labels, evidence ID, rule/version, status (active/invalidated/forming) |
| `ChartSignalLayer` | Signal Provider read model | Renderer adapter | signal ID/version, kind (confirmed/preliminary/amended), direction, entry/SL/TP levels, status, expiry/invalidation markers, evidence link |
| `ChartOrderLayer` | Virtual Trading / Broker Demo read model | Renderer adapter | order/execution ID, venue, side, type, quantity, fill markers, costs, ambiguity flags, state label |
| `ChartReplayFrame` | Replay service | Chart + UI | as-of cutoff, series snapshot, overlays/signals/orders as known at cutoff, manifest hash, forward-outcome boundary |
| `ChartInteractionEvent` | Renderer adapter | Domain layer | crosshair time/price, drawing create/edit/delete (validated anchor/timeframe), zoom/pan, layer selection; no arbitrary code or raw provider payloads |

### 6.1.3 Proposed performance and reliability targets (for Phase 2 spike)

These are engineering targets, not measured results. They must be validated on reference devices before renderer selection.

| Scenario | Proposed target | Measurement |
|---|---|---|
| Pan/zoom with 20k visible bars + 200 overlays | ≥ 30 fps p95 on mid-tier reference device; ≥ 60 fps target on flagship | Frame timing / GPU profiling |
| Large history load | 30k–100k bars load/render without ANR; p95 first content ≤ 2 s for cached 5k bars | Macrobenchmark + memory |
| Four-pane tablet layout | 4 × 2k bars, pan/zoom in one pane; ≥ 30 fps p95 | Device benchmark |
| Memory | Incremental chart memory ≤ 350 MB for 100k bars + overlays; no OOM on low-end reference | Memory profiler |
| Interaction latency | Crosshair/drawing handle feedback ≤ 100 ms p95 | Frame timing |
| WebView (if chosen) | No remote scripts; CSP/bridge validation; offline asset load; similar frame targets | Security + performance tests |

Exact reference devices and thresholds must be confirmed in Phase 2 (D13-13).

## 6.2 Capability specification (36 approved checklist items)

> Every item from the brief's Institutional Quant Chart System checklist is listed below. Each item has: purpose, data requirements, UI representation, backend/local processing responsibility, dependencies, persistence requirements, failure behavior, and acceptance criteria. The same register is available as `registers/chart_capabilities.csv` and with full detail in `registers/chart_capabilities.md`.

### CHT-001 — Candlesticks / OHLC  
*Group: Market & Price*
- **Purpose:** Core price representation for analysis and trading decisions.
- **Data requirements:** Canonical OHLCV per instrument/feed/timeframe, open/close time, revision, known_at, feed ID.
- **UI representation:** Candles with wicks, timeframe/feed selector, OHLC crosshair readout, session breaks, no-repaint closed bars.
- **Backend/local processing responsibility:** Backend normalizes/aggregates; client renders canonical bars; derived timeframes server-authoritative.
- **Dependencies:** Market Data Engine; instrument master; session calendar.
- **Persistence requirements:** Candles append-only with revisions; view state/overlays local+sync.
- **Failure behavior:** Show last valid bars with STALE/PARTIAL badge; never interpolate missing candles as real.
- **Acceptance criteria:** Loaded candle equals canonical record within precision; closed bar never changes without revision marker; feed label visible.

### CHT-002 — Tick & Bid/Ask  
*Group: Market & Price*
- **Purpose:** Inspect granular quote/trade behavior and exact bid/ask for execution realism.
- **Data requirements:** Tick/trade/quote records with source time, ingestion time, bid/ask/last, volumes where available.
- **UI representation:** Tick chart or bid/ask line overlay; quote readout; UNAVAILABLE state when feed lacks granularity.
- **Backend/local processing responsibility:** Provider adapter validates sequence; backend stores raw + normalized; client downsamples for display only.
- **Dependencies:** Tick-capable feed; storage budget; feed entitlement.
- **Persistence requirements:** Raw ticks retained per licence; display cache rebuildable.
- **Failure behavior:** Mark tick layer unavailable; do not synthesize ticks from candle high/low.
- **Acceptance criteria:** Spot-check tick timestamps/prices against raw payload; no synthetic tick ever shown; missing coverage visible.

### CHT-003 — Multi-Asset Data  
*Group: Market & Price*
- **Purpose:** Use one workflow across FX, metals, indices, crypto, equities, futures, commodities.
- **Data requirements:** Instrument asset class, exchange/venue, currency, tick size, lot/contract size, trading calendar, status.
- **UI representation:** Asset-class badge, market-status chip, instrument search grouped by asset class, asset-specific precision.
- **Backend/local processing responsibility:** Instrument master + adapters map provider symbols; UI uses canonical instrument IDs.
- **Dependencies:** Instrument master; provider symbol maps; broker mappings.
- **Persistence requirements:** Instrument metadata versioned; mappings audited.
- **Failure behavior:** Unknown asset class/spec: disable trading-plan calculations and explain missing metadata.
- **Acceptance criteria:** Same instrument from two providers resolves to one canonical ID with explicit feed mapping.

### CHT-004 — Market Sessions & Calendar  
*Group: Market & Price*
- **Purpose:** Show when markets are open, closed, in overlap, or affected by holidays/DST.
- **Data requirements:** Session definitions in IANA timezones; holidays; early closes; asset-class calendars; user display timezone.
- **UI representation:** Session bands, open/closed status, next open/close countdown, holiday markers, timezone label.
- **Backend/local processing responsibility:** Calendar service computes UTC intervals; UI converts to display timezone.
- **Dependencies:** Exchange calendars; timezone database updates; instrument master.
- **Persistence requirements:** Calendar versions pinned to decisions/backtests; user timezone local.
- **Failure behavior:** Unknown calendar: show UNKNOWN and block session-dependent rules.
- **Acceptance criteria:** DST boundary and holiday fixtures render correct UTC intervals and status; stored UTC unchanged by display timezone.

### CHT-005 — Data Quality Overlay  
*Group: Market & Price*
- **Purpose:** Make stale, incomplete, revised, or degraded data impossible to miss.
- **Data requirements:** Quality score, freshness, gaps, duplicates, revisions, provider health, validation status.
- **UI representation:** Per-feed quality pill, gap hatching, revision ticks, stale watermark, detail sheet with reasons.
- **Backend/local processing responsibility:** Market Data Engine computes DQ events/scores; chart reads quality metadata.
- **Dependencies:** Data-quality engine; health monitor; provenance store.
- **Persistence requirements:** DQ events append-only; quality snapshots persisted for replay.
- **Failure behavior:** If quality unknown, display UNKNOWN in warning style and treat as non-PASS for risk.
- **Acceptance criteria:** Injected gap/stale/revision fixtures all produce visible overlay and correct reason; color-blind user can identify by icon/text.

### CHT-006 — Corporate Actions / Futures Rolls  
*Group: Market & Price*
- **Purpose:** Prevent false price jumps from splits/dividends/rolls in charts and backtests.
- **Data requirements:** Action type, effective time, ratio/amount, source; futures chain, expiry, roll rule, continuous-contract method.
- **UI representation:** Event markers, adjustment selector (raw/adjusted), roll markers, provenance note.
- **Backend/local processing responsibility:** Backend applies point-in-time adjustment; backtester uses declared method; client only displays.
- **Dependencies:** Licensed corporate-action data; futures chain metadata; versioned roll policy.
- **Persistence requirements:** Raw + adjusted series and adjustment events persisted immutably.
- **Failure behavior:** Missing action data: show raw prices with 'unadjusted/unknown actions' warning; do not fabricate adjustments.
- **Acceptance criteria:** Fixture split/dividend/roll produces correct adjusted series; toggling back to raw matches original; backtest records method.

### CHT-007 — Indicators & Custom Formulas  
*Group: Technical & Geometry*
- **Purpose:** Calculate and overlay standard/custom indicators for analysis and strategy evidence.
- **Data requirements:** Canonical candles; indicator definitions, parameters, versions; optional user formula AST/evaluated series.
- **UI representation:** Indicator manager, add/edit sheet, parameter form, separate panes, legend, warm-up gap, provenance/version tooltip.
- **Backend/local processing responsibility:** Approved formulas evaluated by deterministic engine (server authoritative; local preview optional); safe DSL no I/O.
- **Dependencies:** Formula language decision (D13-10); deterministic indicator library; numerical conformance tests.
- **Persistence requirements:** Indicator instances are versioned user objects; evaluated series cache keyed by data/version hash.
- **Failure behavior:** Invalid formula/insufficient warm-up shows field error or N/A; no partial misleading line.
- **Acceptance criteria:** Known-value indicator fixtures match reference within tolerance; saved drawing restores exact params; invalid formula cannot execute code.

### CHT-008 — Trendlines & Channels  
*Group: Technical & Geometry*
- **Purpose:** Annotate directional structure and projected zones.
- **Data requirements:** User anchors (time/price), styling, visibility, instrument/timeframe, version, optional sync ID.
- **UI representation:** Draw/edit handles, magnet-to-OHLC option, parallel channel, extend modes, lock/hide, snap feedback.
- **Backend/local processing responsibility:** Client editing; geometry validation; server sync conflict resolution.
- **Dependencies:** Drawing store; chart renderer; coordinate transform.
- **Persistence requirements:** Local first; synced with versions; anchors tied to instrument+feed-aware timestamp.
- **Failure behavior:** Sync conflict: keep both versions or deterministic merge, notify user; never lose local drawing silently.
- **Acceptance criteria:** Drawing survives restart/reopen on same instrument/timeframe; sync conflict produces auditable resolution.

### CHT-009 — Fibonacci Tools  
*Group: Technical & Geometry*
- **Purpose:** Measure retracement/extension levels from swing anchors.
- **Data requirements:** Two/more anchors; level definition set; visibility; styling.
- **UI representation:** Retracement/extension overlays, editable levels, price/time labels, drag handles, hide individual levels.
- **Backend/local processing responsibility:** Client geometry; deterministic level calculations; optional evidence link to swing detector.
- **Dependencies:** Chart renderer; drawing persistence; swing definitions.
- **Persistence requirements:** Versioned user drawing with anchor coordinates.
- **Failure behavior:** Invalid anchors/levels show validation message; no corrupt drawing saved.
- **Acceptance criteria:** Price labels match formula on fixture; reload restores anchors/levels exactly; works in landscape/portrait.

### CHT-010 — Support / Resistance  
*Group: Technical & Geometry*
- **Purpose:** Show key reaction zones with evidence and invalidation.
- **Data requirements:** Candidate levels from pivots/touches/volume; zone bounds; touch timestamps; strength; invalidation rule.
- **UI representation:** Horizontal zones with touch markers, source (engine/user), confidence/evidence count, invalidation style.
- **Backend/local processing responsibility:** Deterministic detector with versioned parameters; user drawings remain separate layer.
- **Dependencies:** Structure engine; swing detector; drawing store.
- **Persistence requirements:** Engine output versioned per analysis snapshot; user zones persisted separately.
- **Failure behavior:** Insufficient bars/data: show engine unavailable, not invented levels.
- **Acceptance criteria:** Detector output reproducible from snapshot; invalidated zone changes style at correct known_at; user can hide engine layer.

### CHT-011 — Pattern Recognition  
*Group: Technical & Geometry*
- **Purpose:** Overlay chart patterns with explicit definitions and completion status.
- **Data requirements:** Candles; registered pattern definition; detected anchors; completion/invalidation; confidence.
- **UI representation:** Pattern outline, label, stage (forming/confirmed/invalidated), evidence card, definition tooltip.
- **Backend/local processing responsibility:** Deterministic detector from versioned pattern library; optional vision model only as unverified supplementary note.
- **Dependencies:** Pattern definitions (D13-14..16); Structure Engine; backtesting.
- **Persistence requirements:** Detection snapshot linked to analysis/decision; no repainting of confirmed historical pattern.
- **Failure behavior:** Pattern definition missing/blocked: capability unavailable with reason; never guess.
- **Acceptance criteria:** Labeled fixture examples match registered definition; forming pattern can change only before confirmation; historical confirmed pattern immutable.

### CHT-012 — ICT / SMC  
*Group: Technical & Geometry*
- **Purpose:** Overlay configurable smart-money/structure concepts for analysis.
- **Data requirements:** Candles; rule preset (swing length, close/wick, displacement threshold, sweep lookback, FVG min/fill, OB zone/invalidation).
- **UI representation:** BOS/CHoCH labels, sweep markers, FVG boxes, OB zones, displacement highlight; preset/version badge.
- **Backend/local processing responsibility:** Deterministic detectors with versioned presets; each object references exact rule config and input bars.
- **Dependencies:** MIE-011; D13-14..16; pattern library; backtesting.
- **Persistence requirements:** Detections are immutable evidence records per analysis version; user drawings separate.
- **Failure behavior:** Unknown preset or blocked custom concept: label unavailable; no fabricated labels.
- **Acceptance criteria:** Definition fixture cases pass per preset; changing preset creates new analysis, never alters prior overlay; all objects carry rule version.

### CHT-013 — Liquidity & Order Flow  
*Group: Institutional Analytics*
- **Purpose:** Inspect liquidity and flow only where actual data supports it.
- **Data requirements:** Quotes/trades/volume, optional depth/order-book; if absent, capability unavailable (proxies must be labeled).
- **UI representation:** Flow panel, delta/volume bars, liquidity markers, depth/heatmap if licensed; 'proxy' or 'unavailable' badges.
- **Backend/local processing responsibility:** Backend computes with stated aggregation window; client renders; no synthetic depth.
- **Dependencies:** Tick/quote/depth feed; licensed redistribution; storage.
- **Persistence requirements:** Derived series keyed by raw data revision/model version.
- **Failure behavior:** Missing granular data: hide numeric flow and show data requirement notice.
- **Acceptance criteria:** Fixture with trades computes expected flow; fixture without trades shows UNAVAILABLE; no fabricated order book.

### CHT-014 — Market / Volume Profile  
*Group: Institutional Analytics*
- **Purpose:** Show price-time/volume distribution for visible/selected sessions.
- **Data requirements:** Candles/tick volume by price; session/visible-range boundaries; bin size rule.
- **UI representation:** Histogram at right edge, value area/POC lines, range selector, volume vs time toggle, definitions note.
- **Backend/local processing responsibility:** Backend or deterministic client calculation using declared bins and session boundaries.
- **Dependencies:** Volume data; session calendar; chart renderer.
- **Persistence requirements:** Profile snapshot tied to range/data hash; user settings persisted.
- **Failure behavior:** No volume data: show range histogram only if allowed and label it 'time profile'; otherwise unavailable.
- **Acceptance criteria:** Hand-checked fixture bins/POC/value area match declared formula; changing visible range recomputes from canonical data.

### CHT-015 — Auction Market Theory  
*Group: Institutional Analytics*
- **Purpose:** Support auction-style views of balance, imbalance, and value migration.
- **Data requirements:** Candles/volume/profile by session; registered AMT definition preset.
- **UI representation:** Value-area migration, balance/imbalance shading, initiative/response markers, rule preset badge.
- **Backend/local processing responsibility:** Deterministic definitions only (no official universal standard); versioned engine.
- **Dependencies:** Profile module; session calendar; definition registry.
- **Persistence requirements:** Analysis/overlay snapshot versioned.
- **Failure behavior:** Definition unavailable or insufficient volume: show UNAVAILABLE; do not label generic patterns as AMT facts.
- **Acceptance criteria:** Preset fixture cases reproduce expected zones; overlay labeled as FOT definition preset, not universal fact.

### CHT-016 — Volatility & Statistics  
*Group: Institutional Analytics*
- **Purpose:** Quantify volatility regime, distributions, and period statistics.
- **Data requirements:** Returns/ranges; ATR/realized vol inputs; sample window; DQ flags.
- **UI representation:** ATR bands, vol percentile, distribution histogram, stats table with sample window.
- **Backend/local processing responsibility:** Deterministic statistical engine on backend; client renders with versioned parameters.
- **Dependencies:** Candles; Quant engine; data-quality engine.
- **Persistence requirements:** Stat snapshots keyed by data window/version; user layout settings.
- **Failure behavior:** Insufficient sample/gaps: show N/A and minimum observation requirement.
- **Acceptance criteria:** Fixture matches reference statistics; window/sample count shown; stale input triggers flag.

### CHT-017 — Cross-Asset Analysis  
*Group: Institutional Analytics*
- **Purpose:** Compare related instruments, ratios, and rolling correlations.
- **Data requirements:** Aligned timestamps across instruments/feeds; session overlap; returns; FX conversion rates where needed.
- **UI representation:** Ratio spread overlay, rolling correlation panel, comparison table, explicit feed/timezone alignment note.
- **Backend/local processing responsibility:** Backend aligns on declared timestamps and returns; correlation computed only on overlapping valid bars.
- **Dependencies:** Multi-asset feeds; session calendars; clock alignment.
- **Persistence requirements:** Comparison configs/drawings versioned.
- **Failure behavior:** Misaligned/missing data: show coverage overlap and mark correlation UNKNOWN if below minimum n.
- **Acceptance criteria:** Known return fixture produces expected correlation; mismatch fixture reports overlap; UI states 'correlation, not causation'.

### CHT-018 — Market Microstructure  
*Group: Institutional Analytics*
- **Purpose:** Expose spread, tick timing, and order-book metrics when granular data exists.
- **Data requirements:** Bid/ask ticks, trades, optional depth; exchange timestamps; latency metadata.
- **UI representation:** Spread panel, tick-rate/quote-age metrics, depth ladder/heatmap if licensed, data-source badge.
- **Backend/local processing responsibility:** Backend normalizes/validates sequence; client renders with no interpolation beyond declared rules.
- **Dependencies:** Granular licensed feed; storage; licensed display.
- **Persistence requirements:** Raw tick/quote archive per licence; derived metrics versioned.
- **Failure behavior:** No granular feed: show capabilities matrix and UNAVAILABLE; never infer microstructure from 1-minute candles.
- **Acceptance criteria:** Fixture metrics match raw data; missing-depth state explicit; no unsupported metric rendered.

### CHT-019 — AI Chart Analysis  
*Group: AI & Quant Intelligence*
- **Purpose:** Offer optional natural-language interpretation of a captured chart image.
- **Data requirements:** Pixel-perfect chart snapshot with feed/timeframe/as-of metadata; structured context package; user request; model/vision capability.
- **UI representation:** 'AI visual note' card with model/version, timestamp, 'image-only, unverified' label, link to structured evidence, retry/unavailable states.
- **Backend/local processing responsibility:** Backend AI router selects vision model; output schema validated against supplied metadata; no chart modification.
- **Dependencies:** AI gateway; vision model; chart snapshot service; data provenance.
- **Persistence requirements:** Store image hash, prompt/model version, output, validation status; never used as sole evidence.
- **Failure behavior:** Vision unavailable/invalid output: show UNAVAILABLE; structured analysis unaffected; no invented levels.
- **Acceptance criteria:** Output cannot override structured truth; every numerical visual claim must be flagged unverified or matched to structured data; invalid schema rejected.

### CHT-020 — Scenario Comparison  
*Group: AI & Quant Intelligence*
- **Purpose:** Compare competing market hypotheses with transparent evidence and uncertainty.
- **Data requirements:** Hypothesis objects with evidence/contradictions/missing/invalidation/timeframes/strategies/confidence.
- **UI representation:** Side-by-side scenario columns/cards, confidence bars, evidence counts, invalidation levels, selected scenario highlight.
- **Backend/local processing responsibility:** Deterministic aggregation plus optional LLM explanation; evidence linked to detector runs.
- **Dependencies:** AI orchestrator; Market Intelligence; Decision Engine.
- **Persistence requirements:** Hypothesis set snapshotted per decision version.
- **Failure behavior:** Missing hypotheses/data: show incomplete matrix and block ENTER; never hide no-trade scenario.
- **Acceptance criteria:** All six scenario types present or marked not applicable; each evidence item links to source; no-trade always evaluated.

### CHT-021 — Evidence & Invalidation  
*Group: AI & Quant Intelligence*
- **Purpose:** Show why a signal exists and exactly what would invalidate it.
- **Data requirements:** Evidence records with source/feature value/timestamp/weight; contradiction records; invalidation rules; signal version.
- **UI representation:** Evidence markers on chart, side list of support/contradictions, invalidation price/time lines with rule text.
- **Backend/local processing responsibility:** Evidence assembled deterministically; selected LLM text is explanation-only and schema-validated.
- **Dependencies:** Decision snapshot; signal version; chart overlay layer.
- **Persistence requirements:** Immutable evidence snapshot linked by hash to decision/signal version.
- **Failure behavior:** Broken evidence link blocks publication in simulation test and marks record INCOMPLETE; never drop contradictions.
- **Acceptance criteria:** Every published signal has >=1 supporting item, contradiction field (even if none), and machine-readable invalidation; replay reconstructs same set.

### CHT-022 — Strategy Overlays  
*Group: AI & Quant Intelligence*
- **Purpose:** Visualize what a strategy recognizes without altering raw data or history.
- **Data requirements:** Strategy version/rule set, feature series, eligible zones/triggers, regime fit, parameter values.
- **UI representation:** Overlay layer with labels, zones, trigger/invalidation markers, legend showing strategy ID/version and active preset.
- **Backend/local processing responsibility:** Backend runs strategy/feature engine on snapshot; overlay objects stored with version hash.
- **Dependencies:** Strategy framework; feature store; Market Intelligence.
- **Persistence requirements:** Overlay tied to strategy version/analysis snapshot; user visibility saved locally.
- **Failure behavior:** Candidate/unregistered strategy cannot be overlaid on production signal; show disabled reason.
- **Acceptance criteria:** Overlay elements match strategy fixture; switching version creates separate overlay; raw candles unchanged.

### CHT-023 — Backtest Visualization  
*Group: AI & Quant Intelligence*
- **Purpose:** Inspect simulated trades, costs, and split boundaries in research.
- **Data requirements:** Backtest run ID, trades/fills, equity curve, drawdown, cost model, train/validation/test windows.
- **UI representation:** Equity/drawdown chart, trade markers on price chart, cost breakdown, split shading, replay controls.
- **Backend/local processing responsibility:** Quant service produces immutable run artifacts; client renders from manifest.
- **Dependencies:** Quant Research Engine; cost models; dataset manifests.
- **Persistence requirements:** Run config/manifest/results hashed; UI view state only.
- **Failure behavior:** Run invalid/look-ahead violation: results blocked from display as valid; show failure stage.
- **Acceptance criteria:** Trade markers reconcile to backtest ledger; split regions match manifest; costs shown and reproducible.

### CHT-024 — Decision Replay  
*Group: AI & Quant Intelligence*
- **Purpose:** Reconstruct exactly what FOT knew at decision time and separate later market outcome.
- **Data requirements:** Decision snapshot manifest, known-at data store, agent runs, strategy/risk/policy versions, signal/order events, forward outcome.
- **UI representation:** As-of clock/cutoff, replay timeline, chart at cutoff, evidence/agent inspector, separate 'what happened next' panel.
- **Backend/local processing responsibility:** Replay service loads as-of view; client never calls live APIs for replay; hash verification gate.
- **Dependencies:** Event store; provenance; AI trace; virtual trading ledger; access control.
- **Persistence requirements:** Immutable decision snapshot and outcome; replay session local.
- **Failure behavior:** Missing artifact/hash mismatch: block replay with integrity error; never substitute current data.
- **Acceptance criteria:** Replay hash matches original; zero future-data accesses in access log; outcome changes never alter snapshot.

### CHT-025 — Orders & Fills  
*Group: Execution & Risk*
- **Purpose:** Show virtual/demo orders and fills in chart and ledger context.
- **Data requirements:** Order intents, state transitions, executions, venue label, model/latency, linked signal/decision.
- **UI representation:** Order lines/arrows, partial-fill markers, status labels, venue badge, click-through detail.
- **Backend/local processing responsibility:** Virtual/broker demo engine events; client read model.
- **Dependencies:** VTE/Broker demo service; event store; chart contract.
- **Persistence requirements:** Append-only order/execution events.
- **Failure behavior:** Order event mismatch: show error badge and block modifications; link to audit.
- **Acceptance criteria:** Every chart fill matches ledger event; FOT_VIRTUAL and BROKER_DEMO visually and textually distinct.

### CHT-026 — Entry / SL / TP  
*Group: Execution & Risk*
- **Purpose:** Plan and visualize entry, stop, and target levels.
- **Data requirements:** Trade plan draft/version, entry type/price, SL, TP targets, size, expiry, invalidation.
- **UI representation:** Draggable draft lines/handles with numeric fields, R-multiple labels, confirmation state; published signals are read-only overlays.
- **Backend/local processing responsibility:** Client draft edits; deterministic validation/preview; server recomputes authoritative risk/size.
- **Dependencies:** Trade plan service; Risk Engine; Virtual engine; chart coordinates.
- **Persistence requirements:** Draft local+sync; confirmed TradePlan versioned; signal overlays immutable.
- **Failure behavior:** Invalid levels/distance show inline errors; server mismatch blocks order with explanation.
- **Acceptance criteria:** Plan values and chart handles match after restart; published signal cannot be dragged; order uses confirmed plan version hash.

### CHT-027 — Slippage & Costs  
*Group: Execution & Risk*
- **Purpose:** Make simulated costs explicit on the chart and in projections.
- **Data requirements:** Spread, commission schedule, slippage model, swap/financing, latency, tick size, contract specs.
- **UI representation:** Cost summary on plan ticket, per-fill cost markers, aggregate cost attribution panel.
- **Backend/local processing responsibility:** Deterministic cost calculator in Virtual/Quant engine; versioned schedule.
- **Dependencies:** Instrument master; cost presets; Virtual engine; Quant engine.
- **Persistence requirements:** Cost schedule version referenced in every fill/trade.
- **Failure behavior:** Missing cost metadata: block order unless user accepts a labeled default per policy; never assume zero cost silently.
- **Acceptance criteria:** Fixture trades reconcile expected spread/commission/slippage/swap; UI displays same totals as ledger.

### CHT-028 — Position Sizing  
*Group: Execution & Risk*
- **Purpose:** Calculate how much can be virtually traded within risk limits.
- **Data requirements:** Account equity/balance, risk %, stop distance, tick/lot/contract specs, FX conversion, costs, exposure.
- **UI representation:** Sizing calculator with all inputs, server-authoritative result, constraint explanation, risk-per-trade amount.
- **Backend/local processing responsibility:** Deterministic Risk Engine; Android may show an indicative preview labeled as such.
- **Dependencies:** Risk Engine; instrument master; account ledger.
- **Persistence requirements:** Sizing inputs/result/policy version stored with TradePlan/RiskAssessment.
- **Failure behavior:** Missing conversion/spec: result UNKNOWN and order blocked; no rounding that breaches risk silently.
- **Acceptance criteria:** Golden fixtures across JPY/XAU/indices/crypto match server; rounding never exceeds risk limit.

### CHT-029 — Portfolio Exposure  
*Group: Execution & Risk*
- **Purpose:** Show concentration and exposure across virtual positions.
- **Data requirements:** Open positions, contracts, notional, currency conversion, correlation matrix, limits.
- **UI representation:** Exposure bars/table by instrument/asset/direction/currency; correlated clusters; limit usage.
- **Backend/local processing responsibility:** Backend deterministic aggregation; client read model.
- **Dependencies:** Virtual ledger; instrument master; Risk Engine; FX rates.
- **Persistence requirements:** Exposure snapshots on risk events; live view derived.
- **Failure behavior:** Valuation/FX unavailable: show UNKNOWN exposures and block new risk-increasing orders.
- **Acceptance criteria:** Fixture portfolio matches hand calculation in base currency; stale FX flagged; clustered exposure uses declared window.

### CHT-030 — Risk Heatmap  
*Group: Execution & Risk*
- **Purpose:** Summarize risk across instruments/timeframes or portfolio.
- **Data requirements:** Risk assessments, limits, states PASS/WARNING/BLOCKED/UNKNOWN, staleness.
- **UI representation:** Accessible grid with text/icon state, numeric limit usage, detail sheet; table view toggle.
- **Backend/local processing responsibility:** Risk Engine output; UI aggregates only by declared rules.
- **Dependencies:** Risk Engine; account/portfolio data.
- **Persistence requirements:** Underlying assessments immutable; view settings local.
- **Failure behavior:** Missing assessment cells display UNKNOWN, never blank-green/PASS.
- **Acceptance criteria:** Every cell corresponds to a stored assessment; color-blind check passes via icon/text; UNKNOWN distinct.

### CHT-031 — Multi-Chart Layouts  
*Group: Workspace & Reliability*
- **Purpose:** Monitor several instruments/timeframes together on larger screens.
- **Data requirements:** Layout config (1/2/4 panes), pane instrument/timeframe/feed, sync group, overlay visibility.
- **UI representation:** Resizable grid on tablet/foldable; phone uses tabs/full-screen chart; sync crosshair/time-range toggles.
- **Backend/local processing responsibility:** Client composition; each pane uses same chart contract and independent data queries.
- **Dependencies:** Chart renderer; memory/performance budget; workspace state store.
- **Persistence requirements:** Layout saved per device and optionally synced.
- **Failure behavior:** Pane data/render failure is isolated with retry; layout remains editable; low-memory mode reduces panes.
- **Acceptance criteria:** 4-pane fixture stays within frame-time/memory targets (D11); pane failure does not blank others.

### CHT-032 — Drawing Persistence  
*Group: Workspace & Reliability*
- **Purpose:** Keep user analysis across sessions and devices.
- **Data requirements:** Drawing objects, instrument, timeframe/feed anchor, style, visibility, version, sync metadata.
- **UI representation:** Save automatically with sync status (local/synced/conflict), undo/redo, lock/hide, delete/restore.
- **Backend/local processing responsibility:** Local Room first; sync queue; server conflict detection via version vector.
- **Dependencies:** Local DB; sync service; auth/install identity.
- **Persistence requirements:** Versioned; soft delete + audit; conflict copies preserved.
- **Failure behavior:** Offline saves local; sync retry; on conflict keep both and notify; no silent loss.
- **Acceptance criteria:** Create/edit/delete online/offline/restart/sync conflict fixtures lose zero drawings; history shows versions.

### CHT-033 — Replay & Historical Archive  
*Group: Workspace & Reliability*
- **Purpose:** Browse historical signals/trades and replay past sessions.
- **Data requirements:** Historical canonical data revisions, signals, orders, decisions, drawings-at-time, archive index.
- **UI representation:** Date/time picker, as-of bar, archive browser, replay controls, original signal markers.
- **Backend/local processing responsibility:** Replay queries as-of store; live APIs disabled; archive index by instrument/time.
- **Dependencies:** Event store; data revisions; backup.
- **Persistence requirements:** Decision snapshots immutable; session bookmarks local.
- **Failure behavior:** Missing archive/revision: show gap and disable replay beyond it.
- **Acceptance criteria:** Replay at historical time matches recorded snapshot; original signal remains at original chart position.

### CHT-034 — Offline Mode & Sync  
*Group: Workspace & Reliability*
- **Purpose:** Keep stored research usable without network while preventing unsafe actions.
- **Data requirements:** Local caches (candles, drawings, cached signals/positions), sync queue, cache as-of metadata, network state.
- **UI representation:** Offline banner, as-of timestamps, stale badges, disabled/labeled cloud/broker actions, sync pending/failed status.
- **Backend/local processing responsibility:** Repository layer with cache-first reads; outbox for queued mutations; server revalidation.
- **Dependencies:** Room/DataStore; WorkManager; sync service.
- **Persistence requirements:** Cache rebuildable; outbox durable; never cache secrets in plaintext.
- **Failure behavior:** Storage full/corrupt cache: evict rebuildable caches, preserve outbox, report status; no fake fresh data.
- **Acceptance criteria:** Offline matrix AT-22 passes; no queued order bypasses revalidation; sync converges after reconnect.

### CHT-035 — Export / Backup  
*Group: Workspace & Reliability*
- **Purpose:** Let users retain and move their workspace data safely and lawfully.
- **Data requirements:** Charts snapshots/tables, drawings, watchlists, trade/signal reports, settings; encrypted backup bundle.
- **UI representation:** Export sheet (format/scope), licence warning, progress, share/save, restore wizard.
- **Backend/local processing responsibility:** Local export for cache/user data; backend export for server records; encryption for backups.
- **Dependencies:** File provider; backup service; encryption keys; provider licence flags.
- **Persistence requirements:** Export files outside DB; backup manifests versioned; audit export events.
- **Failure behavior:** Cancelled/failed export leaves no partial file; restore validates manifest/hash before applying.
- **Acceptance criteria:** Exported table matches view data; encrypted backup restore passes AT-24; licence-restricted feed blocks raw export.

### CHT-036 — Audit & Version History  
*Group: Workspace & Reliability*
- **Purpose:** Make changes to charts and analyses inspectable and reversible where appropriate.
- **Data requirements:** Audit events for drawings/indicators/overlays/signals/settings with actor/source/time/before-after/diff.
- **UI representation:** History drawer per object, version compare, restore-as-new action when allowed, immutable badges.
- **Backend/local processing responsibility:** Append-only audit log; client read model; restore creates new version, never rewrites.
- **Dependencies:** Audit store; event IDs; permissions.
- **Persistence requirements:** Append-only hash-chained audit; configurable retention per D13-18.
- **Failure behavior:** Audit append failure blocks the associated critical mutation where policy requires; surfaces incident.
- **Acceptance criteria:** Every critical mutation generates an audit event; history diff reconstructs prior state; restore preserves chain.


## 6.3 Persistence, export, and failure contracts

### 6.3.1 Persistence classes

| Object | Local persistence | Backend persistence | Versioning / immutability | Backup |
|---|---|---|---|---|
| User drawings/annotations (trendlines, Fibonacci, text, zones) | Room, immediate write + outbox | When sync enabled, versioned record | Versioned; soft delete; conflict copies retained | Included in user backup if licence allows |
| Chart layouts/pane state/watchlists | DataStore/Room | Optional sync per device | Versioned; device-preferred layout allowed | Included in user export; not critical audit data |
| Indicator/overlay settings | Room/DataStore | Optional sync | Versioned; referenced by analysis version | Included |
| Engine objects (structure, FVG, OB, patterns, S/R) | Not authoritative; cache only | Derived from analysis snapshot; version-pinned | Immutable per analysis version | Rebuildable from snapshot; retained with decision |
| Signals/orders/fills on chart | Read-model cache | Authoritative event/source records | Strictly versioned/immutable | Audit/backup per D09/D13-18 |
| Replay snapshots | Optional cached manifest | Authoritative as-of snapshot + artifacts | Immutable, hash-verified | Included in backup with hash checks |
| Raw data/revisions | Cached subset | Canonical store per licence | Append-only revision chain | Per provider licence/retention |

### 6.3.2 Failure behavior summary

| Failure | Chart behavior | Actions blocked | Recovery |
|---|---|---|---|
| Feed stale/disconnected | Last valid bars + STALE watermark + feed badge; no current price label | ENTER/orders for that feed | Reconnect/backfill; UI returns to GOOD only after validation |
| Missing bars/gaps | Gap hatching/marker; quality event link; no interpolated bars | Risk/decision using incomplete data | Backfill/revision; snapshot resealed |
| Tick/volume/depth unavailable | Capability shows UNAVAILABLE with data requirement; proxy label if allowed | Flow-dependent methods/strategies | Enable licensed feed or keep unavailable |
| Renderer error/WebView crash | Isolated pane shows error + Retry; other panes stay | Drawing edits in failed pane | Reload pane; fallback table view / alternate renderer |
| Offline | Cached series + as-of time + offline banner; live overlays hidden/disabled | Live refresh, cloud AI, broker actions | Sync/revalidate when online |
| Sync conflict on drawing | Keep local and remote versions; show conflict state | Silent overwrite | User chooses/merge creates new version; audit |
| Overlay validation failure | Reject bad overlay; show error badge; chart remains usable | That overlay/signal layer display only | Backend fix/reissue new version |
| Export licence restriction | Export option disabled with reason | Export of restricted raw feed | Use licensed export or aggregated view if permitted |

### 6.3.3 Export and licence handling

- Raw provider data export is gated by the feed's licence flags; the chart layer knows `export_policy` per feed.
- Chart snapshot images for AI visual analysis include feed/timeframe/as-of metadata and are sent only through the backend AI gateway with data-policy approval.
- User drawings/reports can be exported as CSV/JSON/PNG/PDF from rendered views; no provider key or secret is included.
- Encrypted backups exclude Keystore-bound credential material and secrets (D10).

## 6.4 Visual grammar and interaction model

### 6.4.1 Layer ordering (bottom → top)

1. Background / session bands / grid
2. Price series (candles/line/OHLC)
3. Engine zones and structure objects (S/R, supply/demand, FVG, OB, liquidity, profiles)
4. Indicators in separate panes / overlaid lines
5. User drawings/annotations
6. Strategy overlays (versioned, toggled)
7. Signals (published versions) and evidence/invalidation markers
8. Virtual orders/fills and position levels (clearly labeled venue)
9. Crosshair, selection handles, measurement tools
10. Data-quality badges, alerts, and overlays from system

Users can toggle engine, AI, strategy, user, signal, and order layers independently. Layer visibility does not delete the underlying records.

### 6.4.2 Bullish / bearish / risk grammar

- **Bullish:** mint/teal family with upward chevron/arrow in labels; candle body filled or outlined according to user accessibility setting.
- **Bearish:** coral/red family with downward chevron/arrow; distinct pattern (for example hollow candles) so direction is not carried by hue alone.
- **Neutral/range:** slate/steel with range icon.
- **Risk states:** PASS = green check + text; WARNING = amber triangle + text; BLOCKED = red octagon + text; UNKNOWN = purple question mark + text. Never color-only; never display UNKNOWN as green.
- **Data quality:** GOOD = check + "Fresh"; DEGRADED = amber wave; STALE = clock/alert + age; INCOMPLETE = gap icon; UNAVAILABLE = crossed cloud; UNKNOWN = question mark.
- **Venue:** `FOT VIRTUAL` chip (mint outline), `BROKER DEMO` chip (amber), `BROKER READ-ONLY` chip (steel). These labels appear on tickets, chart order layers, positions, and history.

### 6.4.3 Interaction behavior

| Action | Phone | Tablet / foldable | Keyboard / accessibility |
|---|---|---|---|
| Pan/zoom | One-finger drag; pinch; double-tap reset | Drag/pinch; mouse wheel/trackpad; optional crosshair lock | Buttons for zoom/reset; keyboard time navigation |
| Crosshair | Press-and-hold with optional haptic; readout bar | Hover/click; arrow keys | Focusable readout; announces OHLC/time/feed |
| Drawing | Long-press toolbar/tool picker; drag handles; magnifier; Undo/Redo | Hover handles; stylus optional; precise numeric edit | Numeric anchor inputs; keyboard move/resize |
| Add indicator | Bottom sheet with search and parameter form | Side sheet/inspector | Accessible list + form |
| Signal/order detail | Tap marker → bottom sheet/full screen | Tap → side panel | Focus order + close button |
| Replay | Scrubber + play/pause; reduced motion default | Scrubber + timeline + pane inspector | Step buttons with timestamps; no motion required |
| Multi-chart | Tabs/full-screen single chart | Resizable 1/2/4 panes + sync toggle | Pane selector buttons |

### 6.4.4 Accessibility

- Every chart exposes a **Data table** alternative (time, open, high, low, close, volume, quality flag, overlays summary) and a **Text summary** of visible overlays/signals.
- Contrast follows D07; status uses text + shape + color.
- Touch targets ≥ 48dp. Drawing handles have enlarged invisible hit areas.
- Dynamic type up to 200% reflows legends/tooltips; no critical value clipped.
- Reduced-motion setting disables animated replay/zoom transitions.
- TalkBack order: chart title/feed/timeframe → summary → table alternative → toolbar/actions → layers.

## 6.5 Acceptance criteria summary

| Area | Acceptance criteria | Traces to |
|---|---|---|
| Truth/provenance | Feed label, quality state, and provenance are present on every chart; no silent mixing; closed bars do not change without a revision marker | AT-01, MDE-012/013, CHT-005 |
| All 36 capabilities | Each capability implements its item-level acceptance criteria in §6.2 and is covered by at least one automated or scripted UI/contract test | CHT-001..036 |
| Historical integrity | Signals remain at original chart location after restart/strategy update; recompute creates separate linked object | AT-04, AT-25, SIG-006/007 |
| Replay | Replay uses as-of snapshot only; forward outcome is separate; hash verified | AT-20, AT-21, CHT-024 |
| Orders/fills | Every chart order/fill matches ledger event and carries venue label; ambiguous intrabar flag visible | AT-11..15, CHT-025/027 |
| Offline | Stored charts/drawings usable; live/cloud/broker marked unavailable; queued order revalidated | AT-22, CHT-032/034 |
| Renderer performance | Spike targets in §6.1.3 met or renderer rejected; no ANR; pane failure isolated | CHT-031, CHT-039, T-PERF |
| Accessibility | Table alternative, text summary, non-color cues, 48dp targets, TalkBack traversal, dynamic type | UXS-011, T-UI |
| Security | Renderer adapter cannot access secrets; WebView (if used) has no remote scripts/file:// and strict bridge schema | D10, T-SEC |
