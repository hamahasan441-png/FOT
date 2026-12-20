# Evidence Report — N03 Unified Terminal

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`. Commit: the `feat(N03)` commit that adds this report.
- PR: the Wave 4 draft PR (opened with this commit; #22 is merged).
- Owner decisions: V5-DEC-03 is DECIDED (c). Legacy routes resolve to their target destinations, and the 25 legacy screen IDs keep resolving.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. One `UnifiedTerminalScreen` hosting the single chart pane and a workspace switcher | YES | NEW `feature/autonomous/.../UnifiedTerminalScreen.kt`. NEW `UnifiedTerminalWorkspace.kt` lists the workspaces (below). |
| 2. `TerminalController` owns chart state; `InstitutionalTerminalController` owns workspace and overlay state | YES | `InstitutionalTerminalController.unifiedWorkspace` and `selectUnifiedWorkspace`. Every workspace reads the one shared `TerminalController`. |
| 3. Compact: header selector plus analytics sheet. Expanded+: strip plus `FotSplitPane` | PARTLY | Compact selector and Medium+ strip: YES. Three-detent sheet and `FotSplitPane`: not yet (§8.1). |
| 4. Market Watch becomes the terminal watchlist panel | YES | `market-watch` opens Advanced Chart in workspace mode with the watchlist open (`TerminalController.openWatchlist`). |
| 5. `terminal`, `institutional-terminal`, `chart`, `workspace` resolve to the Unified Terminal; `quant-os/<destination>` resolves to its group destination | YES | `FotApp` redirects and the catalog (§2.2). |
| 6. Split `InstitutionalTerminalScreen.kt` (no file > 600 lines) | YES | 1,796 lines split into seven files of at most 421 lines (§2.3). |

**Workspaces (`UnifiedTerminalWorkspace`):**
- Rows 2–9 of `05 §2`: Trading Focus, Advanced Chart, Footprint, Order Flow, Volume Profile, Dual HVN, Big Trade and Liquidity.
- Replay entry.
- Master Trader, Strategy Research and Paper Trading. These stay in the terminal until W05, W02 and W07 give them group workspaces, so no capability is lost in between.

**Which surface each workspace uses.**
- Advanced Chart is the shell B multi-pane chart terminal (`ChartTerminalScreen`).
- Every other workspace is the institutional surface in unified mode. In unified mode it has no back button, no strip of its own and no key handler, because the unified terminal owns those.
- Dual HVN is a new `DualHvnPanel`. It shows the dual-HVN view of the existing Volume Profile data: Profile A and B HVNs, POCs, HVN overlap and structural confluence. It uses the same replay step; a missing profile stays "unavailable".
- A fresh install, and a file from before N03, open on Advanced Chart, which was the terminal's landing screen before N03.

### 2.1 Layout
- **Medium and wider.** One workspace strip (`unified_workspace_strip`, one chip per workspace) sits under the shell bars. The institutional surface no longer shows its own strip inside the unified terminal.
- **Compact.** A selector (`unified_workspace_selector`, a menu of every workspace) sits in the active workspace's own header:
  - in the institutional header, it takes the slot of the old institutional selector;
  - in Advanced Chart, it replaces the "FOT" label.
  - The app's bottom bar stays the only bottom bar.
  - The templates button returns to the Compact institutional header, because the More sheet that held it is not reachable inside the unified terminal.
- **Keys.** `[` / `]` cycle all unified workspaces and wrap; `R` toggles replay (`unifiedTerminalShortcut`). The standalone Institutional Terminal keeps `institutionalShortcut`.

### 2.2 Routes
- **One screen route.** `terminal` is the only terminal screen route.
- **Legacy routes.** `institutional-terminal`, `workspace`, `chart` and `market-watch` select a workspace and then return to the existing `terminal` back-stack entry, so no second terminal entry is stacked (tested):
  - `institutional-terminal` opens Trading Focus, or the active institutional workspace if one is already selected.
  - `workspace` and `chart` open Advanced Chart in Workspace and Focus mode.
  - `market-watch` opens the watchlist.
- **Workspace routes.** Each Trade destination has `terminal/<workspace>`, for example `terminal/footprint` or `fot://terminal/footprint`.
  - `FotDestinations` gives Trading Focus, Footprint, Order Flow, Volume Profile, Dual HVN, Big Trade and Liquidity these routes, so they are now navigable: from the palette, from deep links and from the route sweep.
  - `institutional-terminal` becomes a legacy route of Trading Focus.
  - An unknown workspace tag opens the terminal and shows a toast.
  - The catalog also lists `terminal/{workspace}` as a legacy template of Advanced Chart. Any other `terminal/<tag>`, for example `terminal/replay`, therefore resolves inside the Trade group.
