# Evidence Report — D01 Unified Token Model (zero visual change)

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2` (on top of H02 and its CI-recorded baselines); head: the commit that adds this file.
- PR: #17 (draft).
- CI: GitHub runs listed in the PR; local results below.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. `FotTokens` with `colors`, `chart`, `type`, `space`, `radius`, `elevation`, `motion`, `layout` | YES | `core/designsystem/.../theme/FotTokens.kt` (all groups `@Immutable` data classes) |
| 2. `LocalFotTokens` provided by `FotTheme` | YES | `FotTheme` provides `appearance.tokens()`; `FotTheme.tokens` reads it; without a provider the default is `LegacyP2Tokens`. `FotTokensProvider` provides a nested set |
| 3. `LegacyP2Tokens` and `LegacyInstitutionalTokens` reproduce today's values; the Institutional subtree uses the institutional set | YES (static, see divergence 1) | `LegacyP2Tokens`, `LegacyP2HighContrastTokens`, `LegacyInstitutionalTokens`; `InstitutionalTerminalScreen.kt` reads `T = LegacyInstitutionalTokens` under the unified names |
| 4. `FotTheme.colors` and `FotInstitutionalTokens` become deprecated accessors | YES | `FotTheme.colors` returns `LocalFotTokens.current.legacyColors` (built once per instance). Both are `@Deprecated` with replacement hints |
| 5. Consumers migrated mechanically where values are identical; literals untouched | YES | 33 P2 consumer files now read `FotTheme.tokens`. The Institutional Terminal reads the token instance. `ChartPaneView.kt` reads `FotTheme.tokens.legacyColors` (divergence 2) |
| 6. `ObsidianTokens` (unused until D02), tested against `tools/v5/contrast_check.py` | YES | `ObsidianTokens`; `FotTokensTest.obsidianTokensMatchTheContrastCheckTool` parses the script and compares every gated hex value |

## 3. Acceptance criteria
| # | Result | Evidence |
|---|---|---|
| 1 `FotTokens`, `LocalFotTokens`, `LegacyP2Tokens`, `LegacyInstitutionalTokens`, `ObsidianTokens` exist with tests | PASS | `FotTokensTest` (6 tests), §4 |
| 2 G01 verify passes with no baseline updates | PASS | Local `verifyRoborazziDebug`: 811 tests, 0 failures, 2 documented G01 skips, against the H02 baselines committed before D01 (`c83f590`). D01 commits no PNG |
| 3 Deprecated accessors compile with warnings only | PASS | After migration, no production code reads `FotTheme.colors` or `FotInstitutionalTokens`. The only deprecation warnings in the build are pre-existing icon ones. `FotTokensTest` reads the deprecated object with `@file:Suppress("DEPRECATION")` |
| 4 No new literal `.sp`/`.dp`/`Color(0x` | PASS | Manual count over the 35 changed consumer files: 1,200 literal occurrences before and 1,200 after. New literals appear only in `FotTokens.kt`, which is where token values are defined |

## 4. Tests and commands
Field-equality tests (`core/designsystem/.../FotTokensTest`):
- `legacyP2ColorsRoundTripToTheOldPalettesExactly`: `LegacyP2Tokens.legacyColors == FotDarkColors`, `LegacyP2HighContrastTokens.legacyColors == FotHighContrastColors` (data-class equality over all 26 fields); `FotAppearance.tokens()` mapping.
- `legacyP2ColorRolesMapOneToOne`: each `FotColors` field against its unified role (colour and chart groups).
- `legacyP2TypeSpaceRadiusAndLayoutEqualTheOldConstants`: `FotTypography` (the same instance), `FotTextStyles`, `FotSpacing`, `FotRadii` and `FotBreakpoints`.
- `legacyInstitutionalTokensEqualTheOldInstitutionalConstants`: all 23 institutional colours, 21 chart colours, 9 type styles, spacing, layout widths, radii, elevation and motion constants.
- `obsidianTokensMatchTheContrastCheckTool`: 20 hex values parsed from `tools/v5/contrast_check.py`, plus the `06` radii and the caption and chart-axis sizes.
- `everyInstanceIsDistinctAndNamed`.

Local runs (JVM, this container):
- `:core:designsystem:testDebugUnitTest`: `FotTokensTest` 6/6 and `ThemeTokensTest` 6/6 pass.
- Full CI unit-test command with `--continue`: BUILD SUCCESSFUL in 11m 55s; 1,473 tests, 0 failures, 0 errors, 6 skipped (2 documented G01 skips, 4 opt-in benchmarks).
- `:app:verifyRoborazziDebug --tests '*ScreenshotsTest*'`: BUILD SUCCESSFUL; 811 tests, 0 failures, 2 skipped.
- Guard scans phase 2, 2.1, 2.2, 2.3 and 2.4: PASS. `tools/v5/contrast_check.py`: PASS.
- `:app:assembleDebug :app:lintDebug`: BUILD SUCCESSFUL.

## 5. Performance (prompt §11)
Tokens are `@Immutable` data classes held in a `staticCompositionLocalOf`, as `FotColors` was before. `FotTheme.colors` was a read of the colour local; `FotTheme.tokens.colors` is a read of the token local plus a field access. The legacy `FotColors` view is built lazily, once per token instance, not per read. No recomposition measurement (G02 micro-benchmark or Compose compiler metrics) was run for D01: **NOT MEASURED**.

## 6. Divergences and decisions
1. **The Institutional Terminal reads its token instance statically; no subtree provider.** The terminal embeds shared components (`FotButton`, `FotBadge`) that read the ambient tokens. Providing `LegacyInstitutionalTokens` to the subtree would recolour them from P2 teal to institutional gold, breaking "zero visual change". The terminal therefore reads `LegacyInstitutionalTokens` directly, with every use renamed to the unified roles (for example `T.colors.fotGold` → `T.colors.accent`, `T.type.monoTiny` → `T.type.chartAxis`, `T.spacing.xs` → `T.space.space2`). Once D02 makes one value set, the provider can wrap the subtree and high contrast will reach the terminal. That is not the case yet, as before D01.
2. **`ChartPaneView.kt` stays on the `FotColors` view** (`FotTheme.tokens.legacyColors`, not deprecated). Its drawing helpers take a `FotColors` parameter and use `colorForToken`. Migrating that API belongs to the chart package (C01).
3. **P2 `bear` versus `danger`.** These are two different values (`#FF6B7A` and `#FF6374`) that `06 §10` maps to the same role. To keep pixels identical, `bear` maps to `chart.downCandle` and `danger` to `colors.negative`. Directional text (P&L, change %, signal direction, `FotTone.BEAR`) reads the chart pair. D02 collapses the values.
4. **`LocalFotColors` removed.** It had no reader outside `FotTheme`. Keeping it would have meant a second, unprovided source of colour.
5. **Type roles for P2** map onto the Material slots (`title` = `titleLarge`, `caption` = `labelSmall`, and so on). `FotTypeTokens.material` keeps the Material `Typography` instance, so `MaterialTheme.typography` reads are unchanged.
6. **Motion** follows the `06 §8` names (`fastMs`, `mediumMs`, `slowMs`, `highlightMs`) plus three institutional durations that have no `06` slot (`workspaceTransitionMs`, `profileUpdateMs`, `skeletonShimmerMs`).

## 7. Invariants
- No palette, font, component or literal change. Pixel identity was checked against the CI-recorded baselines.
- No research, execution, risk or data code changed.
