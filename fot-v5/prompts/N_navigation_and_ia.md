# Track N — Navigation and Information Architecture Prompts

Issue each prompt as: Global Preamble (`09 §3`) + prompt (re-baselined per `09 §4`) + Evidence Report (`09 §5`).
Baseline: commit `b61b08d`, 2026-12-18. Target design: `05_TARGET_INFORMATION_ARCHITECTURE.md`.

---

## N01 — Destination Registry and Typed Routes

**Track** N · **Depends on** G01 · **Owner decisions** V5-DEC-02 (groups), V5-DEC-03 (25-screen contract) · **Size** M

### 1. Task objective
Create one typed catalog of every destination (30 target workspaces plus legacy aliases), so navigation, the command palette, deep links and tests all read from a single source.

### 2. Product context
Four destination enums exist (`FotScreen`, `FotTopDestination`, `QuantDestination`, Institutional workspaces). `05 §3`.

### 3. Existing architecture
`FotScreen` (`core/model`, 25 entries, routes); `FotTopDestination` (`core/designsystem/components/Navigation.kt:54-66`); `QuantDestination`/`QuantMode` (`AutonomousController.kt:86-105`); `InstitutionalWorkspace` (10 entries, `core/p23/quant/InstitutionalTemplates.kt:6-17`), held by `InstitutionalTerminalController.kt:82`; `NavHost` in `FotApp.kt:186-416`.

### 4. Relevant files and modules
`core/model` (**NEW** `FotDestination`), `app/.../FotApp.kt`, `app/src/test/.../NavigationAndShellTest.kt`.

### 5. Current implementation evidence
```
grep -c 'composable(' app/src/main/java/com/fot/app/FotApp.kt                  # 31 routes
grep -n "entries.size == 25" app/src/test/java/com/fot/app/NavigationAndShellTest.kt
```

### 6. Exact scope
1. `FotDestination(id, group, title, route, deepLinkPattern, legacyIds, legacyRoutes, status)` with `group ∈ {HOME, TRADE, INTELLIGENCE, RESEARCH, STRATEGY, PORTFOLIO_RISK, SYSTEM}` and `status ∈ {LIVE_ENGINE, FIXTURE, PLANNED}`.
2. Catalog entries for all 30 workspaces (`05 §2`), with `status` set honestly (Historical Intelligence Center = PLANNED).
3. Legacy resolution: every current route and all 25 `FotScreen` IDs resolve to a destination.
4. `FotScreen`, `FotTopDestination`, `QuantDestination` become views derived from the catalog (deprecated).
5. Route-resolution tests; update the 25-screen test to assert "all 25 legacy IDs resolve" (only after V5-DEC-03; otherwise keep the old assertion and add the new one).

### 7. Required behaviour
No user-visible navigation change in this package.

### 8. UI/UX requirements
N/A (no visual change).

### 9. Data and API contracts
Saved navigation state and deep links using old routes keep working.

### 10. Security requirements
Deep-link parameters validated (IDs match expected patterns; unknown IDs → safe fallback, no crash).

### 11. Performance requirements
Catalog lookup O(1) by route and id.

### 12. Dependencies
G01.

### 13. Edge cases
Parameterised routes (`signals/{signalId}`), unknown routes, duplicate IDs (build-time test), PLANNED destinations not navigable, process-death restore.

### 14. Failure behaviour
Unknown route → Home with a non-blocking notice.

### 15. Testing requirements
Catalog completeness test (30 workspaces), uniqueness test, legacy resolution test, existing navigation tests green.

### 16. Visual verification requirements
G01 verify with zero diffs.

### 17. Acceptance criteria
1. Catalog has 30 target entries with groups and statuses matching `05 §2`.
2. All 31 current routes and 25 legacy IDs resolve.
3. Zero screenshot diffs; CI green.

### 18. Explicit exclusions
No shell UI (N02), no screen moves.

### 19. Documentation updates
`05` status; delivery record.

### 20. Final evidence report
Per `09 §5`.

---

## N02 — App Shell: Global Bars, Grouped Navigation, Single Provenance System

**Track** N · **Depends on** N01, D03, D04, D05 · **Owner decisions** V5-DEC-02 · **Size** L

### 1. Task objective
Replace the competing navigations with one app shell: global top bar, grouped rail/bottom bar, global status bar and one provenance-and-risk presentation system.

