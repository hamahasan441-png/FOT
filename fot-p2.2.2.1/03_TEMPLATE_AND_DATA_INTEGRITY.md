# FOT P2.2.2.1 — Template and Data Integrity

Date: 2026-12-16
Base: `bf39abff9f984775a1483019c0848ae1ec69974d`

## 1. Template controls

| Requirement | Status | Evidence |
|---|---|---|
| Built-in templates cannot be silently overwritten by imports | VERIFIED | Imports reject `ai.draft.*`, rename `builtin.*`, force `isBuiltIn=false`; `TemplateHardeningTest.imported_template_cannot_become_builtin_or_use_reserved_namespaces`, `imported_builtin_looking_template_is_preserved_as_user_template_with_history`; built-ins are restored only by factory reset. |
| Stored file tampering cannot hide built-in identity | VERIFIED for Template OS path; ACCEPTED LIMITATION in P2.1 editor | Template OS skips stored entries with mismatched `builtin.*` id/flag. P2.1 editor intentionally allows editing built-ins (`TPL-06`); documented limitation. |
| User templates survive application restart | VERIFIED | `ChartTemplatesTest.crudDefaultsPersistenceAndRestoreDefaultsPreserveUserTemplates`; `TemplateHardeningTest` restart tests; `TerminalControllerTest.templatesApplySavePersistEditBuiltInsAndRestoreDefaultsWithoutTouchingUserTemplates`. |
| Corrupt files are backed up before recovery | FIXED AND TESTED | `ChartTemplates.kt` writes timestamped `.corrupt-*` backup; `ChartTemplatesTest.corruptTemplateStoreIsBackedUpBeforeAnyOverwrite`. `JsonFileStore.kt` quarantines unreadable data to `.corrupt-*` and reports the backup path; `PaperHardeningTest.corrupt_paper_store_is_quarantined_before_overwrite_and_newer_schema_blocks_writes`. |
| Newer unsupported schemas are not silently destroyed | FIXED AND TESTED | Template root newer schema and future entries are backed up and writes are blocked (`ChartTemplatesTest.newerRootSchemaIsBackedUpAndOlderAppCannotOverwriteIt`, `newerTemplateEntryIsBackedUpAndBlocksOlderAppOverwrite`). JSON stores block writes on newer schema (`PaperHardeningTest.corrupt_paper_store_is_quarantined_before_overwrite_and_newer_schema_blocks_writes`). |
| Failed writes return errors and roll back memory | FIXED AND TESTED | `ChartTemplatesTest.repositoryWriteFailureReturnsErrorAndRollsBackInMemoryState`; `TemplateHardeningTest.templateOsHistoryWriteFailureRollsBackTemplateEditAndReturnsError`; paper save failures set `lastPersistWarning` and `PERSIST_WARNING`. |
| Template history and user-template recovery | FIXED AND TESTED | `TemplateHardeningTest.templateOsRecoversUserTemplateFromHistoryAfterTemplateFileCorruption`. Deleted users are not resurrected on restart and can still be undone: `TemplateHardeningTest.deletedUserTemplateIsNotResurrectedOnRestartAndCanStillBeUndone`. |
| Import and export preserve supported fields | VERIFIED | `ChartTemplatesTest.exportImportValidationMigrationAndSessionStoreWork`; legacy flat store and schema v0 migration tests. |
| Oversized template import is rejected without changing library | FIXED AND TESTED | `MAX_IMPORT_CHARS = 256 * 1024`; `IMPORT_TOO_LARGE`; `ChartTemplatesTest.oversizedTemplateImportIsRejectedWithoutChangingTheLibrary`. |
| Template history accepts migration of older stores | VERIFIED | `ChartTemplatesTest.legacyFlatTemplateStoreIsMigratedToUserTemplate`; schema v0 entries normalize to schema v1. |
| Undo/rollback do not falsely claim the active chart changed | ACCEPTED LIMITATION (TPL-02) | Template Studio undo/rollback updates the library but does not re-apply the active chart. The documentation does not claim active chart replacement. |
| Template changes do not delete drawings, historical signals or chart settings | VERIFIED by code and existing tests; device scenario in `06_DEVICE_VALIDATION.md` | Drawings are stored separately by `FileDrawingStore` and template application does not clear drawing groups, signals or settings. Existing tests cover template apply and drawing persistence separately. |
| P2.1 editor records every change in Template OS history | ACCEPTED LIMITATION (TPL-01) | P2.1 editor mutates `ChartTemplateRepository` directly; Template Studio history captures Template OS actions only. |
| Validation covers every panel id and layer key | ACCEPTED LIMITATION (TPL-05) | Unknown panel-order ids and missing layer keys are accepted; documented. |

## 2. Persistence and recovery details

- `JsonFileStore` backups use a timestamped `.corrupt-*` file and a warning that includes the backup path. Writes are blocked when the schema is unsupported, a backup fails, or the target is not a regular file. Corrupt data with a successful backup allows later saves. A temp file is deleted after use.
- **ACCEPTED LIMITATION:** If a prior backup failure later succeeds on the same store object, `persistBlockedReason` can stay stale. This fails safe (blocks or warns); it does not allow overwrite of uncertain data.
- `InstallIdentity` now writes a temp file, then uses `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)` with a non-atomic `REPLACE_EXISTING` fallback. It cleans temp files and no longer deletes the old file before the new file exists. Test: `SecurityFoundationTest.file_state_store_write_failure_preserves_existing_metadata`.
- `TemplateOs` skip-resurrection rule protects deleted user templates on restart while preserving undo snapshots.
- No destructive migration was added. Existing built-ins, user templates, drawings, settings, signals and paper sessions are preserved.

## 3. Template and data integrity test names added

- `ChartTemplatesTest.newerRootSchemaIsBackedUpAndOlderAppCannotOverwriteIt`
- `ChartTemplatesTest.newerTemplateEntryIsBackedUpAndBlocksOlderAppOverwrite`
- `ChartTemplatesTest.oversizedTemplateImportIsRejectedWithoutChangingTheLibrary`
- `TemplateHardeningTest.deletedUserTemplateIsNotResurrectedOnRestartAndCanStillBeUndone`
- `PaperHardeningTest.corrupt_paper_store_is_quarantined_before_overwrite_and_newer_schema_blocks_writes`
- `SecurityFoundationTest.file_state_store_write_failure_preserves_existing_metadata`

## 4. Current limits

- **ACCEPTED LIMITATION:** Template OS history and draft lists are still unbounded (import size is now capped at 256 KiB).
- **ACCEPTED LIMITATION:** P2.1 editor history bypass and active-chart undo behavior remain as documented (TPL-01/02).
- **ACCEPTED LIMITATION:** Low validation/built-in policy gaps remain (TPL-05/06); no data loss was found from them.
- Device check: Template Studio showed 5 built-ins, 0 user templates, 0 drafts, active `Clean Price Action`; `Evaluate templates` completed with `Evaluated 5 templates. Recommended: none.` Built-ins were preserved (`06_DEVICE_VALIDATION.md`, `device_evidence/18_template_studio.png`, `19_template_studio_eval.png`). Custom user-template save/apply/undo was not exercised on the device; automated tests cover those paths.
- **NOT TESTED:** destructive-recovery authorization path (no recovery decision that destroys user data is implemented; the system keeps backups and blocks writes instead).
