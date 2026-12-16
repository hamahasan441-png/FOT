# Phase 2.1 — Test and Verification Report

All checks below were run in this environment on 2026-12-16 (UTC) with JDK 21 and Android SDK platform 36. Robolectric runs on the JVM; screenshots are Roborazzi native-graphics renders, not device captures. No emulator/system image/device is available, so **on-device and instrumented tests are NOT TESTED**.

## 1. Summary

| Check | Command | Result |
|---|---|---|
| New core JVM module tests | `./gradlew :core:common:test :core:model:test :core:charts:test :core:indicators:test :core:strategy:test :core:marketdata:test :core:intelligence:test :core:fixtures:test :core:network:test --console=plain` | **PASS** — 183 tests, 0 failures |
| Android unit/UI/screenshot tests (all Android modules) | `./gradlew testDebugUnitTest --console=plain` | **PASS** — 139 tests, 0 failures |
| P2.1 screenshot recording | `./gradlew :app:recordRoborazziDebug --tests '*P21PhoneScreenshotsTest*' --tests '*P21TabletScreenshotsTest*' --console=plain` | **PASS** — 12 PNGs (8 phone, 4 tablet) + shell captures |
| Debug APK build | `./gradlew :app:assembleDebug --console=plain` | **PASS** — `app/build/outputs/apk/debug/app-debug.apk` (23,246,751 bytes as built in this workspace) |
| Spike APK build | `./gradlew :spike:chartbench:assembleDebug --console=plain` | **PASS** — `spike/chartbench/build/outputs/apk/debug/chartbench-debug.apk` (12,704,339 bytes) |
| Android lint | `./gradlew :app:lintDebug --console=plain` | **PASS** — 0 errors, 29 warnings (reported in HTML header; lint runs on app module; warnings are the existing advisory class) |
| Phase 2.1 guard scan | `python3 tools/phase21/scan_phase21.py` | **PASS** — 8/8 checks |
| Phase 2 guard scan (preserved) | `python3 tools/phase2/scan_phase2.py` | **PASS** — 6/6 checks |
| P1 validator (preserved) | `python3 fot-p1/tools/validate_p1.py` | **PASS** |
| P2 artifact verifier (preserved) | `python3 tools/phase2/verify_artifacts.py` | **PASS** |
| Phase 2.1 artifact verifier | `python3 tools/phase21/verify_artifacts.py` | **PASS** — 12 screenshots + 8 docs + preserved artifacts |
| Emulator/device tests | — | **NOT TESTED** (no emulator/system image/device) |
| On-device benchmarks | — | **NOT TESTED** |

**Total JVM/Robolectric tests observed: 322 (183 core JVM + 139 Android), 0 failures.** After the last visual fixes (`ChartPaneView` label clamping, pane badge text, table header overlay, `StrategyBuilderScreen` header layout), the P2.1 screenshot suite (12 tests) was re-run and passed; the focused terminal/controller/navigation tests were re-run after the last Kotlin edit and passed (see §5).

## 2. Test counts by module

### Core JVM modules (`:core:*:test`)

| Module | Tests | Failures | Test classes |
|---|---:|---:|---|
| `:core:common` | 8 | 0 | existing P2 tests |
| `:core:network` | 14 | 0 | existing P2 tests |
| `:core:charts` | 22 | 0 | `ChartMathTest` (P2) + `ChartEngineTest`, `ChartDrawingsTest`, `OrderFlowTest`, `ChartTemplatesTest` |
| `:core:indicators` | 20 | 0 | `IndicatorQualityTest`, `IndicatorReferenceTest` |
| `:core:strategy` | 54 | 0 | `RuleEvaluatorTest`, `StrategyBuilderValidatorTest`, `StrategyCatalogTest`, `StrategyLifecycleTest`, `BacktestEngineTest`, `WalkForwardTest`, `SmcDetectorTest` |
| `:core:marketdata` | 27 | 0 | `MarketDataFoundationTest` |
| `:core:intelligence` | 38 | 0 | `AiRolesTest`, `DeterministicEngineTest`, `AiOutputValidatorTest`, `StructuredResponseSchemaValidatorTest` |
| **Total core JVM** | **183** | **0** | |

`:core:model` and `:core:fixtures` have no test sources; their test tasks are NO-SOURCE.

### Android modules (`:app:testDebugUnitTest` + Android library unit tests)

| Module / suite | Tests | Failures |
|---|---:|---:|
| `:app` total | 91 | 0 |
| — `TerminalControllerTest` (P2.1 controller: modes, panes, indicators, AI/SMC/order flow caches, replay, drawings, templates, strategies, persistence) | 12 | 0 |
| — `TerminalUiTest` (P2.1 UI flows: modes/layouts, layers/types/table/replay/zoom/inspector, panels, drawing toolbar, templates, strategy builder) | 6 | 0 |
| — `P21PhoneScreenshotsTest` (8 rendered screenshots) | 8 | 0 |
| — `P21TabletScreenshotsTest` (4 rendered screenshots) | 4 | 0 |
| — `NavigationAndShellTest` (chart-first start, bottom bar, More hub, 25-screen catalogue, preserved workspace/chart screens) | 4 | 0 |
| — `TabletShellTest` (rail, Workspace opens terminal with dockable panels) | 1 | 0 |
| — `ManifestAndConfigTest` | 6 | 0 |
| — `AccessibilityAndStatesTest` | 4 | 0 |
| — `PhoneScreenshotsTest` (29), `TabletScreenshotsTest` (14), `BrandAndStatesScreenshotsTest` (3) | 46 | 0 |
| `:core:database` | 25 | 0 |
| `:core:designsystem` | 6 | 0 |
| `:core:security` | 17 | 0 |
| **Total Android** | **139** | **0** |

