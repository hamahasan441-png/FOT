# 06 — Unified Design System Specification ("FOT Obsidian")

One token model, one component library, one motion and formatting standard for the whole product. It replaces `FotTheme` (P2, teal) and `FotInstitutionalTokens` (P2.3.1, gold). The visual identity follows the directive (Deep Obsidian and Graphite foundations, restrained premium gold) and keeps the Institutional Terminal's look, which already matches it.

All contrast ratios below were computed with the WCAG 2.x relative-luminance formula by `python3 tools/v5/contrast_check.py` (RESULT: PASS for every unified role; it also prints the failing legacy values). They are measurements of the hex values, not of rendered pixels.

## 1. Colour roles

### 1.1 Surfaces and text (Obsidian, default)

| Role | Hex | Notes / contrast |
|---|---|---|
| `canvas` | `#07090C` | Deep Obsidian, app background |
| `surface` | `#101419` | Graphite, panels |
| `surfaceRaised` | `#171C22` | Charcoal, cards and table headers |
| `surfaceOverlay` | `#1E252D` | Menus, sheets, popovers |
| `chartBackground` | `#080B0F` | Chart plot area |
| `borderSubtle` | `#252E37` | Decorative dividers only (1.1–1.5:1, not for control boundaries) |
| `borderStrong` | `#35414D` | Panel edges |
| `borderControl` | `#66727E` | Input, chip and toggle boundaries: **≥3.15:1** on every surface (WCAG 1.4.11) |
| `textPrimary` | `#E9EDF2` | 13.2–17.0:1 |
| `textSecondary` | `#9AA6B2` | 6.2–8.0:1 |
| `textMuted` | `#8A95A0` | **5.1–6.5:1**. Replaces `mutedGrey #68737E`, which measures 3.2–4.1:1 and fails body-text contrast on every surface |
| `textDisabled` | `#5E6A77` | Disabled only (exempt), never for information |

### 1.2 Accent and semantics

| Role | Hex | Contrast on surface / overlay | Rule |
|---|---|---|---|
| `accent` (FOT Gold) | `#D4AF37` | 8.8 / 7.4 | Brand, selection, primary action, focus ring. **Never used to mean a status.** |
| `accentPressed` | `#B8962B` | — | Pressed state |
| `accentSubtle` | `#D4AF37` @ 20% | — | Selected backgrounds |
| `onAccent` | `#15120A` | 8.9 on gold | Text on gold buttons |
| `positive` | `#2BB673` | 7.1 / 5.9 | Bullish, PASS, profit |
| `negative` | `#F0646F` | 6.0 / 5.0 | Bearish, BLOCKED, loss. Replaces `#E0525E`, which falls to 4.1:1 on overlays |
| `warning` | `#F08A3C` | 7.4 / 6.2 | WARNING, DEGRADED, STALE. **Moved from amber `#E0A43A` (hue 38°) to orange (hue 26°)**: amber is only 8° of hue from gold (46°), so warnings and brand accents read as the same colour (visible in V-05). |
| `info` | `#6AA8E0` | 7.3 / 6.1 | Informational |
| `unknown` | `#93A0AD` | 6.9 / 5.8 | UNKNOWN, NOT CONFIGURED, neutral. Replaces slate `#7C8A99` (4.4:1 on overlay) |
| `synthetic` | `#B99CFF` | 8.2 / 6.8 | Reserved for synthetic/demo provenance markers (inherits P2 `unknown` purple so synthetic data is never mistaken for an ordinary neutral) |

Every semantic colour is always paired with a text label or icon (existing P1 D07 rule, kept).

### 1.3 Chart palette

