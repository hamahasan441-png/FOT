# Appendix — Institutional Chart Capability Register (36 items)

## CHT-001 — Candlesticks / OHLC (Market & Price)

- **Purpose:** Core price representation for analysis and trading decisions.
- **Data requirements:** Canonical OHLCV per instrument/feed/timeframe, open/close time, revision, known_at, feed ID.
- **UI representation:** Candles with wicks, timeframe/feed selector, OHLC crosshair readout, session breaks, no-repaint closed bars.
- **Processing responsibility:** Backend normalizes/aggregates; client renders canonical bars; derived timeframes server-authoritative.
- **Dependencies:** Market Data Engine; instrument master; session calendar.
- **Persistence requirements:** Candles append-only with revisions; view state/overlays local+sync.
- **Failure behavior:** Show last valid bars with STALE/PARTIAL badge; never interpolate missing candles as real.
- **Acceptance criteria:** Loaded candle equals canonical record within precision; closed bar never changes without revision marker; feed label visible.

## CHT-002 — Tick & Bid/Ask (Market & Price)

- **Purpose:** Inspect granular quote/trade behavior and exact bid/ask for execution realism.
- **Data requirements:** Tick/trade/quote records with source time, ingestion time, bid/ask/last, volumes where available.
- **UI representation:** Tick chart or bid/ask line overlay; quote readout; UNAVAILABLE state when feed lacks granularity.
- **Processing responsibility:** Provider adapter validates sequence; backend stores raw + normalized; client downsamples for display only.
- **Dependencies:** Tick-capable feed; storage budget; feed entitlement.
- **Persistence requirements:** Raw ticks retained per licence; display cache rebuildable.
- **Failure behavior:** Mark tick layer unavailable; do not synthesize ticks from candle high/low.
- **Acceptance criteria:** Spot-check tick timestamps/prices against raw payload; no synthetic tick ever shown; missing coverage visible.

## CHT-003 — Multi-Asset Data (Market & Price)

- **Purpose:** Use one workflow across FX, metals, indices, crypto, equities, futures, commodities.
- **Data requirements:** Instrument asset class, exchange/venue, currency, tick size, lot/contract size, trading calendar, status.
- **UI representation:** Asset-class badge, market-status chip, instrument search grouped by asset class, asset-specific precision.
- **Processing responsibility:** Instrument master + adapters map provider symbols; UI uses canonical instrument IDs.
- **Dependencies:** Instrument master; provider symbol maps; broker mappings.
- **Persistence requirements:** Instrument metadata versioned; mappings audited.
- **Failure behavior:** Unknown asset class/spec: disable trading-plan calculations and explain missing metadata.
- **Acceptance criteria:** Same instrument from two providers resolves to one canonical ID with explicit feed mapping.

## CHT-004 — Market Sessions & Calendar (Market & Price)

- **Purpose:** Show when markets are open, closed, in overlap, or affected by holidays/DST.
- **Data requirements:** Session definitions in IANA timezones; holidays; early closes; asset-class calendars; user display timezone.
- **UI representation:** Session bands, open/closed status, next open/close countdown, holiday markers, timezone label.
- **Processing responsibility:** Calendar service computes UTC intervals; UI converts to display timezone.
- **Dependencies:** Exchange calendars; timezone database updates; instrument master.
- **Persistence requirements:** Calendar versions pinned to decisions/backtests; user timezone local.
- **Failure behavior:** Unknown calendar: show UNKNOWN and block session-dependent rules.
- **Acceptance criteria:** DST boundary and holiday fixtures render correct UTC intervals and status; stored UTC unchanged by display timezone.

## CHT-005 — Data Quality Overlay (Market & Price)

