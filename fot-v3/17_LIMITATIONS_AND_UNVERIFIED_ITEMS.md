# 17 — Limitations and Unverified Items

Honest states only: **IMPLEMENTED**, **CONFIGURED**, **VERIFIED**, **NOT CONFIGURED**, **NOT TESTED**, **BLOCKED**, **INCONCLUSIVE**, **PARTIAL**, **DEFERRED**.

## 1. External dependencies and providers

| Item | Configured? | Connected? | Tested? | Status and evidence |
|---|---|---|---|---|
| OpenRouter | No | No | No | **NOT CONFIGURED** — `P23ControllerTest` asserts status; no key in Android/source; deterministic draft/fallback only |
| AI gateway service | No (local config only) | No | Loopback failure path tested | **NOT CONFIGURED** — insecure HTTP rejected, token in memory only, unreachable health returns failure; no live gateway deployment tested |
| Dukascopy data | No | No | No | **BLOCKED** — license confirmation gate; phase23 guard checks; no network/license test |
| JForex SDK / live | No | No | No | **BLOCKED** — feature flag/license/SDK/credentials env-gated; adapter read-only, no SDK jar; no live run |
| Bitfinex live | No | No | No (adapter unit tests baseline only) | **NOT CONFIGURED** — public-only adapter; no exchange account/keys/network test in V3 |
| Python vectorbt parity | Worker present | N/A | Worker unit tests baseline only | **INCONCLUSIVE / NOT TESTED** in V3 — real numerical parity vs Kotlin kernel not established |
| Live historical market data | No | No | No | **NOT CONFIGURED** — app runs on deterministic SYNTHETIC demo OHLCV |

## 2. Android and device verification

| Item | Status | Details |
|---|---|---|
| Emulator / physical device tests | **NOT TESTED** | No device/emulator available. UI tests are Robolectric JVM, screenshots are JVM renders, not physical-device validation. |
| Touch targets / gestures / TalkBack | **NOT TESTED** on device | Existing design-system minimum touch targets used; device ergonomics/accessibility traversal not instrumented. |
| GPU frame time / jank / memory / battery | **NOT TESTED** | Only JVM test wall times measured (see 16); no device metrics. |
| Release APK build / lintVitalRelease | **NOT TESTED** in V3 session | P2.3.1 baseline build succeeded; V3 session built debug APK only (`app-debug.apk`, 26.27 MB). |
| R8 shrinking / minification | **NOT CONFIGURED** | `app/build.gradle.kts` has `isMinifyEnabled = false`; release remains unsigned. |
| Full repository-wide all-module Gradle test suite | **NOT TESTED** in V3 session | Targeted `core:p23` (60), app regression (37), V3 app (7), P23ControllerTest and guards were run; CI is expected to run the full matrix on the PR. |
| Android lint | **NOT TESTED** in V3 session | No lint task run locally; CI config includes lint. |

## 3. Data and modeling limitations

- Demo candles are **SYNTHETIC/DEGRADED**; all synthetic research verdicts are **INCONCLUSIVE** or **INSUFFICIENT_DATA** by design. A profitable synthetic path is not evidence of market edge.
- No genuine exchange trade events or order-book snapshots exist in the demo. Footprint falls back to explicitly labelled OHLCV approximation; Big Trade Crypto is `UNAVAILABLE_MODE`; Forex Big Trade is `FOREX_PROXY_MODE` (tick/bar volume proxy, never centralized Forex volume or participant identity); DOM/heatmap/Time & Sales remain unavailable and are never reconstructed from candles.
- Order-flow aggressor classification is proxy/estimated when trade-level data is absent.
- Resolver scores are deterministic heuristics/evidence weights, **not probability of profit**. With no OOS historical evidence in fresh runs, every template evaluates `UNKNOWN` with null score and no recommendation.
- Resolver `strategyConstraints` is not wired to live risk state in `AutonomousController`; risk dimension uses a documented 0.7 placeholder rather than an approval.
- `largeTradeThresholdPercentile` in institutional template parameter schema uses 0..100 to preserve native catalog values 4.0/4.5; this field is not auto-applied to runtime `BigTradeRequest`.

## 4. Scope items delivered partially or deferred

| Item | Status | Note |
|---|---|---|
| Template parameter configuration editor | **PARTIAL** | Parameter schema/ranges/defaults displayed read-only; bounded resolver proposals shown; full inline form editor not added; native Template OS editing preserved. |
| Dedicated cross-engine outcome UI panel | **DEFERRED** | `CrossEngineAggregator` and `CrossEngineResult` implemented and tested in core; no dedicated screen card added. |
| Dedicated 20-layer trace UI panel | **DEFERRED** | `IntelligenceCoordinator.buildTrace` covers all 20 layers in core/tests; not rendered as a dedicated UX panel. |
| Institutional template activation from Template Studio | **BY DESIGN** | Institutional presets are read-only in registry; explicit activation remains in Institutional Terminal to avoid a second activation path. |
| Studio quick research WFO/ablation | **PARTIAL** | `runV3Research()` uses base variant + MC + sensitivity + segments with `includeWalkForward=false`; WFO/ablation remain via `ResearchEvolution` option / `InstitutionalBacktester` / existing Backtest Lab. |
| Repeat/stress tests (repeated activation/import/export, long sessions, concurrency, memory) | **NOT TESTED** | Single-path UI/controller tests and restart persistence test exist; stress/soak tests not run. |
| Profile A/B comparison dedicated screen | **DEFERRED** | Unified core interface + shared chart metadata implemented; no standalone comparison screen added. |

## 5. Prompt/repository discrepancies and unverified claims

- Prompt cited post-merge CI run `50030259944`; verified current post-merge main run is `50036134345` (success), PR #9 merged at `14e14f3`. The older run ID was not verified.
- No production-ready, profitability, live-connectivity or device-performance claim is made or justified.
- V3 branch PR/CI status is recorded in the addendum of `18_FINAL_DELIVERY_RECORD.md` after push.