- **Quant OS sections.** `quant-os/<section>` opens that Quant OS section. The catalog resolves it to the section's destination, so the shell selects that group: for example, `quant-os/backtest_lab` → Backtesting Laboratory → Research. Unknown or unsafe sections fall back to Home with a notice.
- **Retired P2 screens.** `WorkspaceScreen`, `ChartScreen` and `MarketWatchScreen` are no longer reachable from `FotApp`. Their composables and their own tests stay.

### 2.3 File split (acceptance 3)
`InstitutionalTerminalScreen.kt` (1,796 lines) became:

| File | Lines |
|---|---|
| `InstitutionalTerminalScreen.kt` (screen, content, header, strip) | 421 |
| `InstitutionalAnalyticsPanels.kt` (panel host, focus, footprint, order flow, DOM) | 393 |
| `InstitutionalResearchPanels.kt` (master trader, risk, research, replay, paper) | 334 |
| `InstitutionalTerminalChrome.kt` (mobile nav, sheets, status bar, dialogs) | 319 |
| `InstitutionalMarketPanels.kt` (volume profile, big trade, liquidity, Dual HVN) | 276 |
| `InstitutionalChartStage.kt` (chart stage, ladder overlay, resize handle) | 219 |
| `InstitutionalTerminalCommon.kt` (formatters, tones, tokens, shortcuts) | 107 |

The split moves code only; it changes no behaviour.
- The private helpers that the other files use became `internal`.
- `fmt` was renamed `fmtNum` because `QuantScreens.kt` has its own private `fmt`.
- The import blocks were trimmed to what each file uses.

**Other unified-terminal screens.**
- `ChartTerminalScreen.kt` (786 → 500) moved its workspace body, pane grid and drawing toolbar to NEW `ChartTerminalBody.kt` (323).
- `TerminalPanels.kt` (679 → 438) moved six panels to NEW `TerminalPanelsExtra.kt` (260).
- `InstitutionalTerminalController.kt` stays at 588 after its two result data classes moved to NEW `InstitutionalTerminalModels.kt`.
- Two files over 600 lines remain: `TerminalController.kt` (853, the chart state owner) and `ChartPaneView.kt` (1,615, the chart renderer, which §18 excludes). See §8.2.

