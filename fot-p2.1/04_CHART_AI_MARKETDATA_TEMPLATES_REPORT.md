# Phase 2.1 — Chart Engine, AI Intelligence, Market Data, Templates, Drawings and Order Flow

## 1. Chart engine (`:core:charts/engine`)

- **Modes:** `ChartMode.FOCUS` (chart-first, maximum chart area, optional bottom panel chips) and `ChartMode.WORKSPACE` (dockable left/center/right panels plus bottom panel; compact width uses tabs + one panel, wide width uses three columns + bottom panel).
- **Chart types:** candles, hollow candles, Heikin-Ashi, line, area, bars, baseline; `ChartType` labels shown in the toolbar/focus panel.
- **Price scales:** linear, logarithmic, percentage (UI selector in terminal/focus panel; computed from pane state).
- **Layouts:** SINGLE, TWO_VERTICAL, TWO_HORIZONTAL, THREE, FOUR panes; each `ChartPaneState` has its own instrument, timeframe, chart type, indicators, price scale and viewport. Links: symbol, timeframe, crosshair; shared drawings toggle.
- **Panes and transforms:** `ChartEngine` transforms raw candles per chart type and maps indicator outputs to overlay or separate panes. Volume and volume profile layers render when enabled.
- **Inspection:** `ChartInspection` gives crosshair bar index/time/OHLC/volume/indicator readouts; `TerminalController` updates crosshair on tap; inspector panel is shown under the chart.
- **Viewports:** `ChartViewport` supports pan/zoom, zoom in/out/reset, visible bar count; replay mode truncates series and shows a replay banner with step-back control.
- **Saved layouts:** `SavedChartLayout`/multi-chart collection models serialisable in state.
- **Table alternative:** every chart can switch to an accessible data table showing the visible bars with time/OHLCV and indicator columns; table mode is labelled and test-tagged (`terminal_table_row_*`).
- **Bid/ask:** `BidAsk` carries `sourceLabel` and `isLive=false` for synthetic spreads; the header shows spread or `n/a — feed has no bid/ask`.

Tests: `ChartEngineTest` (modes, layouts, transforms, indicators, viewports, inspection, saved layouts, table rows) and terminal UI tests.

## 2. Drawings (`:core:charts/drawing`)

- **15 tools:** horizontal line, vertical line, trendline, extended line, ray, parallel channel, rectangle, price zone, Fibonacci retracement, Fibonacci extension, Fibonacci fan, text annotation, long position, short position, measurement.
- **Model:** `DrawingTool` metadata (required anchors, category, shortcut hint), `DrawingAnchor(timeMs, price)`, `DrawingStyle`, `DrawingObject` with deterministic id, group key (shared across panes or per-pane), locked/hidden flags, label and colour token.
- **Editor:** `DrawingEditor` supports add, select, move (bar/price steps), anchor nudge, lock, hide, duplicate, delete, label set, colour cycle, undo/redo stacks; locked objects reject move/delete; hidden objects stay in state but are not rendered.
- **Canvas rendering:** `ChartPaneView` draws all 15 tool geometries, selection handles, labels, and applies hidden/locked state; drawing layer toggle in the layers panel.
- **Drawing toolbar:** tool picker (15 tools), selected-object info, lock/hide/duplicate/delete, undo/redo, label input, colour cycle, nudge controls, clear selection; accessible test tags.
- **Persistence:** drawings are stored per pane group in `TerminalSession` and restored across restarts (`TerminalControllerTest` verifies anchors, lock/hide, undo/redo, duplicate/delete, persistence and independent per-pane groups).

Tests: `ChartDrawingsTest`, `TerminalControllerTest`, `TerminalUiTest.drawingToolbar...`, screenshot `p21_drawing_tools_phone`.

## 3. Order flow (`:core:charts/orderflow`)

- **Capability catalog** with explicit availability:
  - `AVAILABLE_OHLCV_APPROXIMATION`: session volume profile, volume-at-price approximation from OHLCV (synthetic demo).
  - `NOT_AVAILABLE`: tick delta, order-book imbalance, L2 depth, cumulative delta, absorption, aggressive buy/sell split — required tick/order-book data absent.
  - `NOT_CONFIGURED`: licensed order-flow / footprint / depth provider.
- **Snapshot:** `OrderFlowSnapshot` carries symbol/timeframe label, capabilities, session volume profile (POC, value area high/low, high/low volume nodes, bins) and explicit missing-data notes. No fake footprint or aggressor data is generated.
- **UI:** Order Flow panel lists every capability with availability badge and explanation; renders the session volume profile (text bins + POC/VA) with `SYNTHETIC` labelling; volume profile overlay layer on the chart.
- **Data source/state/failure:** synthetic OHLCV; state cached per pane in controller; unavailable capabilities are shown, never fabricated.

