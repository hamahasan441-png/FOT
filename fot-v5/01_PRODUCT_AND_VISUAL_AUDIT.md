# 01 — Product, Navigation and Visual Architecture Audit

Scope: directive §3 (UI/UX), §4 (navigation and information architecture), §6 (design system), §7 (animation), §8 (responsive). Evidence rules: `00 §2`.

## 1. Verdict

FOT has strong engines and an honest data-provenance culture, but **the product does not yet present as one application**. Each delivery phase added a new shell on top of the previous one instead of replacing it. The result is four stacked shells, two incompatible design-token systems, and 11 core concepts that each have two to four separate screens. Most of the screens a user reaches first through primary navigation show static fixture data, while the real engines sit behind two secondary buttons.

The most valuable existing UI asset is the P2.3.1 **Institutional Terminal**: its visual identity (Deep Obsidian, Graphite, restrained gold) already matches the directive, and its "workspaces inside one chart-first terminal" model is the right pattern for the trading half of the product. The target architecture in `05` builds on it rather than replacing it.

## 2. Four stacked shells

| # | Shell | Phase | How the user reaches it | Navigation model | Data backing | Token system |
|---|---|---|---|---|---|---|
| A | Canonical P2 shell (25 screens + More hub) | P2 | Bottom bar / 72dp rail (`FotApp.kt:80-81`) | `NavHost` routes; More hub lists "All 25 canonical screens · Phase 2 demo build" (`FotApp.kt:389`) | **Fixtures** for every screen except Settings (see §3) | `FotTheme` (teal) |
| B | Chart-first terminal (Focus / Workspace) | P2.1 | **Start destination** `terminal` (`FotApp.kt:186`) | In-screen mode toggle | Real: `TerminalController`, indicators, strategy, shared execution kernel | `FotTheme` + literal sizes |
| C | Quant OS (10 destinations × 4 modes) | P2.2 → V4 | Button `terminal_open_quant_os` → route `quant-os` (`FotApp.kt:216`) | Two rows of horizontally scrolling chips (`QuantOsScreen.kt:139-161`) | Real: `AutonomousController` (backtest, WFO, learning, paper, V3/V4 intelligence) | `FotTheme` + literal sizes |
| D | Institutional Terminal (10 workspaces) | P2.3.1 | Button from terminal or Quant OS → route `institutional-terminal` (`FotApp.kt:225`) | Workspace strip (wide) / 6-item bottom nav (phone) | Real: footprint, order flow, profile, big trade, liquidity, Master Trader, paper gate | `FotInstitutionalTokens` (gold) |

Consequences:

- **Two primary navigations compete.** On a phone, shell A's bottom bar (Dashboard, Workspace, Signals, Virtual, More) is visible on `terminal`, while shell D brings its own 6-item bottom bar. Shell C has no bottom bar at all, only a "← Chart" back button.
- **The Quant OS "modes" do not have a clear meaning.** Focus / Workspace / Research / AI Command Center appear on every destination (`QuantOsScreen.kt:148-161`), including destinations where a mode changes nothing visible.
- **V4 is stacked inside a destination.** The V4 Agent Command Center, Activity Timeline, Trace Explorer, Specialist Workspace, Strategy Evolution Studio, Memory Explorer and Profile A/B views are vertical sections inside the AI Intelligence destination (recorded in `fot-v4/09 §3`, "no separate sub-tabs routing").

## 3. Screen backing: fixtures versus engines

Command used: count of `SyntheticFixtures` references and of `import com.fot.core.(autonomous|p23|strategy|indicators|intelligence|marketdata|charts)` per feature file.