## 3. What the P2.1 tests cover

- **Indicators (`IndicatorQualityTest`, `IndicatorReferenceTest`):** 55 indicators registered, metadata/params defaults and bounds, causality (no future data), reference-value checks, insufficient-history/unavailable behaviour, deterministic outputs.
- **Strategy (`RuleEvaluatorTest`, `StrategyCatalogTest`, `StrategyLifecycleTest`, `StrategyBuilderValidatorTest`, `BacktestEngineTest`, `WalkForwardTest`, `SmcDetectorTest`):** DSL conditions/and/or/not and missing-data semantics; 15-strategy catalog; lifecycle guard rejects promotion without evidence/approval; builder validation; next-bar-open fills, stop-first intrabar ordering, cost model, insufficient data, determinism; walk-forward windows/aggregation; SMC events with confirmation status.
- **Market data (`MarketDataFoundationTest`):** synthetic provider determinism and never CONNECTED/LIVE; not-configured live provider returns `LIVE_DATA_NOT_CONFIGURED`; feed switch rejection; normalization rejects invalid OHLC/order/duplicates; quality issues; badge gating (LIVE only licensed non-synthetic + CONNECTED + fresh); connection stale/backoff; service snapshot provenance; file candle store.
- **Intelligence (`AiRolesTest`, `DeterministicEngineTest`, `AiOutputValidatorTest`, `StructuredResponseSchemaValidatorTest`):** 17 roles with schemas/failure behaviour; deterministic analysis (regime, scenarios, evidence, invalidation, levels, risk veto, provenance, warnings); validators reject invalid ranges/provenance/live-actionable output.
- **Charts (`ChartEngineTest`, `ChartDrawingsTest`, `OrderFlowTest`, `ChartTemplatesTest`):** chart types/transforms, layouts, viewports, inspection, saved layouts; 15 drawing tools + editor undo/redo/lock/hide/duplicate/nudge + per-pane groups; order-flow capability availability + session profile; template validation/CRUD/import/export/migration/built-in protection/persistence/session.
- **Controller (`TerminalControllerTest`):** Focus/Workspace shared state, panes/layout/linking, indicators add/remove/params, layers visibility/reorder, AI/SMC/order-flow caches, replay, table, zoom/pan/crosshair, drawing flows + persistence, template apply/editor repo, strategy backtest/walk-forward/builder save, session persistence across restart.
- **UI (`TerminalUiTest`):** chart-first header labels (`SYNTHETIC DEMO FEED`, `NOT CONFIGURED`), symbol/timeframe switching, mode/layout/type switching, layers panel toggle/reorder, chart types, table alternative, replay, zoom/reset, inspector/crosshair, AI panel scenarios/layers, order-flow capability states, indicators panel add/params/remove, strategies backtest/open builder, drawing toolbar place/edit/lock/label/delete, template screen flows, strategy builder save/backtest/walk-forward/detail.
- **Navigation/shell (`NavigationAndShellTest`, `TabletShellTest`):** phone starts on chart terminal with no login, bottom bar navigation, More hub lists all 25 canonical screens, preserved `WorkspaceScreen`/`ChartScreen` reachable, tablet rail Workspace tab opens terminal with dockable left/right/bottom panels.

## 4. Guard scans

`tools/phase21/scan_phase21.py` — 8 checks, all PASS:
1. secret scan (no keys/tokens/private keys in production sources, resources, workflows);
2. no live trading (no broker SDK coordinates in Gradle; no order-execution entry points in P2.1 production code);
3. 20/20 D13 decisions UNDECIDED;
4. new core modules + terminal UI files exist and are registered in `settings.gradle.kts`;
5. synthetic/demo labels present in the terminal; no hardcoded LIVE label in terminal UI; NOT CONFIGURED shown for unavailable feeds;
6. LIVE label gating (licensed non-synthetic + CONNECTED + fresh only; synthetic/unconfigured providers cannot show LIVE);
7. no conventional login route; app starts at `TERMINAL_ROUTE`;
8. P1/P2 artifacts and preserved `workspace`/`chart` routes present.

Preserved checks: `tools/phase2/scan_phase2.py` 6/6 PASS; `fot-p1/tools/validate_p1.py` PASS; `tools/phase2/verify_artifacts.py` PASS.

## 5. Visual review notes

- 12 P2.1 screenshots were recorded and visually inspected (focus phone, workspace phone, AI panel phone, drawing tools phone, replay phone, table phone, templates phone/tablet, strategy builder phone, workspace tablet, multi-chart tablet).
- Issues found during visual/test review and fixed: `FotCard` uses a `Box`, so multi-child cards overlapped → added `TerminalCard` wrapper (Column) for stacked card content; template "new" ID loop could spin forever → fixed; label text clipped at right edge → clamped in `drawLabel`; chart pane showed `NOT CONFIGURED` instead of the synthetic feed badge → now shows `SYNTHETIC DEMO FEED`; table alternative overlapped pane header → pane header hidden in table mode; strategy builder header layout reflowed.
- Known cosmetic limitation: with all AI/SMC layers enabled, annotation labels can crowd on narrow charts; default layers are off and the P2.1 screenshots use a representative subset. This is a presentation limitation, not a data/label safety issue.

## 6. NOT TESTED / NOT CONFIGURED

- **NOT TESTED:** emulator/device launch, real touch gestures on hardware, performance (FPS/latency/memory), TalkBack, font scaling, foldables, instrumented (`androidTest`) suite, on-device chart benchmarks.
- **NOT CONFIGURED:** licensed live market data, broker/order execution, real order flow/footprint data, external AI providers, economic calendar/news feed, backend registration/attestation, Play signing/release.
- Robolectric/Roborazzi renders are deterministic JVM images; they do not prove hardware rendering or device layout.
