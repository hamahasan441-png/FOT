# Track D — Design System Prompts

Issue each prompt as: Global Preamble (`09 §3`) + prompt (re-baselined per `09 §4`) + Evidence Report (`09 §5`).
Baseline for all evidence: commit `b61b08d`, 2026-12-18. Specification: `06_DESIGN_SYSTEM_SPEC.md`.

---

## D01 — Unified Token Model (zero visual change)

**Track** D · **Depends on** G01 · **Owner decisions** none · **Size** M

### 1. Task objective
Introduce one token model, `FotTokens`, delivered by `CompositionLocal`, through which every colour, type style, spacing, radius, elevation, motion and breakpoint value is read. The rendered UI must not change.

### 2. Product context
Two incompatible token systems exist (`01 §5.1`). Directive §6 requires one design system. Splitting the *structure* change (D01) from the *value* change (D02) lets G01 prove the refactor is pixel-identical.

### 3. Existing architecture
`FotTheme` with `FotColors` (`theme/FotColors.kt`), `FotTypography`, `FotTextStyles` (`theme/FotTypography.kt`), `FotSpacing`, `FotRadii`, `FotBreakpoints` (`theme/FotDimensions.kt`), provided in `theme/FotTheme.kt`. `FotInstitutionalTokens` static object (`theme/FotInstitutionalTheme.kt`), aliased `T` in `InstitutionalTerminalScreen.kt`.

### 4. Relevant files and modules
`core/designsystem/src/main/java/com/fot/core/designsystem/theme/*.kt`; consumers in `feature/autonomous`, `feature/workspace`, `feature/*`.

### 5. Current implementation evidence
```
grep -rhoE 'FotTheme\.' feature app --include=*.kt | wc -l                                  # 115
grep -rhoE 'FotInstitutionalTokens|T\.colors|T\.type|T\.chart' feature --include=*.kt | wc -l # 424
```

### 6. Exact scope
1. **NEW** `FotTokens` data structure with role groups from `06 §1–§4, §8`: `colors`, `chart`, `type`, `space`, `radius`, `elevation`, `motion`, `layout`.
2. **NEW** `LocalFotTokens` provided by `FotTheme`.
3. Two token *instances* that reproduce today's values exactly: `LegacyP2Tokens` (from `FotColors`/`FotTypography`/`FotSpacing`) and `LegacyInstitutionalTokens` (from `FotInstitutionalTokens`). The Institutional Terminal subtree is wrapped to provide `LegacyInstitutionalTokens`.
4. `FotTheme.colors` / `FotInstitutionalTokens` become thin deprecated accessors reading from `LocalFotTokens` (`@Deprecated` with replacement hints).
5. Migrate consumers mechanically to `FotTheme.tokens.*` where values are identical; leave literal `.sp`/`.dp` untouched (D02).
6. Provide the unified Obsidian instance (`06` values) as `ObsidianTokens`, unused until D02, with a unit test asserting its values match `tools/v5/contrast_check.py`.

### 7. Required behaviour
Identical rendering. One place to change any token.

### 8. UI/UX requirements
No visual change. High-contrast appearance continues to work for P2 screens.

### 9. Data and API contracts
Public API of `core/designsystem` changes additively; deprecated accessors remain one release.

### 10. Security requirements
None beyond Global Preamble.

### 11. Performance requirements
Tokens are `@Immutable`/`@Stable`; no recomposition increase (check with the G02 JVM micro-benchmark or Compose compiler metrics; report).

### 12. Dependencies
G01 merged (baselines exist).

### 13. Edge cases
Previews without a provider (default to `LegacyP2Tokens`); nested themes (Institutional inside app theme); high-contrast switching at runtime; tests that construct components outside `FotTheme`; Robolectric font loading.

### 14. Failure behaviour
Missing provider uses the default instance; never crashes.

### 15. Testing requirements
Unit tests: legacy instances equal the old constants field by field; `ObsidianTokens` equals `06` values. All existing tests green.