- **Purpose:** Make stale, incomplete, revised, or degraded data impossible to miss.
- **Data requirements:** Quality score, freshness, gaps, duplicates, revisions, provider health, validation status.
- **UI representation:** Per-feed quality pill, gap hatching, revision ticks, stale watermark, detail sheet with reasons.
- **Processing responsibility:** Market Data Engine computes DQ events/scores; chart reads quality metadata.
- **Dependencies:** Data-quality engine; health monitor; provenance store.
- **Persistence requirements:** DQ events append-only; quality snapshots persisted for replay.
- **Failure behavior:** If quality unknown, display UNKNOWN in warning style and treat as non-PASS for risk.
- **Acceptance criteria:** Injected gap/stale/revision fixtures all produce visible overlay and correct reason; color-blind user can identify by icon/text.

## CHT-006 — Corporate Actions / Futures Rolls (Market & Price)

- **Purpose:** Prevent false price jumps from splits/dividends/rolls in charts and backtests.
- **Data requirements:** Action type, effective time, ratio/amount, source; futures chain, expiry, roll rule, continuous-contract method.
- **UI representation:** Event markers, adjustment selector (raw/adjusted), roll markers, provenance note.
- **Processing responsibility:** Backend applies point-in-time adjustment; backtester uses declared method; client only displays.
- **Dependencies:** Licensed corporate-action data; futures chain metadata; versioned roll policy.
- **Persistence requirements:** Raw + adjusted series and adjustment events persisted immutably.
- **Failure behavior:** Missing action data: show raw prices with 'unadjusted/unknown actions' warning; do not fabricate adjustments.
- **Acceptance criteria:** Fixture split/dividend/roll produces correct adjusted series; toggling back to raw matches original; backtest records method.

## CHT-007 — Indicators & Custom Formulas (Technical & Geometry)

- **Purpose:** Calculate and overlay standard/custom indicators for analysis and strategy evidence.
- **Data requirements:** Canonical candles; indicator definitions, parameters, versions; optional user formula AST/evaluated series.
- **UI representation:** Indicator manager, add/edit sheet, parameter form, separate panes, legend, warm-up gap, provenance/version tooltip.
- **Processing responsibility:** Approved formulas evaluated by deterministic engine (server authoritative; local preview optional); safe DSL no I/O.
- **Dependencies:** Formula language decision (D13-10); deterministic indicator library; numerical conformance tests.
- **Persistence requirements:** Indicator instances are versioned user objects; evaluated series cache keyed by data/version hash.
- **Failure behavior:** Invalid formula/insufficient warm-up shows field error or N/A; no partial misleading line.
- **Acceptance criteria:** Known-value indicator fixtures match reference within tolerance; saved drawing restores exact params; invalid formula cannot execute code.

## CHT-008 — Trendlines & Channels (Technical & Geometry)

- **Purpose:** Annotate directional structure and projected zones.
- **Data requirements:** User anchors (time/price), styling, visibility, instrument/timeframe, version, optional sync ID.
- **UI representation:** Draw/edit handles, magnet-to-OHLC option, parallel channel, extend modes, lock/hide, snap feedback.
- **Processing responsibility:** Client editing; geometry validation; server sync conflict resolution.
- **Dependencies:** Drawing store; chart renderer; coordinate transform.
- **Persistence requirements:** Local first; synced with versions; anchors tied to instrument+feed-aware timestamp.
- **Failure behavior:** Sync conflict: keep both versions or deterministic merge, notify user; never lose local drawing silently.
- **Acceptance criteria:** Drawing survives restart/reopen on same instrument/timeframe; sync conflict produces auditable resolution.

## CHT-009 — Fibonacci Tools (Technical & Geometry)

- **Purpose:** Measure retracement/extension levels from swing anchors.
- **Data requirements:** Two/more anchors; level definition set; visibility; styling.
- **UI representation:** Retracement/extension overlays, editable levels, price/time labels, drag handles, hide individual levels.
- **Processing responsibility:** Client geometry; deterministic level calculations; optional evidence link to swing detector.
- **Dependencies:** Chart renderer; drawing persistence; swing definitions.
- **Persistence requirements:** Versioned user drawing with anchor coordinates.
- **Failure behavior:** Invalid anchors/levels show validation message; no corrupt drawing saved.
- **Acceptance criteria:** Price labels match formula on fixture; reload restores anchors/levels exactly; works in landscape/portrait.

