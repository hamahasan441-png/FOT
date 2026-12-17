# FOT P2.2.2 — Template Preservation and Integrity Audit

Base revision: `2f1f26eef188b9e62f0ac0dc35135ba260f22419` (`main`).
Method: static code inspection and review of existing tests. This auditor did not run Gradle. Test results in this file are from test code inspection; the final test run is recorded in `02_CI_TEST_EVIDENCE.md`.

## 1. Summary

The template library is stored in `files/chart_templates.json` by `ChartTemplateRepository`. Template OS history, AI drafts and history events are stored in `files/p2.2/template_os.json` by `TemplateOsService`. Both files are on the device and are excluded from backup.

| Control | Status | Evidence |
|---|---|---|
| User templates survive app restart | VERIFIED (existing tests) | `ChartTemplatesTest` lines 104-175; `TemplateOsTest` lines 105-110, 214-233 |
| Built-in templates exist and validate | VERIFIED | `ChartTemplateDefaults.builtIns`; `ChartTemplatesTest:22`; 5 built-ins |
| User imports cannot create or overwrite built-in templates | VERIFIED (import path) | `ChartTemplates.kt:707-730`; `TemplateHardeningTest:27-89`; `ChartTemplatesTest:177-200` |
| AI drafts cannot overwrite user templates | VERIFIED | `TemplateOs.kt:218-251`; `TemplateOsTest:153-233`; `P22ControllerTest:163-202` |
| Import collisions are renamed safely | VERIFIED | `ChartTemplates.kt:718-727`; `ChartTemplatesTest:184-190`; `TemplateOsTest:127-137` |
| Invalid and malformed templates are rejected | VERIFIED | `ChartTemplates.kt:514-577,707-713`; `TemplateOsTest:139-150`; `ChartTemplatesTest:192-199` |
| Delete requires confirmation; built-ins cannot be deleted | VERIFIED | `ChartTemplates.kt:668-677`; `TemplateOsTest:43-46,92-99` |
| History, undo and rollback work for Template OS operations | VERIFIED (Template OS paths only) | `TemplateOs.kt:184-211`; `TemplateOsTest:57-76,99-110`; see TPL-01 |
| History covers edits from the P2.1 template editor | NOT VERIFIED — defect TPL-01 | `ChartTemplatesScreen.kt:280,304,349,368,630` bypass `TemplateOsService` |
| Active chart updates after Template Studio undo/rollback/restore | NOT VERIFIED — defect TPL-02 | `AutonomousController.kt:299-326` only calls `notifyTemplatesChanged()` |
| Applying a template does not erase drawings | VERIFIED by code; explicit test is missing | Drawings use `FileDrawingStore` and `drawingGroupKey`; `TerminalController.applyTemplate` does not clear drawings (`TerminalController.kt:475-497,632-644`). Existing tests do not assert this case. |
| Applying a template does not erase replay state | VERIFIED | `ChartTemplates.kt:342-374` copies `base` (includes `replayIndex`); `ChartTemplatesTest:52-63`; `TerminalController.kt:633-634` |
| Older stored templates are migrated on load | FIXED in P2.2.2 (schema v0 entries and flat legacy single-template store) | `ChartTemplates.kt` `loadFromFile`; tests `legacyFlatTemplateStoreIsMigratedToUserTemplate` |
| Failed disk writes are reported to the caller | FIXED in P2.2.2 (rollback + `PERSIST_FAILED`) | `ChartTemplates.kt` mutators; `TemplateOs.kt` history mutators; tests `repositoryWriteFailureReturnsErrorAndRollsBackInMemoryState`, `templateOsHistoryWriteFailureRollsBackTemplateEditAndReturnsError` |
| Corrupt/unsupported template file is preserved | FIXED in P2.2.2 (timestamped `.corrupt-*` backup) | `ChartTemplates.kt` `backupBeforeOverwrite`; test `corruptTemplateStoreIsBackedUpBeforeAnyOverwrite` |
| Missing user templates recover from Template OS history | FIXED in P2.2.2 | `TemplateOs.kt` `recoverUserTemplatesFromHistory`; test `templateOsRecoversUserTemplateFromHistoryAfterTemplateFileCorruption` |

## 2. Verified template behavior