### 16. Visual verification requirements
`verifyRoborazziDebug` green with **zero** baseline changes.

### 17. Acceptance criteria
1. `FotTokens`, `LocalFotTokens`, `LegacyP2Tokens`, `LegacyInstitutionalTokens`, `ObsidianTokens` exist with tests.
2. G01 verify passes with no baseline updates.
3. Deprecated accessors compile with warnings only.
4. No new literal `.sp`/`.dp`/`Color(0x` introduced (G03 scanner or manual count reported).

### 18. Explicit exclusions
No palette change, no font change, no component change, no literal migration.

### 19. Documentation updates
`06` §10 marked implemented; delivery record.

### 20. Final evidence report
Per `09 §5`, plus the field-equality test list.

---

## D02 — Identity and Typography Migration

**Track** D · **Depends on** D01, G01 · **Owner decisions** V5-DEC-01 (palette), V5-DEC-04 (minimum text size) · **Size** L

### 1. Task objective
Render every screen with the unified FOT Obsidian palette and type scale, using the bundled fonts, with no text below the minimum size.

### 2. Product context
Fixes `01 §5.1` (two identities), `§5.2` (407 sub-11-sp sizes), V-13 (two products feel), the gold/amber collision and the failing `mutedGrey` contrast (`06 §1`).

### 3. Existing architecture
After D01: `FotTokens` instances provided per shell.

### 4. Relevant files and modules
`core/designsystem/theme/*`; `feature/autonomous/*.kt` (257 literal `.sp`); `feature/workspace/**/*.kt` (170 literal `.sp`); `ChartPaneView.kt` palette use (`740-747`).

### 5. Current implementation evidence
```
grep -rhoE '[0-9]+(\.[0-9]+)?\.sp' feature/*/src/main | sort | uniq -c | sort -rn
#  132 9.sp · 129 8.5.sp · 83 10.sp · 45 8.sp · 16 9.5.sp · 9 11.sp · ...
grep -n "FontFamily.SansSerif\|FontFamily.Monospace" core/designsystem/src/main/java/com/fot/core/designsystem/theme/FotInstitutionalTheme.kt
```

### 6. Exact scope
1. Provide `ObsidianTokens` app-wide (remove per-shell legacy instances).
2. Replace every literal font size in `feature/autonomous` and `feature/workspace` with a type role from `06 §2`; canvas labels use `chartAxis`.
3. Institutional typography uses Inter / JetBrains Mono.
4. Chart series and overlay colours read from one `tokens.chart` palette.
5. High-contrast instance of `ObsidianTokens` applied to the whole app, including the Institutional Terminal.
6. Land in three commits, one per shell (Institutional, terminal, Quant OS + P2), each with its baseline update.

### 7. Required behaviour
One visual identity everywhere; no text under 11 sp outside the chart canvas; no canvas text under 10 sp.

### 8. UI/UX requirements
Tokens and type roles from `06`. Where larger text causes overflow, fix with wrapping, truncation with tooltip, or layout reflow, never by shrinking below the minimum. Record every layout fix.

### 9. Data and API contracts
None.

### 10. Security requirements
Global Preamble; honesty strings unchanged in meaning (guard scans must pass).

### 11. Performance requirements
No measurable frame-time regression in G02 terminal journey (report before/after on the same environment).

### 12. Dependencies
D01, G01; V5-DEC-01 and V5-DEC-04 answered (if not, use `06` defaults and mark provisional).

### 13. Edge cases
2.0× font scale on 360 dp phone; dense footprint ladder at minimum size; long instrument names; high-contrast mode in chart; RTL not in scope (state so).

### 14. Failure behaviour
N/A (visual only).

### 15. Testing requirements
All tests green; add a test asserting no `TextStyle` in `ObsidianTokens.type` is under 11 sp except `chartAxis` (10 sp).

### 16. Visual verification requirements
Updated baselines per shell, reviewed: the evidence report contains before/after pairs for the 10 Institutional workspaces, Quant OS Backtest Lab and V4 Command Center at phone and 1280 dp.

