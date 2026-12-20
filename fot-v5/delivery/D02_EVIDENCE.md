# Evidence Report — D02 Identity and Typography Migration

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`. Three commits, one per shell, each followed by its CI-recorded baseline commit (G01 rule):
  1. `feat(D02): FOT Obsidian app-wide and the Institutional Terminal on it`
  2. `feat(D02): terminal type roles and the 10sp canvas minimum`
  3. `feat(D02): Quant OS and P2 type roles` (this report)
- PR: the Wave 2 (cont.) draft PR. Owner decisions: V5-DEC-01 (palette, `06 §1`) and V5-DEC-04 (11 sp / 10 sp) are DECIDED (2026-12-18); nothing here is provisional.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. `ObsidianTokens` app-wide; per-shell legacy instances removed | YES | `FotAppearance.tokens()` → `ObsidianTokens` / NEW `ObsidianHighContrastTokens`; `LocalFotTokens` defaults to Obsidian. The Institutional Terminal no longer provides `LegacyInstitutionalTokens`: `T` is a composable getter over `LocalFotTokens`. `LegacyP2Tokens` and `LegacyInstitutionalTokens` remain only as the D01 equality fixtures |
| 2. Every literal font size in `feature/autonomous` and `feature/workspace` → a type role; canvas labels ≥ `chartAxis` | YES | 435 `fontSize = N.sp` arguments rewritten (workspace 169, autonomous 266: ≤ 11 sp → `caption` / mono `numericDense`; 12 → `label`; 13–14 → `body`), 2 `BasicTextField` styles and 2 `letterSpacing` literals by hand. Canvas: 21 label sizes of 6.5–9 sp now use `CHART_TEXT_SP = 10` sp; the chart text scale only enlarges (`coerceIn(1f, 1.6f)`, was 0.8–1.6) |
| 3. Institutional typography uses Inter / JetBrains Mono | YES | The terminal reads Obsidian roles (Inter, JetBrains Mono). Its 84 uses of the 10 sp `chartAxis` role for UI text became `numericDense` (11 sp). `InstitutionalTypography` (deprecated) also uses the bundled fonts |
| 4. Chart series and overlay colours from one `tokens.chart` palette | YES | C01 already routed the canvas through `tokens.chart`; `ObsidianTokens.chart` now reads `FotChartPalette` for its fixed roles, so there is one source |
| 5. High-contrast Obsidian applied app-wide, Institutional included | YES | `ObsidianHighContrastTokens` (`06 §1.4`: text `#FFFFFF` / `#D3DEEB` / `#B4C3D4`, borders two steps stronger `#4E5A66` / `#7F8C99` / `#A3AEB9`, grid `#24364C`, crosshair `#EAF2FB`); the terminal follows it because it reads the composition |
| 6. Three commits, one per shell, each with its baseline update | YES | §1; baselines from the CI record run after each commit |

## 3. Acceptance criteria
| # | Result | Evidence |
|---|---|---|
| 1 G03 allowlist literal `.sp` in `feature/autonomous` and `feature/workspace` reaches 0 | PASS | `tools/v5/scan_tokens.py --update`: `sp = 0` (was 437 at D02 start; 435 after D03) |
| 2 No `FontFamily.SansSerif\|Monospace` in design system or features | PASS | `D02ThemeTest.noGenericFontFamiliesInTheDesignSystemOrFeatures` (source guard); `scan_tokens` `systemFont = 0` |
| 3 `contrast_check.py` PASS; tokens equal the script's values | PASS | `contrast_check.py` RESULT: PASS; `FotTokensTest.obsidianTokensMatchTheContrastCheckTool` |
| 4 Baselines updated in three reviewed commits; CI green | See PR | Baseline commits follow each feature commit; CI status is in the PR body |
| 5 Guard scans phase 2–2.4 PASS | PASS | §7 |

