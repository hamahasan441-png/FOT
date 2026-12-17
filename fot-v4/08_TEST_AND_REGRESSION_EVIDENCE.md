# 08 — Test and Regression Evidence (W14)

> **Dated addendum — 2026-12-17T17:30:10Z (candidate commit `3335161a40aac2f000c86754433c00302e6cba05`):** The W14 results below are preserved as historical evidence on the earlier V4 head. Current local candidate results observed on `3335161`: `./gradlew :core:p23:test :core:autonomous:test --console=plain` exited 0 (BUILD SUCCESSFUL 44s): `:core:p23` 14 classes / 88 tests, `:core:autonomous` 12 classes / 89 tests, 0 failures/errors/skipped, including new `RiskFreshnessHardeningTest` 6 tests and updated V4/registry/hardening tests; targeted app tests `./gradlew :app:testDebugUnitTest --tests 'com.fot.app.P23ControllerTest' --tests 'com.fot.app.V4IntelligenceTest' --tests 'com.fot.app.P22ControllerTest' --console=plain` exited 0 (BUILD SUCCESSFUL 2m14s, 14 tests, 0 failures/errors/skipped). Candidate-commit CI is **NOT_TESTED** (not pushed); historical V4 head `dc54f31` CI runs `50088779340` and `50088791112` completed success, and `main` `8bc81ce` run `50085726133` completed success. Full commands, guard results and limitations are in `fot-v4/12_CURRENT_STATE_ADDENDUM.md`.

All results below were actually observed on the cloud Linux JVM environment (JDK 21, Gradle offline cache, Android SDK platform 36). No Android emulator or physical device is available; device testing is **NOT TESTED**.

## 1. Core module tests

Command:

```text
./gradlew :core:p23:test :core:autonomous:test --offline --console=plain
```

Result: exit `0`, `BUILD SUCCESSFUL in 51s` (24 actionable tasks: 3 executed, 21 up-to-date). A final full rerun after the last `V4Reasoning.kt` display-helper edit also exited `0` (`BUILD SUCCESSFUL in 38s`) with the same XML counts below.

Parsed JUnit XML after the run:

| Module | Test classes | Tests | Passed | Failed | Errors | Skipped |
|---|---:|---:|---:|---:|---:|---:|
| `:core:p23` | 13 | 78 | 78 | 0 | 0 | 0 |
| `:core:autonomous` | 12 | 89 | 89 | 0 | 0 | 0 |

Notes:
- Baseline before V4 edits (recorded in `00_DISCOVERY_AND_BASELINE.md`): `:core:p23` 60 tests, `:core:autonomous` 89 tests, all pass.
- New `V4AgentIntelligenceTest` has 18 tests, all pass in 3.444 s (total class time), covering risk fail-closed/dynamic paper context/precedence/state machine, data-quality and adversarial abstain, reasoning/conflict/calibration, hypothesis validation/dedup/priority/generation, regime/provenance, experiment spec/metrics, 12 gates/lifecycle/archive/bounded optimizer, memory V2, tool allowlist/capabilities, AI offline boundary, bounded loop, and deterministic repeat cycle.
- Existing `MasterTraderTest`, `AgentToolRegistryTest`, `RiskContextHardeningTest`, `ToolRegistryHardeningTest`, all P2.3/V3 core tests and all `:core:autonomous` (paper, execution, WFO, hypothesis, templates, etc.) pass unchanged.

## 2. Targeted Android app regression/UI tests

Command:

```text
./gradlew :app:testDebugUnitTest \
  --tests 'com.fot.app.P23ControllerTest' \
  --tests 'com.fot.app.P23UiTest' \
  --tests 'com.fot.app.V3IntelligenceUiTest' \
  --tests 'com.fot.app.V4IntelligenceTest' \
  --tests 'com.fot.app.NavigationAndShellTest' \
  --offline --console=plain
```

Result: exit `0`, `BUILD SUCCESSFUL in 1m 10s` (239 actionable tasks: 1 executed, 238 up-to-date).

Parsed JUnit XML for run classes:

| Test class | Tests | Failures | Errors | Skipped | Time (s) |
|---|---:|---:|---:|---:|---:|
| `P23ControllerTest` | 5 | 0 | 0 | 0 | 5.039 |
| `P23UiTest` | 3 | 0 | 0 | 0 | 1.403 |
| `V3IntelligenceUiTest` | 7 | 0 | 0 | 0 | 22.828 |
| `V4IntelligenceTest` | 2 | 0 | 0 | 0 | 20.893 |
| `NavigationAndShellTest` | 5 | 0 | 0 | 0 | 11.979 |
| **Total** | **22** | **0** | **0** | **0** | — |

`V4IntelligenceTest` includes a real controller cycle, active simulated paper session risk bridge, memory filter query verification, bounded loop, bounded optimizer + immutable draft creation, and the Robolectric Compose test exercising all seven views, cycle action, timeline/trace/specialist filters and Memory Explorer updates. Existing assertions of 10 `QuantDestination` entries and 24 tools remain green.