### 2. Product context
Fixes `01 §2` (competing navs), V-05 (five provenance badges), V-09 (6-item bottom bar), V-10 (37% chrome). Directive §4.

### 3. Existing architecture
`FotApp.kt` (rail/bottom bar logic lines 135–178); `FotBottomBar`, `FotNavRail` (`Navigation.kt`); per-shell headers in `QuantOsScreen.kt:90-176` and `InstitutionalTopBar` (`InstitutionalTerminalScreen.kt:418`); honesty badges/strips in Quant OS and Institutional.

### 4. Relevant files and modules
`app/.../FotApp.kt`, `core/designsystem/components/Navigation.kt`, **NEW** `core/designsystem/components/Shell.kt`, `QuantOsScreen.kt`, `InstitutionalTerminalScreen.kt`, guard scans `tools/phase22..24` (honesty string checks).

### 5. Current implementation evidence
```
grep -n "SYNTHETIC DEMO\|NOT CONFIGURED\|NO LIVE" feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantOsScreen.kt
grep -rn "honesty\|SYNTHETIC" tools/phase22/scan_phase22.py tools/phase24/scan_phase24.py | head
```

### 6. Exact scope
1. `FotAppShell`: top bar (instrument, timeframe, `FotProvenanceBadge`, `FotRiskStateChip`, search entry, notifications, settings), primary nav by group (rail Medium+, bottom bar of 5 on Compact per `05 §1.1`), `FotStatusBar`.
2. A `ShellStatus` state holder fed by existing controllers (data source and quality, risk state, paper session, job queue).
3. Quant OS and Institutional headers reduced to workspace-local controls; their honesty strips replaced by the global badge/status bar plus local exceptions only.
4. Breadcrumbs component in Research and Strategy groups.
5. Update guard scans to assert the honesty *components* are present on every route instead of literal strings per screen. **Do not weaken the rule**: the scan must fail if a route renders without the provenance badge.

### 7. Required behaviour
Every route shows exactly one provenance badge and one status bar; phone never shows two bottom bars.

### 8. UI/UX requirements
`06 §4` per window class; chrome ≤ 15% of viewport height on Compact and ≤ 10% on Expanded (measured from baselines).

### 9. Data and API contracts
`ShellStatus(dataSource, dataQuality, feedMode, riskState, paperSession, jobs)`; reads only.

### 10. Security requirements
Provenance must reflect the actual source; a test asserts SYNTHETIC source can never render LIVE.

### 11. Performance requirements
Status updates do not recompose the chart.

### 12. Dependencies
N01, D03, D04, D05.

### 13. Edge cases
No instrument selected, degraded data mid-session, risk UNKNOWN on start, landscape phone (height-compact), 2.0× font, notification count overflow.

### 14. Failure behaviour
Status sources failing → badge shows UNKNOWN, never omitted.

### 15. Testing requirements
Shell tests per window class; provenance invariant test across all catalog routes; existing tests green or updated with reasons.

### 16. Visual verification requirements
Baselines for every route at Compact, Expanded, Large; before/after of V-05 and V-10 screens.

### 17. Acceptance criteria
1. One primary navigation on all routes; bottom bar has 5 items.
2. Provenance badge present on 100% of catalog routes (test).
3. Chrome height budget met (measured values reported).
4. Guard scans updated and passing; a deliberate removal of the badge fails the scan (proof run).
5. CI green.

### 18. Explicit exclusions
No terminal merge (N03), no command palette behaviour (N04), no workspace content redesign.

### 19. Documentation updates
`05`, `06 §6` status; delivery record; guard scan change log.

### 20. Final evidence report
Per `09 §5`, plus chrome measurements.

---

## N03 — Unified Terminal

**Track** N · **Depends on** N02, C01 · **Owner decisions** V5-DEC-03 · **Size** L

### 1. Task objective
Merge the P2.1 chart terminal and the P2.3.1 Institutional Terminal into one chart-first Unified Terminal whose workspaces cover rows 2–9 of `05 §2`, and dissolve the Quant OS chip shell into the app shell groups.

### 2. Product context
Fixes shell stacking (`01 §2`) and chart-workspace duplication (`01 §4`).