- Five factory built-ins exist: `builtin.clean_price_action`, `builtin.ict_pro`, `builtin.quant_flow`, `builtin.ai_intelligence`, `builtin.multi_timeframe` (`ChartTemplates.kt:164-286`). Each validates in `ChartTemplatesTest.fiveBuiltInExamplesExistAndAreValid` (`ChartTemplatesTest.kt:22`).
- User templates are saved with `user.*` ids from `slugId` (`ChartTemplates.kt:580-588`). `createFrom` passes `allowBuiltInEdit = false` (`:605`).
- Imports force `isBuiltIn = false`, reject `ai.draft.*` ids, rename `builtin.*` ids and resolve collisions with `slugId` (`ChartTemplates.kt:707-730`). `TemplateHardeningTest:27-89` covers crafted imports, reserved namespaces and promotion attempts.
- AI drafts use `ai.draft.*` ids. `storeAiDraft` writes only the isolated draft list (`TemplateOs.kt:218-229`). `applyAiDraft` requires `confirmed = true` and calls `createFrom`, which creates a new user id (`TemplateOs.kt:235-251`). `TemplateOsTest:153-233` verifies that existing personal templates are unchanged and drafts survive reload.
- History snapshots store the full `ChartTemplate` (`TemplateOs.kt:260-293`). Undo finds the newest snapshot whose template differs from the current template. Rollback restores a named snapshot. Both call `restoreSnapshot`, validate, save with `allowBuiltInEdit = false`, then append a new history entry (`TemplateOs.kt:184-211`).
- Build-in restore resets only factory ids; user templates stay in the map (`ChartTemplates.kt:691-697`; `TemplateOsTest:79-86,195-202`; `TerminalControllerTest:397-408`).
- `TerminalController.applyTemplate` applies the template to shared `ChartState`, keeps icons/drawings caches aside from clearing viewports, and does not call `drawingStore.clearGroup` or replace drawing editors (`TerminalController.kt:632-644`). Drawings are stored separately by group (`TerminalController.kt:475-497`, `ChartDrawings.kt:440-498`). A dedicated regression test is missing.

## 3. Findings

### TPL-01 — Template OS history misses changes made in the P2.1 template editor (Medium)

- Exact files and lines: `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartTemplatesScreen.kt:280` (duplicate), `:304` (set default), `:349` (rename), `:368` (delete), `:630` (save/edit); `feature/autonomous/src/main/java/com/fot/feature/autonomous/AutonomousController.kt:80` (single shared repository), `:102-112` of `TemplateOs.kt` (baseline snapshots only at service init).
- Reproduction: create a user template in the P2.1 editor. Open Template Studio and inspect its history. `versions(templateId)` is empty unless the service has been reloaded after creation. Edit the template in the P2.1 editor; Template Studio history still shows the old baseline, and undo/rollback uses stale data.
- Root cause: P2.1 screens call `controller.templateRepo` directly. Only `TemplateOsService` methods append history snapshots. Both share one `ChartTemplateRepository` (`AutonomousController.kt:80`).
- Impact: user edits, renames, imports and deletes made in the P2.1 editor cannot be undone or rolled back in Template Studio for the current session. History is incomplete.
- Proposed correction: route user-template mutations from `ChartTemplatesScreen`/`TerminalController` through `TemplateOsService` (or add a repository change listener that records snapshots). Keep built-in edits documented separately. Add a test that edits and deletes through the editor path, then verifies Template Studio history and undo.
- Test proving correction: new regression test using `TerminalController` + `TemplateOsService`, edit/save and delete via the P2.1 path, assert history entries exist and undo restores the template.

### TPL-02 — Template Studio undo/rollback/restore updates the library but not the active chart (Medium)

- Exact files and lines: `feature/autonomous/src/main/java/com/fot/feature/autonomous/AutonomousController.kt:299-308` (`undoTemplate`), `:310-319` (`rollbackTemplate`), `:321-326` (`restoreBuiltInDefaults`); compare `ChartTemplatesScreen.kt:212-216` and `:139-142`, which re-apply the saved/restored template.
- Reproduction: apply a user template. Edit it once in Template Studio (or rollback to another version). Start undo/rollback. The repository has the restored template, but the chart still shows the old configuration until the user taps Apply again.
- Root cause: these controller methods call `terminal.notifyTemplatesChanged()` only. They do not call `terminal.applyTemplateById(templateId)` when the changed template is active.
- Impact: active chart can be stale versus the stored template after undo, rollback or restore defaults. `P22ControllerTest:196-202` only checks that a template exists; it does not check active chart state.
- Proposed correction: when `terminal.state.templateId == templateId` (or when restoring defaults and the active template is built-in), re-apply the changed template. Add a test asserting active pane/timeframe/layers match the restored snapshot.
- Test proving correction: controller test that applies a template, edits it, undoes, and checks `terminal.state` matches the older snapshot.

### TPL-03 — Template repository and Template OS ignore write failures (Medium)

