# Evidence Report — N04 Command Palette, Global Search, Keyboard Shortcuts

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`. Commit: the `feat(N04)` commit that adds this report.
- PR: the Wave 3 (continued) draft PR (#22).
- CI runs: listed in the PR body once they finish.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. Typed command registry | YES | NEW `core/model/.../command/FotCommands.kt`. `FotCommandAction` is a sealed type with eight cases: Navigate, SetInstrument, SetTimeframe, ToggleChartLayer, RunBacktest, OpenRunCard, OpenSettings, ShowShortcuts. `FotCommandCatalog.build` makes one `go:<id>` command per `FotDestinations` entry (all 30), plus instrument, timeframe, chart-layer, backtest, settings and shortcuts commands. |
| 2. Palette: `Ctrl/⌘+K`, search icon, fuzzy ranking, recents | YES, with deviation 1 in §8 | NEW `app/.../command/CommandPaletteHost.kt` and `CommandCenter.kt`. `FotCommandRanker.rank` scores prefix > word prefix > substring > keyword/group > subsequence, adds a recent bonus, and lists recents first on an empty query. `RecentCommands` is bounded to 20, deduplicated and most recent first. The `FotCommandPalette` UI from D03 gains pre-ranked input, a keyboard highlight and disabled rows with a status. |
| 3. Shortcuts from `05 §4` in palette entries and a `?` sheet | YES | `FotShortcuts.all` drives both the entry hints and the shortcuts sheet (`fot_shortcuts_sheet`). The table is in `05 §4.1`. `[` / `]` and `R` are new in `InstitutionalTerminalScreen` (`institutionalShortcut`). Chart pan, zoom and Home/End were already in C01. |
| 4. Focus traversal verified on the shell and terminal | YES (shell rail and terminal key routing) | `N04CommandPaletteTest.tabTraversesTheRailTopToBottomThenItsSearchButton` and `terminalBracketsSwitchWorkspaceAndRTogglesReplay`. The Institutional root box is focusable and takes focus on entry, so its shortcuts work without a click first. |

**Execution.** `FotApp.executeCommand` maps each action to an existing path and adds no new navigation strings:
- **Navigate:** looks the id up in `FotDestinations.byId`, then navigates to the catalog's own route. Terminal goes through `navigateTop`.
- **SetInstrument / SetTimeframe / ToggleChartLayer:** call the existing `TerminalController`.
- **RunBacktest:** calls the existing `runBacktest()`, then shows its error or opens the terminal.
- **OpenRunCard:** calls the NEW `AutonomousController.openRunCard(id)`. It opens a stored card in Quant OS › Research & Data, shown first and marked "Opened from the command palette". Run Cards have no route of their own.
- **OpenSettings, ShowShortcuts:** open those surfaces.

**Data contract (prompt §9).** Recent command ids are persisted to `filesDir/fot/command_recents.txt`: one id per line, at most 20. Each id is validated against `^[A-Za-z0-9][A-Za-z0-9:._-]{0,100}$` on load, and unknown ids are ignored, and writes are atomic (temp file then rename). The file is new, so no older format exists and no migration is needed. N05 will move it into the layout store (§8).

## 3. Acceptance criteria
| # | Criterion | Result | Evidence |
|---|---|---|---|
| 1 | Every navigable catalog destination reachable from the palette (test iterates catalog) | PASS | `N04CommandPaletteTest.everyNavigableCatalogDestinationIsReachableFromThePalette` iterates `FotDestinations.all` and checks every destination whose route is not parameterised (at least 15). For each one it types the title, activates `go:<id>` and asserts that the `NavHostController`'s current route equals the catalog route. `FotCommandsTest.everyNavigableCatalogDestinationHasAnEnabledCommandAndPlannedOnesAreDisabled` covers all 30 at model level. |
| 2 | Shortcuts work in Robolectric tests | PASS | Same test class: `Ctrl+K` opens and toggles the palette, `Enter` runs the highlighted result, `Esc` closes. `?` opens the sheet with one row per `FotShortcuts.all` entry. `?` typed in the search field does not open it. `]` / `[` cycle the Institutional workspace and `R` toggles replay on and off. |
| 3 | Performance numbers reported from JVM tests | PASS | `FotCommandsTest.filtering200CommandsPerKeystrokeIsFast`, 201 commands, in the full-suite run in this container: per-keystroke median 0.091 ms, p95 0.120 ms (budget 16 ms). Open, meaning catalog build plus empty-query rank, took 0.737 ms (budget 100 ms). An earlier single-class run gave 0.120 / 0.331 / 1.434 ms. The median is asserted. These are JVM numbers, not device numbers (§6). |

**Required behaviour (prompt §7).**
- **PLANNED destinations are disabled with their status.** "Historical Intelligence Center" is listed with "Planned · W01" and cannot be activated: `plannedDestinationsAreListedDisabledWithTheirStatus` asserts `assertIsNotEnabled`. Section destinations with no route are listed disabled with "No route yet · opens inside its host (N03)".
- **No command crosses the product boundary.** The sealed action type has no order, execution, broker or promotion case, so such a command cannot be built. `noCommandCrossesTheProductBoundary` also checks that no enabled command title mentions live orders, placing orders, brokers, executing trades, real money, promotion or going live, and that no non-navigation command mentions a broker. Integration Management is only a navigation target.

**Security (prompt §10).**
- `RunCardIds.parse` accepts only `run card <id>` or `rc <id>`, or a bare id with a known prefix (`vbt-`, `v4-`, `r04-`, `run-`, `loop-`).
- The id must match `^[A-Za-z0-9][A-Za-z0-9._:-]{2,63}$`. It is only ever looked up among stored Run Cards, never used as a route. `runCardIdsAreValidatedNeverTreatedAsRoutes` and `unknownRunCardFailsWithAToastAndThePaletteStaysOpen` cover a malformed id (`../settings`), which produces no command.
- Navigation uses only catalog routes; query text is never navigated to.

**Failure behaviour (prompt §14).** A failing command shows a toast with the reason, and the palette stays open: an unknown Run Card id gives "No stored Run Card with ID …" (Robolectric test above), a disabled entry gives its status, and a backtest failure gives the engine's error.

**Edge cases (prompt §13).**
- **No hardware keyboard:** the rail search button (Medium+) and "Search commands and workspaces" in the More hub (Compact) open the palette (`railSearchOpensThePaletteForTouch`).
- **Text fields:** `Ctrl+K` is handled in the root preview pass, so it works while typing. Single-key shortcuts are handled after the field, so typing `?`, `[`, `]` or `R` never triggers them.
- **IME composition:** the query is the field's text, and ranking runs on whatever the field reports.
- **Empty results:** "No matching command."
- **Very long titles:** the D03 palette row caps the title at two lines and the meta line at one. The query is capped at 120 characters.

## 4. Tests
- NEW `core/model/.../command/FotCommandsTest.kt` (8 tests: ranking, recents, catalog coverage, boundary, Run Card validation, shortcuts, performance).
- NEW `app/.../N04CommandPaletteTest.kt` (9 Robolectric tests: key events, catalog reachability, disabled PLANNED, failure toast, shortcuts sheet, text-field conflict, touch entry, focus order, terminal keys).
- No existing test was modified.
- Full CI unit-test command (this container, `--continue`), JUnit XML totals excluding `testReleaseUnitTest`: **1,645 tests, 0 failures, 10 skipped**. C02 ended at 1,628 / 0 / 10, so this is +17 tests.
  - Two runs of the new Robolectric class failed while it was being written. The toast text is in a child node, and the test host starts in touch mode, where clickables do not take focus.
  - The test was corrected to look in the unmerged tree and to switch the input mode to keyboard, as a hardware key press does. The final class run was 9 / 0 / 0, and the full run above includes it.
- `lintDebug` on `core:designsystem`, `feature:autonomous` and `app`: 0 errors. The lint summary is unchanged at 0 errors, 38 warnings, 23 hints.

## 5. Visual evidence
At the owner's instruction (no screenshot work), the palette baselines in prompt §16 were not produced: Compact and Expanded, empty and filled. Existing G01 tests still run. The rail now has a search button and the More hub a search button, so those baselines change. They are re-recorded by the CI `record_baselines` run and committed separately.

## 6. Performance evidence
JVM numbers from §3 #3. They come from Robolectric/JVM in this container, not from a device. Device timing belongs to Q02.

## 7. Guard scans
All PASS:
- phase 2–2.4 scans;
- `verify_artifacts.py` (all phases);
- `fot-p1/tools/validate_p1.py`;
- `contrast_check.py`;
- `scan_tokens.py`: dp count unchanged at 651, and the new UI code uses tokens only;
- the `tools/v5` unit tests.

## 8. Deviations and open items
1. **No top-bar search yet.** The global top bar is N02, which is not built yet. Until then, the touch entry points are the rail search button and the More-hub button. N02 adds the top-bar search button, calling the same `CommandCenter.openPalette`.
2. **Recents in a small file, not DataStore.** The file is bounded, validated and written atomically. N05 moves it into the schema-versioned layout store.
3. **Focus order is verified for the shell rail and the Institutional terminal, not for every screen.** The rail and terminal are the surfaces N04 changes. Per-screen traversal belongs to each W package's tests and to Q01.
4. **No palette baselines** (§5).
5. **Run Cards open in their host section.** They have no route, so "open Run Card" opens Quant OS › Research & Data with that card first. W02 can give it its own detail route.

## 9. Honesty statement
- No live execution, broker or network path added: yes. No command can place, promote or execute anything.
- PLANNED destinations are visible but disabled with their status; nothing pretends to exist.
- Results above are from commands actually run in this container.