| Role | Hex | Change from today |
|---|---|---|
| `upCandle` / `downCandle` | `positive` / `negative` | One pair everywhere (today two pairs coexist, `01 §5.1`) |
| `bid` / `ask` | `#3E8ED0` / `#C9A0DC` (5.6 / 9.0 on chart background) | **Ask moves off gold.** Today ask, POC, VWAP and the brand accent are all gold-family, so four meanings share one hue. |
| `poc` | `accent` | Gold kept for the single most important level |
| `valueArea` (VAH/VAL) | `#6AA8E0` | |
| `hvn` / `lvn` | `positive` @ 80% / `warning` @ 80% | |
| `profileA` / `profileB` | solid / dashed stroke of the same role colour, labelled "A" / "B" | Dual HVN A/B distinguished by stroke, not only by label prefix |
| `cvd` / `delta` | `#7DD3FC` / positive–negative bars | |
| `vwap` | `#E8E2D0` (15.2 on chart background) | Off gold |
| `bigTradeBuy` / `bigTradeSell` | `positive` / `negative`; proxy = hatched | Kept |
| `session` | `#68737E` dashed | Decorative line, exempt from text contrast |
| `structure` | `#94A3B8` | |
| `approximation` | `#5E6A77` cells with "≈" glyph | Approximated footprint visibly different from genuine |
| `grid` / `crosshair` | `#1B232C` / `#7F8C99` | Kept |
| Trade overlay (V5 C03, as built) | entry ▲ long / ▼ short in `positive` / `negative`; exit ● and partial exit ◆ in `structure`; stop dashed and trailing stop dotted in `danger`; target dashed in `positive`; bracket shaded WIN `positive`, LOSS `negative`, BREAKEVEN `structure`, OPEN `info` | One spec (`TradeOverlaySpec`) for backtest, replay and paper; the source is not an input |

**Layer quality states (V5 C02, as built).** Every order-flow layer has one quality state: GENUINE, INFERRED, APPROXIMATED or UNAVAILABLE (`LayerQuality` in `core/charts/legend`). The state comes from engine flags and dataset provenance only. Synthetic input is capped at APPROXIMATED and is never GENUINE.
- GENUINE: full colour.
- APPROXIMATED: the `approximation` role or reduced chroma, plus "≈".
- INFERRED: dotted.
- UNAVAILABLE: hidden, and the legend says why.

`FotChartLegend` shows each active layer's swatch, drawn in the layer's own stroke, with its name, state and reason. It is a `FotDisclosure` on Medium and wider and opens in a `FotSheet` on Compact. Session levels stay dashed, so a dashed level is either profile B or a session line. The level label ("B …" or "SESSION …") tells the two apart.

### 1.4 High-contrast variant

Retained for the whole app (today it exists only for `FotTheme`): `textSecondary` → `#D3DEEB`, `textMuted` → `#B4C3D4`, borders +2 steps, chart grid `#24364C`. The Institutional Terminal must honour it after D01.

## 2. Typography

Bundled fonts already in `core/designsystem/src/main/res/font` (`inter.ttf`, `jetbrains_mono.ttf`, `space_grotesk.ttf`): **Inter** (UI), **JetBrains Mono** (numbers, IDs, prices; `tnum`), **Space Grotesk** (display only). The Institutional Terminal must stop using `FontFamily.SansSerif` / `Monospace` (`FotInstitutionalTheme.kt:70-78`).

| Role | Font | Size / line height (sp) | Weight | Use |
|---|---|---|---|---|
| `display` | Space Grotesk | 28 / 34 | SemiBold | Dashboard hero numbers only |
| `title` | Inter | 18 / 24 | SemiBold | Screen / workspace title |
| `section` | Inter | 13 / 18 | SemiBold, +0.4 tracking, caps | Panel section headers |
| `body` | Inter | 14 / 20 | Regular | Paragraphs, descriptions |
| `bodyDense` | Inter | 12 / 16 | Regular | Dense panels, tables |
| `label` | Inter | 12 / 16 | Medium | Buttons, chips, field labels |
| `caption` | Inter | 11 / 14 | Medium | Metadata, timestamps (minimum UI text) |
| `numeric` | JetBrains Mono | 13 / 18 | Medium, `tnum` | Prices, quantities in panels |
| `numericDense` | JetBrains Mono | 11 / 14 | Regular, `tnum` | Tables, ladders |
| `numericHero` | JetBrains Mono | 22 / 28 | SemiBold, `tnum` | Metric tiles |
| `chartAxis` | JetBrains Mono | 10 / 12 | Regular, `tnum` | In-canvas axis and level labels only |

**Minimum size policy (proposed, owner decision V5-DEC-04):** 11 sp for all UI text, 10 sp only for in-canvas chart labels. This removes the 407 literal sizes below 11 sp (`01 §5.2`). Everything is `sp` and scales with system font size; layouts must survive 2.0× (verified by G01 font-scale baselines).