## CHT-010 — Support / Resistance (Technical & Geometry)

- **Purpose:** Show key reaction zones with evidence and invalidation.
- **Data requirements:** Candidate levels from pivots/touches/volume; zone bounds; touch timestamps; strength; invalidation rule.
- **UI representation:** Horizontal zones with touch markers, source (engine/user), confidence/evidence count, invalidation style.
- **Processing responsibility:** Deterministic detector with versioned parameters; user drawings remain separate layer.
- **Dependencies:** Structure engine; swing detector; drawing store.
- **Persistence requirements:** Engine output versioned per analysis snapshot; user zones persisted separately.
- **Failure behavior:** Insufficient bars/data: show engine unavailable, not invented levels.
- **Acceptance criteria:** Detector output reproducible from snapshot; invalidated zone changes style at correct known_at; user can hide engine layer.

## CHT-011 — Pattern Recognition (Technical & Geometry)

- **Purpose:** Overlay chart patterns with explicit definitions and completion status.
- **Data requirements:** Candles; registered pattern definition; detected anchors; completion/invalidation; confidence.
- **UI representation:** Pattern outline, label, stage (forming/confirmed/invalidated), evidence card, definition tooltip.
- **Processing responsibility:** Deterministic detector from versioned pattern library; optional vision model only as unverified supplementary note.
- **Dependencies:** Pattern definitions (D13-14..16); Structure Engine; backtesting.
- **Persistence requirements:** Detection snapshot linked to analysis/decision; no repainting of confirmed historical pattern.
- **Failure behavior:** Pattern definition missing/blocked: capability unavailable with reason; never guess.
- **Acceptance criteria:** Labeled fixture examples match registered definition; forming pattern can change only before confirmation; historical confirmed pattern immutable.

## CHT-012 — ICT / SMC (Technical & Geometry)

- **Purpose:** Overlay configurable smart-money/structure concepts for analysis.
- **Data requirements:** Candles; rule preset (swing length, close/wick, displacement threshold, sweep lookback, FVG min/fill, OB zone/invalidation).
- **UI representation:** BOS/CHoCH labels, sweep markers, FVG boxes, OB zones, displacement highlight; preset/version badge.
- **Processing responsibility:** Deterministic detectors with versioned presets; each object references exact rule config and input bars.
- **Dependencies:** MIE-011; D13-14..16; pattern library; backtesting.
- **Persistence requirements:** Detections are immutable evidence records per analysis version; user drawings separate.
- **Failure behavior:** Unknown preset or blocked custom concept: label unavailable; no fabricated labels.
- **Acceptance criteria:** Definition fixture cases pass per preset; changing preset creates new analysis, never alters prior overlay; all objects carry rule version.

## CHT-013 — Liquidity & Order Flow (Institutional Analytics)

- **Purpose:** Inspect liquidity and flow only where actual data supports it.
- **Data requirements:** Quotes/trades/volume, optional depth/order-book; if absent, capability unavailable (proxies must be labeled).
- **UI representation:** Flow panel, delta/volume bars, liquidity markers, depth/heatmap if licensed; 'proxy' or 'unavailable' badges.
- **Processing responsibility:** Backend computes with stated aggregation window; client renders; no synthetic depth.
- **Dependencies:** Tick/quote/depth feed; licensed redistribution; storage.
- **Persistence requirements:** Derived series keyed by raw data revision/model version.
- **Failure behavior:** Missing granular data: hide numeric flow and show data requirement notice.
- **Acceptance criteria:** Fixture with trades computes expected flow; fixture without trades shows UNAVAILABLE; no fabricated order book.

## CHT-014 — Market / Volume Profile (Institutional Analytics)