- Exact files and lines: `core/charts/src/main/kotlin/com/fot/core/charts/template/ChartTemplates.kt:488-505` (`persist` returns `Boolean`), `:633-635` (`save` ignores result), `:676-677` (`delete`), `:683-684` (`setDefault`), `:695-696` (`restoreDefaults`), `:728-730` (`importTemplate`); `core/autonomous/src/main/kotlin/com/fot/core/autonomous/template/TemplateOs.kt:227-228` (`storeAiDraft` returns `Ok` after failed persist), `:250` (`applyAiDraft`), `:275` and `:292` (`appendSnapshot*`).
- Reproduction: make the target directory unwritable, then save/import/delete a template. The call returns `TemplateOutcome.Ok` and the in-memory map changes. After restart the change is missing. In `TemplateOsService`, `lastLoadWarning` is set, but the operation still returns success.
- Root cause: `persist()` results are ignored. The repository does not expose a persist-failure outcome or roll back the map.
- Impact: silent data loss or partial state on full disk, permission error or I/O failure. AI draft can show `APPLIED` in memory but reload as `ISOLATED_DRAFT`, allowing a duplicate apply later.
- Proposed correction: check `persist()` in every mutating method. On failure, roll back the in-memory change and return `TemplateOutcome.Error("PERSIST_FAILED", ...)`. In `TemplateOsService`, return errors or keep a visible warning and do not mark the draft applied. Add fault-injection test with an unwritable file.
- Test proving correction: use a directory path as `file` or a read-only parent; assert `Error` and unchanged in-memory list.

### TPL-04 — Stored older-schema templates are not migrated on load (Medium)

- Exact files and lines: `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartTemplatesScreen.kt:399` (text says older schema versions are migrated on load); `core/charts/src/main/kotlin/com/fot/core/charts/template/ChartTemplates.kt:462-486` (`loadFromFile` decodes strict `TemplateStoreFile`; keeps only templates where `validate` passes and `schemaVersion == 1`; no call to `ChartTemplateMigrations.migrate`).
- Reproduction: write a valid schema v0/legacy template into `chart_templates.json` and start a new repository. The loader either fails to decode `TemplateStoreFile` (flat legacy shape) and loads only built-ins with a warning, or skips v0 template entries because `validate` rejects `schemaVersion != 1`. The next save overwrites the file without those user templates.
- Root cause: migration exists only in `ChartTemplateMigrations.migrate` used by `importTemplate` (`ChartTemplates.kt:707-708`). Load path has no store-level migration.
- Impact: user templates from an older schema can be dropped on upgrade. This contradicts the UI message and the template-preservation requirement.
- Proposed correction: detect store schema and legacy entry shapes on load; migrate with `ChartTemplateMigrations`; preserve unknown future entries and write a warning instead of silently dropping; add a v0-on-disk load test.
- Test proving correction: file with legacy v0 template loads as schema v1 user template and survives subsequent save/reload.

### TPL-05 — Validation accepts unknown panel-order ids and missing layer keys (Low)

- Exact files and lines: `core/charts/src/main/kotlin/com/fot/core/charts/template/ChartTemplates.kt:561-562` (only unknown visibility keys are checked; missing keys are accepted), `:576` (`panelOrder` checks duplicates only, not membership in `ChartLayers.panelIds`). `ChartTemplates.kt:514-577` is the whole validator.
- Reproduction: import a template with `workspace.panelOrder = ["NOT_A_PANEL"]` or `layers.visibility = {}`. Validation returns no error.
- Root cause: missing range/membership checks.
- Impact: invalid template configuration can enter the library. No code execution or data loss was found; impact is limited to malformed layout state.
- Proposed correction: validate every `panelOrder` entry against `ChartLayers.panelIds`; require all `ChartLayers.ids` keys in `visibility` (or normalize with defaults); add rejection tests.

### TPL-06 — Built-in protection is inconsistent across entry points; stored file trusts built-in ids/flags (Low)