Numeric alignment: numbers in tables and key–value rows are right-aligned in a monospace column; labels left-aligned; **long text values are never right-aligned** (fixes V-11 and V-14). Long values wrap left-aligned under the label on Compact.

## 3. Spacing, radii, elevation

| Token | Value |
|---|---|
| Spacing scale | `space0 = 0`, `space1 = 2` (hairline offsets only), `space2 = 4`, `space3 = 8`, `space4 = 12`, `space5 = 16`, `space6 = 24`, `space7 = 32`, `space8 = 48` dp |
| Row heights | dense 28 dp · default 36 dp · comfortable 44 dp; every row in one panel uses one density (fixes V-07) |
| Radii | `radiusTight 4` (chips, cells) · `radiusControl 6` (buttons, inputs) · `radiusPanel 8` (panels, cards) · `radiusSheet 16` (sheets, dialogs) |
| Elevation | none / hairline border / 2 dp (raised) / 6 dp (overlay). Depth comes from surface steps and, in the Obsidian look, from the glass of `§11`; shadows only on overlays |
| Touch target | **48 dp minimum hit area** (Android guideline). Visuals may be smaller (for example 32 dp chips) with the hit area extended via `minimumInteractiveComponentSize` |

## 4. Layout and breakpoints

Window size classes from **window** metrics (Jetpack WindowManager / `currentWindowAdaptiveInfo`), never `Configuration.screenWidthDp` (fixes `InstitutionalTerminalScreen.kt:277`).

| Class | Width (dp) | Navigation | Terminal layout | Research layouts |
|---|---|---|---|---|
| Compact | < 600 | Bottom bar (5) | Chart + bottom sheet (3 detents) | Single column; list → detail push |
| Medium | 600–839 | Rail | Chart + swappable supporting pane | List–detail with collapsible list |
| Expanded | 840–1199 | Rail | Chart + resizable analytics panel (248–420 dp) | List–detail side by side |
| Large | 1200–1599 | Rail (labelled) | Chart + analytics + optional second chart | Three panes (list, detail, inspector) |
| Extra-large | ≥ 1600 | Rail (labelled) | Multi-chart grid + analytics | Three panes with wider detail |

Height classes: when height < 480 dp (phone landscape), the top bar collapses to a single 40 dp row and the status bar hides behind the provenance badge.

`FotBreakpoints` (600/1024/1080) and the ad hoc 640/720/840 checks are replaced by these classes.

### 4.1 As built (V5 D05) — implemented
`core/designsystem/.../theme/FotWindowClass.kt`: `FotWidthClass` (Compact/Medium/Expanded/Large/Extra-large at 600/840/1200/1600), `FotHeightClass` (Compact/Medium/Expanded at 480/900), `FotWindowClass` measured from `LocalWindowInfo.containerSize` (window metrics; unknown metrics → Compact), `FotWindowClassProvider` at the app root (`FotApp`, re-measured on resize; the D13-13 workspace-layout preference overrides the width class), `currentFotWindowClass()`, and `LocalReducedMotion` = app preference OR system animator scale 0 with `fotReducedMotion()` / `FotMotionTokens.durationMs()`. `core/designsystem/.../layout/FotAdaptiveScaffolds.kt`: `FotListDetailScaffold`, `FotSupportingPaneScaffold`, `FotThreePaneScaffold` (pane visibility per class; supporting pane 280 dp on Medium, 320 dp default, clamped 248–420 dp). Features: no `screenWidthDp` and no numeric `maxWidth` checks remain; pane-width decisions inside `BoxWithConstraints` classify the available width with `FotWidthClass.forWidth` (same breakpoints). The Institutional Terminal uses its side-panel layout from Medium. `FotBreakpoints` / `layoutClassForWidth` remain only for the D13-13 labels and their tests. Height-compact top-bar collapse (`< 480 dp`) and the per-class terminal layouts are W/N package work. Evidence: `delivery/D05_EVIDENCE.md`.

## 5. Component library

### 5.1 Consolidation (existing private helpers → shared components)