- **Purpose:** Show price-time/volume distribution for visible/selected sessions.
- **Data requirements:** Candles/tick volume by price; session/visible-range boundaries; bin size rule.
- **UI representation:** Histogram at right edge, value area/POC lines, range selector, volume vs time toggle, definitions note.
- **Processing responsibility:** Backend or deterministic client calculation using declared bins and session boundaries.
- **Dependencies:** Volume data; session calendar; chart renderer.
- **Persistence requirements:** Profile snapshot tied to range/data hash; user settings persisted.
- **Failure behavior:** No volume data: show range histogram only if allowed and label it 'time profile'; otherwise unavailable.
- **Acceptance criteria:** Hand-checked fixture bins/POC/value area match declared formula; changing visible range recomputes from canonical data.

## CHT-015 — Auction Market Theory (Institutional Analytics)

- **Purpose:** Support auction-style views of balance, imbalance, and value migration.
- **Data requirements:** Candles/volume/profile by session; registered AMT definition preset.
- **UI representation:** Value-area migration, balance/imbalance shading, initiative/response markers, rule preset badge.
- **Processing responsibility:** Deterministic definitions only (no official universal standard); versioned engine.
- **Dependencies:** Profile module; session calendar; definition registry.
- **Persistence requirements:** Analysis/overlay snapshot versioned.
- **Failure behavior:** Definition unavailable or insufficient volume: show UNAVAILABLE; do not label generic patterns as AMT facts.
- **Acceptance criteria:** Preset fixture cases reproduce expected zones; overlay labeled as FOT definition preset, not universal fact.

## CHT-016 — Volatility & Statistics (Institutional Analytics)

- **Purpose:** Quantify volatility regime, distributions, and period statistics.
- **Data requirements:** Returns/ranges; ATR/realized vol inputs; sample window; DQ flags.
- **UI representation:** ATR bands, vol percentile, distribution histogram, stats table with sample window.
- **Processing responsibility:** Deterministic statistical engine on backend; client renders with versioned parameters.
- **Dependencies:** Candles; Quant engine; data-quality engine.
- **Persistence requirements:** Stat snapshots keyed by data window/version; user layout settings.
- **Failure behavior:** Insufficient sample/gaps: show N/A and minimum observation requirement.
- **Acceptance criteria:** Fixture matches reference statistics; window/sample count shown; stale input triggers flag.

## CHT-017 — Cross-Asset Analysis (Institutional Analytics)

- **Purpose:** Compare related instruments, ratios, and rolling correlations.
- **Data requirements:** Aligned timestamps across instruments/feeds; session overlap; returns; FX conversion rates where needed.
- **UI representation:** Ratio spread overlay, rolling correlation panel, comparison table, explicit feed/timezone alignment note.
- **Processing responsibility:** Backend aligns on declared timestamps and returns; correlation computed only on overlapping valid bars.
- **Dependencies:** Multi-asset feeds; session calendars; clock alignment.
- **Persistence requirements:** Comparison configs/drawings versioned.
- **Failure behavior:** Misaligned/missing data: show coverage overlap and mark correlation UNKNOWN if below minimum n.
- **Acceptance criteria:** Known return fixture produces expected correlation; mismatch fixture reports overlap; UI states 'correlation, not causation'.

## CHT-018 — Market Microstructure (Institutional Analytics)

- **Purpose:** Expose spread, tick timing, and order-book metrics when granular data exists.
- **Data requirements:** Bid/ask ticks, trades, optional depth; exchange timestamps; latency metadata.
- **UI representation:** Spread panel, tick-rate/quote-age metrics, depth ladder/heatmap if licensed, data-source badge.
- **Processing responsibility:** Backend normalizes/validates sequence; client renders with no interpolation beyond declared rules.
- **Dependencies:** Granular licensed feed; storage; licensed display.
- **Persistence requirements:** Raw tick/quote archive per licence; derived metrics versioned.
- **Failure behavior:** No granular feed: show capabilities matrix and UNAVAILABLE; never infer microstructure from 1-minute candles.
- **Acceptance criteria:** Fixture metrics match raw data; missing-depth state explicit; no unsupported metric rendered.