### 17. Acceptance criteria
1. G03 allowlist count for literal `.sp` in `feature/autonomous` and `feature/workspace` reaches 0.
2. No `FontFamily.SansSerif|Monospace` in design system or features.
3. `tools/v5/contrast_check.py` PASS; tokens in code equal the script's values (unit test).
4. Baselines updated in three reviewed commits; CI green.
5. Guard scans phase 2–2.4 PASS.

### 18. Explicit exclusions
No component consolidation (D03), no layout restructuring beyond overflow fixes, no navigation changes.

### 19. Documentation updates
`06` status; delivery record; screenshots copied to `fot-v5/visual/` (before/after).

### 20. Final evidence report
Per `09 §5`, plus the before/after image list.

---

## D03 — Component Library Consolidation

**Track** D · **Depends on** D01 · **Owner decisions** none · **Size** L

### 1. Task objective
Make `core/designsystem` the only source of UI components: promote private helpers, add the missing components from `06 §5.2`, and give every component the full state matrix.

### 2. Product context
`01 §5.3`: Institutional and Quant OS private components duplicate shared ones; data table, metric tile, split pane, command palette, toast, tooltip, confirm dialog, provenance badge and decision card are missing.

### 3. Existing architecture
`core/designsystem/components/{Badges,DataDisplay,Foundations,Navigation,Selectors,States,Logo}.kt`; private helpers in `InstitutionalTerminalScreen.kt:182-269,1491,1583` and `QuantScreens.kt:73-125`.

### 4. Relevant files and modules
Above files; `app/src/test/java/com/fot/app/Boards.kt`, `BrandAndStatesScreenshotsTest.kt`, `AccessibilityAndStatesTest.kt`.

### 5. Current implementation evidence
```
grep -rhE -A1 '^@Composable' feature/autonomous/src/main | grep -c 'private fun'   # 48
grep -rhE -A1 '^@Composable' feature/workspace/src/main  | grep -c 'private fun'   # 32
```

### 6. Exact scope
1. Promote and generalise: `FotPanelSection`, `FotKeyValueRow`, `FotNotice`, `FotButton` sizes, `FotIconButton`, `FotEmptyState`, `FotDialog`, `FotSheet`, `FotBulletList`.
2. Add: `FotDataTable`, `FotMetricTile`, `FotProvenanceBadge`, `FotRiskStateChip`, `FotStatusBar`, `FotSplitPane`, `FotCommandPalette` (UI only; behaviour in N04), `FotTabs`, `FotSegmented`, `FotTooltip`, `FotToast`, `FotConfirmDialog` (typed-phrase support), `FotSkeleton`, `FotDecisionCard`, `FotTimeline`, `FotDisclosure`.
3. Replace private helpers in `feature/autonomous` and `feature/workspace` with shared components.
4. Component boards: one screenshot per component × state matrix (`06 §5.3`).
5. Accessibility: 48 dp hit areas, semantics roles, content descriptions, focus order.

### 7. Required behaviour
Same information shown; private helper definitions removed.

### 8. UI/UX requirements
`06 §5`; long values left-aligned and wrapped; numeric columns right-aligned monospace.

### 9. Data and API contracts
`FotDataTable` column model: `id, header, align, numeric, sortable, width policy, cell renderer`. `FotDecisionCard` model: `decision, plainReason, blockers[], evidenceLinks[], rawDetails`.

### 10. Security requirements
`FotConfirmDialog` typed-phrase comparison exact and case-sensitive (matches existing promotion/restore phrases).

### 11. Performance requirements
`FotDataTable` virtualised (lazy); 10,000 rows scroll without composing off-screen rows (JVM test counts composed rows).

### 12. Dependencies
D01.

### 13. Edge cases
Empty table, one column, very long cell, sort stability, 2.0× font, keyboard focus in dialogs, dialog over sheet (forbidden: assert), toast queue overflow, risk toast never auto-dismisses.