| Shared component | Replaces |
|---|---|
| `FotPanelSection` | Institutional `PanelSection`, Quant `QuantSection` |
| `FotKeyValueRow` | Institutional `KeyValueRow`, Quant `QuantRow` |
| `FotNotice` (info / warning / blocked) | `NoticeBox`, `FotNoticeStrip` |
| `FotButton` (sizes Compact/Default; variants Primary/Secondary/Ghost/Destructive) | `CompactButton`, `QuantActionButton` |
| `FotIconButton` | `IconMini` |
| `FotEmptyState` | Institutional `EmptyState`, `QuantEmpty` |
| `FotDialog`, `FotSheet` | `DialogShell`, ad hoc dialogs |
| `FotBulletList` | `QuantBullets` |

### 5.2 Missing components to add

| Component | Requirements |
|---|---|
| `FotDataTable` | Sticky header, sortable columns, numeric right alignment, row density, row selection, virtualised rows, horizontal scroll with frozen first column on Compact, empty/loading/error states |
| `FotMetricTile` | Value, unit, delta vs baseline, provenance marker, "not available" state that never shows 0 |
| `FotProvenanceBadge` | The **single** provenance component: LIVE / DELAYED / HISTORICAL / SYNTHETIC / APPROXIMATED / UNAVAILABLE, with data quality. Used once in the top bar; workspaces add a badge only when they differ from global |
| `FotRiskStateChip` | PASS / WARNING / UNKNOWN / BLOCKED with precedence shown on tap |
| `FotStatusBar` | Global footer: feed · risk · paper session · job queue |
| `FotSplitPane` | Draggable divider, min/max, double-tap reset, keyboard resizable, persisted width |
| `FotCommandPalette` | Fuzzy search, sections, recent items, keyboard navigation |
| `FotTabs`, `FotSegmented` | Workspace and view switching |
| `FotTooltip` | Hover (pointer) and long-press (touch) |
| `FotToast` | Transient events; risk and integrity events never auto-dismiss |
| `FotConfirmDialog` | Destructive and approval actions; supports typed-phrase confirmation (existing "RESTORE VERIFIED BACKUP" and promotion phrases) |
| `FotSkeleton` | Loading placeholder matching final layout; shimmer disabled under Reduce Motion |
| `FotDecisionCard` | Structured replacement for key–value dumps: decision, reason in plain language, blockers as a list, evidence links, raw details collapsed (fixes V-11) |
| `FotTimeline` | Run cycles, activity, audit events |
| `FotDisclosure` | "Technical details" expander for raw identifiers, hashes and enum values |

### 5.3 State matrix (every interactive component)

Default · hover (pointer) · focused (keyboard; 2 dp `accent` ring with 2 dp offset) · pressed · selected · disabled · loading · error. Every data surface also has empty · loading · partial · stale · error · not-configured. G01 captures each state for each component in a component board screenshot.

### 5.4 Component catalogue — as built (V5 D03)

All in `core/designsystem/src/main/java/com/fot/core/designsystem/components/`. Features import these; no feature module defines its own panel, row, notice, button, empty-state or dialog helper any more. Density is a composition local: `LocalFotDensity` (`COMFORTABLE` default, `DENSE` for the Institutional terminal) changes padding, row layout and glyph size, never hit areas.