## 3. Acceptance criteria
| # | Criterion | Result | Evidence |
|---|---|---|---|
| 1 | One terminal route; legacy routes resolve to it | PASS | `N03UnifiedTerminalPhoneTest.legacyAndWorkspaceRoutesLandOnTheOneTerminalRoute` navigates eight legacy and workspace routes. For each it asserts that the current route is `terminal` and the expected workspace is shown, and finally that exactly one `terminal` entry is on the back stack. `N03TerminalRoutesTest` (core:model) checks catalog resolution and groups. |
| 2 | All ported tests green; no test deleted | PASS | No test was deleted. Updated tests and their reasons are listed in §4. `P231InstitutionalUiTest`, `TerminalUiTest`, `TabletShellTest`, `NavigationAndShellTest`, `N02AppShellTest` and `N04CommandPaletteTest` pass. Full-suite totals are in §4. |
| 3 | No file in the unified terminal over 600 lines | PASS for screens | All Unified Terminal screen files are ≤ 500 lines (§2.3). The two controller and renderer exceptions are in §8.2. |
| 4 | Persisted-format compatibility tests pass | PASS | `N03UnifiedTerminalControllerTest.aSchemaOneFileLoadsUnchangedAndMigratesToSchemaTwoOnTheNextSave` loads a fixture with every key P2.3.1 writes: workspace, template, panel width and collapse, overlay override, preset and paper ticket. It checks each value, then checks that the next save writes schema 2 with `unifiedWorkspace` and every other v1 key unchanged. The P2.1 terminal session files (`files/fot/*`) are not changed by N03. |
| 5 | A phone shows one bottom bar (the app's) and a terminal workspace selector | PASS | `theTerminalOpensOnAdvancedChartWithOneBottomBarAndAWorkspaceSelector`, plus the per-route assertions in the legacy-route test: one `fot_bottom_bar` and one `unified_workspace_selector`. |

**Required behaviour (prompt §7).**
- The chart gestures, drawings, replay, templates and overlay controls are the existing composables, unchanged apart from the file split. Their tests (`P231InstitutionalUiTest`, `TerminalUiTest`) pass.
- The active workspace persists across navigation (`theSelectorSwitchesWorkspacesAndTheChoicePersistsAcrossNavigation`) and across controller instances, as on process restart (`theActiveUnifiedWorkspacePersistsAcrossControllerInstances`).

**Failure behaviour (prompt §14).**
- An unreadable file (a malformed escape that makes `Properties.load` throw) is not half-applied. Every value uses its default, and `loadNotice` says "Terminal preferences could not be read…". The next save writes a valid file.
- Invalid values each fall back to their default, and one notice names the keys (up to three). Invalid values include an unknown workspace, a non-numeric width, a bad colour and a NaN opacity.
- A newer or unknown `schemaVersion` reads the known keys and says so.
- The terminal shows the notice above the workspace with a Dismiss button. The notice is never persisted.
- **Change from before.** Previously these cases fell back silently.
- Tests: `invalidSavedValuesFallBackToDefaultsWithANotice`, `anUnreadableFileUsesDefaultsWithANoticeAndIsReplacedOnTheNextSave` and `anUnknownSchemaVersionReadsKnownKeysAndSaysSo`.

**Security (prompt §10).** The paper-ticket gate is unchanged: Risk PASS and ENTER_PAPER only. `requestPaperTicket` was not edited, and the v1 fixture test checks that a loaded ticket is still `brokerSent = false`.

**Edge cases (prompt §13).**
- **Switching workspace during replay.** The replay index is unchanged after cycling through every workspace (`switchingWorkspaceDuringReplayKeepsTheReplayPosition`).
- **Overlays enabled in one workspace and absent in another.** Overlays belong to the template, not the workspace, so they carry across workspaces, as before.
- **Deep link to a workspace.** `fot://terminal/<workspace>` resolves (catalog test). An unknown tag opens the terminal with a toast (`anUnknownWorkspaceRouteStillOpensTheTerminal`).
- **Panel resize to min/max.** Unchanged (clamped 248–420 dp).
- **Rotation and process death.** The workspace is in the controller and its file, not in composition state.

## 4. Tests
**New tests.**
- NEW `core/model/.../N03TerminalRoutesTest.kt` (4 tests): Trade workspace routes, legacy aliases, `quant-os/<section>` resolution and groups, and unsafe sections.
- NEW `app/.../N03UnifiedTerminalControllerTest.kt` (7 Robolectric tests): v1 compatibility and migration, persistence, institutional/unified sync, invalid values, unreadable file, unknown version and replay.
- NEW `app/.../N03UnifiedTerminalTest.kt` (9 Robolectric tests in two classes):
  - Compact: landing, eight legacy routes, selector persistence across navigation, Dual HVN, watchlist, `quant-os/<section>` and an unknown workspace;
  - Expanded: the strip replaces the institutional strip, and the bracket keys cycle workspaces.

**Existing tests changed, with reasons** (each has a comment in the test, and no assertion was removed without a replacement):
- **`NavigationAndShellTest.moreHubOpensPreservedWorkspaceAndChartCanonicalScreens`.** SCR-02 (`workspace`) and SCR-03 (`chart`) now open Advanced Chart. The test asserts the unified terminal plus `chart_terminal_screen` or `terminal_mode_focus`, where it asserted the retired P2 `workspace_chart_area` and "Institutional Chart". The P2 `WorkspaceScreen` keeps its own smoke test in `AccessibilityAndStatesTest`.
- **`N02AppShellPhoneTest.institutionalTerminalInTheShellUsesAHeaderWorkspaceSelectorNotASecondBottomBar`.** The selector tag is now `unified_workspace_selector`, and the test also asserts that the institutional-only selector is absent. The one-bottom-bar and no-second-badge assertions are unchanged.
- **`ShellTestSupport.concreteRoutes` (N02).** Gives `quant-os/{section}` and `terminal/{workspace}` sample values, because the catalog now knows those routes. The N02 route sweep therefore also covers them.
- **`N01DestinationRegistryTest.every_nav_host_route_resolves_to_a_destination_or_the_more_hub`.** The NavHost now declares 33 routes, the 31 before plus `terminal/{workspace}` and `quant-os/{section}`. All of them still resolve. The test now checks that the seven catalog `terminal/<workspace>` routes are served by the `terminal/{workspace}` template, and that every other known route is declared exactly as before.
- **`N04CommandPaletteTest.everyNavigableCatalogDestinationIsReachableFromThePalette`.** The `terminal/<workspace>` destinations land on `terminal`, so the expected route for them is `terminal`. Seven more destinations are now navigable and covered.
- **`FotShortcuts`.** The scope of `[ ]` and `R` reads "Unified Terminal".

**Results.**
- **Targeted run after the change.** `core:model` (all) plus `app` N02, N03, N04, NavigationAndShell, TabletShell, P231InstitutionalUi and TerminalUi gave 82 tests and 1 failure. The failure was in a new test: it expected title case, but `FotPanelSection` renders section titles in upper case. The assertion was fixed.
- **Full CI unit-test command** (this container, `--continue`), JUnit XML totals excluding `testReleaseUnitTest`: **1,684 tests, 2 failures, 10 skipped**.
  - **Failure 1:** `N01DestinationRegistryTest.every_nav_host_route_resolves_to_a_destination_or_the_more_hub` expected 31 NavHost routes but found 33, the two N03 templates. The test was updated with its reason, and `terminal/{workspace}` became a catalog template.
  - **Failure 2:** `core:p23` `AgentToolRegistryTest.registry_enforces_unknown_tool_permission_validation_limits_timeout_and_audit`. This is the known timing flake: a 1 ms tool timeout against an 8 ms sleep on a loaded machine, as the test's own comment from G02 describes. N03 changes nothing in `core:p23`.
  - **Rerun after the fix:** N01, N02 and N03 classes 30 / 0 / 0; `core:model` 28 / 0 / 0; `AgentToolRegistryTest` 3 / 0 / 0.
  - **Corrected total: 1,684 / 0 / 10.** N02 ended at 1,664 / 0 / 10, so this is +20 tests (4 + 7 + 9 new).
- **Lint:** `lintDebug` on `feature:autonomous`, `feature:workspace` and `app` gave 0 errors. The lint summary is unchanged at 0 errors, 38 warnings, 23 hints.

## 5. Visual evidence
At the owner's instruction, no screenshot work was done: no per-workspace baselines and no V-04/V-09 before/after images. The owner then had the Roborazzi screenshot tests and their baselines removed altogether (V5-DEC-08). On this PR the only failing CI step had been "Verify rendered screenshots (Roborazzi)", which failed because the terminal route now looks different. That step no longer exists.

## 6. Performance evidence
- **Not measured.** The G02 terminal journey (prompt §11) was not run in this container (§8.4).
- **Analysis.** The chart pane and its controller are the same objects as before, and Advanced Chart is the same `ChartTerminalScreen`. The unified terminal adds one strip row or one selector button above them and reads only `unifiedWorkspace` and `loadNotice`. Switching workspace swaps the composable below the strip, as switching routes did before N03.

## 7. Guard scans
All PASS:
- phase 2–2.4 scans;
- `verify_artifacts.py` (all phases);
- `fot-p1/tools/validate_p1.py`;
- `contrast_check.py`;
- `scan_shell.py`;
- the `tools/v5` unit tests;
- `scan_tokens.py`.

**`scan_tokens.py`.** The allowlist was regenerated with `--update` because the file split moved literal dp values into the new files.
- The per-file counts add up to the old ones: Institutional 157 → 151 across seven files, ChartTerminalScreen 52 → 28 + 24, TerminalPanels 46 → 26 + 20.
- The total went down from 651 to 645.
- The new unified code (`UnifiedTerminalScreen`, `DualHvnPanel`) uses tokens only.
- No rule was relaxed.

## 8. Deviations and open items
1. **Three-detent analytics sheet and `FotSplitPane` not built.**
   - Compact keeps the existing collapsible analytics panel under the chart, with its handle and expand/collapse.
   - Medium and wider keep the existing resizable side panel (drag, double-tap reset, collapse).
   - Both work today, and their tests (`D05AdaptiveLayoutTest`, `P231InstitutionalUiTest`) cover them.
   - Replacing them is a layout change with its own visual review, which the no-screenshot instruction rules out in this package. Proposed for a follow-up.
2. **Two files over 600 lines remain in the terminal stack.** `TerminalController.kt` (853) is the chart state owner, and splitting it is a controller refactor outside this prompt's file list. `ChartPaneView.kt` (1,615) is the renderer, which §18 excludes.
3. **Advanced Chart keeps shell B's Focus/Workspace modes.** `05 §2` row 2 merges shell B Focus mode into Trading Focus. N03 keeps both: Trading Focus is the institutional focus workspace, and the Focus/Workspace chips stay inside Advanced Chart as layouts of the same chart. Removing the chips would change the P2.1 terminal tests' contract.
4. **G02 performance journey not run** (prompt §11). No frame-time comparison is claimed.
5. **Quant OS keeps its route.** It still hosts the real AI, backtest, learning and paper engines. `quant-os/<section>` makes each section addressable and resolves it to its group. Moving those sections into their groups is W01–W07 work.
6. **Retired P2 screens.**
   - The P2 `WorkspaceScreen`, `ChartScreen` and `MarketWatchScreen` composables remain in their modules, with their own tests, but no route opens them.
   - The "Open P2 Trade Planning screen" button was removed from the terminal's Trade Planning panel, because its target route now reopens the panel itself.
7. **No baselines or before/after images** (§5). The screenshot tests were removed at the owner's request (V5-DEC-08).

## 9. Honesty statement
- No live execution, broker or network path was added. The paper-ticket gate is unchanged.
- Synthetic data is still labelled by the shell provenance badge on every route (`scan_shell.py`, N02 route sweep).
- Missing profiles, Dual HVN agreement and preferences show as unavailable or defaults with a notice. Nothing is fabricated.
- Results above are from commands actually run in this container.
