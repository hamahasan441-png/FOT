# Evidence Report — D05 Adaptive Layout Foundation

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2` (on top of D04 `14300a2` and its CI baselines `a438fb4`); head: the commit that adds this file, followed by a separate commit with the CI-recorded baselines.
- PR: #17 (draft).
- CI: the record run and PR runs are listed in the PR body; local results below.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. `FotWindowClass` (width Compact/Medium/Expanded/Large/ExtraLarge; height Compact/Medium/Expanded) from window metrics, provided via `LocalFotWindowClass` at the activity root | YES | `core/designsystem/.../theme/FotWindowClass.kt`. Measured from `LocalWindowInfo.containerSize` (the window, re-read on every resize). `FotWindowClassProvider` wraps the `FotApp` root; the D13-13 workspace-layout preference (COMPACT / EXPANDED / AUTO) overrides the width class only |
| 2. Every ad hoc width check and `screenWidthDp` replaced | YES | 12 checks. Window class: Institutional Terminal (`wide` = Medium and up), Dataset Picker (bottom sheet on Compact), `FotApp` rail/bottom bar. Pane width inside `BoxWithConstraints`, classified with `FotWidthClass.forWidth` (same breakpoints, see §8.1): Virtual, Signals, Dashboard (≥ Expanded), Chart terminal and Workspace (Compact), Workspace expanded (≥ Large), Chart screen (≥ Medium; chart height ≥ Expanded), Market Watch (≥ Medium) |
| 3. `LocalReducedMotion` = app preference OR system animator scale 0; motion tokens read it | YES | `LocalReducedMotion`, `fotReducedMotion()`, `FotMotionTokens.durationMs()`, `reducedMotion(pref, scale)`. `FotApp` provides `prefs.reduceMotion` combined with the system scale. The Institutional Terminal reads it instead of its private `ANIMATOR_DURATION_SCALE` check; its two hard-coded fades (`tween(80)`, `tween(70)`) now go through the motion tokens too (found by the new test) |
| 4. Canonical scaffolds: list–detail, supporting pane, three-pane | YES | `core/designsystem/.../layout/FotAdaptiveScaffolds.kt`: `FotListDetailScaffold`, `FotSupportingPaneScaffold`, `FotThreePaneScaffold`, with the pure `FotAdaptiveLayout` decisions (pane arrangement per class; supporting pane 280 dp on Medium, 320 dp default, clamped to 248–420 dp). Not yet used by a screen (W packages) |

## 3. Acceptance criteria
| # | Result | Evidence |
|---|---|---|
| 1 Zero `screenWidthDp` and zero ad hoc `maxWidth >= N.dp` checks in features | PASS | `grep -rnE "maxWidth *(<\|>\|>=\|<=) *[0-9]+\.dp\|screenWidthDp\|ANIMATOR_DURATION_SCALE" feature --include=*.kt` → no matches |
| 2 Boundary tests pass | PASS | `D05AdaptiveLayoutTest` (Robolectric, window qualifiers): 599 Compact, 600 Medium, 839 Medium, 840 Expanded, 1199 Expanded, 1200 Large, 1599 Large, 1600 Extra-large, phone landscape 915×412 height-Compact. `FotWindowClassTest` (JVM): the same boundaries plus 479/480 and 899/900 heights |
| 3 Reduce Motion preference disables Institutional animations (test) | PASS | `D05AdaptiveLayoutTest.reduceMotionRemovesTheInstitutionalPanelAnimation`: with `LocalReducedMotion = true` the phone analytics panel leaves the tree 2 frames after collapse; `withoutReduceMotionTheInstitutionalPanelAnimates`: 12 frames (the 160 ms exit). Preference/system matrix in `FotWindowClassTest.reduceMotionIsPreferenceOrSystemScaleZero` |
| 4 CI green | See PR | Local runs below are green; GitHub run results are copied into the PR body after they finish |

## 4. Tests
- New:
  - `core/designsystem/.../FotWindowClassTest` (6): width boundaries, height boundaries, unknown metrics (0, negative, NaN, ∞) → Compact, Settings override changes only the width class, Reduce Motion matrix, scaffold arrangements and supporting-pane clamp.
  - `app/.../D05AdaptiveLayoutTest` (15): eight width boundaries and phone landscape measured from the Robolectric window; COMPACT override on a 1280 dp tablet collapses `FotListDetailScaffold` to one pane; three panes at 1280 dp; two panes (no inspector) at 673 dp; the provider passes the Reduce Motion preference; Institutional panel exit with and without Reduce Motion.
- Existing tests modified: none.
- Commands (JVM, this container):
  - Full CI unit-test command with `--continue`: BUILD SUCCESSFUL in 14m 57s; 1,502 tests, 0 failures, 0 errors, 6 skipped (2 documented G01 skips, 4 opt-in benchmarks).
  - `:app:assembleDebug :app:lintDebug`: BUILD SUCCESSFUL.
  - `:app:verifyRoborazziDebug --tests '*ScreenshotsTest*'` against the D04 CI baselines (`a438fb4`): 811 tests, 24 expected failures, 2 skips. All 24 are the Institutional Terminal at 673×841 dp (12 shots × font scale 1.0 and 1.3). Baselines re-recorded on the CI runner (G01 rule), committed separately.

## 5. Visual evidence
- Baselines updated: the 24 Institutional shots at `w673dp-h841dp` (fs 1.0 and 1.3): `shot_desktop_*` (10 workspaces), `shot_phone_focus`, `shot_phone_more_sheet`.
- Diff review (`p231_desktop_03_order_flow[w673dp-h841dp@fs1.0]` compare image): the foldable moves from the phone layout (chart over a collapsible bottom panel, bottom workspace bar) to the side-panel layout (workspace tab row, chart beside the analytics panel, status bar). This is the change prompt §16 predicts. Observed caveats, left to later packages: the chart pane is about 300 dp wide at this size, so adjacent axis dates overlap (label-collision layout is C01), and the workspace tab row clips at the trailing edge (it scrolls).
- No other screen changed: every pane-width replacement kept its result at all 17 matrix sizes.

## 6. Performance evidence
- The window class is a small `@Immutable` data class in a `compositionLocalOf`; it changes only when the window size crosses a class or the override changes. The chart canvas does not read it (prompt §11). No recomposition measurement was run: **NOT MEASURED**.
- The system animator scale is read once per composition context (not per frame).

## 7. Guard scans
- `tools/phase2/scan_phase2.py` PASS (6), `phase21` PASS (8), `phase22` PASS (7), `phase23` PASS (9), `phase24` PASS (9).
- `tools/v5/contrast_check.py` PASS.

## 8. Deviations and open items
1. **Pane-width checks classify the pane, not the window.** Seven components decide inside a `BoxWithConstraints` (for example the chart terminal inside the app's rail layout). Replacing those with the window class would change their behaviour whenever a rail or split narrows the pane. They now call `FotWidthClass.forWidth(maxWidth)`: no numeric breakpoint remains in features, and the breakpoints are the `06 §4` ones. Each old threshold was mapped to the class that keeps its result at every matrix size: 640 → Compact/Medium, 720 → Medium, 840 → Expanded, 1024 → Large.
2. **Institutional Terminal from Medium.** `wide` was `screenWidthDp >= 840`; it is now window class Medium or larger, as prompt §16 expects. With the Settings override set to COMPACT, a tablet gets the phone layout (tested).
3. **System animator scale changes at runtime** are picked up when the composition context is recreated (for example on configuration change), not live. The app preference is live.
4. **Not done here**: height-Compact top-bar collapse (`06 §4`, phone landscape), the per-class terminal layouts and any screen using the scaffolds. These are N02/W packages (prompt §18 exclusions).
5. **Foldable posture** (hinge, tabletop) is not read; window size alone drives the class. Device behaviour for freeform resize, split screen and foldables is **NOT TESTED** (no device). Robolectric covers the window sizes only.

## 9. Honesty statement
- No live execution path added: yes. Layout and motion only.
- No synthetic data labelled live: yes. Badges unchanged.
- Risk and research code unchanged: yes.
- Results above are from commands actually run; device behaviour is NOT TESTED.