| Component | File | Notes / test tags |
|---|---|---|
| `FotText`, `FotHairline`, `FotVerticalDivider` | `Panels.kt` | Text with ellipsis and token defaults; 1 dp rules |
| `FotPanelSection` (`FLAT` / `CARD`) | `Panels.kt` | Replaces Institutional `PanelSection` (FLAT) and Quant `QuantSection` (CARD); title is a heading |
| `FotNotice` | `Panels.kt` | Replaces `NoticeBox`; tone colour + text |
| `FotBulletList` | `Panels.kt` | Replaces `QuantBullets` |
| `FotDisclosure` | `Panels.kt` | 48 dp header, `Role.Button`, state "Expanded/Collapsed"; raw details |
| `FotKeyValueRow` | `Foundations.kt` | Replaces `KeyValueRow` and `QuantRow`; DENSE = institutional 46/54 layout; long values wrap left-aligned |
| `FotButton(size = COMPACT, selected)` | `Foundations.kt` | Replaces `CompactButton`; 32 dp visual inside a 48 dp hit area (`minimumInteractiveComponentSize`), selected = accent border + state "Selected" |
| `FotIconButton` | `Foundations.kt` | Replaces `IconMini`; 48 dp; smaller glyph in DENSE |
| `FotEmptyState(title?, message, compact)` | `States.kt` | Replaces Institutional `EmptyState` and `QuantEmpty` |
| `FotDialog` | `Overlays.kt` | Replaces `DialogShell`; throws `FotOverlayStackingException` inside a sheet |
| `FotSheet` | `Overlays.kt` | Modal bottom sheet; Institutional "More" sheet uses it |
| `FotConfirmPanel`, `FotConfirmDialog` | `Overlays.kt` | Typed phrase exact and case-sensitive (`FotConfirmPhrase`); tags `<tag>_phrase`, `_cancel`, `_confirm` |
| `FotTooltip` | `Overlays.kt` | Long-press and accessibility long-click; popup tag `fot_tooltip`. Pointer hover is not implemented |
| `FotToastQueue`, `FotToastHost` | `Overlays.kt` | One visible + 3 waiting; overflow drops the oldest waiting non-risk toast; risk toasts never time out and are never dropped; live region |
| `FotDataTable` + `FotTableColumn` | `Collections.kt` | `id, header, numeric, align, width (Fixed/Weight), sortKey, cell, renderer`; LazyColumn; stable sort, nulls last; header tap cycles ascending/descending; empty and error states. Tags `<tag>_header_<id>`, `_row_<i>`, `_empty`, `_error` |
| `FotProvenanceBadge` | `Collections.kt` | LIVE, DELAYED, HISTORICAL, SYNTHETIC, FIXTURE, APPROXIMATED, DEGRADED, UNKNOWN with an accessible description |
| `FotRiskStateChip` | `Collections.kt` | PASS / WARNING / BLOCKED / UNKNOWN |
| `FotStatusBar` | `Collections.kt` | Used by the Institutional terminal footer (`institutional_status_bar`) |
| `FotSplitPane` | `Collections.kt` | Draggable 48 dp handle with min widths; keyboard is N05 follow-up. N05 persists terminal panel widths through the layout store (no screen hosts `FotSplitPane` yet) |
| `FotTabs` | `Collections.kt` | Selectable group, 48 dp tabs; `FotSegmentedTabs` (`Selectors.kt`) is the segmented control |
| `FotCommandPalette` + `FotCommandFilter` | `Collections.kt` | UI and ranking only (prefix, word prefix, substring/group); behaviour is N04 |
| `FotDecisionCard` + `FotDecision` | `Collections.kt` | Decision, plain reason, blockers, evidence links, raw details in a disclosure |
| `FotTimeline` | `Collections.kt` | Empty state `fot_timeline_empty` |
| `FotMetricTile`, `FotSkeleton` | `DataDisplay.kt`, `States.kt` | Existed before D03; unchanged |

Kept on purpose as feature-local wrappers (behaviour, not styling): `QuantActionButton`, workspace `HeaderFact`, `ChipRow`, `DecisionRow`, `ResizeHandle`. Evidence: `delivery/D03_EVIDENCE.md`.

## 6. Provenance and honesty presentation

The honesty rules stay exactly as strict. Presentation changes from repetition to hierarchy:

1. **Global badge** (top bar): one `FotProvenanceBadge` for the active data source and quality, for example "SYNTHETIC · DEGRADED".
2. **Global status bar**: "Data: synthetic demo feed · Risk: UNKNOWN · Paper: off · No live trading".
3. **Local exceptions only**: a workspace shows its own badge only when its data differs from global, for example "Footprint ≈ OHLCV approximation".
4. **Product-boundary statement** ("Research and simulated paper trading only") appears once in the status bar and in Settings › About, not on every screen.

Guard scans that check for honesty strings (phase 2.2–2.4) must be updated to check the badge and status-bar components rather than repeated literals (part of N02).