## CHT-019 — AI Chart Analysis (AI & Quant Intelligence)

- **Purpose:** Offer optional natural-language interpretation of a captured chart image.
- **Data requirements:** Pixel-perfect chart snapshot with feed/timeframe/as-of metadata; structured context package; user request; model/vision capability.
- **UI representation:** 'AI visual note' card with model/version, timestamp, 'image-only, unverified' label, link to structured evidence, retry/unavailable states.
- **Processing responsibility:** Backend AI router selects vision model; output schema validated against supplied metadata; no chart modification.
- **Dependencies:** AI gateway; vision model; chart snapshot service; data provenance.
- **Persistence requirements:** Store image hash, prompt/model version, output, validation status; never used as sole evidence.
- **Failure behavior:** Vision unavailable/invalid output: show UNAVAILABLE; structured analysis unaffected; no invented levels.
- **Acceptance criteria:** Output cannot override structured truth; every numerical visual claim must be flagged unverified or matched to structured data; invalid schema rejected.

## CHT-020 — Scenario Comparison (AI & Quant Intelligence)

- **Purpose:** Compare competing market hypotheses with transparent evidence and uncertainty.
- **Data requirements:** Hypothesis objects with evidence/contradictions/missing/invalidation/timeframes/strategies/confidence.
- **UI representation:** Side-by-side scenario columns/cards, confidence bars, evidence counts, invalidation levels, selected scenario highlight.
- **Processing responsibility:** Deterministic aggregation plus optional LLM explanation; evidence linked to detector runs.
- **Dependencies:** AI orchestrator; Market Intelligence; Decision Engine.
- **Persistence requirements:** Hypothesis set snapshotted per decision version.
- **Failure behavior:** Missing hypotheses/data: show incomplete matrix and block ENTER; never hide no-trade scenario.
- **Acceptance criteria:** All six scenario types present or marked not applicable; each evidence item links to source; no-trade always evaluated.

## CHT-021 — Evidence & Invalidation (AI & Quant Intelligence)

- **Purpose:** Show why a signal exists and exactly what would invalidate it.
- **Data requirements:** Evidence records with source/feature value/timestamp/weight; contradiction records; invalidation rules; signal version.
- **UI representation:** Evidence markers on chart, side list of support/contradictions, invalidation price/time lines with rule text.
- **Processing responsibility:** Evidence assembled deterministically; selected LLM text is explanation-only and schema-validated.
- **Dependencies:** Decision snapshot; signal version; chart overlay layer.
- **Persistence requirements:** Immutable evidence snapshot linked by hash to decision/signal version.
- **Failure behavior:** Broken evidence link blocks publication in simulation test and marks record INCOMPLETE; never drop contradictions.
- **Acceptance criteria:** Every published signal has >=1 supporting item, contradiction field (even if none), and machine-readable invalidation; replay reconstructs same set.

## CHT-022 — Strategy Overlays (AI & Quant Intelligence)

- **Purpose:** Visualize what a strategy recognizes without altering raw data or history.
- **Data requirements:** Strategy version/rule set, feature series, eligible zones/triggers, regime fit, parameter values.
- **UI representation:** Overlay layer with labels, zones, trigger/invalidation markers, legend showing strategy ID/version and active preset.
- **Processing responsibility:** Backend runs strategy/feature engine on snapshot; overlay objects stored with version hash.
- **Dependencies:** Strategy framework; feature store; Market Intelligence.
- **Persistence requirements:** Overlay tied to strategy version/analysis snapshot; user visibility saved locally.
- **Failure behavior:** Candidate/unregistered strategy cannot be overlaid on production signal; show disabled reason.
- **Acceptance criteria:** Overlay elements match strategy fixture; switching version creates separate overlay; raw candles unchanged.

## CHT-023 — Backtest Visualization (AI & Quant Intelligence)