Tests: `OrderFlowTest`, `TerminalUiTest.focusPanels...` (asserts `NOT AVAILABLE` present), `TerminalControllerTest`.

## 4. AI intelligence (`:core:intelligence`)

- **17 role contracts:** Chief Intelligence Orchestrator, Market Perception, Market Regime Analyst, Market Structure Analyst, ICT/SMC Analyst, Pattern Intelligence, Trend/Momentum Analyst, Volatility Analyst, Volume/Flow Analyst, Macro Context Analyst, Cross-Asset Analyst, Strategy Researcher, Quant Statistician, Risk Intelligence, Adversarial Critic, Learning Intelligence, Final Decision Engine. Each `RoleSpec` declares inputs, output schema fields, responsibility and failure behaviour. `RoleRunStatus` distinguishes `RAN_RULES` (deterministic local rules, no AI model), `SKIPPED_NO_DATA`, `NOT_CONFIGURED`, `FAILED`.
- **Deterministic engine:** builds `MarketAnalysis` from synthetic candles/indicators/SMC/strategy context: regime classification, primary/alternative/sideways scenario set with calibrated probabilities + confidence sets, evidence refs (support/contradict/missing/invalidation), invalidation conditions, levels (entry/stop/target/invalidation/support/resistance/liquidity), chart annotations (scenario regions, entry zones, stop/target, key levels, liquidity targets, pattern/evidence markers), risk veto decision, provenance (data source, model/mode, synthetic flag, timestamps), warnings (incl. “not financial advice; not live-actionable”).
- **Adversarial critic + risk intelligence:** counter-evidence and risk veto can block a directional scenario; final decision engine surfaces NO_TRADE/SIDEWAYS explicitly.
- **Validators:** `AiOutputValidator` and structured-response schema validator enforce required fields, probability/confidence ranges, provenance, enum values and reject live-actionable/broker instructions. `DeterministicEngineTest`, `AiRolesTest`, `AiOutputValidatorTest`, `StructuredResponseSchemaValidatorTest` cover roles, schema, determinism, gating and vetoes.
- **UI:** AI Intelligence panel shows final decision, win probability, confidence, scenarios, evidence, invalidation, key levels, risk veto, provenance, role status (`local deterministic rules · no AI model`, external providers NOT CONFIGURED) and layer toggles for 9 AI overlay layers (all off by default). AI layers render on the canvas when toggled. `p21_focus_ai_panel_phone` screenshot covers the panel.

**External AI providers: NOT CONFIGURED** (D13-06/D13-07 UNDECIDED). No network/model calls exist.

## 5. Market data (`:core:marketdata`)

- **Providers:** `MarketDataProvider` contract; `SyntheticMarketDataProvider` (deterministic synthetic candles/quotes, `DataSourceKind.SYNTHETIC_DEMO`, `isSynthetic=true`, never CONNECTED/LIVE); `NotConfiguredLiveProvider` (returns failures with `LIVE_DATA_NOT_CONFIGURED`, identity `NOT_CONFIGURED`); `MarketDataProviderRegistry`.
- **Feed identity and labels:** `FeedIdentity.badgeFor(freshness, connection)` returns `SYNTHETIC DEMO FEED`, `NOT CONFIGURED`, `DELAYED FEED`, `LICENSED FEED` or `LIVE` only when licensed non-synthetic + fresh + CONNECTED. The header renders this badge via `terminal_feed_badge`; `SYNTHETIC DEMO FEED` is shown in the terminal. The app uses only the synthetic provider, so LIVE never appears.
- **Connection manager:** states NOT_CONFIGURED/DISCONNECTED/CONNECTING/CONNECTED/STALE/ERROR; `checkStale(nowMs)` moves stale feeds; `liveLabelAllowed()` requires live-capable identity + CONNECTED; backoff policy; `liveLabelAllowed` cannot be true for synthetic/unconfigured.
- **Normalization & quality:** `MarketDataNormalizer` validates OHLC relationships, positive prices/volume, ordering/dedupe, timestamp/timeframe alignment; returns accepted/rejected with codes. Quality layer reports missing bars, gaps, duplicates/out-of-order, stale/delayed data, `LIVE_DATA_NOT_CONFIGURED`, `NOT_CONNECTED_FOR_LIVE`, and a `DataFreshness` label with synthetic-specific description.
- **Pipeline & service:** `MarketDataPipeline` fetches and normalizes, handles explicit feed switching (rejects unconfigured feeds, same-feed no-op), and emits `PipelineUpdate`. `MarketDataService.loadDemoSeries/loadSeries/refresh/switchFeed/latestQuote` returns `SeriesSnapshot` with candles, quote, feed badge, connection state, freshness, volume semantics, quality issues, provenance and `asOfLabel`; synthetic data is labelled as synthetic fixture.
- **Storage:** `TimeSeriesRepository` + `FileCandleStore` persist candles as JSON per key.
- **State/failure in UI:** Watchlist uses synthetic fixture quotes; header shows feed badge, connection (`not_configured` for live / synthetic state), freshness, spread, session; Market Events panel shows NOT CONFIGURED; no live data path exists.
- **Live providers/brokers/order flow providers: NOT CONFIGURED** (D13-03/D13-04 UNDECIDED).