| File (feature module) | Screens | Fixture refs | Engine imports | Status |
|---|---|---:|---:|---|
| `dashboard/DashboardScreen.kt` | SCR-01 Dashboard | 10 | 0 | **FIXTURE-ONLY** |
| `intelligence/SignalScreens.kt` | SCR-05/06 Signals | 8 | 0 | **FIXTURE-ONLY** |
| `intelligence/AiAndStrategyScreens.kt` | SCR-07/08/09 AI, Strategy | 7 | 0 | **FIXTURE-ONLY** |
| `intelligence/RiskLearningReplayScreens.kt` | SCR-17/21/22 Risk, Learning, Replay | 9 | 1 | **FIXTURE-ONLY** |
| `marketwatch/MarketWatchScreen.kt` | SCR-04 Market Watch | 6 | 0 | **FIXTURE-ONLY** |
| `research/ResearchScreens.kt` | SCR-10/11/16 Research, Backtesting, Performance | 2 | 0 | **FIXTURE-ONLY** |
| `virtual/VirtualScreens.kt` | SCR-12/13/14/15 Virtual trading | 9 | 0 | **FIXTURE-ONLY** |
| `settings/ProviderScreens.kt` | SCR-18/19/20 Brokers, AI, Data providers | 2 | 0 | **FIXTURE-ONLY** |
| `settings/SettingsAndMoreScreens.kt` | SCR-23/24/25 Alerts, Settings, Backup | 3 | 0 | Settings real (DataStore prefs); Alerts and Backup **FIXTURE-ONLY** |
| `workspace/WorkspaceScreen.kt`, `ChartScreen.kt` | SCR-02/03 | 22 / 10 | 3 / 3 | **FIXTURE-ONLY** (superseded by shell B) |
| `workspace/terminal/*` | Shell B | low | 30–54 | Real engines |
| `autonomous/*` | Shells C and D | ≤3 | 4–70 | Real engines |

The few engine imports in fixture files are `core.charts` render-model types only (`ChartSeries`, `ChartOverlay`, `OverlayKind`), not engines.

Every fixture screen carries honest "synthetic" labelling, so nothing is misrepresented. The problem is product coherence: a user who opens *Risk*, *Backtesting*, *Learning* or *Replay* from the primary navigation sees a static mock, while the working Risk Engine, Backtest Lab, Learning Center and Replay live elsewhere under different names.

## 4. Concept duplication map

| Concept | Surfaces (route / location) | Count |
|---|---|---:|
| Backtesting | P2 `backtesting` (fixture); Quant OS Backtest Lab; Institutional Strategy Research; V3 Research & Backtest (inside Template Studio) | 4 |
| Paper / virtual trading | P2 `virtual` + order/position/history (fixture); Quant OS Paper Trading; Institutional Paper Trading panel | 3 |
| Decision replay | P2 `replay` (fixture); shell B replay mode; Institutional Replay workspace; V4 Trace Explorer | 4 |
| AI / decision intelligence | P2 `intelligence` (fixture); Quant OS AI Intelligence + V4 Command Center; Institutional Master Trader | 3 |
| Learning / memory | P2 `learning` (fixture); Quant OS Learning Center; V4 Memory Explorer; Research & Data research memory | 4 |
| Strategy | P2 `strategies` (fixture); `strategy-builder`; Quant OS Strategy Lab; V4 Strategy Evolution Studio | 4 |
| Templates | `chart-templates`; Quant OS Template Studio (+ V3 registry); Institutional template dialog | 3 |
| Risk | P2 `risk` (fixture); V4 risk audit rows; Institutional `RealRiskDisplay` | 3 |
| Data providers / integrations | P2 `data-providers`, `ai-providers`, `brokers` (fixture); Quant OS Research & Data | 2 |
| Settings | P2 `settings`; Quant OS Settings destination; Institutional settings dialog | 3 |
| Chart workspace | P2 `workspace` + `chart` (fixture); shell B terminal; shell D terminal | 3 |

## 5. Design system

### 5.1 Two incompatible token systems

| Token | `FotTheme` (P2, `theme/FotColors.kt`, `FotDimensions.kt`, `FotTypography.kt`) | `FotInstitutionalTokens` (P2.3.1, `theme/FotInstitutionalTheme.kt`) |
|---|---|---|
| Primary accent | Teal `#52E0C2` (`FotColors.kt:51`) | Gold `#D4AF37` (`FotInstitutionalTheme.kt:27`) |
| Canvas / surface | Blue-black `#070B12` / `#0E1622` | Neutral obsidian `#07090C` / graphite `#101419` |
| Bull / bear | `#2BD6A4` / `#FF6B7A` | `#2BB673` / `#E0525E` |
| Fonts | Bundled Space Grotesk, Inter, JetBrains Mono | System `FontFamily.SansSerif` / `Monospace` (bundled fonts unused) |
| Spacing scale | 4, 8, 12, 16, 24, 32, 48, 64 | 2, 4, 8, 12, 16, 24 |
| Radii | 6 / 8 / 12 / 20 | 3 / 5 / 7 / 14 |
| Touch target | 48 dp (`FotDimensions.kt:19`) | 44 dp (`FotInstitutionalTheme.kt:95`) |
| Delivery | `CompositionLocal` via `FotTheme` | Static `object`, aliased locally as `T` |
| High-contrast variant | Yes | No |

