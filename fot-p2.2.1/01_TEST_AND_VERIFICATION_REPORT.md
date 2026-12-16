# FOT P2.2.1 — Test and Verification Report

Date: 2026-12-16
Branch: `fix/p2-2-1-integration-hardening`
Base: `main` at `345c6a36c176e97bbbc50b44d35f283039329eca`

All commands were run in the cloud workspace with JDK 21 and Android SDK 36. Results below are actual observed outputs.

## 1. Unit and integration tests

Command:

```bash
./gradlew testDebugUnitTest :core:autonomous:test :core:common:test :core:model:test :core:charts:test :core:indicators:test :core:strategy:test :core:marketdata:test :core:intelligence:test :core:fixtures:test :core:network:test --console=plain
```

Result: **BUILD SUCCESSFUL** — **426 tests, 0 failures, 0 errors, 0 skipped**.

Breakdown:
- `:app:testDebugUnitTest`: 121 tests (includes P2.2 controller/UI/screenshot tests and 2 new P2.2.1 controller tests).
- `:core:autonomous:test`: 74 tests (22 new P2.2.1 tests across `HardeningRiskTest`, `PaperHardeningTest`, `CrossEngineParityTest`, `HypothesisHardeningTest`, `TemplateHardeningTest`).
- Other core modules (strategy, marketdata, charts, indicators, intelligence, database, security, network, common, designsystem): 231 tests.
- Baseline P2.2 total was 402 tests; P2.2.1 adds 24 tests (22 core + 2 app).

Targeted runs:
- `./gradlew :core:autonomous:test` → 74 tests, 0 failures.
- `./gradlew :app:testDebugUnitTest` → 121 tests, 0 failures.
- `./gradlew :core:charts:test` → PASS.

## 2. New regression tests

- `HardeningRiskTest` (5): invalid policy thresholds never PASS; WARNING not approved by default; commission/slippage cost ratio; non-finite cost/position-management rejection; paper risk policy validation and strict default.
- `PaperHardeningTest` (9): partial stop exit remainder; partial target exit remainder; bar-open equity point-in-time sizing; existing exposure in partial remainder; cost estimates block entry; semantic/mismatched snapshot rejection; restart/pause/cancel/no duplicate events; policy version recorded/restored; invalid candles/equity rejection.
- `CrossEngineParityTest` (4): Backtest/Replay/Paper economic parity; replay step/seek/prefix vs shared kernel and Backtest Lab; paper future-perturbation point-in-time; replay future-perturbation point-in-time.
- `HypothesisHardeningTest` (2): experiment rerun idempotency and config-fingerprint id; pipeline rerun idempotency with frozen hypothesis.
- `TemplateHardeningTest` (2): import cannot become built-in/reserved namespaces; imported built-in-looking template is a preserved user template with history.
- `P22HardeningControllerTest` (2): paper restore/mismatch reporting; frozen hypothesis enforcement and action error reporting.

## 3. Guards and artifact verifiers

Commands:

```bash
python3 tools/phase2/scan_phase2.py
python3 tools/phase21/scan_phase21.py
python3 tools/phase22/scan_phase22.py
python3 tools/phase2/verify_artifacts.py
python3 tools/phase21/verify_artifacts.py
python3 tools/phase22/verify_artifacts.py
python3 fot-p1/tools/validate_p1.py
```

Result: **ALL PASS** (Phase 2: 6/6; Phase 2.1: 8/8; Phase 2.2: 7/7; artifact verifiers and P1 validator PASS; 20/20 D13 decisions UNDECIDED).

## 4. Builds and lint

- `./gradlew :app:assembleDebug :spike:chartbench:assembleDebug --console=plain` → **BUILD SUCCESSFUL**.
  - `app/build/outputs/apk/debug/app-debug.apk` (24 MB).
  - `spike/chartbench/build/outputs/apk/debug/chartbench-debug.apk` (13 MB).
- `./gradlew :app:lintDebug --console=plain` → **BUILD SUCCESSFUL**; lint report: **0 errors, 29 warnings** (same warning count as P2.2 baseline; no new warnings suppressed).

## 5. Screenshots

- Robolectric screenshot tests in `:app:testDebugUnitTest` passed (phone, tablet, P2.1 and P2.2 screenshot suites, including `P22PhoneScreenshotsTest`, `P22TabletScreenshotsTest`, `P22UiTest`).
- No P2.2 screenshot files were modified by this change.

## 6. Not tested / not configured

- Emulator/device tests, phone/tablet on-device layouts, accessibility device checks: **NOT TESTED** (no emulator, device or system images available).
- Performance measurements (FPS, memory, chart rendering, scrolling, interaction latency): **NOT TESTED**. No performance claim is made.
- Live market data, brokerage/real-money execution, external AI provider, genuine order-flow feed, macro/external events, cross-asset live feed, backend: **NOT CONFIGURED** by design.

## 7. CI

Recorded in `04_DELIVERY_RECORD.md` after push and PR creation.
