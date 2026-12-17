# FOT P2.2.2.1 — Independent Code Review

Date: 2026-12-16
Base: PR #6 head `bf39abff9f984775a1483019c0848ae1ec69974d` (`main` at `2f1f26eef188b9e62f0ac0dc35135ba260f22419`)
Audit branch: `audit/p2-2-2-1-final-acceptance`

## 1. Scope

The actual changed files, full diff, surrounding code and related regression tests were reviewed. Claimed fixes in `fot-p2.2.2/09_FIXES_AND_REGRESSIONS.md` were checked against the source, not trusted from the report.

Reviewed source files:

- `core/autonomous/src/main/kotlin/com/fot/core/autonomous/paper/PaperTradingEngine.kt`
- `core/autonomous/src/main/kotlin/com/fot/core/autonomous/ai/RiskEngine.kt`
- `core/autonomous/src/main/kotlin/com/fot/core/autonomous/evolution/ContinuousLearningPipeline.kt`
- `core/autonomous/src/main/kotlin/com/fot/core/autonomous/evolution/StrategyVersionStore.kt`
- `core/autonomous/src/main/kotlin/com/fot/core/autonomous/storage/JsonFileStore.kt`
- `core/autonomous/src/main/kotlin/com/fot/core/autonomous/template/TemplateOs.kt`
- `core/autonomous/src/main/kotlin/com/fot/core/autonomous/orchestration/AutonomousOrchestrator.kt`
- `core/charts/src/main/kotlin/com/fot/core/charts/template/ChartTemplates.kt`
- `core/security/src/main/java/com/fot/core/security/InstallIdentity.kt`
- `feature/autonomous/src/main/java/com/fot/feature/autonomous/AutonomousController.kt`
- `feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantOsScreen.kt`
- `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/TerminalController.kt`
- `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/SharedBacktestAdapter.kt`
- `app/src/main/java/com/fot/app/FotApp.kt`
- Related tests: `PaperHardeningTest`, `PaperTradingTest`, `HardeningRiskTest`, `TemplateHardeningTest`, `ChartTemplatesTest`, `AiLearningTest`, `SecurityFoundationTest`, `P22HardeningControllerTest`, `P22UiTest`, `P22ControllerTest`, `TerminalControllerTest`, `NavigationAndShellTest`.

## 2. Focus-area review