The same candle can therefore render in two different greens depending on which shell draws it. Inside the shell B chart, series colours come from `FotColors` (`ChartPaneView.kt:740-747`, teal primary), while institutional overlays drawn into the same canvas use the gold palette.

### 5.2 Token bypass in feature code

Command: `grep -rhoE '[0-9]+(\.[0-9]+)?\.sp'` / `'.dp'` / `'Color(0x'` per module, production sources only.

| Module | Literal `.sp` | Literal `.dp` | Private `@Composable` helpers |
|---|---:|---:|---:|
| `feature/autonomous` | 257 | 270 | 48 |
| `feature/workspace` | 170 | 244 | 32 |
| `feature/intelligence` | 0 | 36 | 11 |
| `feature/settings` | 0 | 23 | 7 |
| `feature/dashboard`, `marketwatch`, `research`, `virtual` | 0 | 2–8 | 0–6 |

The P2 screens follow tokens well. The P2.1–V4 screens, which hold the real functionality, do not. Literal font sizes used: `9.sp` ×132, `8.5.sp` ×129, `10.sp` ×83, `8.sp` ×45, `9.5.sp` ×16, plus single uses of `8.8.sp` and `10.5.sp`. **407 literal font sizes are below 11 sp**, and 174 are 8.5 sp or smaller. That is below comfortable reading size on phones, and it sits outside any type scale, so it cannot be tuned centrally.

### 5.3 Private duplicates of shared components

`InstitutionalTerminalScreen.kt` defines its own `InsuText`, `Hairline`, `PanelSection`, `KeyValueRow`, `NoticeBox`, `CompactButton`, `IconMini` (lines 182–269), `EmptyState` (1491) and `DialogShell` (1583). The Quant OS defines `QuantSection`, `QuantRow`, `QuantBullets`, `QuantEmpty`, `QuantActionButton` (`QuantScreens.kt:73-125`). The design system already has `FotNoticeStrip`, `FotButton`, empty-state and badge components (`core/designsystem/components/*.kt`). Missing from the shared library altogether: data table, metric tile, split pane, command palette, toast/snackbar, tooltip, confirmation dialog, and a single provenance/status badge.

### 5.4 Breakpoints

| Location | Rule |
|---|---|
| `FotBreakpoints` (`FotDimensions.kt:51-55`) | 600 / 1024 / 1080 dp, window width |
| Feature screens (ad hoc) | 600, 640, 720, 840, 1024 dp (`VirtualScreens.kt:313`, `SignalScreens.kt:197`, `ChartTerminalScreen.kt:556`, `WorkspaceScreen.kt:157-158`, `ChartScreen.kt:125,210`, `MarketWatchScreen.kt:159`, `DashboardScreen.kt:224`) |
| Institutional Terminal | `configuration.screenWidthDp >= 840` (`InstitutionalTerminalScreen.kt:277`): **screen** width, not window width, so the layout is wrong in split-screen, freeform and desktop windowing |

There is no Large (≥1200 dp) or Extra-large (≥1600 dp) class, so large desktop displays get the tablet layout stretched.

## 6. Pixel-level findings from rendered screenshots

Viewed at native resolution: `fot-p2.3.1/visual/p231_desktop_01_trading_focus.png` (2560×1600), `p231_phone_01_trading_focus.png`, `fot-v4/visual/v4_command_center_desktop.png`, `fot-p2.2/visual/p22_backtest_lab_phone.png`.

Severity: **S1** shows wrong or misleading information · **S2** major usability or consistency defect · **S3** polish.