**Regression found by initial CI and fixed (`ddc75f0`):** initial CI run `50082151111` failed only `P22UiTest.researchActionRunsOffMainThreadAndCompletesThroughUi` (timeout waiting for observation text). The V4 sections placed above Market Observer pushed `quant_action_observe` offscreen; `performScrollTo()` scrolled the nested horizontal `QuantActionRow` instead of the vertical destination scroll, so the touch click missed. Fix: Market Observer's action row uses a wrapping `FlowRow` (no nested horizontal scroll), so `performScrollTo()` reaches the button. The existing test was not modified. Local verification after fix: `./gradlew :app:testDebugUnitTest --tests 'com.fot.app.P22UiTest' --tests 'com.fot.app.V4IntelligenceTest' --offline --console=plain` → exit `0`, `BUILD SUCCESSFUL in 1m 3s`; `P22UiTest` 9 tests (0 failures/errors/skipped, 11.749 s), `V4IntelligenceTest` 2 tests (0 failures/errors/skipped, 17.596 s). Screenshots re-recorded after the fix (exit `0`, `BUILD SUCCESSFUL in 20s`; identical dimensions/sizes). The full all-module CI test step then passed in run `50086009108`.

## 3. V4 screenshot recording

Command:

```text
./gradlew :app:recordRoborazziDebug --tests 'com.fot.app.V4ScreenshotsTest' --offline
```

Result: exit `0`, `BUILD SUCCESSFUL in 41s`. Generated:
- `app/build/outputs/roborazzi/v4_command_center_desktop.png` (293,828 bytes)
- `app/build/outputs/roborazzi/v4_command_center_phone.png` (184,873 bytes)

Copied to `fot-v4/visual/v4_command_center_desktop.png` and `fot-v4/visual/v4_command_center_phone.png`. Phone test also asserts no exact standalone `LIVE` text.

Additional final unit run (non-recording): `./gradlew :app:testDebugUnitTest --tests 'com.fot.app.V4IntelligenceTest' --tests 'com.fot.app.V4ScreenshotsTest' --offline --console=plain` → exit `0`, `BUILD SUCCESSFUL in 2m 2s`; `V4IntelligenceTest` 2 tests (0 failure/error/skipped, 29.108 s), `V4ScreenshotsTest` 2 tests (0 failure/error/skipped, 1.460 s).

## 4. Build and guards

- Debug APK: `./gradlew :app:assembleDebug --offline --console=plain` → exit `0`, `BUILD SUCCESSFUL in 20s`; `app/build/outputs/apk/debug/app-debug.apk` built (27,470,663 bytes).
- Phase 2 scan: PASS (6 passed, 0 failed); Phase 2 verifier: PASS.
- Phase 2.1 scan: PASS (8 passed, 0 failed); Phase 2.1 verifier: PASS.
- Phase 2.2 scan: PASS (7 passed, 0 failed); Phase 2.2 verifier: PASS.
- Phase 2.3 scan: PASS (9 passed, 0 failed); Phase 2.3 verifier: PASS.
- Phase 2.4 (V4) scan `python3 tools/phase24/scan_phase24.py`: PASS (9 passed, 0 failed) — secret scan, no-live-execution, no-duplicate-engines, risk fail-closed, probability/AI honesty, contracts/evolution/memory/tools, required files/docs/visuals, UI/destinations/workflow, no placeholders.
- Phase 2.4 (V4) verifier `python3 tools/phase24/verify_artifacts.py`: PASS — 12 V4 docs, W0–W15 matrix, A–H report, single verdict, delivery record, screenshots and preserved prior artifacts verified.
- CI result: push run `50086009108` on head `ddc75f0` completed **success** at `2026-12-17T15:24:43Z`; pull-request run `50086017967` on the same head also completed **success** at `2026-12-17T15:23:10Z`. Steps passed: Phase 2/2.1/2.2/2.3/2.4 guard scans and artifact verifiers; Python service tests; Go Bitfinex public adapter tests; debug APK builds; all-module unit/Room/outbox/API/security/core/navigation tests (including `P22UiTest`); Roborazzi screenshot recording; Android lint; artifact upload. Initial run `50082151111` on earlier head `5644deb` failed only in the unit-test step (`P22UiTest` timeout described in section 2); fixed in `ddc75f0`. Details in `11_DELIVERY_RECORD.md`.

## 5. Not run locally / limitations

- Full all-module debug unit/UI tests, `:app:lintDebug`, Python/Go service tests and release build/R8 were not run locally in the V4 turn; the full pipeline (guards, service tests, debug APK builds, all-module tests, screenshot recording, lint) ran and passed in CI run `50086009108` / `50086017967`. Release/R8 remains NOT CONFIGURED/NOT TESTED.
- Physical-device/emulator tests, performance/soak/memory/battery benchmarks, Android instrumentation and live provider tests: **NOT TESTED**.
- No test counts are estimated; only XML-parsed values above are reported.
