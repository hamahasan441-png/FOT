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

Independent review follow-up (same branch): an independent audit found four further gaps, fixed test-first: promoted strategy snapshots now use `RiskEngine.POLICY_VERSION` and execution/walk-forward versions are bumped to `2.2.1`; `ChartTemplateRepository.save` rejects user-template promotion and reserved `builtin.*` / `ai.draft.*` ids; snapshot restore validates account identities, high-water mark, daily-start equity, positive position quantity and exposure consistency; experiment fingerprints include candidate strategies, template, engine version, datasets and initial equity, and `PaperRiskPolicy` requires the current version. Targeted runs after these fixes: `:core:autonomous:test` (74 tests), `:app:testDebugUnitTest` (121 tests) and `:core:charts:test` all passed.

## 2. New regression tests

- `HardeningRiskTest` (5): invalid policy thresholds never PASS; WARNING not approved by default; commission/slippage cost ratio; non-finite cost/position-management rejection; paper risk policy validation, strict default and current-version requirement.
- `PaperHardeningTest` (9): partial stop exit remainder; partial target exit remainder; bar-open equity point-in-time sizing; existing exposure in partial remainder; cost estimates block entry; semantic/mismatched snapshot rejection including balance/equity/high-water mark/daily-start/exposure/position-quantity invariants; restart/pause/cancel/no duplicate events; policy version recorded/restored; invalid candles/equity rejection; valid pending/open snapshots still restore.
- `CrossEngineParityTest` (4): Backtest/Replay/Paper economic parity; replay step/seek/prefix vs shared kernel and Backtest Lab; paper future-perturbation point-in-time; replay future-perturbation point-in-time.
- `HypothesisHardeningTest` (2): experiment rerun idempotency and config-fingerprint id (including costs and initial equity); pipeline rerun idempotency with frozen hypothesis.
- `TemplateHardeningTest` (2): import/save cannot become built-in or use reserved namespaces; imported built-in-looking template is a preserved user template with history.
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

PR [#5](https://github.com/hamahasan441-png/FOT/pull/5), final code commit `49424c82a11291112d51a0e5fd15b13fe7551828`:

- First CI attempt for initial commit `21cfc4b`: run [49859917480](https://github.com/hamahasan441-png/FOT/actions/runs/49859917480) — `failure`. The test step could not fetch Robolectric artifact `org.robolectric:android-all-instrumented:16-robolectric-13921718-i7` from Maven Central (`repo1.maven.org` returned HTTP 429 rate limit), so 15 app Robolectric tests failed before assertions. APK build and guard steps passed.
- CI run for final code commit `49424c8`: run [49865297217](https://github.com/hamahasan441-png/FOT/actions/runs/49865297217) — **`success`**. All job steps passed: guards, debug APKs, all-module tests, Roborazzi screenshots, Android lint and artifact upload.

See `04_DELIVERY_RECORD.md` for the follow-up delivery-record commit and links.