**V5 N02 status (delivered, see `delivery/N02_EVIDENCE.md`):**
1. **Global badge.** `FotTopBar` (`core/designsystem/.../components/Shell.kt`) renders one `FotProvenanceBadge` and one `FotRiskStateChip` on every route. Their values come from `ShellStatus` (`core/model/.../shell/FotShell.kt`). `ShellProvenancePolicy` never turns a SYNTHETIC or FIXTURE source into LIVE or DELAYED, and a LIVE claim without a verified streaming feed shows UNKNOWN.
2. **Global status bar.** `FotGlobalStatusBar` shows the data line ("DATA Synthetic demo feed · Demo feed · GOOD · NO LIVE TRADING"), the Risk Engine state, the paper session (simulated) and research jobs. Its risk item opens Risk Management.
3. **Local exceptions.** Inside the shell:
   - the Institutional Terminal drops its feed and quality badges and its own status bar, and keeps local exceptions such as "FOOTPRINT: OHLCV APPROX";
   - Quant OS drops its synthetic badge row, and its strip keeps only what the shell does not show (external AI NOT CONFIGURED, no brokerage).
   - Standalone, outside the shell, both screens keep their earlier presentation, which the older phase tests and scans still check.
4. **Product boundary.** The statement is not yet moved to Settings › About; the status bar's "NO LIVE TRADING" carries it on every route.
5. **Guard scan.** NEW `tools/v5/scan_shell.py` checks components on every route rather than strings per screen. The phase 2.2–2.4 string scans were left unchanged, so no rule was weakened. Its change log is in `delivery/N02_EVIDENCE.md` §7.

## 7. Formatting and copy (D04)

| Kind | Rule | Example |
|---|---|---|
| Enum values | Never shown raw. Mapped via a label table; raw value available in `FotDisclosure` | `LIQUIDITY_SWEEP` → "Liquidity sweep" |
| Prices | Instrument tick size and precision; never truncated | `1.08527` (EURUSD), not `1.0` |
| Time (axis) | Exchange or session timezone, calendar-aware; day boundary labels show date | `Tue 17 Dec`, `06:00`, `14:30` |
| Time (records) | ISO date + local time + zone abbreviation; relative time for under 24 h | `2026-12-17 21:04 UTC` |
| Percentages | One decimal under 10%, none above 100% | `4.2%`, `128%` |
| Ratios | Two decimals | `PF 1.42` |
| Missing values | "—" with tooltip reason; never `0`, never `n/a` without reason | — |
| Identifiers | Shortened to 8 characters with copy action | `lab_e7de07fd…` |
| Configuration | Structured fields, not concatenated strings | Profile A: "London session · VA 70%" |

### 7.1 As built (V5 D04) — implemented
`core/common/.../format/Formatters.kt` (pure Kotlin, no Android): `MissingValue`, `PriceFormatter` (precision, tick size, locale grouping, exact `BigDecimal` overload), `QuantityFormatter`, `PercentFormatter`, `RatioFormatter`, `DurationFormatter`, `TimeFormatter` (explicit `ZoneId`, UTC default labelled; `axis`, `crosshair`, `record`, `clock`, `relative`), `EnumLabels` (registry + sentence-case fallback that keeps acronyms; unmapped ids reported once, logged in debug builds by `FotApplication`), `IdFormatter`. Wired: chart axis and crosshair (`formatTimeLabel` removed), chart prices, `FotFormat.price`, the local copies in `QuantScreens`, `InstitutionalTerminalScreen` and the workspace candle table, and every enum display in the Institutional workspace. Still open: the percentage rule is applied where a screen calls `PercentFormatter` without fixed digits (research tables keep their explicit digits); identifier copy action and the "—" tooltip reason (W packages); configuration as structured fields (W packages). Evidence: `delivery/D04_EVIDENCE.md`.

## 8. Motion

| Token | Duration | Easing | Use |
|---|---|---|---|
| `motionInstant` | 0 ms | — | Price and data updates (never animated) |
| `motionFast` | 120 ms | standard decelerate | Hover, press, toggle, layer fade |
| `motionMedium` | 160 ms | emphasized decelerate | Panel expand, sheet, workspace switch |
| `motionSlow` | 240 ms | emphasized | Group transitions, command palette open |
| `motionHighlight` | 420 ms | linear fade | Big-trade highlight, then static marker |

