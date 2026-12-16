# Phase 2.1 — Architecture and ADRs

## 1. Module architecture

```
:app (Compose NavHost, start = terminal)
  └── :feature:workspace (terminal/ UI + preserved WorkspaceScreen/ChartScreen)
        ├── :core:charts        (chart engine, drawings, order flow, templates)
        ├── :core:indicators    (55 causal indicators)
        ├── :core:strategy      (DSL, lifecycle, catalog, backtest, walk-forward, SMC, builder)
        ├── :core:marketdata    (synthetic + not-configured providers, pipeline, service)
        └── :core:intelligence  (17 role contracts, deterministic engine, validators)
```

New modules are pure Kotlin/JVM libraries with no Android imports. `:core:indicators` is reused by `:core:strategy` (rule evaluation/backtests), `:core:intelligence` (analysis), template validation and the UI. `:core:marketdata` depends on `:core:model`/`:core:fixtures`/`:core:common` for instruments and clocks. `:core:intelligence` consumes candles, indicators, SMC evidence and market data snapshots.

### Data flow (synthetic end-to-end)

1. `MarketDataService` asks `SyntheticMarketDataProvider` for deterministic candles; `MarketDataPipeline` normalizes/validates them into a `SeriesSnapshot` with `FeedIdentity` badge, connection state, freshness, quote and quality issues.
2. `TerminalController` caches candles per pane/timeframe via `candlesFor(paneIndex, pane)`, runs `IndicatorRegistry` transforms, `ChartEngine` transforms (Heikin-Ashi, line, area, bars, baseline), drawing editor state, `SmcDetector` evidence, `OrderFlowEngine` session profile/capabilities and `DeterministicEngine` analysis.
3. `ChartPaneView` renders the resulting `ChartPlot`/series/overlays/drawings/AI/SMC/strategy/risk annotations on a Compose `Canvas`; `TerminalPanels` renders the text/summary surfaces with explicit `SYNTHETIC DEMO` and `NOT CONFIGURED` labels.
4. `ChartTemplateRepository` stores templates in `chart_templates.json`; `TerminalSessionStore` stores the chart session (state, layers, workspace, visual) in `terminal_session.json`; both under `filesDir/fot` when persistence is enabled.

### State ownership

- `TerminalController` is the single state holder for Focus and Workspace modes (same data, different layout). It exposes `ChartState` (panes, layout, mode, links, shared drawings, crosshair, replay, table mode, selected strategy/template), `LayerSettings`, `WorkspaceLayoutSettings`, `ChartVisualSettings`.
- Focus/Workspace switching preserves symbol/timeframe/indicators/drawings/analysis. Multi-pane layouts support linking symbol, timeframe and crosshair.
- Replay sets a synthetic `replayIndex`, truncating visible candles for the chart and marking replay mode in the header; analysis and tables stay deterministic for the replay point.

## 2. Architecture decision records

### ADR-P21-01 — Pure-Kotlin engines behind the UI
**Decision:** Keep indicators, strategy, market data, intelligence, chart engine, drawings, order flow and template logic in headless Kotlin modules; UI calls them through `TerminalController`.
**Why:** deterministic JVM unit tests, single source of truth, no duplication between Focus/Workspace, renderer-neutral (D13-05 stays undecided).
**Trade-off:** the UI must bridge state explicitly; some presentation formats live in the feature module.

### ADR-P21-02 — Chart rendering on Compose Canvas
**Decision:** Render charts with existing Compose `Canvas` primitives; no new third-party charting dependency. The P2 spike app remains untouched.
**Why:** no new dependency/licence decision, full control of overlays/drawings/AI/SMC layers, consistent with P2 baseline. D13-05 remains owner-decided later.
**Trade-off:** Canvas primitives are simpler than a full charting library (no built-in advanced interactions or GPU-accelerated huge datasets); on-device performance NOT TESTED.

### ADR-P21-03 — One shared terminal controller, two modes
**Decision:** `TerminalController` owns one `ChartState`; `ChartMode.FOCUS` and `ChartMode.WORKSPACE` are presentation modes over the same state.
**Why:** user requirement that switching modes keeps the chart/analysis; avoids duplicated state or modules.

