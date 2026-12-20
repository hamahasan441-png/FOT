# Evidence Report — N05 Workspace Persistence and Restoration

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`. Commit: the `feat(N05)` commit that adds this report.
- PR: a new draft PR (opened with this commit; #23 is merged).
- Owner decisions:
  - D13-18 (retention) stays UNDECIDED. Nothing is deleted on a schedule. Legacy files are kept as backups, and damaged files are copied to quarantine.
  - Cloud sync is excluded, as the prompt says.

## 2. Scope delivered
| Scope item | Done? | Where |
|---|---|---|
| 1. One `LayoutStore`: schema v1, atomic JSON, backup; named layouts and the last session | YES | NEW `core/model/.../layout/LayoutStore.kt` (§2.1) |
| 2. Migrate the Institutional `.properties` and the terminal session into it, once, logged, old files kept | YES | `InstitutionalTerminalController.load`, `terminalSessionStore()` in `TerminalController.kt`, `LayoutStore.migrateLegacy` (§2.2) |
| 3. Restore on launch, plus "Reset layout" per group | YES | `FotApp` restore and record effects; `LayoutStore.resetGroup` with the participants (§2.3) |
| UI: a layout menu in each group header; confirm before overwrite | YES, with a Compact deviation | NEW `app/.../LayoutMenu.kt`. Medium and wider: an icon in the top bar. Compact: the palette command "Layouts: save, apply or reset" (§2.4, §8.1) |

### 2.1 The store
- **File.** `files/fot/layout/layout_store.json`. It holds:
  - the last session (route and group);
  - one string-map section per owner (`terminal`, `institutional`);
  - named layouts per group;
  - a migration log.

  It holds layout state only: no market data, signals, run results or credentials.
- **Writes.** Every write goes to a temp file, then an atomic move (with a plain-move fallback). The previous good file is kept as `layout_store.json.bak`. Unchanged values do not rewrite the file.
- **Damaged file.** Covers a file that does not parse, has an unexpected shape, has no schema version or is out of bounds:
  - it is copied to `layout/quarantine/layout_store.json.corrupt-<ms>`, with a `.reason.txt` (the `IntegrityGuardian.quarantineCorruptFile` pattern);
  - then `.bak` is tried and, if good, written back without overwriting `.bak`;
  - otherwise defaults are used.

  The app shows the store's notice once as a warning toast.
- **Bounds.**
  - The file may be at most 2 MiB; a larger one is quarantined unread.
  - A section may hold at most 4,096 entries, each value at most 256 Ki characters.
  - A layout name may be 1–40 characters, with no control characters.
  - Each group may have at most 20 layouts, and the store at most 200.
  - The migration log keeps at most 50 entries.
- **Newer schema (downgrade).** The store opens read-only on defaults and never writes. The newer document is not half-read. The menu's Save and Reset are disabled, and the file is byte-identical afterwards (tested).
- **Concurrent writes.** Every mutation and write holds one lock. `LayoutStore.shared(file)` gives one instance per file per process, so the shell and both terminal controllers share one document. Eight threads × 25 writes lose nothing (tested).

### 2.2 Migration
- **Institutional terminal.**
  - **Read.** `p2_3_1/institutional_terminal.properties` (schema 1 or 2) is read with the N03 validation unchanged.
  - **Import.** If it is readable, it is imported into the `institutional` section. The migration is logged with the source, the item count and the preset count. The file is renamed `institutional_terminal.properties.migrated-bak`, byte for byte.
  - **Unreadable file.** It is not imported, and the N03 notice still shows. Its next save goes to the store.
  - **Schema.** The section's own schema is now 3, which adds `flowPane.<layerId>`: the C02 delta/CVD pane heights, held in memory until now.
- **Chart terminal.**
  - **Import.** `terminal_session.json` is imported into the `terminal` section under `session`, logged, and kept as `terminal_session.json.migrated-bak`.
  - **No persistence.** With no layout store (`persist = false` or `layoutStore = null`), the P2.1 file is read and written as before. The `TerminalSessionStore(File)` constructor and format are unchanged.
- **Imported once.** A relaunch finds the section and does not import again.

### 2.3 Restoration
- **Last route.**
  - **Recording.** `FotApp` records the route on screen and its group after every navigation. Arguments are filled in, so it records `virtual/positions/POS-1`, not the template. Terminal redirect routes are never recorded.
  - **Restoring.** On launch, once per launch (guarded by `rememberSaveable`, so an Android-restored back stack is not navigated twice), it reopens the last route if the catalog knows it and it is not a terminal redirect. An unknown route, or one the graph does not serve, opens the terminal as before.
- **Trade group.** Everything below comes from the two sections:
  - the unified workspace;
  - every pane's instrument and timeframe;
  - layers and visual settings;
  - side-panel widths and collapse state;
  - the replay position (`ChartState.replayIndex`);
  - the institutional template, overlays and right panel width;
  - the flow-pane heights.
- **Missing instrument.** A pane whose instrument this build does not have falls back to the default instrument. `sessionWarning` names the missing one.
- **Larger window on a phone.**
  - **Clamping.** Saved side-panel widths are clamped on restore: 160–420 dp on the left, 160–520 dp on the right.
  - **Fitting.** `fitSidePanels` shrinks both panels in proportion, so the chart keeps at least 320 dp.
  - **Compact.** It uses the existing compact panel sheet, so saved widths do not apply.
- **Reset layout.**
  - **Terminal.** Applies the default template and keeps the active instrument and timeframe.
  - **Institutional.** Resets workspace, template, panel, overlays and flow panes. It keeps presets and paper tickets, which are user data and never part of a layout.
  - **Other groups.** They have no layout participant yet, so Reset opens their landing page and says so.

### 2.4 Layout menu
- **Medium and wider.** A layout icon (`layout_menu_button`, "Layouts for <group>") sits in the shell top bar, before search. Its group is the one on screen; More and unknown routes have none.
- **Compact.** The 360 dp top bar has no room for another icon: the first try wrapped the bar and took chrome to 21%, against the N02 budget of 15%. Compact therefore opens the same menu from the palette command `action:layouts` (§8.1).
- **Menu items.**
  - Each saved layout of the group (apply).
  - "Save current layout…": a name prompt. A name that exists asks "Replace layout?" first.
  - "Reset layout": asks first; destructive style.
- **Name prompt.** An in-tree overlay like the command palette: a scrim and a card. Enter saves, and Escape, Cancel or a scrim tap cancels.
- **What a layout holds.** A named layout captures the group's participants (terminal session, institutional layout keys) and the route it was saved on. Groups without participants save and restore their route only; their W packages add participants.

## 3. Acceptance criteria
| Criterion | Status | Evidence |
|---|---|---|
| 1. The restoration test passes for every group | PASS | `N05WorkspaceRestorationTest.everyGroupRestoresItsLastRouteAfterProcessDeath` covers all seven nav groups. For each, it navigates, drops the per-process store, recreates the whole composition and asserts the same concrete route and group. The Trade group's full state is covered by `N05LayoutMigrationTest.theTradeGroupRestoresWorkspaceInstrumentTimeframePanelsAndReplay` and `theTerminalRestoresItsUnifiedWorkspaceAfterProcessDeath`. |
| 2. Migration preserves the Institutional presets (count parity) | PASS | `theInstitutionalPropertiesFileMigratesOnceWithPresetParity`: 3 presets before, 3 after, the log records 3, the backup is byte-identical and a relaunch does not import again. |
| 3. Cold-start delta measured and reported | PARTLY | JVM measurement only (§6). G02 on a device is not runnable here (§8.2). |

## 4. Tests
**New:**
- `core/model/.../layout/N05LayoutStoreTest.kt` (11 tests). Covers:
  - create and reopen; backup and no temp files;
  - a corrupt file recovered from `.bak`; a corrupt file with no good backup going to defaults; an oversized file;
  - a newer schema that is never overwritten;
  - bounds; named layouts, including overwrite, apply, delete and reset;
  - legacy import; eight concurrent writers; no rewrite when nothing changed.
- `app/.../N05WorkspaceRestorationTest.kt`.
  - **Phone (6 tests):** every group restores; the terminal's unified workspace restores; the layout menu from the palette (save, overwrite asks and cancel keeps the old layout, apply, reset asks, saved layouts survive process death); a corrupt store; a newer store; an unknown saved route.
  - **Expanded (`N05LayoutMenuExpandedTest`, 1 test):** the top-bar icon, a Trade save with its route, Research reset to its landing page, no menu on More.
- `app/.../N05LayoutMigrationTest.kt`.
  - **Robolectric (7 tests):** Trade full restore; Institutional migration parity; terminal session migration; missing instrument; clamped widths; reset keeps presets, instrument and timeframe; cold-start measurement.
  - **JVM (`N05SidePanelFitTest`, 1 test).**

**Updated, with the reason commented in each test:**
- `P231InstitutionalUiTest.controllerPreservesOverlayCustomisationAcrossTemplateSwitchAndPersistsOnlyOwnFile`:
  - the settings file is now the layout store, so `dir.list()` is `["layout"]` and the old properties file is absent;
  - the restart drops the per-process store, so it reads disk.
- `N03UnifiedTerminalControllerTest`:
  - `readStore` reads the store's `institutional` section from disk;
  - the schema assertion is now 3.

**Results (all run in this container):**
- **Full CI unit command** (`testDebugUnitTest` plus the JVM module tests, as in CI): **899 tests, 0 failures, 0 errors, 8 skipped**, totalled from the JUnit XML (release variant excluded). `:core:model:test`, `:core:common:test` and `:core:network:test` were restored from the build cache of an earlier run in this container with identical inputs.
  - The total is lower than N03's 1,684 because the Roborazzi screenshot cases were removed at the owner's request after that count (V5-DEC-08). `app` has 175 `@Test` methods and 175 ran.
- **N05 suites:**

  | Suite | Tests | Failures |
  |---|---|---|
  | `N05LayoutStoreTest` | 11 | 0 |
  | `N05WorkspaceRestorationTest` | 6 | 0 |
  | `N05LayoutMenuExpandedTest` | 1 | 0 |
  | `N05LayoutMigrationTest` | 7 | 0 |
  | `N05SidePanelFitTest` | 1 | 0 |

- **Updated suites:** `N03UnifiedTerminalControllerTest` 7/0, `P231InstitutionalUiTest` 6/0, all N02 shell tests pass (including the Compact 15% and Expanded 10% chrome budgets).
- **Failures found and fixed on the way:**
  - The first layout menu was a row under the top bar. It broke the three N02 chrome-budget tests, so it moved into the top bar (Medium+) and the palette (Compact).
  - A text field in an `AlertDialog` never went idle under Robolectric, so the name prompt became an in-tree overlay (§8.5).
  - `isRestorableRoute` first rejected catalog aliases the graph serves (`signals/<id>`). It now accepts every route the catalog resolves except terminal redirects, and navigation is guarded.

## 5. Visual evidence
None, per the owner's instruction (V5-DEC-08). No screenshots or baselines were produced.

## 6. Performance evidence
- **JVM measurement** (`N05LayoutMigrationTest.coldStartCostOfTheStoreIsMeasured`, Robolectric JVM in this container): a store of 63,499 bytes with 20 named Trade layouts loads in 3.88, 3.15, 3.21, 2.68 and 2.40 ms over five cold loads. Each load drops the per-process instance, so it reads and parses disk.
- **What it adds at launch:** one file read and parse of that size, one legacy import the first time only, and one navigation when a last route is restored.
- **Not measured:** the device cold-start delta (G02). No device figure is claimed (§8.2).

## 7. Guard scans
All PASS:
- phase 2–2.4 scans;
- `verify_artifacts.py` (all phases);
- `fot-p1/tools/validate_p1.py`;
- `contrast_check.py`;
- `scan_shell.py`;
- the `tools/v5` unit tests (21);
- `scan_tokens.py`: the dp total is unchanged at 645 and the allowlist was not regenerated. New code uses tokens only.

Lint: `lintDebug` was re-run on the four changed Android modules (`app`, `core:designsystem`, `feature:workspace`, `feature:autonomous`). `lint_summary.py` over all 13 modules' reports gives 0 errors, 38 warnings, 23 hints, unchanged from the baseline.

## 8. Deviations and open items
1. **Compact layout menu is in the palette, not in a header.**
   - The prompt asks for a menu in each group header. On Medium and wider it is an icon in the top bar (the shell header).
   - On Compact, adding it took the 360 dp top bar to two rows and the chrome to 21%, which the N02 test fails (budget 15%). Compact therefore opens the same menu from the command palette ("Layouts: save, apply or reset").
   - A visible Compact trigger needs a top-bar redesign with its own visual review, which the no-screenshot instruction rules out here.
2. **G02 cold-start journey not run on a device.** Only the JVM store-load cost is reported (§6). No device cold-start delta is claimed.
3. **Groups other than Trade restore their route only.** Home, Intelligence, Research, Strategy and Portfolio & Risk have no persisted panel state yet. Their W packages (W01–W08) register `LayoutParticipant`s through the same store.
4. **No delete in the layout menu.** Layouts can be replaced (the overwrite confirmation) and the store API has `deleteLayout`, but the menu has no delete item yet. The 20-per-group limit says "Replace one instead."
5. **Name prompt is an in-tree overlay, not a `FotDialog`.**
   - A text field inside the Material `AlertDialog` window never reached idle under Robolectric: an isolated `FotDialog` + `FotTextField` test timed out, while the same dialog without a field went idle.
   - The prompt therefore uses the command palette's in-tree overlay pattern. The overwrite and reset confirmations are still `FotConfirmDialog`.
6. **Terminal session values stay JSON text inside the store.** The `terminal` section's `session` value is the P2.1 `TerminalSession` JSON, unchanged. This keeps `core/model` free of chart types, and a format change still goes through `TerminalSession.schemaVersion`.

## 9. Honesty statement
- No live execution, broker or network path was added. The layout store holds layout state only.
- A damaged store is never half-applied: it is quarantined, then restored from backup or replaced by defaults, with a notice.
- A newer store is never overwritten.
- A missing instrument is never invented: the pane falls back to the default and the warning names the missing one.
- Results above are from commands actually run in this container.
