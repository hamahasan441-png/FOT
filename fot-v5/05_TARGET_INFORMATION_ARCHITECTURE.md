# 05 — Target Information Architecture

Directive §3 lists 30 target workspaces and §4 requires one coherent navigation. The directive also says: *"This is a target architecture, not permission to create duplicate screens. Map each requirement to existing screens and identify genuine gaps first."* This document does that mapping.

## 1. Structural model

```
App shell (N02)
├── Global top bar: instrument · timeframe · provenance badge · risk state · search/⌘K · notifications · settings
├── Primary navigation (6 groups) ── rail on Medium+, bottom bar (5 slots) on Compact
│   ├── Home ............ Main Dashboard
│   ├── Trade ........... Unified Terminal (one chart, many workspaces)
│   ├── Intelligence .... AI Command Center · Specialists · Signals · Decision Replay
│   ├── Research ........ Research Center · Historical Intelligence · Backtest Lab · Walk-Forward · Monte Carlo · Experiment History · Performance
│   ├── Strategy ........ Builder · Optimizer · Comparison · Evolution & Versions · Templates
│   └── Portfolio & Risk  Paper Trading · Portfolio · Risk Management
├── System (from settings icon and command palette): Data Providers · Integrations · System Health · Notifications · Settings
└── Global status bar: data feed state · Risk Engine state · paper session · research job queue
```

Rules:

- **One chart engine, one chart state.** Every chart-bearing workspace in *Trade* is a workspace of the Unified Terminal, not a separate screen. This continues the Institutional Terminal's model and keeps `TerminalController` as the single chart state.
- **Workspaces are not screens.** Within a group, a workspace switch keeps the group's context (instrument, selected run, selected strategy). Switching groups keeps the global instrument and timeframe.
- **Research ↔ trade linkage is explicit.** From any research artefact (Run Card, finding, trade), "Show on chart" opens the Unified Terminal in Replay at that point in time. From the chart, "Research this" opens the Research Center prefilled with the instrument, timeframe and visible window.
- **Provenance is global.** One provenance badge in the top bar and one data line in the status bar replace the repeated badges (V-05). Workspaces show provenance only when it differs from the global state (for example "this footprint is an OHLCV approximation").

### 1.1 Phone (Compact) bottom bar

Five slots: **Home · Trade · Intelligence · Research · More**. *More* opens a sheet with Strategy, Portfolio & Risk and System. Risk is never hidden: the global status bar shows the Risk Engine state on every route, and tapping it opens Risk Management. Final slot choice is owner decision **V5-DEC-02**.

### 1.2 Inside the Unified Terminal

- Wide (Expanded+): workspace strip under the top bar, chart left, resizable analytics panel right (existing Institutional pattern).
- Medium: workspace strip; analytics panel as a supporting pane that can be swapped with the chart.
- Compact: chart on top, analytics as a bottom sheet with three detents (peek, half, full). Workspace switching through a workspace selector in the terminal's own header, **not** a second bottom bar (fixes V-09).

**V5 N03 status (delivered, see `delivery/N03_EVIDENCE.md`):**
- **One terminal route.** `terminal` hosts `UnifiedTerminalScreen` (`feature/autonomous`).
  - Its twelve workspaces (`UnifiedTerminalWorkspace`) are Trading Focus, Advanced Chart, Footprint, Order Flow, Volume Profile, Dual HVN, Big Trade, Liquidity and Replay, plus Master Trader, Strategy Research and Paper Trading. The last three move to their groups in W05, W02 and W07.
  - Advanced Chart is the shell B multi-pane chart terminal. Every other workspace is the institutional surface in unified mode.
