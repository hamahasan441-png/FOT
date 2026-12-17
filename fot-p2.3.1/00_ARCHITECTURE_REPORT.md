# FOT P2.3.1 — Architecture Report

Branch: `feat/p2-3-1-institutional-quant-terminal` · Base: `main` at `1655231e72ee4b80c4a9bdb959c17150d1365b0b` (P2.3 PR #8 merge, verified before edits).

## 1. Canonical state verified (W0)

- Existing P2, P2.1, P2.2 and P2.3 code, tests, services, docs and CI guards were inspected before edits; old docs were not trusted over code.
- Existing pieces preserved: `TerminalController` + `FotChartPane` chart engine, `ChartTerminalScreen`, `QuantOsScreen` (10 destinations), `AutonomousController`, `P23Facade`, `RiskEngine`/`RiskContext`, `SmcDetector`/SMC evidence, panel/execution/backtest engines, templates, drawings, signals and paper history.
- No existing chart engine, execution engine, indicator engine, template file or user config file was duplicated or overwritten.

## 2. Shared institutional quant core (`core/p23`, package `com.fot.core.p23.quant`)

| File | Responsibility |
|---|---|
| `InstitutionalModels.kt` | Provenance (`QuantProvenance`, `SourceKind`, `VolumeSemantics`), `TradeEvent`, `BookSnapshot`, `QuantBar`, tick math, enums, timeframes. |
| `FootprintEngine.kt` | Genuine trade-event Bid×Ask/delta/imbalance/stacked footprint + explicitly labelled OHLCV fallback (disabled unless enabled) + instrument-aware settings library. |
| `BigTradeEngine.kt` | Adaptive robust threshold model (median/MAD/percentile), clusters, absorption hypotheses, `VERIFIED_TRADE_MODE` / `FOREX_PROXY_MODE` / `UNAVAILABLE_MODE`. |
| `DualHvnEngine.kt` | Profile A active-session/developing profile; Profile B adaptive composite/reference with candidate scoring, hysteresis, lock/override, versioned audit, migration/value acceptance, confluence. |
| `OrderFlowAnalytics.kt` | Delta/CVD/rolling CVD/slope/divergence, aggression, absorption hypotheses/confirmation with independent evidence, exhaustion, failed auction, sweeps, displacement, clustering, acceleration, price impact. |
| `LiquidityMarketStructure.kt` | DOM analytics from observed snapshots only, `DomBookTracker` recovery, heatmap from captured book events only, bounded `TimeSalesFeed`, `MarketStructureAdapter` reusing `SmcDetector` (no repaint). |
| `AdaptiveDualHvnBigTradeStrategy.kt` | `AdaptiveDualHvnBigTradeStrategy`: full decision evidence/counter-evidence/scenarios, tick-quantized brackets, deterministic `RiskContextEvaluator` veto, `ENTER_PAPER/WAIT/CANCEL/EXIT_PAPER/ABSTAIN`. |
| `InstitutionalResearch.kt` | Point-in-time replay, shared-execution backtests A–G, ablation, walk-forward/OOS, honest INCONCLUSIVE handling. |
| `InstitutionalTemplates.kt` | Six “Adaptive Dual-HVN + Big Trade Pro” templates, 10 `InstitutionalWorkspace` values, overlay styles, safe merge preserving user styles. |
| `InstitutionalChartLayer.kt` | Renderer-neutral overlay layer built from point-in-time step; consumed by the existing `FotChartPane` canvas. |
| `InstitutionalPerformanceProbe.kt` | Bounded synthetic JVM benchmark + bounded incremental profile accumulator. |
| `marketdata/JForexAdapter.kt` | Isolated read-only JForex gate behind feature flag/license/eligibility/SDK/credential checks; no order API, no SDK jar. |

Hardening changes (W1–W6): `agent/ToolRegistry.kt`, `risk/RiskContext.kt` + `P23Facade.kt` + `agent/MasterTrader.kt`, `services/gateway/*`, `services/bitfinex_adapter/*`, `services/vectorbt_worker/worker.py` + `research/ResearchContracts.kt`, Dukascopy docs + `JForexAdapter.kt`.

## 3. UI architecture (no second chart engine)

- `core/designsystem/theme/FotInstitutionalTheme.kt`: Deep Obsidian / Graphite / Charcoal / Soft White / Cool Grey / restrained FOT gold tokens, semantic colours, typography (monospace tabular numerals), spacing, radii, elevation, chart palette, data-quality visuals, reduced-motion durations.
- `feature/autonomous/InstitutionalTerminalController.kt`: own persisted state file `filesDir/p2_3_1/institutional_terminal.properties`; workspace, template, overlay styles, presets, panel width; derives replay step and chart layer from shared engines; simulated paper ticket intent log (fail-closed).
- `feature/autonomous/InstitutionalTerminalScreen.kt`: chart-first screen with 10 workspaces, premium top bar, adjustable/collapsible side panel (desktop) and bottom nav/bottom sheet/collapsible analytics panel (mobile), overlay/template/settings dialogs, dialogs for research and paper.
- `feature/workspace/.../ChartPaneView.kt`: `FotChartPane` gains optional `institutionalLayer`; overlays are drawn inside the existing Canvas using the existing `ChartGeometry` (candles, volume, indicators, SMC, scenarios, risk, drawings, crosshair, pan/zoom remain the original engine).
- Route `institutional-terminal` added in `FotApp.kt`; entry buttons added on the chart terminal and Quant OS shell (optional callbacks preserve existing tests and flows). `feature:workspace` depends on `:core:p23` only for the renderer-neutral overlay model.

## 4. Data-flow and honesty boundaries

- Synthetic demo fixture → explicit `isSynthetic`, `SourceKind.SYNTHETIC_FIXTURE`, DEGRADED quality labels; no trades or book snapshots are invented. Without trades: footprint is a labelled VOLUME approximation from OHLCV; delta/CVD/Big Trade verified mode/DOM/heatmap/Time & Sales stay unavailable or labelled proxy. Forex uses `FOREX_PROXY_MODE`; Crypto uses `UNAVAILABLE_MODE` when no verified trade stream exists.
- `RiskContextEvaluator` + canonical `RiskEngine` keep final authority; UNKNOWN/BLOCKED/WARNING never approve paper entries.
- Master Trader cycle now also computes and attaches `InstitutionalStrategySummary`; a paper entry additionally requires institutional strategy action `ENTER_PAPER` (fail-closed if absent).
- Execution is research and paper only. No live brokerage/real-money code path exists.

## 5. Status summary

IMPLEMENTED & unit/UI-tested: institutional core engines, strategy, research, templates, design system, institutional screen, controller persistence, MainTrader summary integration, JForex gate.
CONFIGURED: gateway auth/security/limits; Bitfinex public adapter sync states.
NOT CONFIGURED / BLOCKED / NOT TESTED: live feeds, OpenRouter credentials, Dukascopy network/JForex SDK+credentials, Python VectorBT parity beyond deterministic worker unit tests, Android device/instrumentation tests.