### 3. Existing architecture
`ChartTerminalScreen` + `TerminalController` (shared chart state); `InstitutionalTerminalScreen` + `InstitutionalTerminalController` (workspaces, overlays, panel width, presets); `QuantOsScreen` (destinations); routes `terminal`, `institutional-terminal`, `quant-os`.

### 4. Relevant files and modules
`feature/workspace/terminal/*`, `feature/autonomous/InstitutionalTerminal*.kt`, `QuantOsScreen.kt`, `app/.../FotApp.kt`, tests `TerminalUiTest`, `P231InstitutionalUiTest`, `P22UiTest`.

### 5. Current implementation evidence
```
wc -l feature/autonomous/src/main/java/com/fot/feature/autonomous/InstitutionalTerminalScreen.kt   # 1769
wc -l feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartTerminalScreen.kt    # 790
```

### 6. Exact scope
1. One `UnifiedTerminalScreen` hosting the single chart pane and a workspace switcher: Trading Focus, Advanced Chart (multi-pane), Footprint, Order Flow, Volume Profile, Dual HVN, Big Trade, Liquidity, Replay entry.
2. Keep `TerminalController` as chart state owner; `InstitutionalTerminalController` becomes the workspace/overlay state owner for the unified screen.
3. Compact: workspace selector in terminal header + analytics bottom sheet (3 detents). Expanded+: workspace strip + `FotSplitPane` analytics.
4. Market Watch becomes the terminal watchlist panel.
5. Routes `terminal`, `institutional-terminal`, `chart`, `workspace` resolve to the Unified Terminal; `quant-os/<destination>` resolves to its group destination.
6. Split `InstitutionalTerminalScreen.kt` into per-workspace files (no file > 600 lines).

### 7. Required behaviour
All existing chart gestures, drawings, replay, templates and overlay controls work identically; the active workspace persists across navigation.

### 8. UI/UX requirements
`05 §1.2`; shared components only.

### 9. Data and API contracts
Existing persisted files (`files/fot/*`, `p2_3_1/institutional_terminal.properties`) still load (test with fixtures of current format).

### 10. Security requirements
Paper ticket gate unchanged (Risk PASS + ENTER_PAPER only).

### 11. Performance requirements
G02 terminal journey p90 frame time not worse than before (same environment; report).

### 12. Dependencies
N02, C01.

### 13. Edge cases
Switching workspace during replay; panel resize to min/max; rotation; process death mid-replay; overlays enabled in one workspace and absent in another; deep link to a workspace.

### 14. Failure behaviour
Corrupt overlay preferences → defaults with a notice (existing behaviour preserved).

### 15. Testing requirements
Port and keep green: `TerminalUiTest`, `TerminalControllerTest`, `P231InstitutionalUiTest`; add workspace-switch persistence tests.

### 16. Visual verification requirements
Baselines for each workspace at Compact, Medium, Expanded, Large; before/after for V-04, V-09.

