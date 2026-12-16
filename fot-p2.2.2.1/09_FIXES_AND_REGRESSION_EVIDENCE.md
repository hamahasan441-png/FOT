# FOT P2.2.2.1 — Fixes and Regression Evidence

Date: 2026-12-16
Branch: `audit/p2-2-2-1-final-acceptance`
Base: `bf39abff9f984775a1483019c0848ae1ec69974d`

## 1. Method

For each defect: reproduce or construct the failing case, add a regression test that fails before the fix, apply the smallest safe fix, then rerun the focused test and the full suite. Device-found defects P2221-09 and P2221-10 were reproduced on the Android emulator before the fix.

## 2. Defects and fixes

| ID | Defect | Smallest safe fix | Regression test | Status |
|---|---|---|---|---|
| P2221-01 | Deleted user template could be resurrected from history on restart. | `TemplateOs`: skip recovery when newest snapshot has `source == "DELETE"`; keep undo. | `TemplateHardeningTest.deletedUserTemplateIsNotResurrectedOnRestartAndCanStillBeUndone` | FIXED AND TESTED |
| P2221-02 | Corrupt JSON store could be overwritten without a recoverable backup; newer schema could be destroyed by older app. | `JsonFileStore`: timestamped `.corrupt-*` backup; warning includes backup path; block writes on unsupported schema, backup failure or non-regular file; allow save after clean backup; temp cleanup. | `PaperHardeningTest.corrupt_paper_store_is_quarantined_before_overwrite_and_newer_schema_blocks_writes` | FIXED AND TESTED |
| P2221-03 | Legacy risk-policy migration lacked explicit audit entry and note for effective exposure limit. | `PaperTradingEngine`/`PaperRiskPolicy`: record `MIGRATION` audit entry; missing-policy note names legacy 1000% default and effective `maxExposurePct`; use migrated policy in `riskPct`. | `PaperHardeningTest.new_engine_with_legacy_policy_records_explicit_migration_audit_and_missing_policy_note` | FIXED AND TESTED |
| P2221-04 | Explicit paper requested quantity returned full risk budget as risk amount. | `RiskEngine`: `riskAmount = qty * riskPerUnit`; keep budget only for sizing checks. | `HardeningRiskTest.explicit_requested_quantity_reports_actual_risk_amount_not_full_budget` | FIXED AND TESTED |
| P2221-05 | Newer root template schema/future entries were not backed up and blocked; oversized import was accepted. | `ChartTemplates`: back up newer root/entry data; skip unsupported entries; block writes when newer root schema is present; enforce `MAX_IMPORT_CHARS = 256 * 1024` with `IMPORT_TOO_LARGE`. | `ChartTemplatesTest.newerRootSchemaIsBackedUpAndOlderAppCannotOverwriteIt`, `newerTemplateEntryIsBackedUpAndBlocksOlderAppOverwrite`, `oversizedTemplateImportIsRejectedWithoutChangingTheLibrary` | FIXED AND TESTED |
| P2221-06 | Installation identity metadata write used delete-before-rename. | `InstallIdentity`: temp file then `Files.move(..., ATOMIC_MOVE)` with `REPLACE_EXISTING` fallback; clean temp files. | `SecurityFoundationTest.file_state_store_write_failure_preserves_existing_metadata` | FIXED AND TESTED |
| P2221-07 | Paper save failures could be hidden after actions/reset; session did not switch when chart symbol/timeframe changed. | `PaperTradingEngine`/`AutonomousController`: Boolean snapshot callback, `lastPersistWarning`, `PERSIST_WARNING`, warning propagation; save old session archive before switch and abort on failure; reset saves fresh snapshot first. | `P22HardeningControllerTest.paperStartOrLoadSwitchesSessionWhenChartSymbolOrTimeframeChanges`, `paperPersistenceFailureIsReportedAndResetDoesNotClaimSuccess` | FIXED AND TESTED |
| P2221-08 | Background controller actions wrote Compose state off the main thread. | `AutonomousController.publish`: post state update to main `Handler`/`Looper` when off main, direct call when on main; `QuantOsScreen` uses `AtomicBoolean` `compareAndSet` busy guard. | `P22HardeningControllerTest.controllerPublishesUiStateOnMainThreadWhenCalledFromBackground` | FIXED AND TESTED |
| P2221-09 | Bottom-bar Workspace tab stayed on More after visiting More (device). | `FotApp.navigateTop`: for Workspace, pop back to existing terminal entry; fallback uses `launchSingleTop`. | `NavigationAndShellTest.bottomBarWorkspaceReturnsToTerminalAfterMoreHub` (failed at line 83 before fix; passed after) | FIXED AND TESTED; emulator verified |
| P2221-10 | Opening Quant OS from Workspace on a short phone crashed in `ChartPaneView.drawLabel` range clamp (device). | `ChartPaneView`: zero/negative Canvas draw guard; `drawLabel` early return for size <= 4f/10f and `maxY >= 8f`; `ChartTerminalScreen`: adaptive compact panel height, hide below 48.dp. | `SmallHeightChartRenderTest.zeroHeightChartPaneDrawsWithoutCrash`, `quantOsWorkspaceModeOnShortPhoneKeepsChartHeightAndDrawsWithoutCrash` (second test reproduced exact crash before fix; passed after) | FIXED AND TESTED; emulator verified |