| # | Review question | Result | Evidence |
|---|---|---|---|
| 1 | Risk-policy migration and restoration of custom thresholds | VERIFIED | `PaperRiskPolicy.migrate` keeps custom thresholds; legacy 1000% default changes to 100% with explicit audit; tests `legacy_default_policy_snapshot_migrates_to_100_and_preserves_history`, `custom_legacy_policy_is_preserved_and_audited`, `governance` migration tests. |
| 2 | Effective risk policy matches the saved snapshot policy | VERIFIED | Paper engine persists `riskPolicy` and `policyVersion`; `riskPct` uses migrated `this.riskPolicy`; tests `paper_risk_policy_version_is_recorded_and_restored`, `new_session_defaults_to_100_percent_exposure_and_legacy_policy_migrates_explicitly`. |
| 3 | Legacy migration cannot silently alter custom risk settings | FIXED AND TESTED | Custom thresholds preserved; missing/legacy policy migration records a `MIGRATION` audit entry and a note that names the legacy 1000% default and the effective `maxExposurePct`. New test: `PaperHardeningTest.new_engine_with_legacy_policy_records_explicit_migration_audit_and_missing_policy_note`. |
| 4 | Partial-fill exposure and risk-state precedence | VERIFIED | Remainder checks use total resulting quantity with `existingExposure = 0.0` for the single-position paper engine. Tests: `partial_fill_remainder_within_total_exposure_fills_and_matches_shared_kernel`, `partial_fill_remainder_blocked_when_total_exposure_exceeds_limit`, `partial_fill_remainder_warning_respects_allow_warning_entries`. BLOCKED and UNKNOWN precede WARNING/PASS in `RiskEngine`. |
| 5 | Maximum drawdown through recovery and restart | VERIFIED | `maxDrawdownPct = maxOf(account.maxDrawdownPct, dd)`; test `paper_max_drawdown_tracks_peak_to_trough_and_survives_recovery_and_restore`. |
| 6 | Paper archive identity and symbol/timeframe separation | FIXED AND TESTED | Per-symbol/timeframe archive files; legacy fallback is read-only; mismatch is reported. New controller fix switches session when the active chart symbol/timeframe changes, saves the old snapshot to its old store, and aborts on save failure. Tests: `paperSessionBindsActiveTemplateAndPreservesArchivePerSymbolTimeframe`, `paperStartOrLoadSwitchesSessionWhenChartSymbolOrTimeframeChanges`. |
| 7 | Template persistence, corrupt recovery, atomic writes, rollback | FIXED AND TESTED | Corrupt/quarantine backups, newer-schema write blocking, atomic install identity replace, rollback on write errors, history recovery, and deletion-resurrection guard. Tests listed in `03_TEMPLATE_AND_DATA_INTEGRITY.md`. |
| 8 | Strategy version and evidence policy-version consistency | VERIFIED | `ContinuousLearningPipeline` records the current risk policy version in evidence references; `StrategyVersionStore.promotedDefinitionSnapshot` preserves the stored version. Test `promoted_snapshot_preserves_evidence_risk_policy_version`. |
| 9 | `SharedBacktestAdapter` mapping accuracy | FIXED AND TESTED | Adapter delegates to the shared execution kernel. New assertions cover mapped trade fields, `tradeCount`, `exposurePct`, `totalReturnPct`, and `sampleSize == direct.barsEvaluated`. A source comment now states this intentional legacy difference from `trades.size`. Test: `TerminalControllerTest.terminalBacktestAndWalkForwardUseSharedExecutionKernel`. |
| 10 | Background dispatch, cancellation, lifecycle and state updates | FIXED AND TESTED for Quant OS | `AutonomousController.publish` updates Compose state on the main looper when called from a worker and calls directly on main. `QuantOsScreen` uses an `AtomicBoolean` busy guard. New test: `controllerPublishesUiStateOnMainThreadWhenCalledFromBackground`. Residual: legacy Live Chart panel actions are still synchronous, and cancellation of long work is not a separate feature (accepted limitations). |
| 11 | Race conditions between simultaneous research/paper actions | VERIFIED at UI guard level; ACCEPTED LIMITATION for stress | `compareAndSet` busy guard rejects a second UI action while one action runs. Controller state writes are serialized onto main. No multi-thread stress test or OS-level benchmark exists. |
| 12 | Success message after persistence failure | FIXED AND TESTED | Snapshot callback now returns `Boolean`; failures set `lastPersistWarning` / `PERSIST_WARNING`; controller appends warnings to paper actions and `loadWarnings`; `paperReset()` saves a fresh snapshot before replacing the session and keeps the old engine/file on failure. Tests: `paperPersistenceFailureIsReportedAndResetDoesNotClaimSuccess`, `corrupt_paper_store_is_quarantined_before_overwrite_and_newer_schema_blocks_writes`. |
| 13 | Short-height Workspace/Quant OS chart rendering | FIXED AND TESTED | P2221-10: zero-size Canvas draw guard, safe `drawLabel` bounds and adaptive compact panel height. Tests: `SmallHeightChartRenderTest`. |

## 3. Defects found and corrected in this phase

