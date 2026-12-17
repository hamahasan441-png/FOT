# 11 — V4 Delivery Record

## Branch and commits

- Branch: `feat/v4-agent-intelligence` (created from V3 head `f409868`; base V3 PR #10 remains open review-only against `main`).
- Commit `f5a04fb` — `V4 docs: record W0 discovery and baseline` (W0; also includes later W0 provenance note added in docs commit `5644deb`).
- Commit `3635952` — `V4: add institutional agent intelligence layer, UI and verification guards` (27 files, 7,255 insertions, 8 deletions: core V4 layer, additive existing-file edits, controller/UI, tests, Phase 2.4 guards, CI workflow).
- Commit `5644deb` — `V4 docs: record architecture, security audit, test evidence and final report` (14 files, 573 insertions: 12 V4 docs, W0 provenance note, desktop/phone screenshots).
- Commit `ddc75f0` — `V4 UI: keep Market Observer action reachable below V4 sections` (1 file, 10 insertions, 1 deletion: FlowRow layout fix for existing `P22UiTest` after initial CI failure).
- Docs addendum commit: latest commit on `feat/v4-agent-intelligence` / PR #11 head (adds final CI/PR evidence to `08`, `10`, `11` and related notes; see `git log -1`).
- Repository baseline `main` at V4 start: `14e14f3a82d7f7e63959181c4465dfa1d8083b0e`; V3 head `f409868ed207f11d948d95badf219948253da0e7`.
- PR #11 diff at verified code head `ddc75f0`: 41 changed files, 7,912 additions, 9 deletions, 4 commits (additions/deletions include the branch diff excluding the V3 base).

## Local verification record

- Core tests: `./gradlew :core:p23:test :core:autonomous:test --offline --console=plain` → exit 0, BUILD SUCCESSFUL in 51s; final full rerun after the last `V4Reasoning.kt` edit → exit 0, BUILD SUCCESSFUL in 38s; `:core:p23` 78 tests (13 classes, 0 fail/error/skip), `:core:autonomous` 89 tests (12 classes, 0 fail/error/skip). New `V4AgentIntelligenceTest`: 18 tests pass.
- Targeted app tests: `P23ControllerTest` 5 + `P23UiTest` 3 + `V3IntelligenceUiTest` 7 + `V4IntelligenceTest` 2 + `NavigationAndShellTest` 5 = 22 tests pass, 0 failures/errors/skipped; BUILD SUCCESSFUL in 1m10s.
- Screenshots: `./gradlew :app:recordRoborazziDebug --tests 'com.fot.app.V4ScreenshotsTest' --offline` → exit 0, BUILD SUCCESSFUL in 41s; screenshots at `fot-v4/visual/v4_command_center_desktop.png` (293,828 bytes) and `v4_command_center_phone.png` (184,873 bytes). Final unit run `:app:testDebugUnitTest --tests 'com.fot.app.V4IntelligenceTest' --tests 'com.fot.app.V4ScreenshotsTest' --offline` → exit 0, BUILD SUCCESSFUL in 2m 2s; 2 + 2 tests pass (0 fail/error/skip).
- Regression fix verification (`ddc75f0`): `./gradlew :app:testDebugUnitTest --tests 'com.fot.app.P22UiTest' --tests 'com.fot.app.V4IntelligenceTest' --offline --console=plain` → exit 0, BUILD SUCCESSFUL in 1m 3s; `P22UiTest` 9 tests (0 failure/error/skipped, 11.749 s), `V4IntelligenceTest` 2 tests (0 failure/error/skipped, 17.596 s). Screenshots re-recorded after fix: exit 0, BUILD SUCCESSFUL in 20s; byte sizes unchanged (293,828 / 184,873).
- Debug APK build: `./gradlew :app:assembleDebug --offline --console=plain` → exit 0, BUILD SUCCESSFUL in 20s; APK `app/build/outputs/apk/debug/app-debug.apk` (27,470,663 bytes).
- Guards/verifiers: `python3 tools/phase2/scan_phase2.py` PASS (6/0), `verify_artifacts.py` PASS; phase21 scan PASS (8/0), verify PASS; phase22 scan PASS (7/0), verify PASS; phase23 scan PASS (9/0), verify PASS; phase24 scan PASS (9/0), `tools/phase24/verify_artifacts.py` PASS (12 V4 docs/matrix/A–H/single verdict/delivery/screenshots/preserved artifacts). All exit 0.
- Device/instrumentation/performance: **NOT TESTED** (no emulator/device). R8/release: NOT CONFIGURED/NOT RUN locally.

## PR and CI record

- PR #11: `https://github.com/hamahasan441-png/FOT/pull/11` — "V4: institutional agent intelligence layer (W0–W15, research/paper only)", state `open`, `draft=true`, base `feat/v3-intelligence-evolution` (`f409868`), head `feat/v4-agent-intelligence` (`ddc75f0` at code verification, then docs addendum), `auto_merge=null`, `merged=false`, 41 changed files, additions 7,912, deletions 9, 4 commits at verification. Review-only by design; no merge or auto-merge requested.
- CI workflow: `.github/workflows/android-ci.yml` triggers on push `feat/v4-agent-intelligence`, pull requests whose base is `main` or `feat/v3-intelligence-evolution`, includes Phase 2/2.1/2.2/2.3/2.4 scans and verifiers, P2.3 Python/Go service tests, debug APKs, all-module tests, Roborazzi screenshots, Android lint and `fot-v4/` artifact upload.
- Initial CI run `50082151111` (push event, head `5644deb`, 2026-12-17T14:58:11Z–15:03:59Z): `conclusion=failure`. Steps passed: guard scans/verifiers, Python service tests, Go Bitfinex tests, debug APK builds, artifact upload. Failed step: all-module unit tests — exactly one failing test, `com.fot.app.P22UiTest.researchActionRunsOffMainThreadAndCompletesThroughUi` (`ComposeTimeoutException` waiting 5 s for observation UI). Artifact `fot-p2.2-android-artifacts` (artifact id 17129393399) was downloaded and its JUnit XML parsed: 1 failing XML file, all other test results passed. Root cause reproduced locally: V4 sections above Market Observer pushed the observe button offscreen and `performScrollTo()` scrolled the nested horizontal `QuantActionRow` instead of the vertical destination scroll. Fix commit `ddc75f0` changed Market Observer's action row to a wrapping `FlowRow`; existing test unchanged. Local verification: `P22UiTest` 9/0 and `V4IntelligenceTest` 2/0 pass.
- Final code CI run `50086009108` (push event, head `ddc75f0`, created 2026-12-17T15:15:58Z): `status=completed`, `conclusion=success`, completed `2026-12-17T15:24:43Z`; URL `https://github.com/hamahasan441-png/FOT/actions/runs/50086009108`. All steps passed: Phase 2/2.1/2.2/2.3/2.4 guards/verifiers; P2.3 Python tests; Go Bitfinex adapter tests; debug APK build; all-module unit/Room/outbox/API/security/core/navigation tests (success 15:22:52Z, including `P22UiTest`); Roborazzi screenshot recording (success 15:23:17Z); Android lint (success); artifact upload.
- PR-event CI run `50086017967` (pull_request event for PR #11, same head `ddc75f0`, created 2026-12-17T15:16:00Z): `status=completed`, `conclusion=success`, completed `2026-12-17T15:23:10Z`; URL `https://github.com/hamahasan441-png/FOT/actions/runs/50086017967`.
- The docs-only addendum commit after `ddc75f0` triggers a further CI run on PR #11; it changes Markdown evidence only and guards/verifier were rerun locally before pushing.
- Note: V3 PR #10 (`feat/v3-intelligence-evolution` → `main`) remains open; V4 is stacked and does not alter `main` directly.

## Rollback

1. Do not merge the V4 PR, or on a fresh branch revert the V4 commits in reverse order (docs addendum, `ddc75f0` UI fix, `5644deb` docs, `3635952` implementation/UI/tests/guards, W0 `f5a04fb`). Because V4 is stacked on V3, reverting the V4 commits restores the V3-head baseline `f409868`; reverting to `f5a04fb` restores the baseline including the W0 document.
2. No existing templates, user research records, paper sessions, charts or historical data were deleted or migrated destructively. V4 memory uses existing `research_memory.json` with additive defaulted fields; removing V4 code leaves V3/P2.3 stores readable. Back up `filesDir/p2.3/` and `filesDir/p2.2/` before reverting if new V4 memory/version records must be preserved.
3. Canonical baseline: `main` at `14e14f3a82d7f7e63959181c4465dfa1d8083b0e` (or V3 branch head `f409868`). Rollback does not require any data deletion.