- **Purpose:** Inspect simulated trades, costs, and split boundaries in research.
- **Data requirements:** Backtest run ID, trades/fills, equity curve, drawdown, cost model, train/validation/test windows.
- **UI representation:** Equity/drawdown chart, trade markers on price chart, cost breakdown, split shading, replay controls.
- **Processing responsibility:** Quant service produces immutable run artifacts; client renders from manifest.
- **Dependencies:** Quant Research Engine; cost models; dataset manifests.
- **Persistence requirements:** Run config/manifest/results hashed; UI view state only.
- **Failure behavior:** Run invalid/look-ahead violation: results blocked from display as valid; show failure stage.
- **Acceptance criteria:** Trade markers reconcile to backtest ledger; split regions match manifest; costs shown and reproducible.

## CHT-024 — Decision Replay (AI & Quant Intelligence)

- **Purpose:** Reconstruct exactly what FOT knew at decision time and separate later market outcome.
- **Data requirements:** Decision snapshot manifest, known-at data store, agent runs, strategy/risk/policy versions, signal/order events, forward outcome.
- **UI representation:** As-of clock/cutoff, replay timeline, chart at cutoff, evidence/agent inspector, separate 'what happened next' panel.
- **Processing responsibility:** Replay service loads as-of view; client never calls live APIs for replay; hash verification gate.
- **Dependencies:** Event store; provenance; AI trace; virtual trading ledger; access control.
- **Persistence requirements:** Immutable decision snapshot and outcome; replay session local.
- **Failure behavior:** Missing artifact/hash mismatch: block replay with integrity error; never substitute current data.
- **Acceptance criteria:** Replay hash matches original; zero future-data accesses in access log; outcome changes never alter snapshot.

## CHT-025 — Orders & Fills (Execution & Risk)

- **Purpose:** Show virtual/demo orders and fills in chart and ledger context.
- **Data requirements:** Order intents, state transitions, executions, venue label, model/latency, linked signal/decision.
- **UI representation:** Order lines/arrows, partial-fill markers, status labels, venue badge, click-through detail.
- **Processing responsibility:** Virtual/broker demo engine events; client read model.
- **Dependencies:** VTE/Broker demo service; event store; chart contract.
- **Persistence requirements:** Append-only order/execution events.
- **Failure behavior:** Order event mismatch: show error badge and block modifications; link to audit.
- **Acceptance criteria:** Every chart fill matches ledger event; FOT_VIRTUAL and BROKER_DEMO visually and textually distinct.

## CHT-026 — Entry / SL / TP (Execution & Risk)

- **Purpose:** Plan and visualize entry, stop, and target levels.
- **Data requirements:** Trade plan draft/version, entry type/price, SL, TP targets, size, expiry, invalidation.
- **UI representation:** Draggable draft lines/handles with numeric fields, R-multiple labels, confirmation state; published signals are read-only overlays.
- **Processing responsibility:** Client draft edits; deterministic validation/preview; server recomputes authoritative risk/size.
- **Dependencies:** Trade plan service; Risk Engine; Virtual engine; chart coordinates.
- **Persistence requirements:** Draft local+sync; confirmed TradePlan versioned; signal overlays immutable.
- **Failure behavior:** Invalid levels/distance show inline errors; server mismatch blocks order with explanation.
- **Acceptance criteria:** Plan values and chart handles match after restart; published signal cannot be dragged; order uses confirmed plan version hash.

## CHT-027 — Slippage & Costs (Execution & Risk)

- **Purpose:** Make simulated costs explicit on the chart and in projections.
- **Data requirements:** Spread, commission schedule, slippage model, swap/financing, latency, tick size, contract specs.
- **UI representation:** Cost summary on plan ticket, per-fill cost markers, aggregate cost attribution panel.
- **Processing responsibility:** Deterministic cost calculator in Virtual/Quant engine; versioned schedule.
- **Dependencies:** Instrument master; cost presets; Virtual engine; Quant engine.
- **Persistence requirements:** Cost schedule version referenced in every fill/trade.
- **Failure behavior:** Missing cost metadata: block order unless user accepts a labeled default per policy; never assume zero cost silently.
- **Acceptance criteria:** Fixture trades reconcile expected spread/commission/slippage/swap; UI displays same totals as ledger.