### 14. Failure behaviour
Components render their error/empty state when given error/empty models.

### 15. Testing requirements
Unit and Robolectric tests per component; extend `AccessibilityAndStatesTest` to new components (touch target ≥ 48 dp, semantics present).

### 16. Visual verification requirements
New component boards baselined; screens using replaced helpers show reviewed diffs only where spacing/state normalised.

### 17. Acceptance criteria
1. All listed components exist with tests and board screenshots.
2. Private helper definitions listed in §3 removed; private `@Composable` count reported before/after.
3. Every interactive component passes a 48 dp hit-area test.
4. CI green; baselines updated in reviewed commits.

### 18. Explicit exclusions
No navigation shell (N02), no command-palette behaviour (N04), no new screens.

### 19. Documentation updates
Component catalogue section in `06`; delivery record.

### 20. Final evidence report
Per `09 §5`, plus component × state coverage table.

---

## D04 — Presentation and Formatting Layer

**Track** D · **Depends on** D01 · **Owner decisions** none · **Size** M

### 1. Task objective
Provide one pure-Kotlin formatting and labelling layer so no screen shows raw enum names, truncated prices, ambiguous values or epoch-offset timestamps.

### 2. Product context
Fixes V-01 (time axis), V-03 (raw enums), V-06 (config dumps), V-11 (diagnostic output). Required by C01 and all W packages.

### 3. Existing architecture
`core/common/FotLabels.kt`; `Instrument.pricePrecision` and `Instrument.tickSize` (`core/model/Market.kt:39-40`); `formatTimeLabel` in `ChartPaneView.kt:763-770`. Local formatter copies to replace: `fmt`/`fmtPct` (`feature/autonomous/QuantScreens.kt:49-53`), `fmt`/`fmtBd`/`fmtTime` (`InstitutionalTerminalScreen.kt:130-148`), `formatPrice` (`ChartPaneView.kt:123-124`), `SimpleDateFormat("dd HH:mm")` (`WorkspaceScreen.kt:680`).

### 4. Relevant files and modules
`core/common` (**NEW** package `format`), `core/model/Market.kt`, `ChartPaneView.kt`.

### 5. Current implementation evidence
```
sed -n 763,770p feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartPaneView.kt
# return if (timeframe.minutes >= 1440) "D$dayIndex" else "${dayIndex % 100}d $hh:$mm"
```

### 6. Exact scope
1. `PriceFormatter` (tick size, precision, thousands separators by locale), `QuantityFormatter`, `PercentFormatter`, `RatioFormatter`, `DurationFormatter`.
2. `TimeFormatter` with explicit `ZoneId` (session or exchange zone; default UTC labelled), axis mode (day-boundary dates, intraday times), record mode (`06 §7`), relative mode.
3. `EnumLabels`: registry mapping enum/string identifiers to display labels with a fallback that title-cases and logs a missing mapping in debug.
4. `MissingValue` presentation ("—" with reason).
5. Replace `formatTimeLabel` with `TimeFormatter` axis mode (minimal C01 overlap: the chart keeps calling one function).
6. The local formatter copies listed in §3 become thin deprecated wrappers over this layer (same output where the old output was correct, corrected output where it was not, and each correction listed in the evidence report).

### 7. Required behaviour
`1.08527` not `1.0`; `Liquidity sweep` not `LIQUIDITY_SWEEP`; axis `Tue 17 Dec` / `06:00`.

### 8. UI/UX requirements
`06 §7` rules.

### 9. Data and API contracts
Pure functions; no persistence.

### 10. Security requirements
No locale-dependent parsing of persisted data (formatting only).

### 11. Performance requirements
Axis formatting allocation-free per frame after warm-up (cache by label bucket); JVM test asserts reuse.

### 12. Dependencies
D01 (only for token-named text styles in docs; code is pure Kotlin).

### 13. Edge cases
DST transitions, year boundary, negative prices (spreads), tick size 0.25 / 0.01 / 0.00001, NaN/Infinity, very large quantities, missing timezone.