| ID | Screen | Finding | Sev |
|---|---|---|---|
| V-01 | Institutional chart (desktop, phone) | Time axis reads `97d 06:00`, `98d 04:00`, `0d 00:00`, `1d 19:00`. `formatTimeLabel` prints *days since epoch mod 100* plus UTC clock (`ChartPaneView.kt:763-770`). The value is not a calendar date, it is not session- or timezone-aware, and it wraps to `0d` every 100 days. | S1 |
| V-02 | Institutional chart | Level labels overprint: "A VAH 1.08525" on "A LVN 1.08522"; "A HVN 1.08465" drawn twice in slightly different positions (bold smear); "A LVN 1.08444" over "SESSION_LOW 1.08"; "B VAH" hidden under the "FOREX · SYNTHETIC" chip. No label-collision layout exists; `drawLabel` only clamps to the canvas bounds (`ChartPaneView.kt:750-761`). | S1 |
| V-03 | Institutional chart | Raw enum identifiers are rendered as user text: `LIQUIDITY_SWEEP bear @ 1.0`, `SESSION_HIGH 1.0`, `FOREX_PROXY_MODE`; prices are truncated to `1.0` in sweep labels. | S2 |
| V-04 | Institutional chart (phone) | The price-axis labels sit under the in-chart toolbar (gear icon over `1.08750`; layer icon over `1.08834`). The third status chip "FOOTPRINT: OHLCV APPR…" is clipped and overlaps the axis. The layer chip row clips "STRUC". | S2 |
| V-05 | Institutional (all) | The same provenance message appears five times on one screen: top bar "SYNTHETIC DEMO · NOT LIVE" + "DATA DEGRADED"; workspace strip "PAPER / RESEARCH ONLY · NO LIVE ORDERS"; chart chips "FOREX · SYNTHETIC" + "DATA DEGRADED"; panel "SIMULATED / RESEARCH" + "DQ DEGRADED"; status bar "DATA: Synthetic demo feed · DEGRADED · NO LIVE TRADING". The honesty is correct, but repetition removes hierarchy. One authoritative, always-visible provenance system is needed (`06 §6`). | S2 |
| V-06 | Institutional analytics panel | Configuration dumps shown as values: "Profile A=London (Europe/London) (VA=70.0%, developing=false); Profile B=Composite last 5 sessions [adaptive selector, hysteresis]". "Strategy: 2.3.1" shows a version as a name. "HVN / LVN: 80 / 80" is ambiguous (counts appear in the slot where prices appear for POC/VAH/VAL). | S2 |
| V-07 | Institutional analytics panel | The "Chart Layers" rows are about 3× taller than the rows above them, breaking the panel's density rhythm. | S3 |
| V-08 | Institutional status bar | Footer reads "Forex Forex Full Session" (duplicated word from template-name concatenation). | S3 |
| V-09 | Institutional phone | Bottom navigation has 6 items (Focus, Footprint, Flow, Profile, BigTrade, More); Material guidance caps phone bottom bars at 5. "More" sits on a lower baseline than the other labels. Two consecutive headers repeat "TRADING FOCUS ANALYTICS" / "TRADING FOCUS · ANALYTICS". | S2 |
| V-10 | Quant OS (desktop) | Chrome (title row, badges, destination chips, mode chips, notice strip, message line, shared-chart strip) uses about 560 of 1,512 px (37%) before any content. On phone, about 665 of 1,830 px (36%). | S2 |
| V-11 | Quant OS / V4 Command Center | Content is a right-aligned monospace key–value dump of machine strings: "COMPLETED · COMPLETED · synthetic=true · realMoneyExecution=false", "verifyPrecedence=true · dynamicPaperAccount=false", and a risk reason truncated mid-token ("COST_ESTIM"). This is diagnostic output, not a designed decision view. | S1 |
| V-12 | Quant OS (phone) | Destination and mode chips clip at the right edge ("Strategy", "AI Command C") with no scroll affordance; "External AI: NOT CONFIGU…" truncated; the "Export Mark…" action button is cut off. | S2 |
| V-13 | Quant OS (all) | Teal pill chips with check marks (Material filter-chip look) next to a gold, square-cornered Institutional Terminal: the two shells read as different products. | S2 |
| V-14 | Backtest Lab (phone) | Long provenance strings wrap into four right-aligned monospace lines ("Synthetic demo feed (SYNTHETIC DEMO FEED · Synthetic fixture freshness (not live market data))"), and a label orphans ("Bars evaluated / in" / "market"). | S3 |

## 7. Responsive behaviour