- **State ownership.** `TerminalController` owns the chart state. `InstitutionalTerminalController` owns the workspace and overlay state, including the active unified workspace.
- **Persistence.** The active workspace persists in `p2_3_1/institutional_terminal.properties` (V5 N05 moved it into the layout store's `institutional` section, schema 3):
  - schema 2 adds `unifiedWorkspace`;
  - a schema 1 file loads unchanged and migrates on the next save;
  - an unreadable file or invalid values fall back to defaults, with a dismissible notice.
- **Layout by width.** Medium and wider: one workspace strip on top. Compact: a selector in the workspace's own header, so the app's bottom bar is the only bottom bar.
- **Routes.**
  - `institutional-terminal`, `workspace`, `chart` and `market-watch` select a workspace and land on `terminal`. Market Watch opens the watchlist panel.
  - Each Trade destination has a `terminal/<workspace>` route (deep link `fot://terminal/<workspace>`).
  - `quant-os/<section>` opens that Quant OS section and resolves to its group's destination.
- **Not yet built:** the three-detent sheet and the `FotSplitPane` analytics. The existing collapsible panel (Compact) and resizable side panel (Medium+) are kept; see the evidence report, §8.

## 2. The 30 workspaces mapped to existing surfaces

Disposition: **KEEP** (exists, restyle only) · **MERGE** (several surfaces become one) · **EXTRACT** (exists as a section, becomes its own workspace) · **REBIND** (fixture screen rebuilt on a real engine) · **NEW** (genuine gap).

| # | Target workspace | Group | Existing surfaces | Backing today | Disposition | Package |
|---|---|---|---|---|---|---|
| 1 | Main Dashboard | Home | `dashboard` `DashboardScreen.kt` | Fixture | REBIND | W09 |
| 2 | Trading Focus | Trade | Institutional *Trading Focus*; shell B Focus mode | Real | MERGE | N03 |
| 3 | Advanced Chart Workspace | Trade | Shell B Workspace mode (multi-pane); P2 `workspace`, `chart` | Real / fixture | KEEP shell B; retire P2 | N03 |
| 4 | Footprint Terminal | Trade | Institutional *Footprint* | Real engine, synthetic data | KEEP | N03, C02 |
| 5 | Order Flow Intelligence | Trade | Institutional *Order Flow*; shell B order-flow panel | Real engine | MERGE | N03, C02 |
| 6 | Volume Profile Workspace | Trade | Institutional *Volume Profile*; V4 *Profile A/B Comparison* | Real | MERGE | N03, C02 |
| 7 | HVN / Adaptive Dual HVN | Trade | Parts of *Volume Profile* and *Trading Focus*; `DualHvnEngine`; 6 Dual-HVN templates | Real | EXTRACT | C02 |
| 8 | Big Trade Intelligence | Trade | Institutional *Big Trade* | Real (proxy on FX) | KEEP | N03, C02 |
| 9 | Liquidity Intelligence | Trade | Institutional *Liquidity* | Real (book UNAVAILABLE) | KEEP | N03, C02 |
| 10 | AI Command Center | Intelligence | V4 *Agent Command Center*; Quant OS *AI Intelligence*; Institutional *Master Trader*; P2 `intelligence` | Real / fixture | MERGE | W05 |
| 11 | Specialist Agent Control Center | Intelligence | V4 *Specialist Workspace* section | Real | EXTRACT | W05 |
| 12 | Quantitative Research Center | Research | P2 `research`; Quant OS *Research & Data*; Quant OS *Research* mode | Fixture / real | REBIND as hub | W01 |
| 13 | Historical Intelligence Center | Research | — | — | **NEW** | W01 (needs H01, R03) |
| 14 | Backtesting Laboratory | Research | Quant OS *Backtest Lab*; Institutional *Strategy Research*; V3 *Research & Backtest*; P2 `backtesting` | Real / fixture | MERGE | W02 |
| 15 | Walk-Forward Research Workspace | Research | WFO section of Backtest Lab; Institutional walk-forward; shell B walk-forward | Real | EXTRACT | W02 |
| 16 | Monte Carlo Analysis | Research | MC inside WFO report; V3 `ResearchEvolution` MC | Real | EXTRACT (after R01) | W02 |
| 17 | Strategy Builder | Strategy | `strategy-builder` `StrategyBuilderScreen.kt` | Real DSL | KEEP | W03 |
| 18 | Strategy Optimizer | Strategy | V4 *Strategy Evolution Studio* bounded optimizer | Real (1 parameter) | EXTRACT | W03, R07 |
| 19 | Strategy Comparison | Strategy | Backtest Lab *Strategy Comparison* section | Real | EXTRACT | W03 |
| 20 | Paper Trading Terminal | Portfolio & Risk | Quant OS *Paper Trading*; Institutional *Paper Trading*; P2 `virtual`, order, position, history | Real / fixture | MERGE | W07 |
| 21 | Portfolio Intelligence | Portfolio & Risk | P2 virtual positions (fixture); paper engine positions | Fixture / real | REBIND on paper data | W07 |
| 22 | Risk Management Center | Portfolio & Risk | P2 `risk`; V4 risk audit; Institutional `RealRiskDisplay`; Risk Engine | Fixture / real | REBIND | W07 |
| 23 | Decision Replay | Intelligence | P2 `replay`; shell B replay; Institutional *Replay*; V4 *Trace Explorer* | Fixture / real | MERGE | W06 |
| 24 | Research and Experiment History | Research | Quant OS *History & Reports*, *Learning Center*, *Strategy Lab* experiments; Run Cards; V4 *Memory Explorer*; P2 `learning` | Real / fixture | MERGE | W04 |
| 25 | Performance Analytics | Research | P2 `performance`; `MetricsSnapshot` | Fixture / real | REBIND | W04 |
| 26 | Data Provider Management | System | P2 `data-providers`; Research & Data source section | Fixture / real | MERGE | W08 |
| 27 | Integration Management | System | P2 `ai-providers`, `brokers`; Research & Data integration status + gateway | Fixture / real | MERGE | W08 |
| 28 | System Health and Integrity | System | P2 `backup-audit`; Integrity Guardian; persistence warnings | Fixture / real | MERGE | W08 |
| 29 | Settings and Configuration | System | P2 `settings`; Quant OS *Settings*; Institutional settings dialog | Real (prefs) / status | MERGE | W08 |
| 30 | Notification and Event Center | System | P2 `alerts`; controller messages; V4 *Activity Timeline* | Fixture / partial | REBIND on an app event stream | W08 |

**Genuine gaps (NEW): 1 of 30.** Historical Intelligence Center. Every other target workspace already exists in some form. The work is consolidation, rebinding and design quality, not greenfield screens.

### 2.1 Existing surfaces outside the 30

| Existing surface | Destination in target IA |
|---|---|
| Signal Center / Signal Detail (P2, fixture) | *Intelligence → Signals* view backed by Master Trader decisions (W05) |
| Strategy Intelligence / Strategy Detail (P2, fixture) | *Strategy → Comparison* and *Evolution & Versions* (W03) |
| Market Watch (P2, fixture) | Terminal watchlist / instrument selector (N03) |
| Chart Templates (P2.1) + Template Studio (P2.2/V3) + Institutional template dialog | *Strategy → Templates*, one workspace (W03) |
| Quant OS modes (Focus / Workspace / Research / AI Command Center) | Removed: replaced by groups. Focus and Workspace become terminal layouts; Research and AI Command Center become groups. |
| Broker Connections (P2, fixture) | *System → Integrations*, showing brokerage as **PROHIBITED (research and paper only)**, not as "not connected" |

## 3. Route strategy

- **N01** introduces one typed destination catalog, for example `FotDestination(id, group, route, title, deepLink, legacyIds)`. It replaces `FotScreen`, `FotTopDestination`, `QuantDestination` and the Institutional workspace enum as the source of truth. Those enums remain temporarily as deprecated views over the catalog.
- Every legacy route (`dashboard`, `workspace`, `quant-os`, `institutional-terminal`, `signals/{id}`, …) resolves to its target destination, so deep links, tests and saved state keep working.
- The 25-screen contract (`NavigationAndShellTest.kt:89-96`) becomes "all 25 legacy screen IDs resolve to a destination". This needs owner approval (**V5-DEC-03**) because earlier phases treated the 25 screens as canonical.

**V5 N01 status (delivered, see `delivery/N01_EVIDENCE.md`):** the catalog is `core/model/.../FotDestination.kt` (`FotDestinations`: 30 entries in the order of §2, with groups, statuses, routes, `fot://` deep-link patterns, legacy ids, legacy routes and in-shell surfaces). Every one of the 31 NavHost routes resolves (30 to a destination, `more` as a hub), every `SCR-xx` id resolves, and `QuantDestination`, `InstitutionalWorkspace` and `FotTopDestination` resolve through it. `FotScreen`, `FotTopDestination` and `QuantDestination` are marked `@Deprecated`. Status semantics: LIVE_ENGINE = a real engine backs the destination's route (or, if it has none, its host section), even on synthetic data; FIXTURE = fixture screen; PLANNED = nothing exists (only #13). Eighteen destinations have a route today; the twelve without one are sections reached through Quant OS or the Institutional Terminal until N03/W packages give them a route. Navigation behaviour is unchanged. The 25-screen assertion stays as it is because V5-DEC-03 is UNDECIDED; an "all 25 legacy ids resolve" assertion was added next to it.

**V5 N02 status (delivered, see `delivery/N02_EVIDENCE.md`):**
- **One shell on every route.** `FotApp` hosts the only `NavHost` between `FotTopBar` and `FotGlobalStatusBar`, so every route shows exactly one provenance badge and one status bar.
- **Top bar contents.** It shows the instrument, provenance, Risk Engine state and search. On Medium and wider it also shows notifications and settings. On Compact those two are in More, and the notification count moves to the More slot.
- **Primary navigation by group (`FotNavGroups`, V5-DEC-02 (a)):**
  - Compact: bottom bar Home · Trade · Intelligence · Research · More, on every route.
  - Medium+: rail with the six groups, then More, then search.
  - More stays on the rail so that every destination remains reachable until N03 and the W packages give groups their own workspace switchers. System destinations are reached from the top bar, the palette and More.
- **Phone bottom bars.** A phone never shows two. Inside the shell, the Institutional Terminal's six-item workspace bar is replaced by a workspace selector in its header (V-09).
- **Breadcrumbs.** Research and Strategy drill-downs show breadcrumbs (`FotBreadcrumbs`).
- **Chrome** (global bars only, measured in Robolectric): Compact 360×800 120 of 800 dp (15.0%); Expanded 1280×800 72 of 800 dp (9.0%).

## 4. Global interaction model

| Concern | Target behaviour | Package |
|---|---|---|
| Global search and command access | Command palette (`Ctrl/⌘+K`, search icon). Actions: go to any workspace, switch instrument/timeframe, run a backtest on the current chart, open a Run Card by ID, toggle a chart layer, open settings, open the layouts of the group on screen (N05). Fuzzy match; recent items. | N04, N05 |
| Keyboard | Arrow keys pan, `+`/`-` zoom, `[`/`]` previous/next workspace, `R` replay toggle, `Esc` closes overlays; full focus traversal order on every screen | N04, C01 |
| Breadcrumbs | Shown in Research and Strategy for drill-downs (Experiment History › Run Card › Trade #12); not in Trade | N02 |
| Modals and drawers | Dialog for confirmation and short forms only; side sheet (Expanded+) or bottom sheet (Compact) for detail; never stack more than one modal | D03 |
| Notifications | One event stream (research finished, risk state changed, data-quality degraded, integrity warning). Toasts for transient events; Event Center keeps history; nothing auto-dismisses a risk event | W08 |
| Saved layouts | Named layouts per group (panel widths, visible layers, workspace order); last layout restored after process death | N05 (delivered, see below) |
| Workspace restoration | On launch, restore last group, workspace, instrument, timeframe and replay position | N05 (delivered, see below) |
| Research ↔ trading | "Show on chart" and "Research this" actions (§1) | W02, W06, N03 |
| Demo mode | Fixture data only through an explicit Demo data source chosen in Settings; banner while active; never mixed with real engine output | W08, Q04 |

**V5 N05 status (delivered, see `delivery/N05_EVIDENCE.md`):**
- **One layout store.** `core/model/.../layout/LayoutStore.kt` writes `files/fot/layout/layout_store.json` (schema 1): the last route and group, one section per owner (`terminal`, `institutional`), named layouts per group and a migration log.
  - Writes are atomic and keep the previous file as `.bak`.
  - A damaged or oversized file is quarantined to `layout/quarantine/`, then `.bak` is tried, then defaults are used, with a toast.
  - A file from a newer schema is never overwritten; layouts are read-only until that version is back.
- **Migration.** `p2_3_1/institutional_terminal.properties` and `terminal_session.json` are imported once (logged, preset count recorded) and kept as `*.migrated-bak`.
- **Restoration.** Launch reopens the last route (catalog routes of their own and the More hub; anything else opens the terminal). The terminal restores its unified workspace, instruments, timeframes, panels, replay position and flow-pane heights.
- **Layout menu.** A layout icon in the shell top bar, for the group on screen (no extra chrome row, so the N02 chrome budgets hold): apply a named layout, "Save current layout…" (asks before replacing a name) and "Reset layout" (asks first). Presets, paper tickets and research results are never part of a layout.
- Groups with no adjustable layout yet save and restore their route only; their W packages add participants.

### 4.1 Keyboard shortcuts (V5 N04, as built)

The source of truth is `FotShortcuts.all` in `core/model/.../command/FotCommands.kt`. The shortcuts sheet (`?`) and this table list the same entries.

| Keys | Action | Where it works | Handled by |
|---|---|---|---|
| `Ctrl+K` / `⌘+K` | Open or close the command palette | Everywhere, including inside text fields | `FotApp` root, preview pass (`CommandKeys.isPaletteKey`) |
| `?` (`Shift+/`) | Show keyboard shortcuts | Everywhere except while typing in a text field (the field takes the key) | `FotApp` root, bubbling pass |
| `Esc` | Close the palette, sheet or dialog | Palette search field, sheets | `CommandPaletteHost`, `FotSheet` |
| `↑` `↓` `Enter` | Move through and run palette results | Palette search field | `CommandPaletteHost` |
| `←` `→` | Pan the chart | A focused chart pane | `ChartPaneView` (C01) |
| `+` `−` | Zoom the chart | A focused chart pane | `ChartPaneView` (C01) |
| `Home` / `End` | Jump to the first / latest bar | A focused chart pane | `ChartPaneView` (C01) |
| `[` `]` | Previous / next workspace (wraps) | Unified Terminal (N03; the standalone Institutional Terminal keeps its own) | `unifiedTerminalShortcut` (`institutionalShortcut` standalone) |
| `R` | Toggle replay | Unified Terminal (and standalone Institutional Terminal) | `unifiedTerminalShortcut` (`institutionalShortcut` standalone) |

Single-key shortcuts ignore `Ctrl`, `⌘` and `Alt`, and never fire while a text field has focus, because the field consumes the key first. Touch entry points to the palette: the search button at the end of the navigation rail (Medium and wider) and "Search commands and workspaces" in the More hub (Compact). The top-bar search button arrives with N02. Delivery record: `delivery/N04_EVIDENCE.md`.

## 5. What is removed

After certification (Q04) and with owner approval (V5-DEC-03):

- The More hub as the catalogue of "All 25 canonical screens" (`FotApp.kt:386-415`).
- Quant OS chip shell (`QuantOsScreen.kt`) and its mode row.
- P2 fixture screens whose functions moved to real workspaces (`DashboardScreen`, `SignalScreens`, `AiAndStrategyScreens`, `RiskLearningReplayScreens`, `MarketWatchScreen`, `ResearchScreens`, `VirtualScreens`, `ProviderScreens`, the old `WorkspaceScreen` / `ChartScreen`). Their engines-free composables can be kept as Demo-mode previews if the owner wants them.

Nothing is removed before its replacement passes its QA matrix.