Rules: data values never animate between states; a movement loops only while something real happens and stops with it (V5-DEC-09, `§11`), and it is off under Reduce Motion; **Reduce Motion = the app preference OR the system animator scale is 0**, read from one `LocalReducedMotion` provider (fixes the split described in `01 §9`).

## 9. Iconography

Material Symbols Rounded, weight 400, optical size 20 (dense) and 24 (default); one icon per meaning across the app (one "layers" icon, one "settings" icon). Status icons accompany status colours. Custom FOT glyphs (footprint, profile, big trade) are drawn on the same 24 dp grid with 2 dp strokes.

## 9.1 Identity and typography — as built (V5 D02)

- `FotTheme` provides `ObsidianTokens` (Obsidian dark) or `ObsidianHighContrastTokens` (`§1.4`: text `#FFFFFF` / `#D3DEEB` / `#B4C3D4`, borders two steps stronger, chart grid `#24364C`) to the whole app. The Institutional Terminal reads the app tokens from the composition, so it follows high contrast. `LegacyP2Tokens` and `LegacyInstitutionalTokens` stay only for the D01 equality tests.
- Every literal `.sp` in `feature/autonomous` and `feature/workspace` was replaced by a type role (≤ 11 sp → `caption`, or `numericDense` for monospaced text; 12 sp → `label`; 13–14 sp → `body`; larger → `title`). The G03 allowlist reaches `sp = 0`.
- Minimum sizes (V5-DEC-04): no UI role below 11 sp; `chartAxis` (10 sp) is for canvas text only. Shared components and the Institutional Terminal no longer use `chartAxis` for UI text. Every canvas label uses at least `CHART_TEXT_SP = 10` sp, and the chart text scale only enlarges (`1.0–1.6`).
- No `FontFamily.SansSerif` / `Monospace` in the design system or features; all text uses the bundled Inter, JetBrains Mono and Space Grotesk.
- Evidence: `delivery/D02_EVIDENCE.md`.

## 10. Legacy token mapping (used by D01 aliases)

| Legacy | Unified |
|---|---|
| `FotColors.canvas / surface / raised / overlay` | `canvas / surface / surfaceRaised / surfaceOverlay` |
| `FotColors.primary` (teal) | `accent` (gold) — **visual change lands in D02, not D01** |
| `FotColors.bull / bear` | `positive / negative` |
| `FotColors.warning / danger / info / unknown` | `warning / negative / info / unknown` |
| `FotInstitutionalColors.deepObsidian / graphite / charcoal / raisedCharcoal` | `canvas / surface / surfaceRaised / surfaceOverlay` |
| `softWhite / coolGrey / mutedGrey` | `textPrimary / textSecondary / textMuted` |
| `fotGold / emerald / crimson / amber / slate / blue` | `accent / positive / negative / warning / unknown / info` |
| `InstitutionalTypography.microLabel (8.5 sp)`, `monoTiny (8 sp)` | `caption (11 sp)`, `chartAxis (10 sp, canvas only)` |
| `FotSpacing.xxs..huge`, `InstitutionalSpacing.xxs..xl` | `space2..space8` |
| `FotRadii`, `InstitutionalRadii` | `radiusTight / Control / Panel / Sheet` |

### 10.1 As built (V5 D01) — implemented