Tests: `MarketDataFoundationTest` (27 tests per suite report), `TerminalControllerTest`, `TerminalUiTest`, `scan_phase21.py` live-label gating.

## 6. Templates (`:core:charts/template`)

- **Model:** `ChartTemplate` captures schema version (v1), chart config (symbol, timeframe, chart type, layout, multi-chart timeframes, price scale, visible history bars, link flags, time scale), indicator configs, layer settings (24 layer ids: visibility + order), workspace layout (mode, left/right/bottom panel, collapsed flags, widths, placement, panel order), visual settings (background/bull/bear/wick/border colour tokens, grid/crosshair styles, text scale, grid/axes/price line/session shading toggles).
- **5 built-in editable examples:** Clean Price Action, ICT Pro, Quant Flow, AI Intelligence, Multi-Timeframe Analysis. Built-ins cannot be deleted (`BUILTIN_PROTECTED`), can be edited, and are reset by restore-defaults; user templates are kept.
- **Repository (`ChartTemplateRepository`):** validate (ids, names, tokens, ranges, indicator params, layer order, workspace values), save/update/duplicate/rename/delete (requires `confirmed=true`)/setDefault/restoreDefaults/exportTemplate/importTemplate; import rejects unknown fields and invalid payloads, migrates older schema versions (`migrate`), persists to `chart_templates.json` with safe fallback on corrupt files and records `lastLoadWarning`. Default template id defaults to `builtin.clean_price_action`.
- **Session:** `TerminalSession` (state + optional layers/workspace/visual) persisted by `TerminalSessionStore`; `TerminalController` applies templates live (chart, indicators, layers, workspace, visual) and saves session on changes.
- **UI (`ChartTemplatesScreen`):** list with active/default/built-in badges, apply, edit (full editor incl. chart, visual, indicators add/remove/toggle, 24 layers, workspace panels/widths), create from current chart, duplicate, rename, delete with confirmation row, set default, export JSON, import JSON with validation messages, restore default examples, back to terminal. Tests cover each flow; screenshots `p21_templates_phone`/`p21_templates_tablet`.

Tests: `ChartTemplatesTest` (repository CRUD, validation, migration, import/export, persistence), `TerminalControllerTest`, `TerminalUiTest.templateScreen...`, screenshots.

## 7. Terminal panels and interactions

| Panel | Data source | Key behaviour / states |
|---|---|---|
| WATCHLIST | Synthetic fixtures | Tap row loads instrument into active pane; live feed NOT CONFIGURED note |
| INDICATORS | 55-indicator registry | Add/remove, visibility, pane mode, params step (clamped), line width, colour token; empty state |
| STRATEGIES | Strategy catalog + controller custom strategies | Strategy selection/cards, run backtest, walk-forward summary, open builder, promotion guard |
| SMC | `SmcDetector` over synthetic candles | Evidence cards with kind, zone, status, confirmation; unconfirmed explicit |
| AI_INTELLIGENCE | `DeterministicEngine` | Final decision, probability, confidence, scenarios, evidence, levels, veto, provenance, layers |
| ORDER_FLOW | `OrderFlowEngine` | Capability matrix with AVAILABLE/NOT AVAILABLE/NOT CONFIGURED + session volume profile |
| TRADE_PLANNING | Latest deterministic analysis levels | Chart-linked levels; virtual/paper review only; execution disabled |
| VIRTUAL_POSITIONS | None in demo | Explicit empty state; order placement disabled; live trading out of scope |
| RISK_MONITOR | Analysis veto + controller risk state | Risk status and limits; no broker/live data |
| MARKET_EVENTS | None | NOT CONFIGURED; no fake events generated |

Header/toolbar/layers/drawing toolbar/replay/table/inspector/strategy-builder/templates are covered by `TerminalUiTest` and `TerminalControllerTest`; see `06_TRACEABILITY_MATRIX.md`.
