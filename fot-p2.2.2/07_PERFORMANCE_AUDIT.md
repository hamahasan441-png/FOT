# FOT P2.2.2 — Performance and Resource Audit

Base revision: `2f1f26eef188b9e62f0ac0dc35135ba260f22419`.
Method: static code inspection only. No Gradle command, benchmark or device run was performed by this auditor.

## 1. Measurement status

| Category | Status | Reason |
|---|---|---|
| On-device FPS, jank, latency | NOT TESTED | No emulator or physical device. `/tmp/tools/android-sdk/system-images` is absent; no `adb` device is attached. |
| On-device memory, PSS, leaks | NOT TESTED | Same blocker. |
| On-device UI responsiveness | NOT TESTED | Same blocker. |
| Robolectric screenshot rendering | VERIFIED only as JVM screenshot tests | Robolectric screenshots are not device frames, FPS or memory measurements. |
| JVM engine processing latency | NOT TESTED in this audit | Main agent runs tests and records wall time in `02_CI_TEST_EVIDENCE.md`. |
| Database / JSON persistence latency | NOT TESTED | Requires instrumentation or device I/O measurement. |

No numeric FPS, latency or memory target is claimed as passed.

## 2. Findings

### PERF-01 — Research and template actions run synchronously on the main thread (Medium)

- Exact files and lines: `feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantOsScreen.kt:52-61` (`runAction` sets `busy` and calls `action()` directly in the button handler; comment at lines 53-54 says background execution is a known limitation). Called actions include `AutonomousController.runResearchCycle` (`AutonomousController.kt:189`), `runBacktest` (`:198`), `runWalkForward` (`:216`), `evaluateTemplates` (`:258`), and `paperRunToEnd` (`:444`). `TemplateIntelligenceEngine.evaluateTemplate` runs `BacktestLabEngine.run` (`TemplateOs.kt:495`) and `WalkForwardOptimizer.run` (`:525`) for each template in `compareTemplates` (`TemplateOs.kt:657`).
- Reproduction: open Template Studio and press "Evaluate templates", or run backtest/walk-forward/learning cycle on a device. The call stack runs entirely in composition's click handler on the main thread.
- Root cause: no coroutine dispatch or `withContext(Dispatchers.Default)` is used in `runAction` or the controller methods.
- Impact: UI thread is blocked for the full calculation. Current data is small (about 240 synthetic bars), so short runs may be tolerable, but larger libraries, more templates or slower devices can freeze input and cause ANRs. This is not measured.
- Proposed correction: launch a lifecycle-aware coroutine, run core engines on `Dispatchers.Default`, update Compose state back on `Dispatchers.Main`, disable duplicate requests while running, and surface errors. Keep deterministic core functions pure.
- Test proving correction: controller test with an injected dispatcher; instrumentation test measures main-thread blocked time while a fake slow action runs. Do not claim responsive UI until measured on device.

### PERF-02 — TerminalController caches grow without eviction (Medium)

- Exact files and lines: `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/TerminalController.kt:126-141` (`indicatorCache`, `snapshotCache`, `analysisCache`, `smcCache`, `orderFlowCache`, `viewports`, `viewportTotals`, `editors` are plain `HashMap`s with no size limit). Keys depend on replay length and indicator params: indicator key at `:389` includes `${candles.size}` and `${config.params}`; analysis key at `:450` and SMC key at `:469` include `candles.size` and last timestamp; order-flow key at `:477` likewise.
- Reproduction: step replay through many bars, or change indicator parameters repeatedly. Each replay index creates new keys for indicators, analysis, SMC and order-flow caches. Parameter edits create new indicator keys. Old entries stay until process death.
- Root cause: no eviction policy, no clear on replay/timeframe/template change for these caches. `applyTemplate` clears viewports only (`:639-640`).
- Impact: memory grows during long sessions and replay sweeps. Each cached analysis/SMC/indicator result can hold full candle-sized series. Not measured on device.
- Proposed correction: use bounded LRU caches or cap by entry count/bytes; include symbol/timeframe/params and use one key per current replay index or clear replay-derived caches when leaving replay; test cache size after repeated steps/parameter changes.

### PERF-03 — Template OS history and template library have no upper bound; full JSON is rewritten on each change (Medium)

