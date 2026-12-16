# FOT P2.2.2.1 — Integrity Guardian

Date: 2026-12-16
Branch: `audit/p2-2-2-1-final-acceptance`
Base: `bf39abff9f984775a1483019c0848ae1ec69974d`

## 1. Purpose

The Integrity Guardian is the acceptance rule set for user data, templates, paper sessions, strategy versions and research evidence. Its job is to detect damaged or uncertain data, preserve a recoverable copy, block unsafe writes, and report the exact condition. It must never hide data loss behind a success message.

This document defines the rule set and records where FOT currently enforces it. No standalone "Integrity Guardian" product module was added in P2.2.2.1. The controls below exist in current source and tests; remaining gaps are listed in section 6.

## 2. Non-negotiable rules

1. **Never auto-delete user data.** No automatic pruning, reset or truncation of user templates, drawings, settings, paper history, strategy evidence or research records.
2. **Never overwrite an uncertain file.** If a file is unreadable, has an unsupported/newer schema, is not a regular file, or a backup cannot be written, writes to that file are blocked.
3. **Back up before recovery.** Corrupt, unreadable or newer-format data is copied to a timestamped `.corrupt-*` backup. The warning or error names the backup path.
4. **Fail closed and report the truth.** A failed save returns a failure result or sets a persistence warning. No success message is shown for a failed save.
5. **Preserve history and audit.** Migrations, risk-policy changes, deletes and restores keep prior data and add an audit record where a policy change occurs.
6. **Human authorization boundary.** If a recovery or cleanup decision could destroy user data (delete, truncate, replace with defaults, discard unreadable bytes, or overwrite a newer file), the system must stop and request explicit human authorization. It must not decide that loss is acceptable by itself.
7. **Synthetic and simulated labels stay attached.** Paper orders, fills, trades, risk decisions and research reports carry their simulated/synthetic markers and versions.

## 3. Current controls

| Area | Control in current source | Evidence | Status |
|---|---|---|---|
| File/schema validation | `JsonFileStore` validates root schema; rejects unsupported/newer schema, non-regular target files and damaged JSON. `ChartTemplates` validates root/entry schema, rejects reserved `builtin.*` imports and `ai.draft.*` namespace, caps import at 256 KiB. | `PaperHardeningTest.corrupt_paper_store_is_quarantined_before_overwrite_and_newer_schema_blocks_writes`; `ChartTemplatesTest.newerRootSchemaIsBackedUpAndOlderAppCannotOverwriteIt`, `newerTemplateEntryIsBackedUpAndBlocksOlderAppOverwrite`, `oversizedTemplateImportIsRejectedWithoutChangingTheLibrary` | VERIFIED |
| Corrupt quarantine and backups | `JsonFileStore` and `ChartTemplates` write timestamped `.corrupt-*` backups and include the path in warnings. Backup failure blocks writes. Corrupt data with a successful backup may later be replaced by a clean save. | Same tests plus `ChartTemplatesTest.corruptTemplateStoreIsBackedUpBeforeAnyOverwrite` | FIXED AND TESTED |
| Atomic persistence | `InstallIdentity` writes temp then `Files.move(..., ATOMIC_MOVE)` with `REPLACE_EXISTING` fallback and cleans temp files. `ExperimentStore` saves atomically. Temp cleanup is present in `JsonFileStore`. | `SecurityFoundationTest.file_state_store_write_failure_preserves_existing_metadata` | FIXED AND TESTED |
| Versioned snapshots and migration audit | `PaperRiskPolicy.migrate` preserves custom thresholds, maps legacy default 1000% exposure to 100%, records an explicit `MIGRATION` audit entry and a missing-policy note naming legacy default and effective limit. Paper snapshots store `schemaVersion` and `riskPolicy.version` (`fot-paper-risk-policy-2.2.2`). Risk decisions store `riskPolicyVersion` (`fot-risk-engine-2.2.2`). | `PaperHardeningTest.new_engine_with_legacy_policy_records_explicit_migration_audit_and_missing_policy_note`, `custom_legacy_policy_is_preserved_and_audited`, `legacy_default_policy_snapshot_migrates_to_100_and_preserves_history` | FIXED AND TESTED |
| Template integrity | Built-ins cannot be replaced by imports. Template OS writes history snapshots, rolls back in-memory edit on write failure, recovers user template from history after template-file corruption, and does not resurrect a deleted user template from the newest `DELETE` snapshot; undo remains available. P2.1 repository rolls back memory on write failure. | `TemplateHardeningTest` restart/history/delete tests; `ChartTemplatesTest.repositoryWriteFailureReturnsErrorAndRollsBackInMemoryState` | FIXED AND TESTED |
| Paper session integrity | Session binds symbol, timeframe, template id/version, strategy id/version, feed label and synthetic flag. Archives are per symbol/timeframe. Switching active chart state saves the old session to its old archive first and aborts on save failure. Restored over-limit positions are preserved with a warning; exits stay possible; pending remainder is blocked. Snapshot callback returns `Boolean`; failures set `lastPersistWarning` and `PERSIST_WARNING`. Reset saves a fresh snapshot before replacing the engine/file. | `P22HardeningControllerTest.paperStartOrLoadSwitchesSessionWhenChartSymbolOrTimeframeChanges`, `paperPersistenceFailureIsReportedAndResetDoesNotClaimSuccess`; `PaperHardeningTest.restored_session_above_policy_warns_preserves_position_and_blocks_pending_remainder` | FIXED AND TESTED |
| Strategy evidence integrity | `StrategyVersionStore` hashes each `StrategyDefinition` with SHA-256; records failing hash verification are skipped with a load warning. `ContinuousLearningPipeline` records risk-policy version and config/data fingerprints in candidate evidence; promoted definition snapshot keeps evidence policy version. | `AiLearningTest` / `StrategyVersionStore` tests, including `promoted_snapshot_preserves_evidence_risk_policy_version` | VERIFIED |
| Hash-based experiment reproducibility | `ExperimentStore` stores a SHA-256 `recordHash` over canonical JSON and verifies records on load and on `verifyAll`; it reports `hashIntegrityIssues`. `BacktestLabEngine` records `runId`, `configHash`, `dataFingerprint`, engine/strategy/template versions and feed/synthetic metadata. `HypothesisEngine` keys cached WFO/backtest results by data fingerprint, parameter, cost and config hash. | `ExperimentStore` source and tests; `BacktestLabTest`; `HypothesisHardeningTest`; device Backtest Lab run id `lab_e7de07fdc2f3` | VERIFIED |
| Rollback and error reporting | Template and chart repositories roll back in-memory state on failed writes. Paper stores warnings and keeps old engine/file on failed reset or switch. UI appends warnings to action messages and load warnings. | `ChartTemplatesTest`, `TemplateHardeningTest`, `P22HardeningControllerTest` | FIXED AND TESTED |
| Corrupt snapshot restore | Semantic/symbol/timeframe mismatch and corrupt snapshots are rejected without crashing restore; archived corrupt files are reported as warnings. | `PaperHardeningTest.restore_rejects_semantically_corrupt_or_mismatched_snapshots`; `P22HardeningControllerTest.corruptPaperArchiveIsReportedAsWarningWithoutCrashingRestore` | VERIFIED |