### 17. Acceptance criteria
1. One terminal route; legacy routes resolve to it.
2. All ported tests green; no test deleted.
3. No file in the unified terminal > 600 lines.
4. Persisted-format compatibility tests pass.
5. Phone shows one bottom bar (the app's) and a terminal workspace selector.

### 18. Explicit exclusions
Chart renderer changes (C01/C02), research workspaces (W02), replay redesign (W06).

### 19. Documentation updates
`05`; delivery record; screenshots to `fot-v5/visual/`.

### 20. Final evidence report
Per `09 §5`.

---

## N04 — Command Palette, Global Search, Keyboard Shortcuts

**Track** N · **Depends on** N01, D03 · **Owner decisions** none · **Size** M

### 1. Task objective
Give every destination and the most common actions a keyboard- and search-driven entry point.

### 2. Product context
Directive §4 "Global search and command access", "Consistent keyboard interaction"; `01 §10`: none exists.

### 3. Existing architecture
None for search/keys. `FotCommandPalette` UI from D03; catalog from N01.

### 4. Relevant files and modules
**NEW** `core/designsystem` palette behaviour or `app` command registry; `FotApp.kt` root key handling.

### 5. Current implementation evidence
```
grep -rliE "commandPalette|onKeyEvent|KeyboardShortcut" feature core app --include=*.kt   # no matches
```

### 6. Exact scope
1. `CommandRegistry` of typed commands: navigate (all catalog destinations), set instrument/timeframe, toggle chart layer, run backtest on current chart, open Run Card by ID, open settings.
2. Palette opens with `Ctrl/⌘+K` and the top-bar search; fuzzy ranking; recent commands.
3. Keyboard shortcuts from `05 §4`, shown in palette entries and in a shortcuts sheet (`?`).
4. Focus traversal order verified on the shell and terminal.

### 7. Required behaviour
Every PLANNED destination appears disabled with its status; commands that would violate the product boundary do not exist.

### 8. UI/UX requirements
`06 §5.2` palette; works with touch (search icon) and keyboard.

### 9. Data and API contracts
Recent commands persisted (bounded to 20) in the layout store (N05) or DataStore until N05 lands.

### 10. Security requirements
Run Card ID input validated; no arbitrary navigation strings executed.

### 11. Performance requirements
Palette opens < 100 ms and filters 200 commands per keystroke < 16 ms on JVM test.

### 12. Dependencies
N01, D03.

### 13. Edge cases
No hardware keyboard, IME composing text, shortcut conflicts with text fields, empty results, very long titles.

### 14. Failure behaviour
Command failure shows a toast with reason; palette stays open.

### 15. Testing requirements
Ranking unit tests; Robolectric key-event tests; focus-order tests.

### 16. Visual verification requirements
Palette baselines at Compact and Expanded, empty and filled states.

### 17. Acceptance criteria
1. Every navigable catalog destination reachable from the palette (test iterates catalog).
2. Shortcuts work in Robolectric tests.
3. Performance numbers reported from JVM tests.

### 18. Explicit exclusions
No natural-language AI commands.

### 19. Documentation updates
Shortcut table in `05 §4`; delivery record.

### 20. Final evidence report
Per `09 §5`.

---

## N05 — Workspace Persistence and Restoration

**Track** N · **Depends on** N03 · **Owner decisions** D13-18 (retention) · **Size** M

### 1. Task objective
Save named layouts per group and restore the last group, workspace, instrument, timeframe, panel sizes and replay position after process death.

### 2. Product context
Directive §4 "Saved layouts", "Workspace restoration". Today persistence is split across DataStore, `files/fot/*` and a `.properties` file.

### 3. Existing architecture
DataStore preferences (`core/database/src/main/java/com/fot/core/database/preferences/Preferences.kt`); terminal session files under `files/fot/`; `institutional_terminal.properties`; `IntegrityGuardian` atomic-write and backup pattern.

### 4. Relevant files and modules
`core/database/src/main/java/com/fot/core/database/preferences/Preferences.kt`, `feature/workspace/terminal/TerminalController.kt`, `InstitutionalTerminalController.kt`, **NEW** `LayoutStore`.

### 5. Current implementation evidence
```
grep -rhoE 'File\(dir, "[^"]+"\)' feature core --include=*.kt | grep -v /test/ | sort -u
```

### 6. Exact scope
1. `LayoutStore` (schema v1, atomic JSON, backup) for named layouts and last session.
2. Migrate Institutional `.properties` and terminal session into it with a one-time, logged migration that keeps the old files as backups.
3. Restore on launch; "Reset layout" per group.

### 7. Required behaviour
Kill the process on any workspace → relaunch restores the same view.

### 8. UI/UX requirements
Layout menu in each group header; confirm before overwrite.

### 9. Data and API contracts
Schema v1 with migration tests from current formats.

### 10. Security requirements
Bounded file sizes; corrupt file → quarantine (existing guardian pattern), defaults restored.

### 11. Performance requirements
Restore adds ≤ 50 ms to cold start (G02 measurement).

### 12. Dependencies
N03.

### 13. Edge cases
Missing instrument after data change, layout from larger window opened on phone, corrupt store, concurrent writes, downgrade (newer schema present).

### 14. Failure behaviour
Fall back to defaults with notice; never crash.

### 15. Testing requirements
Process-death Robolectric test; migration tests; corruption tests.

### 16. Visual verification requirements
Baselines unchanged except new layout menu.

### 17. Acceptance criteria
1. Restoration test passes for every group.
2. Migration preserves existing Institutional presets (count parity).
3. Cold-start delta measured and reported.

### 18. Explicit exclusions
Cloud sync (D13-09 UNDECIDED).

### 19. Documentation updates
Delivery record.

### 20. Final evidence report
Per `09 §5`.