## CHT-028 — Position Sizing (Execution & Risk)

- **Purpose:** Calculate how much can be virtually traded within risk limits.
- **Data requirements:** Account equity/balance, risk %, stop distance, tick/lot/contract specs, FX conversion, costs, exposure.
- **UI representation:** Sizing calculator with all inputs, server-authoritative result, constraint explanation, risk-per-trade amount.
- **Processing responsibility:** Deterministic Risk Engine; Android may show an indicative preview labeled as such.
- **Dependencies:** Risk Engine; instrument master; account ledger.
- **Persistence requirements:** Sizing inputs/result/policy version stored with TradePlan/RiskAssessment.
- **Failure behavior:** Missing conversion/spec: result UNKNOWN and order blocked; no rounding that breaches risk silently.
- **Acceptance criteria:** Golden fixtures across JPY/XAU/indices/crypto match server; rounding never exceeds risk limit.

## CHT-029 — Portfolio Exposure (Execution & Risk)

- **Purpose:** Show concentration and exposure across virtual positions.
- **Data requirements:** Open positions, contracts, notional, currency conversion, correlation matrix, limits.
- **UI representation:** Exposure bars/table by instrument/asset/direction/currency; correlated clusters; limit usage.
- **Processing responsibility:** Backend deterministic aggregation; client read model.
- **Dependencies:** Virtual ledger; instrument master; Risk Engine; FX rates.
- **Persistence requirements:** Exposure snapshots on risk events; live view derived.
- **Failure behavior:** Valuation/FX unavailable: show UNKNOWN exposures and block new risk-increasing orders.
- **Acceptance criteria:** Fixture portfolio matches hand calculation in base currency; stale FX flagged; clustered exposure uses declared window.

## CHT-030 — Risk Heatmap (Execution & Risk)

- **Purpose:** Summarize risk across instruments/timeframes or portfolio.
- **Data requirements:** Risk assessments, limits, states PASS/WARNING/BLOCKED/UNKNOWN, staleness.
- **UI representation:** Accessible grid with text/icon state, numeric limit usage, detail sheet; table view toggle.
- **Processing responsibility:** Risk Engine output; UI aggregates only by declared rules.
- **Dependencies:** Risk Engine; account/portfolio data.
- **Persistence requirements:** Underlying assessments immutable; view settings local.
- **Failure behavior:** Missing assessment cells display UNKNOWN, never blank-green/PASS.
- **Acceptance criteria:** Every cell corresponds to a stored assessment; color-blind check passes via icon/text; UNKNOWN distinct.

## CHT-031 — Multi-Chart Layouts (Workspace & Reliability)

- **Purpose:** Monitor several instruments/timeframes together on larger screens.
- **Data requirements:** Layout config (1/2/4 panes), pane instrument/timeframe/feed, sync group, overlay visibility.
- **UI representation:** Resizable grid on tablet/foldable; phone uses tabs/full-screen chart; sync crosshair/time-range toggles.
- **Processing responsibility:** Client composition; each pane uses same chart contract and independent data queries.
- **Dependencies:** Chart renderer; memory/performance budget; workspace state store.
- **Persistence requirements:** Layout saved per device and optionally synced.
- **Failure behavior:** Pane data/render failure is isolated with retry; layout remains editable; low-memory mode reduces panes.
- **Acceptance criteria:** 4-pane fixture stays within frame-time/memory targets (D11); pane failure does not blank others.

## CHT-032 — Drawing Persistence (Workspace & Reliability)

