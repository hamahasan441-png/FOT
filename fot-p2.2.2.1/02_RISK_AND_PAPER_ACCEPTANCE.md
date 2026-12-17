# FOT P2.2.2.1 — Risk and Paper Acceptance

Date: 2026-12-16
Branch: `audit/p2-2-2-1-final-acceptance`
Base: `bf39abff9f984775a1483019c0848ae1ec69974d`

## 1. Deterministic Risk Engine authority

| Requirement | Status | Evidence |
|---|---|---|
| UNKNOWN never becomes PASS | VERIFIED | `RiskEngine` precedence and `HardeningRiskTest.warning_is_not_approved_by_default_and_valid_input_still_passes`; `AiLearningTest.risk_engine_precedence_unknown_never_pass_and_blocks_unsafe_trades`. |
| BLOCKED cannot be bypassed by AI | VERIFIED | Deterministic risk gates precede execution; AI decision is advisory only. Same two tests plus `PaperTradingTest.risk_engine_blocks_unsafe_paper_entries_and_unknown_is_never_pass`. |
| WARNING requires explicit policy opt-in | VERIFIED | `allowWarningEntries` defaults to false; `HardeningRiskTest.warning_is_not_approved_by_default_and_valid_input_still_passes`; `PaperTradingTest.warning_risk_state_allows_or_waits_according_to_policy`; `paper_cost_estimates_can_block_an_entry`. |
| New-session exposure default is 100% | VERIFIED | `RiskEngine` and `PaperRiskPolicy` default `maxExposurePct = 100.0`; test `HardeningRiskTest.new_session_defaults_to_100_percent_exposure_and_legacy_policy_migrates_explicitly`. |
| Legacy 1000% default migration is explicit and auditable | FIXED AND TESTED | `PaperRiskPolicy.migrate` records a migration audit entry; new engine test `PaperHardeningTest.new_engine_with_legacy_policy_records_explicit_migration_audit_and_missing_policy_note` verifies the audit and note. Previous tests verify restored legacy snapshots. |
| Custom legacy thresholds remain preserved | VERIFIED | `PaperHardeningTest.custom_legacy_policy_is_preserved_and_audited`; `legacy_default_policy_snapshot_migrates_to_100_and_preserves_history`. |
| Existing positions and trade history survive migration | VERIFIED | Legacy restore tests above and `restored_session_above_policy_warns_preserves_position_and_blocks_pending_remainder`. Migration does not delete or reset the session. |
| Exits remain possible for restored over-limit positions | VERIFIED | `restored_session_above_policy_warns_preserves_position_and_blocks_pending_remainder` verifies the warning, preserved position and allowed exit path. |
| No silent session deletion/reset | FIXED AND TESTED | Session switch saves the old snapshot to its old archive and aborts if save fails (`paperStartOrLoadSwitchesSessionWhenChartSymbolOrTimeframeChanges`). Reset saves a fresh snapshot before replacing the file and keeps the old engine/file on failure (`paperPersistenceFailureIsReportedAndResetDoesNotClaimSuccess`). |
| Partial entry/exit calculations are consistent | VERIFIED | `PaperHardeningTest.partial_stop_exit_schedules_remainder_at_next_bar_open_and_matches_shared_kernel`, `partial_target_exit_schedules_remainder_at_next_bar_open_and_matches_shared_kernel`, `partial_fill_remainder_uses_bar_open_equity_not_future_bar_close`; `PaperTradingTest.partial_entry_fills_are_deterministic_and_complete_on_later_bars`, `partial_exit_at_r_and_breakeven_protect_open_profit`. |
| Exposure is never double-counted | VERIFIED | Remainder risk checks use total resulting quantity with `existingExposure = 0.0` for the single-position engine; tests `partial_fill_remainder_within_total_exposure_fills_and_matches_shared_kernel`, `partial_fill_remainder_blocked_when_total_exposure_exceeds_limit`. |
| Risk evidence records the exact policy version | VERIFIED | `RiskEngine.POLICY_VERSION = fot-risk-engine-2.2.2`; `PaperRiskPolicy.CURRENT_VERSION = fot-paper-risk-policy-2.2.2`; tests `paper_risk_policy_version_is_recorded_and_restored`, `promoted_snapshot_preserves_evidence_risk_policy_version`. |

## 2. Risk amount correction

**FIXED AND TESTED (P2221-04):** For an explicit requested quantity, `RiskEngine` now reports `riskAmount = qty * riskPerUnit`. The risk budget is used only for sizing checks. The new test `HardeningRiskTest.explicit_requested_quantity_reports_actual_risk_amount_not_full_budget` failed before the fix and passes after it.

## 3. Required scenario results