| ID | Defect found in independent review/device run | Root cause | Smallest safe fix | Regression test |
|---|---|---|---|---|
| P2221-01 | Deleted user template could be resurrected from history on restart. | History recovery accepted the newest snapshot regardless of delete source. | Skip history recovery when the newest snapshot has `source == "DELETE"`; keep undo available. | `TemplateHardeningTest.deletedUserTemplateIsNotResurrectedOnRestartAndCanStillBeUndone` |
| P2221-02 | Corrupt JSON store could be overwritten without a recoverable backup; newer schema could be destroyed by an older app. | `JsonFileStore` did not quarantine unreadable/newer files and did not block writes. | Write timestamped `.corrupt-*` backup before overwrite; include backup path in warning; block writes when schema is unsupported, backup fails, or path is not a regular file; allow saves after a successful backup of corrupt data. | `PaperHardeningTest.corrupt_paper_store_is_quarantined_before_overwrite_and_newer_schema_blocks_writes` |
| P2221-03 | Missing legacy policy migration audit/note was incomplete for new engines. | Migration path did not record an explicit audit entry and note for the effective exposure limit. | Record `MIGRATION` audit entry; add missing-policy note naming legacy 1000% default and effective `maxExposurePct`; use migrated policy in `riskPct`. | `PaperHardeningTest.new_engine_with_legacy_policy_records_explicit_migration_audit_and_missing_policy_note` |
| P2221-04 | Explicit paper quantity returned full risk budget as risk amount. | `RiskEngine` reported budget instead of `qty * riskPerUnit` for explicit quantity. | Compute `riskAmount = qty * riskPerUnit`; keep budget only for sizing checks. | `HardeningRiskTest.explicit_requested_quantity_reports_actual_risk_amount_not_full_budget` |
| P2221-05 | Newer root template schema/future entries were not backed up and blocked; oversized import was accepted. | `ChartTemplates` lacked write protection for newer root schemas and an import length cap. | Back up newer root/entry data, skip unsupported entries, block writes when newer root schema is present; enforce `MAX_IMPORT_CHARS = 256 * 1024` with `IMPORT_TOO_LARGE`. | `ChartTemplatesTest.newerRootSchemaIsBackedUpAndOlderAppCannotOverwriteIt`, `newerTemplateEntryIsBackedUpAndBlocksOlderAppOverwrite`, `oversizedTemplateImportIsRejectedWithoutChangingTheLibrary` |
| P2221-06 | Installation identity metadata write used delete-before-rename. | Crash window could remove old metadata before the replacement existed. | Write temp and `Files.move(..., ATOMIC_MOVE)` with non-atomic `REPLACE_EXISTING` fallback; clean up temp files. | `SecurityFoundationTest.file_state_store_write_failure_preserves_existing_metadata` |
| P2221-07 | Paper save failures could be hidden after actions or reset; session was not switched when chart symbol/timeframe changed. | Callback returned no status, warnings were not surfaced, and start/load always bound the current store. | Boolean snapshot callback, `lastPersistWarning`, `PERSIST_WARNING`, warning propagation, safe session switch, reset saves first. | `P22HardeningControllerTest.paperStartOrLoadSwitchesSessionWhenChartSymbolOrTimeframeChanges`, `paperPersistenceFailureIsReportedAndResetDoesNotClaimSuccess` |
| P2221-08 | Background controller actions wrote Compose state off the main thread. | Direct state writes from worker dispatcher. | `publish` helper posts to main `Handler`/`Looper` or runs directly on main. | `P22HardeningControllerTest.controllerPublishesUiStateOnMainThreadWhenCalledFromBackground` |
| P2221-09 | Bottom bar Workspace tab stayed on More after visiting More (found on emulator). | `navigate("terminal")` with `restoreState=true` after `popUpTo(terminal)` restored the saved More stack. | For Workspace, pop back to the existing terminal entry; navigate only when terminal is absent. | `NavigationAndShellTest.bottomBarWorkspaceReturnsToTerminalAfterMoreHub` (failed before fix, passed after; verified on emulator; final APK includes fix) |
| P2221-10 | Opening Quant OS from Workspace on a short phone crashed with `IllegalArgumentException: Cannot coerce value to an empty range: maximum -2.0 is less than minimum 8.0.` at `ChartPaneView.kt:743` (`drawLabel`). | Compact Workspace layout on the 411dp x 659dp window gave the chart Canvas zero height; `drawLabel` clamped Y into an invalid range. | Guard zero/negative Canvas draws; return early from `drawLabel` for too-small size and clamp `maxY` to at least 8f; compute adaptive compact panel height and hide it below 48.dp. | `SmallHeightChartRenderTest.zeroHeightChartPaneDrawsWithoutCrash`, `quantOsWorkspaceModeOnShortPhoneKeepsChartHeightAndDrawsWithoutCrash` (reproduced exact crash before fix; passed after; verified on emulator) |

## 4. Checks that remain open or limited

- **ACCEPTED LIMITATION:** legacy Live Chart panel actions still call blocking backtest/walk-forward controller functions on the main thread. Quant OS actions are off-main.
- **ACCEPTED LIMITATION:** `JsonFileStore` can keep a stale `persistBlockedReason` if a previous backup failure later succeeds on the same store object. Writes fail safe or block; no data-destroying write is allowed.
- **ACCEPTED LIMITATION:** Paper state machine remains separate from the shared execution kernel; allowed cases match economics, but paper has stricter validation, risk caps and partial-fill checks.
- **ACCEPTED LIMITATION:** Replay UI is not wired to `ReplayStrategySession`; replay chart indicators use the full series; higher-timeframe aggregation does not flag missing source bars; SMC is chart evidence only and not in Strategy DSL.
- **ACCEPTED LIMITATION:** Template editor history bypass (TPL-01), undo/rollback not re-applied to active chart (TPL-02), validation/built-in policy gaps (TPL-05/06).
- **NOT TESTED:** multi-thread stress test; physical-device performance. Process-death transient-state loss (`DEV-04`) was confirmed on the emulator; the persisted paper session restored (see `06_DEVICE_VALIDATION.md`).
- **NOT VERIFIED:** full-toolchain dependency advisory status is not clean; see `05_SECURITY_AND_DEPENDENCY_AUDIT.md`. Runtime set is clean.