## 4. Recovery decision matrix

| Condition | Backup action | Write action | User-visible result |
|---|---|---|---|
| Valid file, supported schema | None | Allow | Normal load/save |
| Unreadable/corrupt file, backup succeeds | Write timestamped `.corrupt-*` backup | Block next overwrite until backup completes; then allow clean save | Warning includes backup path |
| Unreadable/corrupt file, backup fails | None | Block writes | Warning + persistence block reason |
| Newer/unsupported root schema | Copy to `.corrupt-*` backup (where implemented) | Block writes from older app | Warning names backup and schema |
| Future template entry mixed with supported entries | Back up unsupported entry; skip it in memory | Block writes if newer root schema; otherwise preserve backup | Warning |
| Target path is not a regular file | None | Block writes | Error/warning |
| Delete newest template snapshot | History retained; undo available | Do not resurrect on restart | Deleted user template stays deleted |
| Restored over-limit paper session | Preserve exact session | Block pending entry remainder; allow risk-reducing exit | Warning names policy and condition |
| Recovery would delete/truncate/overwrite uncertain user data | Not automatic | **Stop** | Request explicit human authorization |

## 5. Required future recovery behavior

Any future integrity job or repair command must follow this sequence:

1. Read and validate the file without changing it.
2. Classify the condition as valid, corrupt, newer-schema, unreadable or non-regular.
3. Create a timestamped backup and verify it exists before any write.
4. If the only available repair would delete, truncate or replace uncertain data, stop and ask the human for authorization.
5. Otherwise write through temp file plus atomic move (or documented fallback), verify reload, and report the backup path and result.

## 6. Limits and gaps

- **ACCEPTED LIMITATION:** `JsonFileStore` can retain a stale `persistBlockedReason` if a previous backup failure later succeeds on the same store object. It still fails safe: it blocks or warns and never overwrites uncertain data.
- **ACCEPTED LIMITATION:** template deletion resurrection is fixed for Template OS history, but P2.1 editor history bypass remains (`TPL-01`). P2.1 editor does not record every change in Template OS history.
- **ACCEPTED LIMITATION:** template undo/rollback updates the library but does not re-apply to the active chart (`TPL-02`).
- **ACCEPTED LIMITATION:** template validation gaps (`TPL-05`) and P2.1 built-in edit policy (`TPL-06`) remain as documented.
- **ACCEPTED LIMITATION:** template history and draft lists remain unbounded; import size is capped at 256 KiB.
- **ACCEPTED LIMITATION:** no automated retention or pruning exists for backups (`.corrupt-*`). This is deliberate to avoid automatic deletion.
- **NOT IMPLEMENTED:** a standalone Guardian service or UI screen. Controls are embedded in storage, template, paper and strategy components.
- **NOT TESTED:** forced crash or power loss during temp-file or atomic move; filesystem-level corruption outside app JSON parsing.
- No recovery path in the tested code deletes user data. The human authorization rule remains mandatory for any future recovery feature that could do so.