- `FotTokens` (`core/designsystem/.../theme/FotTokens.kt`) groups `colors`, `chart`, `type`, `space`, `radius`, `elevation`, `motion` and `layout`. It is provided by `LocalFotTokens` from `FotTheme` and read through `FotTheme.tokens`. Without a provider the default is `LegacyP2Tokens`.
- Instances: `LegacyP2Tokens` and `LegacyP2HighContrastTokens` (today's P2 values, selected by `FotAppearance`), `LegacyInstitutionalTokens` (today's Institutional values), and `ObsidianTokens` (the `06` values above; provided app-wide since D02). `FotTokensTest` checks each legacy instance field by field against the old constants, and checks `ObsidianTokens` against `tools/v5/contrast_check.py`.
- Where one legacy value has no unified role, it maps to the nearest role with its value unchanged. In P2, `bear` (`#FF6B7A`) differs from `danger` (`#FF6374`), so `bear` maps to `chart.downCandle` and `danger` to `colors.negative`. Directional P2 text (P&L, change %, signal direction) reads `chart.upCandle` / `chart.downCandle`. D02 collapses the two values.
- Deprecated accessors kept for one release: `FotTheme.colors`, which returns the `FotColors` view of the current tokens, and `FotInstitutionalTokens`. Every P2 consumer reads `FotTheme.tokens`. The exception is the chart pane (`ChartPaneView.kt`): its drawing helpers take `FotColors`, so it reads `FotTheme.tokens.legacyColors` until C01.
- The Institutional Terminal reads `LegacyInstitutionalTokens` statically, under the unified role names. It is not provided as a `CompositionLocal` to the terminal subtree, because the shared `FotButton` and `FotBadge` inside the terminal would then switch to institutional colours. D02 makes one value set, after which the provider can wrap the subtree. Until then, high contrast still does not reach the terminal (unchanged from before D01). **Superseded by D02 (§9.1):** the terminal now reads the app tokens and follows high contrast.

## 11. Light, glass and movement (V5-DEC-09)

All values are in one token group, `FotTheme.tokens.fx` (`FotFxTokens`): colours, sizes and times. Screens never write their own.

**Ground and surfaces.** `fotCanvas()` is the ground of the whole app: obsidian with three soft lights and a few still stars. The root paints it once, and no screen has a ground of its own. Bars at the edges are `fotBar`. Panels and cards are glass (`fotGlass`): lighter at the top, with an edge that catches the light. The one main action of a place is polished gold (`fotGold`). Titles are set in metal (`fotMetal`). Text must reach 4.5 : 1 on both ends of every glass gradient; `FxContrastTest` measures it.

**Meaning of the lights.**

| Light | Says |
|---|---|
| Violet | Master AI: its orb, its thoughts, the star at the first corner of a drawing that it made |
| Gold | FOT itself, a finished step, a drawing that is being made |
| Cyan | Data that is read, a new finished bar of a live market |
| Ember | Something failed. The sign and the text say it too |

**Signs.** `FotSigil` holds one sign for each kind of step of Master AI and one for each drawing tool. They are lines on a square of one unit, so they can be drawn at any size and can draw themselves.

**Tools and indicators.** Every drawing tool is a tile of glass with its own sign (`FotToolTile`). When it is chosen, a light draws the sign and runs once around the tile. An indicator, in the library and on the chart, shows a small picture of its last 72 values on the market of the chart; the card of one that is on the chart also writes its last values. In a replay the picture ends at the last bar that the replay shows. The curves and bars of a test result are uncovered by the same light, once (`fotUnveil`).

**Master AI.** Its orb rests, works, waits or shows a failure, with the same words beside it. A task is a chain: one bead with a sign for every request and every tool call that ran, in their order.

**The chart.**

| Moment | What is seen | Time |
|---|---|---|
| Master AI works | A capsule with its orb, the sign and the plain words of the step, and one point of light per step; two lights around the chart; the light of the kind of step on the bars | as long as the step runs, at most 9 s for the light |
| A step ends quickly | It still stays 1.1 s, or 0.42 s when more than three wait. None is left out | |
| The work ends | A ring of gold from the last price, or of ember when it stopped, and the words of the end | 2.8 s |
| A new drawing | The pen of light draws its lines one after the other, areas unfold, texts appear | 1.25 s |
| A new indicator | Its lines grow from the left with a light at their end | 0.9 s |
| A drawing goes away | It breaks into sparks | 0.62 s |
| Another market or bar size | A curtain of light opens it | 0.46 s |
| The view goes to another place by itself | The bars glide there, four corners of gold frame it | 0.76 s |
| A tap on a drawing or a corner | A ring under the finger | 0.62 s |

**Rules.**

1. A light stands only where a bar, a price or a line of a drawing is. It never invents a level and never hides a price.
2. While a light moves, bars and values stand still. The lights have a layer of their own, so a movement does not draw the bars again.
3. A light loops only while something real happens. A long step keeps its text and its orb; its light on the chart rests after nine seconds.
4. Colour is never the only difference: every state with a light also has a sign or a text.
5. Reduce Motion shows the end of every movement at once. High contrast has no glow and no gradient.