- **Purpose:** Keep user analysis across sessions and devices.
- **Data requirements:** Drawing objects, instrument, timeframe/feed anchor, style, visibility, version, sync metadata.
- **UI representation:** Save automatically with sync status (local/synced/conflict), undo/redo, lock/hide, delete/restore.
- **Processing responsibility:** Local Room first; sync queue; server conflict detection via version vector.
- **Dependencies:** Local DB; sync service; auth/install identity.
- **Persistence requirements:** Versioned; soft delete + audit; conflict copies preserved.
- **Failure behavior:** Offline saves local; sync retry; on conflict keep both and notify; no silent loss.
- **Acceptance criteria:** Create/edit/delete online/offline/restart/sync conflict fixtures lose zero drawings; history shows versions.

## CHT-033 — Replay & Historical Archive (Workspace & Reliability)

- **Purpose:** Browse historical signals/trades and replay past sessions.
- **Data requirements:** Historical canonical data revisions, signals, orders, decisions, drawings-at-time, archive index.
- **UI representation:** Date/time picker, as-of bar, archive browser, replay controls, original signal markers.
- **Processing responsibility:** Replay queries as-of store; live APIs disabled; archive index by instrument/time.
- **Dependencies:** Event store; data revisions; backup.
- **Persistence requirements:** Decision snapshots immutable; session bookmarks local.
- **Failure behavior:** Missing archive/revision: show gap and disable replay beyond it.
- **Acceptance criteria:** Replay at historical time matches recorded snapshot; original signal remains at original chart position.

## CHT-034 — Offline Mode & Sync (Workspace & Reliability)

- **Purpose:** Keep stored research usable without network while preventing unsafe actions.
- **Data requirements:** Local caches (candles, drawings, cached signals/positions), sync queue, cache as-of metadata, network state.
- **UI representation:** Offline banner, as-of timestamps, stale badges, disabled/labeled cloud/broker actions, sync pending/failed status.
- **Processing responsibility:** Repository layer with cache-first reads; outbox for queued mutations; server revalidation.
- **Dependencies:** Room/DataStore; WorkManager; sync service.
- **Persistence requirements:** Cache rebuildable; outbox durable; never cache secrets in plaintext.
- **Failure behavior:** Storage full/corrupt cache: evict rebuildable caches, preserve outbox, report status; no fake fresh data.
- **Acceptance criteria:** Offline matrix AT-22 passes; no queued order bypasses revalidation; sync converges after reconnect.

## CHT-035 — Export / Backup (Workspace & Reliability)

- **Purpose:** Let users retain and move their workspace data safely and lawfully.
- **Data requirements:** Charts snapshots/tables, drawings, watchlists, trade/signal reports, settings; encrypted backup bundle.
- **UI representation:** Export sheet (format/scope), licence warning, progress, share/save, restore wizard.
- **Processing responsibility:** Local export for cache/user data; backend export for server records; encryption for backups.
- **Dependencies:** File provider; backup service; encryption keys; provider licence flags.
- **Persistence requirements:** Export files outside DB; backup manifests versioned; audit export events.
- **Failure behavior:** Cancelled/failed export leaves no partial file; restore validates manifest/hash before applying.
- **Acceptance criteria:** Exported table matches view data; encrypted backup restore passes AT-24; licence-restricted feed blocks raw export.

## CHT-036 — Audit & Version History (Workspace & Reliability)

- **Purpose:** Make changes to charts and analyses inspectable and reversible where appropriate.
- **Data requirements:** Audit events for drawings/indicators/overlays/signals/settings with actor/source/time/before-after/diff.
- **UI representation:** History drawer per object, version compare, restore-as-new action when allowed, immutable badges.
- **Processing responsibility:** Append-only audit log; client read model; restore creates new version, never rewrites.
- **Dependencies:** Audit store; event IDs; permissions.
- **Persistence requirements:** Append-only hash-chained audit; configurable retention per D13-18.
- **Failure behavior:** Audit append failure blocks the associated critical mutation where policy requires; surfaces incident.
- **Acceptance criteria:** Every critical mutation generates an audit event; history diff reconstructs prior state; restore preserves chain.