## 4. Tests
- NEW `core/designsystem/.../D02ThemeTest.kt` (5): appearance → Obsidian instances; no Obsidian type role (or Material slot) under 11 sp except `chartAxis` = 10 sp; bundled fonts only, numerics in JetBrains Mono; high-contrast keeps the semantic roles, text ≥ 7:1 on every surface and above the default; generic-font source guard.
- NEW `C01ChartInstrumentTest.canvasTextIsNeverBelow10sp`: applies a template with chart text scale 0.8 and checks the smallest canvas text drawn (`ChartRenderProbe.smallestTextPx`) is ≥ 10 sp.
- Existing tests modified:
  - `FotTokensTest`: the D01 assertion "`FotAppearance` maps to the legacy P2 instances" was replaced by the D02 mapping (asserted in `D02ThemeTest`); the distinct-instances test includes the new high-contrast instance.
  - `P23UiTest.gatewayConfigurationFromUiRejectsInsecureRemoteUrlAndKeepsTokenOutOfPersistence`: with 11 sp text the "Save gateway" button lies just below the 412 × 915 dp viewport. While the URL field has focus, Robolectric's semantic scroll (`performScrollTo`, `performScrollToNode`) does not move the column (measured: scroll value unchanged), while a touch swipe does. The second save now invokes the button's click action (`assertIsEnabled()` then `OnClick`); every assertion is unchanged.
- Full CI unit-test command (this container, `--continue`), JUnit XML totals excluding `testReleaseUnitTest`:
  - commit 1: **1,573 tests, 0 failures**, 7 skipped
  - commit 2: **1,574 tests, 0 failures**, 7 skipped
  - commit 3 (after the `P23UiTest` change): **1,574 tests, 0 failures**, 7 skipped (BUILD SUCCESSFUL in 12m 35s). The first commit-3 run had 1 failure (that `P23UiTest` case), fixed as described above.

## 5. Visual evidence
Before/after pairs are the CI baseline commits: each baseline commit's parent holds the "before" PNGs and the commit the "after" PNGs for every screen, including the 10 Institutional workspaces, Quant OS Backtest Lab and V4 Command Center at phone and 1280 dp. They were not copied to `fot-v5/visual/` (§8.1). Reviewed locally before commit 1: `p231_desktop_01_trading_focus` 1280 dp (Inter / JetBrains Mono, 11 sp minimum, panels wrap instead of truncating) and `p21_focus_phone` 412 dp (accent teal → Obsidian gold; chart layout unchanged).

## 6. Performance evidence
G02 terminal-journey frame times before/after: **NOT TESTED** (needs a device; the emulator jobs in CI are report-only). No renderer structure changed: canvas text sizes and the Paint cache key are the only render-path edits.

## 7. Guard scans
Phase 2–2.4 scans (6/8/7/9/9 checks), `verify_artifacts.py` (all phases), `validate_p1.py`, `contrast_check.py`, `scan_tokens.py` (allowlist ratcheted: `sp` 435 → 266 → 0, `systemFont` 3 → 0), `tools/v5` unit tests: PASS after each commit. Lint: 0 errors, 38 warnings, 23 hints after each commit (unchanged).

## 8. Deviations and open items
1. **Before/after images are not copied into `fot-v5/visual/`.** The owner asked to leave screenshots aside; the pairs exist in the baseline commits' history and in each CI record run's `compare` images.
2. **2.0× font scale on a 360 dp phone** is not covered by a baseline (G01 records 1.0× and 1.3×). Larger text was handled by the existing wrapping (`FotKeyValueRow`, `FotText`); no layout was shrunk below the minimum.
3. **Footprint ladder:** detailed cells grew from 9 dp to 12 dp so 10 sp volume text fits; cells at adjacent price levels closer than 12 dp overlap (they could already overlap at 9 dp). The approximation label stays `approx` at 10 sp.
4. **Chart text scale:** templates may still store 0.8–1.0 (persisted format unchanged, validation unchanged); the renderer treats values below 1.0 as 1.0.
5. **RTL:** not in scope.
6. **High-contrast border and canvas values** (`#4E5A66`, `#7F8C99`, `#A3AEB9`, canvas `#020306`) are this package's reading of "borders +2 steps" in `06 §1.4`; they are not in `contrast_check.py`.

## 9. Honesty statement
- No live execution path added: yes (visual only).
- Honesty strings unchanged in meaning; the guard scans pass.
- Results are from commands actually run in this container; device frame times are NOT TESTED.
