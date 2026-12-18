# G01 Delivery Record — Visual Regression Gate

**Package:** G01 (`08_MASTER_ROADMAP.md` Wave 0, no dependencies, no owner decision)
**Branch / base:** `freebuff/52cab19bfae8d876e4508b0c` / `3ed4c25` (`main`, 2026-12-18)
**Re-baseline record (09 §4):** Re-ran the G01 prompt §5 commands on `3ed4c25` on 2026-12-18. Output matched the recorded baseline exactly (`captureRoboImage` count 3; qualifiers `w390dp-h844dp-xhdpi`, `w411dp-h659dp-xhdpi`, `w412dp-h915dp-xhdpi` x12, `w1280dp-h800dp-mdpi` x4, `w1280dp-h800dp-xhdpi` x4; CI ran `recordRoborazziDebug` only). Sections 3–5 and 17 needed no change; this note records the re-baseline.
**PR:** see the draft PR opened from this branch (Evidence Report is the PR description).

## 1. Scope delivered

| G01 prompt §6 item | Delivered |
|---|---|
| 1. Move output to a committed baseline directory via one helper constant; all capture sites use it | `app/src/test/screenshots/`; constant `FOT_SCREENSHOT_BASELINE_DIR` in `ScreenshotSupport.kt`; both capture helpers (`captureFot`, `captureFotAfter`) go through `fotBaselinePath`; no other `captureRoboImage` call sites exist. |
| 2. Shared `@Config`/qualifier matrix helper with 7 windows and font scales 1.0/1.3/2.0 (2.0 on phone only) | `ScreenshotMatrix.kt`: 7 windows, font scales 1.0/1.3/2.0; 2.0 only on the 3 phone windows (`w360dp-h800dp`, `w412dp-h915dp`, `w915dp-h412dp`); applied per parameter with `RuntimeEnvironment.setQualifiers` + `setFontScale` (Robolectric's supported per-test configuration API; a `@Config` annotation cannot vary per parameterized case). |
| 3. Apply matrix to existing Institutional, Quant OS and terminal screenshot tests; no new screens | Matrixed existing scenarios: `P21PhoneScreenshotsTest` (8), `P21TabletScreenshotsTest` (4) — terminal; `P22PhoneScreenshotsTest` (9), `P22TabletScreenshotsTest` (4), `V3IntelligenceScreenshotsTest` (2), `V4ScreenshotsTest` (2) — Quant OS; `P231InstitutionalScreenshotsTest` (12) — Institutional. No screen or composable was added. No layout or production code was changed. |
| 4. Roborazzi compare options with a small documented change threshold | `FOT_SCREENSHOT_CHANGE_THRESHOLD = 0.0005f` (0.05% of pixels) passed as `RoborazziOptions.CompareOptions(changeThreshold = ...)`; Roborazzi's default `SimpleImageComparator(maxDistance = 0.007F)` filters per-pixel anti-aliasing noise. Documented in `ScreenshotSupport.kt` and §4 below. |
| 5. CI: verify instead of record; upload diff images on failure; manual `workflow_dispatch` re-record input | `.github/workflows/android-ci.yml`: `verifyRoborazziDebug --tests '*ScreenshotsTest*'` runs by default; `recordRoborazziDebug` runs only when `workflow_dispatch` input `record_baselines=true`; failure uploads `fot-roborazzi-diff` (`app/build/outputs/roborazzi/`, `app/build/reports/roborazzi/`); manual record uploads `fot-roborazzi-baselines` (`app/src/test/screenshots/`) and never commits or pushes. Permissions remain `contents: read`. |
| 6. Document baseline update procedure | §5 below. |

No production UI, engine, schema or dependency changed. `app/build.gradle.kts` only sets `roborazzi { outputDir.set(file("src/test/screenshots")) }`.

## 2. Baseline naming and location

- Directory: `app/src/test/screenshots/` (committed; not ignored by `.gitignore`).
- Naming contract: `<test-class>__<scenario>__<window>__fs<scale>.png`
  Example: `P21PhoneScreenshotsTest__p21_focus_phone__w412dp-h915dp__fs1.0.png`.
- Roborazzi `_compare.png` / `_actual.png` diff outputs stay under `app/build/outputs/roborazzi/` (not committed).
- Missing baseline: `verifyRoborazziDebug` fails with `CaptureResult.Added`; it never auto-records.

## 3. Matrix applied

| Window qualifier | Window class (`10 §2.1`) | Density in baseline | Font scales |
|---|---|---|---|
| `w360dp-h800dp` | Compact (small phone) | xhdpi | 1.0, 1.3, 2.0 |
| `w412dp-h915dp` | Compact (typical phone) | xhdpi | 1.0, 1.3, 2.0 |
| `w915dp-h412dp` | Expanded width, compact height (phone landscape) | xhdpi | 1.0, 1.3, 2.0 |
| `w673dp-h841dp` | Medium (foldable, unfolded) | mdpi | 1.0, 1.3 |
| `w840dp-h1280dp` | Expanded (tablet portrait) | mdpi | 1.0, 1.3 |
| `w1280dp-h800dp` | Large (tablet landscape / small laptop) | mdpi | 1.0, 1.3 |
| `w1920dp-h1080dp` | Extra-large (desktop windowing / external display) | mdpi | 1.0, 1.3 |

17 matrix entries per scenario (7 x {1.0, 1.3} + 3 phone x {2.0}).

| Test class | Scenarios | Entries per scenario | Baselines |
|---|---:|---:|---:|
| `P21PhoneScreenshotsTest` | 8 | 17 | 136 |
| `P21TabletScreenshotsTest` | 4 | 17 (2 skipped, F-G01-01) | 66 |
| `P22PhoneScreenshotsTest` | 9 | 17 | 153 |
| `P22TabletScreenshotsTest` | 4 | 17 | 68 |
| `P231InstitutionalScreenshotsTest` | 12 | 17 | 204 |
| `V3IntelligenceScreenshotsTest` | 2 | 17 | 34 |
| `V4ScreenshotsTest` | 2 | 17 | 34 |
| `PhoneScreenshotsTest` (P2 fixture screens) | 29 | 1 (base `w412dp-h915dp-xhdpi`, fs1.0) | 29 |
| `TabletScreenshotsTest` (P2 fixture screens) | 14 | 1 (base `w1280dp-h800dp-mdpi`, fs1.0) | 14 |
| `BrandAndStatesScreenshotsTest` (P2 boards) | 3 | 1 (base `w412dp-h915dp-xhdpi`, fs1.0) | 3 |
| **Total committed PNGs** | | | **741** |

The three P2 fixture suites are not part of the Institutional, Quant OS or terminal surfaces named in G01 §6.3; they are still gated by `verifyRoborazziDebug` at their existing qualifiers so every existing screenshot test has a committed baseline.

`P231InstitutionalUiTest`'s 12 `shot_*` tests moved to `P231InstitutionalScreenshotsTest`, and `V3IntelligenceUiTest`'s 2 `shot_*` tests moved to `V3IntelligenceScreenshotsTest`, so the `--tests '*ScreenshotsTest*'` filter covers every capture and each runs over the matrix. All functional tests stay in their original classes and unchanged. This is a move, not a deletion; no assertion was weakened.

## 4. Compare threshold

- `changeThreshold = 0.0005f` (maximum 0.05% of pixels different). For the smallest baseline (`w412dp-h915dp` at xhdpi, 824 x 1830 px) this allows at most ~754 pixels of noise.
- Roborazzi's `DefaultImageComparator` is `SimpleImageComparator(maxDistance = 0.007F)`, which already ignores per-pixel colour differences below that distance (anti-aliasing range). The threshold only tolerates a small count of remaining changed pixels.
- A layout shift of 1 px changes far more than 0.05% of pixels and fails verify (proof run in §7).
- Baselines must be recorded on the CI runner image (`10 §6.1`); the committed set was recorded with JDK 21 (Temurin) and Robolectric 4.16.1 native graphics on Linux x86_64 and verified with the same environment.

## 5. Baseline update procedure

1. Change UI or test code on a branch and open a PR. CI runs `verifyRoborazziDebug`; a mismatch fails the build and uploads `fot-roborazzi-diff` with `*_compare.png` and `*_actual.png` images plus the Roborazzi report.
2. Review the diff images to confirm every pixel change is intended (checklist in `10_QA_FRAMEWORK.md` §6.6).
3. To record on the CI runner image, open **Actions → Android CI → Run workflow**, choose the branch, set `record_baselines=true`, and run. The workflow runs `./gradlew :app:recordRoborazziDebug --tests '*ScreenshotsTest*'` and uploads the resulting `app/src/test/screenshots/` as the `fot-roborazzi-baselines` artifact. It does not commit, push or change repository permissions.
4. Download the artifact, replace only the changed baseline PNGs in `app/src/test/screenshots/`, and commit them as a separate commit with a diff-review note (which screens changed, why, and the before/after for each defect fixed, per `10 §6.3`). Do not mix a re-record with a code commit.
5. Do not run `recordRoborazziDebug` locally and commit the result as the source of truth; local fonts/rendering may differ from the runner. Never add a `roborazzi.test.record=true` default to `gradle.properties`.
6. For a local check only (not for committing baselines): `./gradlew :app:verifyRoborazziDebug --tests '*ScreenshotsTest*'`.

## 6. CI behaviour

- Default PR/push: `./gradlew :app:verifyRoborazziDebug --tests '*ScreenshotsTest*' --console=plain` replaces the old record step.
- Failure: `fot-roborazzi-diff` artifact with compare/actual images and `app/build/reports/roborazzi/`.
- `workflow_dispatch` input `record_baselines` (boolean, default false): when true, records and uploads `fot-roborazzi-baselines`; no commit or push.
- Existing build, unit-test, guard-scan, Python/Go service, lint and artifact-upload steps are unchanged. Permissions stay `contents: read`.

## 7. Gate self-test (proof run) and final CI run

- Proof run: an intentional 1-px rendering change (`graphicsLayer { translationX = 1f }` on the screenshot root in test-only `ScreenshotSupport.kt`) was committed on the branch as `3868065`. GitHub Actions run `50259211508` (run 53, head `3868065`, PR #15) completed with conclusion `failure`: unit tests passed, step `Verify rendered screenshots (Roborazzi)` failed, and step `Upload Roborazzi diff images` succeeded with artifact `fot-roborazzi-diff` (320,231,471 bytes). The change was then reverted in a separate commit.
- Final green run: recorded in the PR #15 Evidence Report with its run ID and conclusion copied from GitHub.
- Local verification (same workspace, Linux x86_64, Temurin JDK 21, Android SDK platform 36/build-tools 36): `./gradlew :app:verifyRoborazziDebug --tests '*ScreenshotsTest*'` → **BUILD SUCCESSFUL in 5 m 15 s**; 743 screenshot test cases, 0 failures, 2 skipped (F-G01-01). Local full record run → 3 m 54 s (743 cases, 2 failed before the F-G01-01 skip was added; baselines for the other 741 cases + the two blank outputs removed). These are JVM/Robolectric timings, not device measurements.

## 8. Layout findings at new matrix sizes (not fixed here; inputs for D/N/C)

Static review of the recorded baselines (representative samples of the new windows/font scales). These are recorded as findings only; G01 excludes layout fixes.

| ID | Severity | Where | Finding | Suggested owner |
|---|---|---|---|---|
| F-G01-01 | High (crash) | `ChartPaneView.kt:449` `coerceIn` | `IllegalArgumentException: Cannot coerce value to an empty range: maximum -20.0 is less than minimum 4.0` when both side panels are open at `w673dp-h841dp` (`p21_workspace_tablet` at fs1.0 and fs1.3). The screenshot cannot render; the two new matrix cases are skipped with the reason in `ScreenshotMatrix.knownRenderFailures` and recorded here. | N03 / C01 / D05 |
| F-G01-02 | High (clipping) | Institutional Terminal at `w360dp-h800dp` fs2.0 (`P231InstitutionalScreenshotsTest__p231_desktop_01_trading_focus__w360dp-h800dp__fs2.0.png`) | Chart badges (`FOREX · SYNTHETIC`, `DATA DE...`) and toolbar labels clip at the right edge; analytics panel title wraps one character per line (`TRA / DIN / G ...`); bottom navigation labels overlap; chart level labels overprint. | D02 / D05 / N03 |
| F-G01-03 | High (overlap) | Terminal at `w915dp-h412dp` fs2.0 (`P21PhoneScreenshotsTest__p21_workspace_phone__w915dp-h412dp__fs2.0.png`) | Toolbar chips clip (`1H`, `Re...`); the chart pane is squeezed between open panels; stop/target/entry labels and price-axis labels overlap; panel text clips. | D05 / N03 / C01 |
| F-G01-04 | Medium (clipping) | Quant OS at `w360dp-h800dp` fs2.0 and `w412dp-h915dp` fs1.0 (`P22*ScreenshotsTest__*__w360dp-h800dp__fs2.0.png`, `V4ScreenshotsTest__v4_command_center_phone__w412dp-h915dp__fs1.0.png`) | Destination/mode chip rows and the synthetic-demo banner clip horizontally; `FOT QUANT OS` header and right-hand chips are cut off; button rows overflow at 2.0 scale. | D02 / D05 / N03 |
| F-G01-05 | Medium (legibility) | Chart labels at every size, e.g. `P21PhoneScreenshotsTest__p21_focus_phone__w1920dp-h1080dp__fs1.0.png` | Existing chart defects remain visible in baselines: time axis prints day-index labels (`97d 06:00`), level labels overprint and clip against the price axis, and axis text is below the proposed 10sp minimum at 2.0 scale. | C01 / D02 |

No functional assertion failed at any new size except F-G01-01. All other 741 cases rendered and compared unchanged on re-verify.

## 9. Repository size growth

- Baseline directory: **741 PNG files, 103,296,280 bytes = 98.5 MiB (103.3 MB)** at the time of recording (`du -sh` reports 101 MB on disk).
- Largest single baseline: `P21TabletScreenshotsTest__p21_multichart_tablet__w412dp-h915dp__fs2.0.png` at 312,418 bytes (305 KB); no file approaches GitHub's 100 MB limit.
- Comparison/diff images are not committed (`app/build/` is ignored).

## 10. Guard scans and tests

Run on the final commit content (commands in `10_QA_FRAMEWORK.md` §8), local Linux x86_64, Temurin JDK 21, Android SDK platform 36/build-tools 36:

- `tools/phase2..24/scan_*.py`, `verify_artifacts.py`, `fot-p1/tools/validate_p1.py`: all **PASS** (phase2 6/6, phase21 8/8, phase22 7/7, phase23 9/9, phase24 9/9; all artifact verifiers PASS).
- `python3 tools/v5/contrast_check.py`: **PASS**.
- `./gradlew :app:verifyRoborazziDebug --tests '*ScreenshotsTest*'`: **BUILD SUCCESSFUL in 5 m 15 s**, 743 cases, 0 failed, 2 skipped (F-G01-01).
- `./gradlew testDebugUnitTest ...` (the CI unit-test task list): `:app:testDebugUnitTest` passed; `:core:autonomous:test` passed; `:core:p23:test` had one failure in `BoundedToolInputTest.cancelledOrFailingSerializationNeverExecutesOrLeaksExecutorCapacity` (line 338, untouched module; timing-sensitive test) and passed on isolated rerun (`:core:p23:test --tests '*BoundedToolInputTest*'` → BUILD SUCCESSFUL) and full module rerun (`:core:p23:test` → BUILD SUCCESSFUL). Remaining modules (`:services:gateway:test`, `:core:common:test`, `:core:model:test`, `:core:charts:test`, `:core:indicators:test`, `:core:strategy:test`, `:core:marketdata:test`, `:core:intelligence:test`, `:core:fixtures:test`, `:core:network:test`) all passed (BUILD SUCCESSFUL in 1 m 32 s).
- Android SDK lint/assemble: not run locally beyond compilation of app/unit-test sources; the CI workflow runs `:app:assembleDebug`, `:app:lintDebug` and the full unit-test list. Device/emulator visual or performance checks: **NOT TESTED** (no device; G01 is a JVM/Robolectric gate, not a device visual acceptance).
