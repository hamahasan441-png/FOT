# FOT Phase 2 — Android Foundation and Visual Design System

| Field | Value |
|---|---|
| Phase | Phase 2 (authorized by owner prompt “PROMPT 02 — FOT ANDROID FOUNDATION, VISUAL DESIGN SYSTEM & VERIFIED GITHUB DELIVERY”, 2026-12-16) |
| Branch | `feat/p2-android-foundation-design-system` (from `main` at P1 merge `de9dbaf`) |
| Baseline | AGP 8.13.2 · Gradle 8.14.9 · Kotlin 2.2.21 · KSP 2.2.21-2.0.5 · Compose BOM 2025.12.01 · compileSdk/targetSdk 36 · minSdk 24 · Java 17 bytecode · JDK 21 build toolchain |
| Boundary | Synthetic/demo data only. No live market data, no broker connectivity, no real-money execution, no real AI decisioning, no conventional login. |
| Decisions | All 20 D13 decisions remain **UNDECIDED**. See `02_DECISION_IMPACT_RECORDS.md`. |
| Evidence date | 2026-12-16 (UTC) |

> Phase 2 is **not** owner-approved by this work. The PR stays open for owner review. Phase 3 has not been started.

## What is in this folder

| File | Contents |
|---|---|
| `01_P2_IMPLEMENTATION_REPORT.md` | Files added/modified, architecture decisions, visual artifacts, test results, benchmark results, unresolved decisions, known limitations, commit SHA record |
| `02_DECISION_IMPACT_RECORDS.md` | Impact records for D13-05, D13-08, D13-09, D13-13 plus baseline, toolkit, install-identity and Play signing assumptions |
| `03_ARCHITECTURE_AND_ADRS.md` | Module map, dependency direction, data ownership, ADR list |
| `04_SECURITY_THREAT_MODEL.md` | Assets, trust boundaries, threats and mitigations, residual risk |
| `05_INSTALL_IDENTITY_AND_REGISTRATION_CONTRACT.md` | No-login install identity lifecycle, typed wire/domain contracts, LOCAL_MOCK adapter, revocation and recovery design |
| `06_DESIGN_SYSTEM_AND_SCREEN_INVENTORY.md` | Visual identity, tokens, component library, 25-screen inventory with states/navigation/accessibility, responsive behavior |
| `07_CHART_RENDERER_SPIKE_REPORT.md` | Methodology, environment, raw benchmark status, capability/licence/maintenance analysis, recommendation only (D13-05 UNDECIDED) |
| `08_TEST_AND_VERIFICATION_REPORT.md` | Exact commands, environment, pass/fail results, limitations, device/emulator status |
| `09_TRACEABILITY_MATRIX.md` | Phase 2 requirements, D12 acceptance criteria, deliverables → evidence, with honest statuses |
| `10_DELIVERY_RECORD.md` | Git commits, push, PR status (blocked: no GitHub auth), CI run 1 failure + workflow fix, verification evidence pointer |
| `visual/screens/phone/` | 29 rendered PNGs: 25 canonical screens + Plan tab of SCR-02 + More hub + phone shell + Settings high-contrast variant |
| `visual/screens/tablet/` | 14 rendered PNGs: shell + 10 high-fidelity screens + Workspace Intelligence/Plan tabs + Decision Replay + Settings at 1280×800 mdpi |
| `visual/boards/` | Rendered design boards: brand identity, component library, UI states |
| `visual/brand/` | 512 px app icon masters (square and round) |

Screenshots are genuine renders of the Compose UI captured by Robolectric native graphics + Roborazzi (`./gradlew :app:recordRoborazziDebug --tests '*ScreenshotsTest*'`). They are not mockup drawings or prose.

## How to reproduce

```bash
export JAVA_HOME=/path/to/jdk-21 ANDROID_HOME=/path/to/android-sdk
./gradlew :app:assembleDebug :spike:chartbench:assembleDebug
./gradlew testDebugUnitTest
./gradlew :app:recordRoborazziDebug --tests '*ScreenshotsTest*'
./gradlew :app:lintDebug
python3 tools/phase2/scan_phase2.py
python3 tools/phase2/verify_artifacts.py
python3 fot-p1/tools/validate_p1.py
```

Rendered screenshots are written to `app/build/outputs/roborazzi/`. The chart benchmark harness app is `spike/chartbench/` (debug APK at `spike/chartbench/build/outputs/apk/debug/chartbench-debug.apk`).

## Status at a glance

| Area | Status | Note |
|---|---|---|
| Android project, 17-module architecture, 25 screens + More hub | IMPLEMENTED + BUILT | Debug APK builds; rendered screenshots captured for all 25 screens |
| Visual identity, tokens, component library, states | IMPLEMENTED + RENDERED + TESTED | Contrast tests (6) pass; design boards rendered |
| Room/DataStore/Keystore/outbox/API/diagnostics foundations | IMPLEMENTED + JVM-UNIT TESTED | 76 core tests pass (Room migration tests on Robolectric SQLite) |
| Navigation, responsive shell, UI states, manifest/backup checks | IMPLEMENTED + ROBOLECTRIC TESTED | 15 logic UI tests pass |
| Chart renderer spike harness (Vico, MPAndroidChart, Lightweight Charts) | BUILT, NOT BENCHMARKED | Harness APK builds; **on-device benchmark metrics = NOT TESTED** (no emulator/device or system image in this environment) |
| On-device / emulator / instrumentation verification | NOT TESTED | No emulator package, system image or device available; no on-device Keystore/WorkManager/backup run |
| GitHub push, PR, CI | Branch pushed (`ac0f9902`); PR creation blocked (API 401, no auth); CI run 1 failed at SDK setup, workflow fixed in delivery commit | See `10_DELIVERY_RECORD.md` and final handoff; PR left open for owner review |