- Exact files and lines: `core/autonomous/src/main/kotlin/com/fot/core/autonomous/template/TemplateOs.kt:99-100` (unbounded `ArrayList` for drafts and history); `:260-293` appends a full `ChartTemplate` snapshot on every edit/create/import/apply/delete/restore and calls `persist()`; `:295-299` serializes the entire draft and history list. `core/charts/src/main/kotlin/com/fot/core/charts/template/ChartTemplates.kt:445` (unbounded `LinkedHashMap` of templates); `:488-505` serializes all templates on each mutation; `:707-730` adds imports without a cap.
- Reproduction: repeatedly edit a user template or create/import templates. History and JSON size grow linearly. Each edit rewrites both `template_os.json` and `chart_templates.json` synchronously on the UI path.
- Root cause: append-only history design without retention limit; no background writer.
- Impact: JSON parse/encode and disk I/O grow over time. UI path can stall during writes on slow storage. Long-term memory grows with every version. Not measured on device.
- Proposed correction: set an explicit history retention limit (for example keep last N versions plus pinned versions), cap imported templates or warn, compact snapshots, and move disk writes to `Dispatchers.IO` with atomic replace. Add tests for retention and large-library behavior.

### PERF-04 — Paper trading keeps unbounded in-memory histories (Low)

- Exact files and lines: `core/autonomous/src/main/kotlin/com/fot/core/autonomous/paper/PaperTradingEngine.kt:463-469` (`decisions`, `orders`, `fills`, `closedTrades`, `journal`, `audit`, `equityCurve` are unbounded `ArrayList`s). `runToEnd(maxBars = 10_000)` at `:589`; `persist()` calls `snapshot()` (`:1544-1545`) which copies all lists (`PaperTradingEngine.kt` snapshot around line 507).
- Reproduction: run a long session or repeatedly step bars; every bar adds audit/decision/equity records.
- Root cause: full audit history retained in memory and copied into snapshots.
- Impact: bounded for the current 240-bar synthetic feed but can grow with larger feeds or restored/long sessions. Snapshot copy cost grows with history.
- Proposed correction: cap or page long journals/equity curves for display while keeping required audit fields; avoid copying full lists on every snapshot. Add a large-session test with a defined cap.

### PERF-05 — Template editor composes the full library at once (Low)

- Exact files and lines: `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartTemplatesScreen.kt:89-95` (single `verticalScroll`), `:232` (`templates.forEach` composes every card and its nested scroll row), `:162-170` (unbounded import text field).
- Reproduction: import many user templates and open Chart Templates.
- Root cause: no lazy list; all template cards are composed in one column.
- Impact: composition cost grows with library size and with imported JSON text. Not measured.
- Proposed correction: use `LazyColumn`, cap import text length, and batch history rendering.

## 3. Positive controls observed in code

- `ReplayStrategySession` has a bounded result cache (`core/autonomous/src/main/kotlin/com/fot/core/autonomous/execution/ReplayStrategySession.kt:129,204-216`; cache limit enforced).
- `DrawingEditor` limits undo history to 100 states (`core/charts/src/main/kotlin/com/fot/core/charts/drawing/ChartDrawings.kt:132,275`).
- `InMemoryDiagnosticsSink` is bounded to 300 events (`app/src/main/java/com/fot/app/AppContainer.kt:94`).
- `ChartPaneView` uses `remember(pane.chartType, allCandles)` for chart-type transforms (`feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartPaneView.kt:139`), avoiding a full transform on every unrelated recomposition.
- Core engines (`BacktestLabEngine`, `WalkForwardOptimizer`, `RiskEngine`, `HypothesisEngine`) are pure Kotlin and do not internally spawn UI work or perform blocking disk I/O. The blocking risk is at the controller/UI call boundary (PERF-01).

## 4. What is needed for real performance evidence

1. Device or emulator with the debug APK: measure frame timing and jank during pan, zoom, crosshair, template apply, replay and scrolling.
2. Measure memory/PSS before and after repeated replay sweeps, parameter edits and template edits.
3. Time engine calls on JVM and on device for 240, 1,000, 10,000 and 100,000 bars; record exact device, variant and method.
4. Measure JSON read/write time for large template history and paper session files.

Until these runs exist, all performance conclusions above are static risks only.

## 5. P2.2.2 closure status (Phase J)

- `PERF-01` Quant OS research/template/paper action buttons now run off the main thread through `rememberCoroutineScope` + `Dispatchers.Default`, with busy state and main-thread error handling (`QuantOsScreen.kt`; test `P22UiTest.researchActionRunsOffMainThreadAndCompletesThroughUi`). The busy indicator can render and the UI remains responsive during these actions.
- Residual: live-chart strategy panel and builder actions still call `TerminalController.runBacktest/runWalkForward` synchronously; chart composition still calls analysis/SMC/indicator helpers. Bounded synthetic series reduces impact, but device timing is NOT TESTED.
- `PERF-02`..`PERF-05` remain accepted limitations: unbounded chart caches, unbounded template history/drafts with full JSON rewrite, unbounded paper histories in memory, and full template library composition.
- No FPS, frame timing, memory, startup or replay latency target is claimed as passed. JVM test run time is not device performance evidence. Device validation remains NOT TESTED — BLOCKED.
