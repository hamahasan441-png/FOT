# Evidence Report — D03 Component Library Consolidation

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`. Commit: `feat(D03): ...` (this report). Screenshot baselines for the changed screens are recorded by CI in a separate commit (G01 rule).
- PR: the Wave 2 (cont.) draft PR.
- CI runs: listed in the PR body once they finish.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. Promote and generalise `FotPanelSection`, `FotKeyValueRow`, `FotNotice`, `FotButton` sizes, `FotIconButton`, `FotEmptyState`, `FotDialog`, `FotSheet`, `FotBulletList` | YES | NEW `components/Panels.kt` (`FotText`, `FotHairline`, `FotVerticalDivider`, `FotPanelSection` FLAT/CARD, `FotNotice`, `FotBulletList`, `FotDisclosure`, `LocalFotDensity`); NEW `components/Overlays.kt` (`FotDialog`, `FotSheet`); `Foundations.kt` (`FotButtonSize.COMPACT`, `selected`; `FotKeyValueRow` DENSE layout; DENSE icon glyph); `States.kt` (`FotEmptyState(title?, …, compact)`) |
| 2. Add `FotDataTable`, `FotMetricTile`, `FotProvenanceBadge`, `FotRiskStateChip`, `FotStatusBar`, `FotSplitPane`, `FotCommandPalette`, `FotTabs`, `FotSegmented`, `FotTooltip`, `FotToast`, `FotConfirmDialog`, `FotSkeleton`, `FotDecisionCard`, `FotTimeline`, `FotDisclosure` | YES (see §8.3, §8.4) | NEW `components/Collections.kt` (table, provenance, risk chip, status bar, split pane, tabs, command palette UI + filter, decision card, timeline); `Overlays.kt` (tooltip, toast queue and host, confirm panel and dialog). `FotMetricTile` (`DataDisplay.kt`), `FotSkeleton` (`States.kt`) and `FotSegmentedTabs` (`Selectors.kt`) already existed and are unchanged |
| 3. Replace private helpers in `feature/autonomous` and `feature/workspace` | YES | Institutional terminal: `InsuText`, `Hairline`, `PanelSection`, `KeyValueRow`, `NoticeBox`, `CompactButton`, `IconMini`, `EmptyState`, `DialogShell` removed; its footer is `FotStatusBar`, its "More" sheet `FotSheet`. Quant OS: `QuantSection`, `QuantRow`, `QuantBullets`, `QuantEmpty` removed (6 files rewritten). Workspace: `ToolbarDivider`, `SmallNote` removed |
| 4. Component boards (one screenshot per component × state) | NO | §8.1 |
| 5. Accessibility: 48 dp hit areas, roles, descriptions, focus order | PARTIAL | 48 dp hit areas tested (§3 #3); roles and descriptions set (headings, `Role.Button`/`Tab`, state descriptions, live regions, badge descriptions). Focus order is not tested (§8.5) |

Call sites rewritten (counted when the rewrite ran): Institutional terminal: `FotText` 125, `FotKeyValueRow` 206, `FotPanelSection` 52, `FotNotice` 33, `FotButton(size = COMPACT)` 22, `FotIconButton` 14, `FotHairline` 11, `FotEmptyState(compact)` 8, `FotDialog` 4. Quant OS: `FotKeyValueRow` 242, `FotEmptyState(compact)` 61, `FotPanelSection(CARD)` 57, `FotBulletList` 46. Workspace: `FotText` 15, `FotVerticalDivider` 5.

## 3. Acceptance criteria
| # | Result | Evidence |
|---|---|---|
| 1 All listed components exist with tests and board screenshots | PARTIAL | Components and tests: yes (§4). Board screenshots: not added (§8.1) |
| 2 Private helpers removed; private `@Composable` count before/after | PASS | `grep -rhE -A1 '^@Composable' <module>/src/main \| grep -c 'private fun'`: `feature/autonomous` **51 → 43**, `feature/workspace` **32 → 30** (51 measured at the start of D03; the audit's 48 predates C01/D02-era screens) |
| 3 Every interactive component passes a 48 dp hit-area test | PASS | `D03ComponentLibraryTest.everyInteractiveComponentHasA48dpHitArea` (compact button height and width, icon button, tab, disclosure header, toast dismiss, sortable table header, command item; DENSE density) and `…SplitHandleIs48dp`. The split handle failed this test at 8 dp; it now has a transparent 48 dp drag zone over the narrow strip |
| 4 CI green; baselines updated in reviewed commits | PENDING | Baselines are re-recorded by the CI record run after this commit; §5 |

## 4. Tests
- NEW `core/designsystem/src/test/.../D03ComponentLogicTest.kt` (6, JVM): exact case-sensitive phrase, toast overflow keeps risk toasts, risk toast never times out, stable nulls-last sort, header sort cycle, command ranking.
- NEW `app/src/test/.../D03ComponentLibraryTest.kt` (9, Robolectric): 48 dp hit areas; 10,000-row table composes ≤ 200 rows and sorts (state description "Sorted descending"); empty and error table states; typed phrase gate on `FotConfirmPanel`; `FotConfirmDialog` confirm and cancel; dialog inside a sheet throws `FotOverlayStackingException`; info toast times out and risk toast stays 60 s until dismissed (test clock); provenance description, risk chip, decision card blockers and collapsed raw details, empty timeline, tooltip on long-press; one-column table wraps a long cell at 2.0× font scale.
- The typed-phrase gate is tested on the inline panel because Robolectric never goes idle with an `OutlinedTextField` inside any dialog window (reproduced with a plain Material `AlertDialog` and `Dialog`, no FOT code). The dialog itself is tested without a phrase.
- Existing tests modified: none.
- Full CI unit-test command (this container, `--continue`, final code): BUILD SUCCESSFUL in 12m 52s; JUnit XML totals (excluding `testReleaseUnitTest`, counted before any screenshot verify): **1,568 tests, 0 failures, 0 errors, 7 skipped** (C01 baseline 1,553 + 6 JVM + 9 Robolectric).

## 5. Visual evidence
Expected diffs: the Institutional terminal (P231) screens, which now use the shared components (32 dp compact buttons inside 48 dp hit areas, `FotStatusBar` footer, badge colours from the institutional tokens), and Quant OS screens (`FotPanelSection(CARD)` / `FotKeyValueRow` / compact `FotEmptyState`). No component board screenshots were added (§8.1).

`verifyRoborazziDebug --tests '*ScreenshotsTest*'` in this container against the C01 CI-recorded baselines (before the final lint-only parameter reorder, which changes no pixels): 811 tests, **501 diffs**, 2 documented skips. By class: P231 Institutional 204, P22 phone 116, P22 tablet 56, P21 phone 34, V3 Intelligence 29, V4 26, P21 tablet 21, H02 dataset picker 15: all are screens that used a removed helper (Institutional terminal, Quant OS / V3 / V4 / P22 panels, workspace notes and dividers). Reviewed: `p231_desktop_01_trading_focus` 1280 dp (layout and content unchanged; compact buttons and footer from the shared components) and `v4_command_center_phone` 412 dp at 1.3× (a few pixels of card padding; same text and order).

Lint: 13 modules, 0 errors, 38 warnings, 23 hints (unchanged from baseline). The first lint run showed 5 new `ModifierParameter` / `ModifierFactoryExtensionFunction` warnings; `modifier` is now the first optional parameter of `FotPanelSection`, `FotNotice`, `FotBulletList` and `FotKeyValueRow` (257 positional call-site arguments became named: `color` 140, `testTag` 35, `tone` 33, `valueColor` 26, `trailing` 23) and the table column helper is a `Modifier` extension. Guard scans: §7.

## 6. Performance evidence
- `FotDataTable` is a `LazyColumn`: with 10,000 rows on a 412 × 915 dp window the cell renderer ran for ≤ 200 rows initially and < 600 after two re-sorts (Robolectric counter). JVM/Robolectric only, **non-acceptance**.

## 7. Guard scans
Phase 2–2.4 scans (6/8/7/9/9 checks), `verify_artifacts.py` (all phases), `validate_p1.py`, `contrast_check.py`, `tools/v5` unit tests: PASS. `scan_tokens.py`: PASS; new files have zero violations and the allowlist was ratcheted down (InstitutionalTerminalScreen dp 176 → 157, QuantScreens sp 75 → 74 and dp 16 → 14, ChartTerminalScreen dp 53 → 52, TerminalPanels sp 82 → 81).

## 8. Deviations and open items
1. **No component board screenshots.** The owner asked to leave screenshots for now. Boards (`Boards.kt`) for the new components are open work; G01 will baseline them when added.
2. **Kept as feature-local wrappers:** `QuantActionButton` (busy state and action wiring), workspace `HeaderFact`, `ChipRow`, `DecisionRow`, `ResizeHandle` (domain behaviour, not styling).
3. **`FotSegmented`** is the existing `FotSegmentedTabs`; no second segmented control was added.
4. **`FotTooltip`** is long-press and accessibility long-click only; pointer hover is not implemented.
5. **Focus order and keyboard focus in dialogs** are not tested.
6. **Visual normalisation in shell D:** compact buttons are 32 dp visuals that now reserve 48 dp; badge colours come from the institutional tokens through `LocalFotTokens`; the chart pane inside shell D is rendered with the app tokens and COMFORTABLE density.
7. **`FotSplitPane`** has drag and min widths; keyboard resizing, double-tap reset and persisted width belong to N05.
8. No persisted format changed.

## 9. Honesty statement
- No live execution path added: yes (UI components only).
- No synthetic data labelled live: yes; `FotProvenance.SYNTHETIC` reads "Synthetic demo data, not real market data".
- Results are from commands actually run in this container; screenshot baselines come from CI.