No new engine, provider, live-brokerage path, fake data, P2.3 feature or destructive migration was added.

## 3. Full fresh test suite

Environment: JDK 21, Android SDK, Gradle 8.14.9. Command covered all 12 modules with unit tests:

`gradle :app:testDebugUnitTest :core:autonomous:test :core:charts:test :core:common:test :core:indicators:test :core:intelligence:test :core:marketdata:test :core:network:test :core:strategy:test :core:database:testDebugUnitTest :core:designsystem:testDebugUnitTest :core:security:testDebugUnitTest --no-build-cache --max-workers=1 --console=plain`

Test-results directories were removed before the run. All 12 test tasks executed. Result: **BUILD SUCCESSFUL in 1m 35s**.

| Module | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| `app` | 131 | 0 | 0 | 0 |
| `core:autonomous` | 89 | 0 | 0 | 0 |
| `core:charts` | 28 | 0 | 0 | 0 |
| `core:common` | 8 | 0 | 0 | 0 |
| `core:database` | 25 | 0 | 0 | 0 |
| `core:designsystem` | 6 | 0 | 0 | 0 |
| `core:indicators` | 20 | 0 | 0 | 0 |
| `core:intelligence` | 38 | 0 | 0 | 0 |
| `core:marketdata` | 27 | 0 | 0 | 0 |
| `core:network` | 14 | 0 | 0 | 0 |
| `core:security` | 18 | 0 | 0 | 0 |
| `core:strategy` | 54 | 0 | 0 | 0 |
| **Total** | **458** | **0** | **0** | **0** |

XML result files: 57 files across 12 modules. App tests increased from 128 to 131 with the 3 new tests for P2221-09 and P2221-10.

## 4. Static guards, verifiers and diff checks

| Check | Result |
|---|---|
| `python3 tools/phase2/scan_phase2.py` | EXIT=0, PASS (6 passed, 0 failed) |
| `python3 tools/phase21/scan_phase21.py` | EXIT=0, PASS (8 passed, 0 failed) |
| `python3 tools/phase22/scan_phase22.py` | EXIT=0, PASS (7 passed, 0 failed) |
| `python3 tools/phase2/verify_artifacts.py` | EXIT=0, PASS (0 failures) |
| `python3 tools/phase21/verify_artifacts.py` | EXIT=0, PASS (0 failures) |
| `python3 tools/phase22/verify_artifacts.py` | EXIT=0, PASS |
| `python3 fot-p1/tools/validate_p1.py` | EXIT=0, PASS |
| `git diff --check` | EXIT=0 (no whitespace errors) |

## 5. Build, lint and artifact checks

Results for the final `:app:assembleDebug :spike:chartbench:assembleDebug :app:lintDebug` run are recorded below.

| Build | `:app:assembleDebug :spike:chartbench:assembleDebug :app:lintDebug` | BUILD SUCCESSFUL in 2m 37s (557 tasks: 53 executed, 504 up-to-date). No errors. |
| App APK | `app/build/outputs/apk/debug/app-debug.apk` | 25,408,650 bytes; SHA-256 `e5b5b5f2eab5b5d6264a55618269d43104d7975d0a9bebbc50c66ed91eca06dc`; matches installed emulator `base.apk`. |
| Chartbench APK | `spike/chartbench/build/outputs/apk/debug/chartbench-debug.apk` | 12,853,501 bytes; SHA-256 `2334696b93837b87f0ed2c57d10cbc26f9cae5b2f91fbe4cd4d5a05cb43db312`. |
| Android lint (`:app:lintDebug`) | `app/build/reports/lint-results-debug.xml` | **0 errors, 29 warnings.** Warnings are dependency-update notices and one redundant manifest label; no security or correctness error. |
| Git diff whitespace | `git diff --check` | EXIT=0. |

## 6. Device and security evidence

- Device validation: `06_DEVICE_VALIDATION.md`, screenshots in `device_evidence/`.
- Performance observations: `07_PERFORMANCE_VALIDATION.md`.
- Secret scan, OSV scans and inventory: `05_SECURITY_AND_DEPENDENCY_AUDIT.md`.
- Integrity controls: `08_INTEGRITY_GUARDIAN.md`.

## 7. Residual accepted limitations

See `01_INDEPENDENT_CODE_REVIEW.md` section 4, `02_RISK_AND_PAPER_ACCEPTANCE.md` section 5, `03_TEMPLATE_AND_DATA_INTEGRITY.md` section 4, `04_EXECUTION_REPLAY_PARITY.md` section 3, `05_SECURITY_AND_DEPENDENCY_AUDIT.md` section 4, `06_DEVICE_VALIDATION.md` section 4, `07_PERFORMANCE_VALIDATION.md` section 4 and `08_INTEGRITY_GUARDIAN.md` section 6. Key open items for human review: full-toolchain advisories in build/test tooling (runtime set clean), no physical-device/performance validation, no direct device risk-rejection scenario, no multi-thread stress test and the known template/replay deviations.
