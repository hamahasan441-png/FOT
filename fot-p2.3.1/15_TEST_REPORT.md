# Test Report

All results below are from commands actually run in this workspace during this session; nothing is fabricated.

## Commands and results

| Check | Command | Result |
|---|---|---|
| New institutional engine/strategy/research tests | `./gradlew :core:p23:test --offline --tests 'com.fot.core.p23.InstitutionalQuantEnginesTest' --tests 'com.fot.core.p23.InstitutionalStrategyResearchTest' --tests 'com.fot.core.p23.MasterTraderTest'` | BUILD SUCCESSFUL — 24 tests (12 engine + 8 research/strategy + 4 MasterTrader; all passed) |
| Full P2.3 core + gateway tests | `./gradlew :core:p23:test :services:gateway:test --offline` | BUILD SUCCESSFUL (after hardening + JForex tests added) |
| Hardening targeted | `./gradlew :core:p23:test --offline --tests '...ToolRegistryHardeningTest' --tests '...RiskContextHardeningTest' --tests '...JForexAdapterTest' :services:gateway:test --offline --tests '...GatewaySecurityHardeningTest'` | BUILD SUCCESSFUL — ToolRegistry 4, RiskContext 2, JForex 4, Gateway security 4 pass |
| Performance probe (updated 20k events) | `./gradlew :core:p23:test --offline --tests '...InstitutionalStrategyResearchTest.performanceProbeMeasuresActualRuntimeAndReportsBoundedStructures' --info` | BUILD SUCCESSFUL; measurements printed (see performance report) |
| Institutional UI/controller tests | `./gradlew :app:testDebugUnitTest --offline --tests 'com.fot.app.P231InstitutionalUiTest'` (final) and earlier combined run with P23UiTest/P22UiTest/SmallHeightChartRenderTest | **18/18 P231 tests PASS** (6 behaviour + 12 screenshot tests) in final run; earlier combined run was 32 tests with 1 failure (dialog test assumed old Crypto default), fixed and re-verified |
| Screenshot recording | `./gradlew :app:recordRoborazziDebug --offline --tests 'com.fot.app.P231InstitutionalUiTest.shot_*'` | BUILD SUCCESSFUL — 12 PNGs in `app/build/outputs/roborazzi/`, copied to `fot-p2.3.1/visual/` |
| Android debug APK | `./gradlew :app:assembleDebug` | BUILD SUCCESSFUL (25 MB debug APK). Offline-only attempt failed on uncached `androidx.concurrent` artifact, then resolved online. |
| Android release build | `./gradlew :app:assembleRelease` | BUILD SUCCESSFUL including `lintVitalRelease`; 17 MB unsigned release APK. R8/minify is disabled in existing project config (`isMinifyEnabled = false`), so R8 shrinking validation is NOT CONFIGURED in this project. |
| Dukascopy ingestor | `cd services/dukascopy_ingestor && python3 -m unittest discover -s tests` | Ran 11 tests — OK |
| VectorBT worker | `cd services/vectorbt_worker && python3 -m unittest discover -s tests` | Ran 7 tests — OK (`pytest` not installed) |
| Bitfinex adapter | `cd services/bitfinex_adapter && go test ./...` | `ok github.com/fot/services/bitfinex_adapter` |
| Guard scans | `python3 tools/phase2/scan_phase2.py`, `phase21`, `phase22`, `phase23` | All PASS (exit 0); re-run at final verification |
| Gateway full | `./gradlew :services:gateway:test --offline` | BUILD SUCCESSFUL — 14 tests (10 existing + 4 security hardening) |

## Coverage summary of new tests

- `InstitutionalQuantEnginesTest` (W4/W5/W6/W7/W8/W9/W10): footprint aggregation/dedupe/gaps/tick validation/unknown-side/OOL/stacked imbalance/OHLCV guard; Big Trade adaptive threshold/clusters/modes/absorption; order flow delta/CVD/absorption confirmation rules; DOM rejection of stale/unavailable/desynced books, heatmap no-book-event guard, T&S filtering/pause/buffer; market structure no-repaint; DST session; templates/overlay preservation.
- `InstitutionalStrategyResearchTest` (W11/W15/W16): Profile A/B, adaptive hysteresis/audit/lock, confluence; strategy scenarios, full decision context, risk veto, Big Buy/Big Sell alone never enter; replay point-in-time, backtest variants A–G, ablation, walk-forward, performance probe.
- `ToolRegistryHardeningTest`, `RiskContextHardeningTest`, `JForexAdapterTest`, `GatewaySecurityHardeningTest` (W1/W2/W3/W6).
- `P231InstitutionalUiTest`: controller persistence/template-preservation/own-file-only, honest modes (Forex proxy/Crypto unavailable/OHLCV approx/DOM unavailable), paper ticket fail-closed, research suite INCONCLUSIVE, wide screen 10 workspaces + no exact LIVE label, dialogs/overlay/template interactions, phone bottom nav/sheet/collapsible panel, 12 screenshots.

## Not run / gaps

- Android instrumentation tests and emulator/device UI tests: NOT TESTED (no device/emulator).
- Full repository-wide test suite (all modules) and full lint: not run; release `lintVitalRelease` passed.
- Live feed/reconnection tests against real exchanges: NOT TESTED (no network/live credentials).
- R8 shrinking: NOT CONFIGURED (project minify disabled).
- Knative/CI remote workflows: will be verified by PR checks after push (not yet run locally).