### ADR-P21-04 — Synthetic-only market data with hard LIVE gating
**Decision:** `SyntheticMarketDataProvider` is the only active provider; `NotConfiguredLiveProvider` returns `LIVE_DATA_NOT_CONFIGURED`. `FeedIdentity.badgeFor()` returns `LIVE` only for `LIVE_LICENSED && !isSynthetic && FRESH && CONNECTED`; the synthetic provider's connection state stays unconfigured/never CONNECTED.
**Why:** no misleading LIVE labels; D13-03/D13-04 undecided; no real data entitlements.
**Trade-off:** live feed integration is deliberately absent; switching to a live feed is rejected unless a configured provider is passed.

### ADR-P21-05 — Deterministic local AI analysis instead of model calls
**Decision:** `DeterministicEngine` computes regime, scenarios, evidence, invalidation, levels, risk veto and annotations using local rules over synthetic data/indicators/SMC. 17 role contracts declare inputs/schemas/failure behaviour; no external AI provider is called.
**Why:** reproducible tests, no API keys/secrets in the repo/APK, no real AI decisioning; D13-06/D13-07 undecided.
**Trade-off:** analysis quality is illustrative/research-only, not a market prediction; role steps that need external data report NOT_CONFIGURED/SKIPPED.

### ADR-P21-06 — Strategy DSL + lifecycle guard, demo promotion blocked
**Decision:** Rules are typed (`RuleExpr`/`Operand`/`RuleOperator`), evaluated by a pure evaluator with explicit missing-data results. Strategies have lifecycle states and a guard requiring owner approval and risk validation before promotion; promotion is blocked in demo; catalog/custom strategies are marked synthetic research only.
**Why:** no accidental “production-ready” strategy claims, no live execution path.

### ADR-P21-07 — Backtest realism constraints
**Decision:** Backtests and walk-forward run only on deterministic synthetic candles, fill at next-bar open, check stops before targets inside a bar, and apply explicit spread/slippage/commission costs. Reports carry status and synthetic-research warnings.
**Why:** avoids optimistic same-bar fills and hidden costs; makes limitations explicit.

### ADR-P21-08 — Templates as validated, versioned, user-safe documents
**Decision:** `ChartTemplate` captures chart, indicators, layers, workspace and visual settings with schema v1. `ChartTemplateRepository` validates every save/import, migrates older schema versions, rejects unknown fields on import, protects built-in ids, disallows deleting built-ins, allows editing built-ins, and keeps user templates when restoring defaults.
**Why:** user templates must never be lost by upgrades; malformed imports must not corrupt state.

### ADR-P21-09 — App opens chart-first; no login; P2 screens preserved
**Decision:** NavHost starts at `terminal`. Workspace tab/rail opens it in Workspace mode. Old `workspace`/`chart` routes still render the preserved P2 canonical screens and remain reachable from the More catalogue; new routes `chart-templates`, `strategy-builder`.
**Why:** P2.1 chart-first requirement while preserving all 25 canonical P2 screens and navigation contracts.

### ADR-P21-10 — Session persistence with optional extensions
**Decision:** `TerminalSession` keeps backward-compatible `state` and optional `layers`/`workspace`/`visual` fields; `TerminalSessionStore` falls back safely on corrupt files.
**Why:** existing P2 session files remain readable; new UI state persists across restarts.

### ADR-P21-11 — Explicit unavailable states everywhere
**Decision:** Order flow distinguishes OHLCV approximation vs NOT AVAILABLE (tick/order book/L2/delta) vs NOT CONFIGURED (licensed provider); Market Events, Live Feed, Broker, AI provider and backend surfaces show NOT CONFIGURED. No fake news/economic events or order flow are generated.
**Why:** every feature needs an honest failure/unavailable behaviour.

### ADR-P21-12 — Verification by Robolectric + guard scripts
**Decision:** JVM unit tests for all engines, Robolectric Compose tests for UI/controller/navigation, Roborazzi native-graphics screenshots, plus static guard scripts in `tools/phase21/`. CI runs all of it on the feature branch.
**Why:** no emulator/device available; guards enforce scope constraints automatically. Device tests remain NOT TESTED.