### 14. Failure behaviour
Invalid numbers render as "—" with reason; never throw in UI.

### 15. Testing requirements
Table-driven unit tests for each formatter, including DST and the cases above.

### 16. Visual verification requirements
Chart axis baselines update (expected diff: real dates/times). Reviewed.

### 17. Acceptance criteria
1. Formatters exist in `core/common` with ≥ 40 table-driven cases total.
2. `formatTimeLabel` removed; axis shows calendar dates and times in the stated zone.
3. Debug log reports unmapped enum labels; the Institutional workspace baselines show no raw `SCREAMING_CASE` identifiers in visible text (manual review list in evidence).

### 18. Explicit exclusions
No label collision layout (C01), no panel redesign (W packages).

### 19. Documentation updates
`06 §7` status; delivery record.

### 20. Final evidence report
Per `09 §5`.

---

## D05 — Adaptive Layout Foundation

**Track** D · **Depends on** D01 · **Owner decisions** D13-13 informs defaults only · **Size** M

### 1. Task objective
Drive every layout decision from window size classes (Compact → Extra-large) computed from window metrics, and provide one Reduce Motion signal.

### 2. Product context
`01 §5.4`: four breakpoint systems; `screenWidthDp` in Institutional Terminal; no Large/Extra-large layouts. `01 §9`: Reduce Motion split.

### 3. Existing architecture
`layoutClassForWidth` (`FotDimensions.kt:57-61`), `FotApp.kt:135-142` (`BoxWithConstraints` width), ad hoc checks listed in `01 §5.4`, `InstitutionalTerminalScreen.kt:128,277`.

### 4. Relevant files and modules
`core/designsystem/theme/FotDimensions.kt`, `app/.../FotApp.kt`, `MainActivity.kt`, the feature files listed in `01 §5.4`.

### 5. Current implementation evidence
```
grep -rnE "maxWidth *(<|>|>=|<=) *[0-9]+\.dp" feature --include=*.kt   # 9 ad hoc checks
grep -rn "screenWidthDp\|ANIMATOR_DURATION_SCALE" feature --include=*.kt
```

### 6. Exact scope
1. `FotWindowClass` (width: Compact/Medium/Expanded/Large/ExtraLarge; height: Compact/Medium/Expanded) from window metrics, provided via `LocalFotWindowClass` at the activity root.
2. Replace every ad hoc width check and `screenWidthDp` with the window class.
3. `LocalReducedMotion` = app preference OR system animator scale 0; all motion tokens read it.
4. Canonical layout scaffolds: list–detail, supporting pane, three-pane (used by later packages).

### 7. Required behaviour
Resizing a freeform window crosses classes live without restart; split-screen uses window width.

### 8. UI/UX requirements
`06 §4` table.

### 9. Data and API contracts
None persisted (D13-13 override preference keeps working).

### 10. Security requirements
None.

### 11. Performance requirements
Class changes do not recompose the chart canvas unless its size changes.

### 12. Dependencies
D01.

### 13. Edge cases
Foldable posture changes, multi-window, rotation during dialog, height-compact landscape, Settings override to COMPACT on a tablet.

### 14. Failure behaviour
Unknown metrics default to Compact.

### 15. Testing requirements
Robolectric tests at each class boundary (599/600, 839/840, 1199/1200, 1599/1600); Reduce Motion matrix test.

### 16. Visual verification requirements
G01 matrix diffs reviewed (Institutional Terminal at 673 dp foldable expected to change from phone to medium layout).

### 17. Acceptance criteria
1. Zero `screenWidthDp` and zero ad hoc `maxWidth >= N.dp` checks in features.
2. Boundary tests pass.
3. Reduce Motion preference disables Institutional animations (test).
4. CI green.

### 18. Explicit exclusions
No navigation restructuring (N02), no new layouts for specific workspaces (W packages).

### 19. Documentation updates
`06 §4`; delivery record.

### 20. Final evidence report
Per `09 §5`.
