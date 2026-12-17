# FOT P2.3 — Test and Acceptance Evidence

All automated evidence in this phase is deterministic mock, fixture or synthetic evidence unless explicitly stated. Mock tests are not live provider connections. No live broker, real-money or live market connection was tested.

## 1. Observed local test results (implementation time)

| Suite | Command | Result |
|---|---|---|
| P2.3 core | `gradle :core:p23:test` | BUILD SUCCESSFUL — 23 tests, 0 failures |
| AI gateway | `gradle :services:gateway:test` | BUILD SUCCESSFUL — 10 tests, 0 failures |
| Dukascopy ingestor | `cd services/dukascopy_ingestor && python3 -m unittest discover -s tests` | 11 tests, OK (0 failures) |
| VectorBT worker | `cd services/vectorbt_worker && python3 -m unittest discover -s tests` | 7 tests, OK (0 failures) |
| Bitfinex adapter | `cd services/bitfinex_adapter && go test ./...` | ok — 11 tests, 0 failures |
| Android P2.2 + P2.3 targeted tests | `gradle :app:testDebugUnitTest --tests "com.fot.app.P22ControllerTest" --tests "com.fot.app.P23ControllerTest" --tests "com.fot.app.P22UiTest" --tests "com.fot.app.P23UiTest"` | BUILD SUCCESSFUL — 24 tests, 0 failures |
| P2.2 guard | `python3 tools/phase22/scan_phase22.py` | PASS (7/7 checks) |
| P2.3 guard and artifacts | `python3 tools/phase23/scan_phase23.py` and `python3 tools/phase23/verify_artifacts.py` | PASS (recorded in delivery record and CI) |

Android test classes: `P22ControllerTest` (updated 9 -> 10 destinations), `P22UiTest` (all destinations incl. Research & Data), `P23ControllerTest` (honest statuses, gateway config/token boundary, Master Trader cycle, persistence/restart, explicit data source/fail-closed, risk veto and paper enablement), `P23UiTest` (honest UI states, gateway form flow without token persistence, Master Trader report rendering and no exact LIVE label).

## 2. Required scenario coverage

| Scenario | Evidence |
|---|---|
| Provider unavailable / not configured | Core market-data and AI tests; gateway mock failures; controller data-source failure tests (`PROVIDER_NOT_CONFIGURED`, `PROVIDER_BLOCKED`); gateway unconfigured health test |
| Authentication failure | Gateway tests: non-retry auth error mapping and HTTP bearer auth; core AI error mapping |
| Rate limiting | Gateway tests: 429 handling, bounded retryable classification and Retry-After bounds |
| Timeout | Gateway tests: HTTP timeout and `InterruptedIOException` mapping; core timeout maps to TIMEOUT; tool timeout test |
| Reconnection | Bitfinex adapter tests: reconnect, resubscribe, depth reset and candle gap across reconnect |
| Missing data / insufficient data | Quality engine tests; Master Trader low-quality/insufficient-data abstain; tool executor errors |
| Duplicate data | Dukascopy quality manifest duplicate detection; Bitfinex duplicate detection; quality engine |
| Stale data | Quality engine stale checks in core tests and Bitfinex quality tests |
| Clock skew | Quality engine clock-skew checks; Bitfinex clock-skew tests |
| Invalid symbol / mapping | Bitfinex symbol mapping rejects unknown symbols; tool validation tests |
| Partial response / partial order book | Bitfinex book tests reject partial snapshots; malformed JSON/gateway error tests |
| Out-of-order updates | Dukascopy out-of-order quality check; Bitfinex book update validation; quality engine |
| Book sequence gaps | Bitfinex P0–P3 limitation documented; adapter enforces snapshot/before-update/completeness rules and does not fabricate a sequence (ACCEPTED LIMITATION) |
| Historical chunk interruption / resume | Dukascopy tests: completed chunks reused from manifest, failed chunks retried without re-reading source |
| Corrupt BI5 input | Dukascopy tests: corrupt BI5, checksum mismatch, failed manifest; tick/candle decoder tests |
| Malformed model output | Gateway structured-output validation/error tests; core `StructuredOutputValidator` tests |
| Model timeout / provider fallback | Gateway tests: timeout mapping, fallback `models` array with `FALLBACK_USED` label |
| Cost-budget and request-budget exhaustion | Core RequestBudget/TokenCostMonitor tests; gateway budget exhaustion tests |
| Research reproducibility / Run Cards | Run Card hash/verify/tamper tests; dataset fingerprint tests; Master Trader + controller persistence tests |
| VectorBT/FOT parity | Core parity comparator tests and worker mock tests; real-mode parity INCONCLUSIVE; unsupported features UNSUPPORTED |
| Risk veto | Core Risk Engine and tool tests; Master Trader risk report; controller test that invalid bracket gets `DENIED_RISK_ENGINE` and disabled paper gets `DENIED_PAPER_TRADING_DISABLED` |
| Paper session persistence | Existing P2.2 paper tests still pass; P2.3 config/paper enablement and Run Card/research memory restart tests |
| Token non-persistence | Controller and UI gateway tests scan persisted P2.3 files for the token string and assert absence |
| Exact LIVE label guard | `P22UiTest` and `P23UiTest` assert no exact LIVE node; guard scans Android UI sources |

## 3. Data-quality evidence

- Dukascopy: deterministic BI5 fixtures with UTC anchoring, field-order validation, gap/duplicate/out-of-order/invalid quality checks, source/rows SHA-256 checksums, resume behavior, and Parquet NOT_CONFIGURED fallback when `pyarrow` is absent.
- Bitfinex: local httptest exchange and local WebSocket server produce valid/malformed frames; tests verify public-channel allowlist, channel bound, book snapshot/update/crossed/partial failure, reconnect depth reset, ticker receive-time fallback flag (`receive_fallback_no_exchange_timestamp`) and quality states.
- Core router: synthetic, historical test feed and blocked/unconfigured providers; no automatic fallback; comparison never merges incompatible feeds.

## 4. CI and not-tested items

- GitHub CI wiring (`.github/workflows/android-ci.yml`) runs P2.3 guard/artifact verification, Python service tests, Go adapter tests, Gradle `:core:p23:test :services:gateway:test` with existing core tests and Android unit/UI tests, debug APK builds, Roborazzi screenshots and lint. On code commit `474d9e3dd919b633b1fa00ccc09c952147823221`, PR run [`49997971104`](https://github.com/hamahasan441-png/FOT/actions/runs/49997971104) and push run [`49997964020`](https://github.com/hamahasan441-png/FOT/actions/runs/49997964020) completed `success`. The earlier run `49997570761` failed at guard scans because the Phase 2 scan flagged a concrete placeholder URL in `P23Screens.kt`; that placeholder was removed in `474d9e3` and all scans pass. Full commit/PR/CI details are in `12_DELIVERY_RECORD.md`.
- NOT TESTED: real OpenRouter live call, live Dukascopy network/JForex connection, live Bitfinex connection, real VectorBT parity acceptance, Android device/emulator tests, on-device performance/benchmark measurements, and deployment hardening of the gateway process.