- Exact files and lines: `core/charts/src/main/kotlin/com/fot/core/charts/template/ChartTemplates.kt:608` (`save` defaults `allowBuiltInEdit = true`), `:638-641` (`update` calls default), `:473-476` (load accepts any valid template into `templates[id]` without checking built-in id/flag ownership); `ChartTemplatesScreen.kt:630` (`allowBuiltInEdit = !isNew`); `QuantScreens2.kt:86` (Template Studio says built-ins are read-only); `TemplateOs.kt:137-143` (Template OS blocks built-in edit by default).
- Verified facts: imports cannot overwrite built-ins (`TemplateHardeningTest:27-89`); the P2.1 editor deliberately allows editing built-in examples and `ChartTemplatesTest:133-151` asserts this. A tampered local store file with `id = "builtin.clean_price_action"` and `isBuiltIn = false` is accepted by `loadFromFile` and hides the built-in badge.
- Impact: not reachable through JSON import. Requires local file tampering or deliberate P2.1 editing. The UI claim that built-ins are read-only is misleading because P2.1 edits persist until `restoreDefaults`.
- Proposed correction: on load, require `builtin.*` ids to be `isBuiltIn = true` and only accept factory ids; clarify the P2.1 editable-built-in policy or force built-in saves through an explicit restore path. Keep user-template protection unchanged.

## 4. Open test gaps

- No test asserts drawings remain stored and visible after `applyTemplate` / `applyTemplateById` (code inspection shows they remain in `FileDrawingStore`).
- No test exercises P2.1 editor edits/deletes followed by Template Studio history/undo (TPL-01).
- No test checks active chart state after Template Studio undo/rollback/restore (TPL-02).
- No fault-injection test for template persistence failure (TPL-03).
- No on-disk schema v0 migration test (TPL-04).
- No test for unknown `panelOrder` ids or missing layer visibility keys (TPL-05).

No code or test files were changed by this auditor.

## 5. P2.2.2 fixes applied (Phase J)

- **A-06 / TPL-03 / TPL-04 fixed:** `ChartTemplateRepository` now backs up unreadable, corrupt or newer-schema template files to a timestamped `templates.json.corrupt-<timestamp>` file before any later write. If backup fails, writes are blocked to protect the original file. `lastBackupPath` and `lastPersistWarning` expose the result.
- **Write failure handling:** `save`, `createFrom`, `duplicate`, `delete`, `setDefault`, `restoreDefaults` and `importTemplate` check `persist()`, roll back in-memory changes and return `TemplateOutcome.Error("PERSIST_FAILED", ...)` (or `0` for `restoreDefaults`). `TemplateOsService` checks history persistence, rolls back the repository and history mutation, and returns `PERSIST_FAILED`; AI draft store/apply/discard also roll back on failure.
- **History recovery:** `TemplateOsService` init restores missing user templates from the newest valid history snapshot. It never overwrites built-ins or existing valid templates. Built-ins remain factory-owned; stored entries with mismatched `builtin.*` id/flag are skipped.
- **Migration:** stored schema v0 template entries are normalized to schema v1; a flat legacy single-template store is migrated to a user template. Unknown future entries are skipped with a warning and the original file is backed up.
- **Tests run (Phase J):** `./gradlew :core:charts:test :core:autonomous:test --console=plain` -> BUILD SUCCESSFUL. New tests: `legacyFlatTemplateStoreIsMigratedToUserTemplate`, `corruptTemplateStoreIsBackedUpBeforeAnyOverwrite`, `repositoryWriteFailureReturnsErrorAndRollsBackInMemoryState`, `templateOsRecoversUserTemplateFromHistoryAfterTemplateFileCorruption`, `templateOsHistoryWriteFailureRollsBackTemplateEditAndReturnsError`.
- **Still open:** TPL-01 (P2.1 editor bypasses Template OS history), TPL-02 (undo/rollback does not re-apply active chart), TPL-05 (panelOrder/missing layer validation), TPL-06 (P2.1 built-in edit policy). These are not changed in this fix.

## 6. P2.2.2 closure status (Phase J)

| Finding | Severity | Closure status |
|---|---|---|
| TPL-03 write failures ignored | Medium | FIXED — repository and Template OS roll back and return `PERSIST_FAILED`; tests pass. |
| TPL-04 legacy schema migration | Medium | FIXED — schema v0 entries normalized and flat legacy store migrated; tests pass. |
| A-06 / persistence recovery | High | FIXED — corrupt backup, history recovery, built-in protection; tests pass. |
| TPL-01 P2.1 editor bypasses history | Medium | ACCEPTED LIMITATION — Template Studio history does not capture P2.1 editor edits. |
| TPL-02 undo/rollback does not re-apply active chart | Medium | ACCEPTED LIMITATION — library updates, active chart state is not replaced. |
| TPL-05 / TPL-06 validation and built-in edit policy | Low | ACCEPTED LIMITATION — explicit validation gaps remain. |

Existing built-in templates and user templates were not deleted. New tests in `ChartTemplatesTest` and `TemplateHardeningTest` ran in the fresh full run: `core:charts` 25 tests passed; `core:autonomous` 85 tests passed. Device-level Template Studio validation remains NOT TESTED — BLOCKED.