- Supported classes today: compact phone and one tablet/landscape layout. No foldable-specific (600–839 dp) layout for the Institutional Terminal, and no Large/Extra-large desktop layouts.
- Screenshot coverage (`app/src/test` `@Config` qualifiers): `w390dp-h844dp`, `w411dp-h659dp`, `w412dp-h915dp`, `w1280dp-h800dp`. Missing: 360 dp narrow phones, phone landscape, 600–840 dp foldables, ≥1440 dp desktop windows, and 200% font scale.
- Phone layouts mostly reflow by horizontal scrolling of chip rows (V-12) rather than a phone-specific information hierarchy, which the directive (§8) rules out.

## 8. Accessibility

| Check | Finding |
|---|---|
| Text size | 407 literal sizes below 11 sp (§5.2). Because these are `sp`, they do scale with the system font size, but no 1.3× / 2.0× font-scale screenshots or overflow tests exist. |
| Touch targets | Two standards (48 dp vs 44 dp). Compact chips and `IconMini` targets in the Institutional Terminal are not verified against 48 dp. |
| Semantics | 66 `semantics` usages, 44 explicit content descriptions and 19 `contentDescription = null` across features and design system. `AccessibilityAndStatesTest` (4 tests) covers only P2 components. |
| Colour-only meaning | Mostly avoided (text badges accompany colours). Chart overlays rely on colour plus short labels, but the overprinted labels (V-02) defeat that. |
| Contrast | High-contrast theme exists only for `FotTheme`; the Institutional Terminal ignores it. No automated contrast check is in CI. |
| Screen reader | Never tested with TalkBack on a device (`fot-v4/09 §2`: NOT TESTED). |

## 9. Animation and micro-interaction

- 2 `AnimatedVisibility` and 2 `AnimatedContent` uses in the whole UI. Motion durations exist only as institutional constants (`FotInstitutionalTheme.kt:145-153`).
- Reduced motion is handled inconsistently. The app has a Reduce Motion preference (`FotApp.kt:93`, DataStore), but the Institutional Terminal reads only the system `ANIMATOR_DURATION_SCALE` (`InstitutionalTerminalScreen.kt:128`) and ignores the app preference.
- There is no live-data state indicator design (streaming / stale / paused), no loading skeleton in the real-engine screens (busy is a text label, "Working…", `QuantOsScreen.kt:119`), and no command palette motion, because there is no command palette.

## 10. Navigation and information architecture against directive §4

| Directive item | State |
|---|---|
| Clear primary navigation | **PARTIAL**: two competing primary navs; real engines not in primary nav. |
| Contextual secondary navigation | **PARTIAL**: Institutional workspace strip is good; Quant OS chip rows are not contextual. |
| Breadcrumbs where appropriate | **MISSING** |
| Predictable workspace switching | **PARTIAL**: inside each shell only. |
| Global search and command access | **MISSING**: no search, command palette, `onKeyEvent` or shortcut handling (grep over `feature`, `core`, `app` finds none). |
| Persistent user preferences | **PARTIAL**: DataStore preferences, plus separate JSON stores under `files/fot/` and `p2_3_1/institutional_terminal.properties`. |
| Consistent modal and drawer behaviour | **PARTIAL**: Institutional `DialogShell` vs Material dialogs elsewhere. |
| Unified notification management | **FIXTURE-ONLY**: `alerts` screen; no app event stream. |
| Consistent keyboard interaction | **MISSING** |
| Configurable workspaces / saved layouts / restoration | **PARTIAL**: shell B session and Institutional overlay presets persist; no app-wide saved layouts and no restore of last workspace across shells. |
| Clear navigation between research and trading | **PARTIAL**: possible only through shell-specific buttons ("← Chart", "Open Live Chart", "Institutional"). |

## 11. Strengths to preserve

1. The Institutional Terminal's visual identity, chart-first split, resizable analytics panel and per-overlay controls.
2. The honesty system: provenance, NOT CONFIGURED states and the never-fabricate rule. The fix is presentation hierarchy, not less honesty.
3. A single shared `TerminalController` chart state across shells B, C and D, which makes consolidation low-risk.
4. Test tags on most interactive elements, which allows screenshot and UI tests to survive refactors.
5. P2 screens' clean token usage, which shows the shared component library works when used.
