# 09 — Known Limitations and Unverified Items

> **Dated addendum — 2026-12-17T17:30:10Z (candidate `3335161`):** The limitation stating that legacy `AgentToolRegistry` callers default to allowlist enforcement off is superseded: the default is now `true`, custom/legacy test fixtures opt out explicitly, and the raw facade executor is private behind `invokeTool`. Freshness is now timeframe-aware (3 bars) with 5 s clock-skew tolerance and separate market/account timestamp validation; historical replay/backtest semantics are unchanged. Remaining limitations stand: live provider cadence/heartbeat metadata is not present in `MarketSeries` (a delayed provider must explicitly label itself `DELAYED`; stale `HISTORICAL` timestamps fail closed); external AI/gateway, live Bitfinex/Dukascopy/JForex and real VectorBT parity are NOT_CONFIGURED/NOT_CONNECTED; physical Android device/emulator, release signing/R8, candidate-commit CI and live-provider tests are NOT_TESTED. Details in `fot-v4/12_CURRENT_STATE_ADDENDUM.md`.

## 1. External integrations (not configured / blocked)

| Capability | Configured? | Connected? | Tested? | Status / limitation |
|---|---|---|---|---|
| OpenRouter API | No | No | No | **NOT CONFIGURED**. V4 AI assist returns NOT_CONFIGURED; no fake model output/confidence. No API key present. |
| Deployed FOT AI Gateway | No (URL can be saved only) | No | Loopback failure path only in existing tests | **NOT CONFIGURED**. V4 does not require gateway; deterministic engines authoritative. |
| Live Bitfinex public adapter | No | No | Local Go adapter tests baseline only | **NOT CONFIGURED** live in V4; no network/live test run. |
| Dukascopy ingestor / historical data | No | No | License-gate/unit tests baseline only | **BLOCKED** by license/network policy; live historical provider not used. |
| JForex adapter/live | No | No | Env-gated read-only adapter tests baseline only | **BLOCKED** (flag/license/SDK/credentials); real-money execution prohibited and absent. |
| VectorBT Python worker/parity | Worker/service tests baseline | No real Python vectorbt environment run in V4 | Existing service unit tests only | Real parity **NOT TESTED / INCONCLUSIVE**; V4 uses existing Kotlin kernels only. |
| Live order book / trade-level footprint / Big Trade provider data | No | No | Synthetic/unavailable/proxy mapping tested | Order book **UNAVAILABLE**; footprint/big-trade/order-flow on synthetic are **SYNTHETIC_DATA** or proxy, never presented as real. Real-data provenance branches not exercised against a live provider. |
| Live RiskContext / broker account | No (paper only) | No | Simulated paper session summary tests | **NOT CONFIGURED** by design: live trading prohibited. Missing paper session yields UNKNOWN; costs/instrument specs are labelled SIMULATION_MODEL assumptions. |

## 2. Device, performance and release verification

- **NOT TESTED**: physical Android device or emulator UI rendering, touch targets, accessibility services, animations/frame time, memory usage, CPU, battery-sensitive background work, Compose performance, instrumentation tests, concurrent experiment behavior, cancellation latency on device, thread-pool saturation. All UI evidence is Robolectric/Compose/Roborazzi on JVM/cloud Linux; performance numbers are JVM wall times, not device benchmarks.
- **NOT RUN locally in V4**: full all-module lint, release build/R8 shrinking/minification (`R8/minify NOT CONFIGURED`), release signing, baseline profiles, soak/stress tests. Debug APK assembly was run locally; CI runs the full unit/lint/screenshot pipeline and passed on code head `ddc75f0` (run `50086009108`).
- No performance speedup claims are made. JVM test wall times are recorded only as observed test durations, not device performance evidence.

## 3. Functional scope limitations

- V4 cycle executes one existing frozen queued hypothesis and an audit BacktestLab run; it does not automatically run V3 `ResearchEvolution` Monte Carlo/sensitivity on every cycle. Its 12-gate readiness report truthfully leaves WFO/OOS/MC/sensitivity gates MISSING unless those evidence items are supplied; explicit V3 research path remains available. No fabricated gate passes.
- Calibration pipeline that produces verified calibration records is not present; therefore `estimatedProbability` remains null and no probability of profit is shown.
- Bounded optimizer allowlist currently approves only `valueAreaPct`; other strategy parameters are rejected until explicitly added to the approved schema. Timeout is cooperative between candidates; individual kernel call bounded by bar and evaluation caps.
- Research loop follow-up questions are recorded for future pre-registration and not auto-executed; no parallel experiment scheduler/max-concurrent-experiments setting beyond sequential bounded budgets; thread-pool saturation not measured.
- Specialist execution is deterministic sequential orchestration (9 bounded reports); no parallel LLM/agent swarm. Idle/skipped specialists are never displayed as active.
- Legacy `AgentToolRegistry` callers default to allowlist enforcement off for API compatibility; V4 coordinator enables it. A future migration could flip the default after auditing legacy callers.
- Strategy promotion still requires explicit human approval; autonomous cycles never promote or replace production strategies. No production strategy replacement is performed.
- V4 views are stacked vertically inside existing AI Intelligence destination (no separate sub-tabs routing); on phone-width, horizontal rows scroll. This preserves existing navigation identities and the 10-destination contract.
- External AI live prompt-injection testing not done; boundary tested with local adversarial strings only.
- W0 baseline did not re-run full Android tests; baseline core module XML counts were recorded; prior V3 CI success cited. Local V4 runs covered core tests, V4 tests and targeted regressions; full all-module tests/UI/screenshots/lint passed in CI run `50086009108` / `50086017967` on `ddc75f0` (initial run `50082151111` found the P22UiTest layout regression, fixed in `ddc75f0`).

## 4. Honesty statements

- No synthetic data is labelled live; UI shell shows SYNTHETIC DEMO and data source strings say SYNTHETIC_DEMO/HISTORICAL_NOT_LIVE.
- No external AI provider is labelled CONNECTED or VERIFIED; guards check V4 sources.
- No book/footprint/aggressor/Big Trade data is invented; unavailable/proxy/synthetic provenance is explicit.
- No uncalibrated probability is presented as probability of profit; all diagnostic confidence semantics state "not probability".
- No real-money trading capability was added; no broker/live order function exists.
- Tests, counts and CI results are recorded only after actual runs; see `08_TEST_AND_REGRESSION_EVIDENCE.md` and `11_DELIVERY_RECORD.md`.