| Scenario | Automated evidence | Status |
|---|---|---|
| New session | `HardeningRiskTest.new_session_defaults_to_100_percent_exposure_and_legacy_policy_migrates_explicitly`; `P22ControllerTest.paperTradingIsSimulatedPausablePersistentAndRecordsLearning`; `PaperTradingTest.decision_order_fill_target_exit_journal_and_audit_are_complete_and_simulated_only`. | VERIFIED (JVM); device UI scenario result in `06_DEVICE_VALIDATION.md`. |
| Legacy default session | `PaperHardeningTest.legacy_default_policy_snapshot_migrates_to_100_and_preserves_history`; `new_engine_with_legacy_policy_records_explicit_migration_audit_and_missing_policy_note`. | FIXED AND TESTED |
| Legacy custom-policy session | `PaperHardeningTest.custom_legacy_policy_is_preserved_and_audited`. | VERIFIED |
| Restored over-limit session | `PaperHardeningTest.restored_session_above_policy_warns_preserves_position_and_blocks_pending_remainder`. | VERIFIED |
| Corrupt snapshot | `PaperHardeningTest.restore_rejects_semantically_corrupt_or_mismatched_snapshots`; `corrupt_paper_store_is_quarantined_before_overwrite_and_newer_schema_blocks_writes`; `P22HardeningControllerTest.corruptPaperArchiveIsReportedAsWarningWithoutCrashingRestore`. | FIXED AND TESTED |
| Unsupported schema | `PaperTradingTest.paper_session_persists_restarts_resumes_and_handles_corrupt_or_newer_schema`; `PaperHardeningTest.corrupt_paper_store_is_quarantined_before_overwrite_and_newer_schema_blocks_writes`. | VERIFIED |
| Partial entry | `PaperTradingTest.partial_entry_fills_are_deterministic_and_complete_on_later_bars`. | VERIFIED |
| Partial exit | `PaperHardeningTest.partial_stop_exit_schedules_remainder_at_next_bar_open_and_matches_shared_kernel`; `partial_target_exit_schedules_remainder_at_next_bar_open_and_matches_shared_kernel`; `PaperTradingTest.partial_exit_at_r_and_breakeven_protect_open_profit`. | VERIFIED |
| Restart during pending order | `PaperHardeningTest.restart_preserves_pause_pending_cancel_and_never_duplicates_events`; `PaperTradingTest.pause_resume_and_cancel_pending_entry_control_the_autonomous_engine`. | VERIFIED |
| Restart while paused | Same restart/pause tests: `PaperHardeningTest.restart_preserves_pause_pending_cancel_and_never_duplicates_events`; `P22HardeningControllerTest.paperSessionRestoresAcrossRestartAndReportsSymbolTimeframeMismatch`. | VERIFIED |
| Daily loss limit | `HardeningRiskTest.validInput` / `risk_engine_precedence_unknown_never_pass_and_blocks_unsafe_trades`; `PaperTradingTest.risk_engine_blocks_unsafe_paper_entries_and_unknown_is_never_pass` (risk engine thresholds include daily loss and drawdown). | VERIFIED |
| Maximum drawdown after recovery | `PaperHardeningTest.paper_max_drawdown_tracks_peak_to_trough_and_survives_recovery_and_restore`. | VERIFIED |
| Session switch across symbols and timeframes | `P22HardeningControllerTest.paperStartOrLoadSwitchesSessionWhenChartSymbolOrTimeframeChanges`; `paperSessionBindsActiveTemplateAndPreservesArchivePerSymbolTimeframe`; `paperSessionRestoresAcrossRestartAndReportsSymbolTimeframeMismatch`. | FIXED AND TESTED |

Device run result (see `06_DEVICE_VALIDATION.md`): start, step, pause, force-stop, restore, resume and run-to-end passed. The default synthetic run processed 239 bars, ended with equity 99729.13 and made 8 decisions (4 entries, 4 exits), all `riskStatus=PASS`. A `BLOCKED` or `WARNING` risk rejection was not produced by the device UI default flow. Risk rejection is verified by the JVM tests above only; the device UI has no risk-threshold editor.

## 4. Persistence failure honesty

**FIXED AND TESTED (P2221-07):** Paper snapshot callbacks return `Boolean`. `PaperTradingEngine` records `lastPersistWarning` with `PERSIST_WARNING`; the controller appends warnings to paper step/run/pause/resume/cancel messages and reload warnings. `paperReset()` saves the fresh snapshot first and keeps the old engine/file on failure. Tests `P22HardeningControllerTest.paperPersistenceFailureIsReportedAndResetDoesNotClaimSuccess` and `PaperHardeningTest.corrupt_paper_store_is_quarantined_before_overwrite_and_newer_schema_blocks_writes` cover this behavior.

## 5. Limitations and boundaries

- **ACCEPTED LIMITATION:** Paper keeps a separate state machine from `SharedExecutionEngine`. Allowed partial-fill and order cases match shared economics, but paper has stricter candle validation, unsupported-timeframe handling and risk caps (5% per-trade cap).
- **ACCEPTED LIMITATION:** Full JSON snapshot write per bar remains (`DEV-02`). Actions run off the main thread in Quant OS, but long sessions can still cause disk and UI latency. Device measurement is recorded separately.
- **ACCEPTED LIMITATION:** Process recreation loses transient Quant OS view state (destination, mode, latest report view). Device test confirmed this and confirmed that the saved paper session, orders, journal and audit restore (see `06_DEVICE_VALIDATION.md`).
- **NOT TESTED:** real-money execution and live brokerage are not configured by design. No real market orders exist.
- **NOT TESTED:** multi-thread stress with simultaneous controller calls beyond the UI busy guard.

No live brokerage, real-money order path, external AI provider or P2.3 feature was added.
