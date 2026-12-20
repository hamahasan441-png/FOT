# Evidence Report — N02 App Shell: Global Bars, Grouped Navigation, Single Provenance System

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`. Commit: the `feat(N02)` commit that adds this report.
- PR: the Wave 3 (continued) draft PR (#22).
- Owner decision: V5-DEC-02 is DECIDED (a), meaning `05` as written: six groups plus System, and the phone bar Home · Trade · Intelligence · Research · More.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. `FotAppShell`: top bar, grouped primary navigation, status bar | YES | NEW `core/designsystem/.../components/Shell.kt` holds `FotTopBar`, `FotGroupNavRail`, `FotGroupBottomBar`, `FotGlobalStatusBar` and `FotBreadcrumbs`. `FotApp.kt` composes them around its single `NavHost`. |
| 2. `ShellStatus` state holder fed by existing controllers | YES | NEW `core/model/.../shell/FotShell.kt` holds `ShellStatus` and `ShellProvenancePolicy` (pure, unit-tested). NEW `app/.../shell/ShellStatusSource.kt` builds it from `TerminalController` and `AutonomousController` and only reads them. |
| 3. Quant OS and Institutional headers reduced; honesty strips replaced by the global badge and status bar plus local exceptions | YES, inside the shell | `QuantOsScreen(shellHosted = true)` and `InstitutionalTerminalScreen(shellHosted = true)`; details in §2.1. |
| 4. Breadcrumbs in Research and Strategy | YES | `FotNavGroups.breadcrumbs(route)` produces group › destination › detail, for example "Strategy › Strategy Comparison › STRAT-7". `FotBreadcrumbs` renders them above the content on drill-down routes only. |
| 5. Guard scans check components on every route; removing the badge fails | YES | NEW `tools/v5/scan_shell.py` with proof tests `tools/v5/test_scan_shell.py`, added to the CI "V5 static checks" step (§7). |

**Top bar.**
- Every width: instrument, the one `FotProvenanceBadge`, the `FotRiskStateChip` (tap opens Risk Management) and search (opens the N04 palette).
- Medium and wider add notifications and settings. On Compact those are in More, and the notification count moves onto the More slot.
- Items wrap onto a second line at large font scales instead of being clipped.

**Status bar.** Shows the data line ("DATA Synthetic demo feed · Demo feed · GOOD · NO LIVE TRADING") and the Risk Engine state (tap opens Risk Management). Medium and wider also show the paper session ("PAPER idle (simulated)") and research jobs.

**Primary navigation (`FotNavGroups`).**
- **Compact:** bottom bar Home · Trade · Intelligence · Research · More, on every route.
- **Medium+:** rail with Home, Trade, Intelligence, Research, Strategy, Portfolio & Risk, More, then search.
- **Group landing routes:** dashboard, terminal, intelligence, research, strategy-builder and virtual.
- **Selection:** follows the route's catalog group. On Compact, Strategy, Portfolio & Risk and System highlight More.

### 2.1 Local headers inside the shell
- **Institutional Terminal.** Drops its "SYNTHETIC DEMO · NOT LIVE" and "DATA …" badges and its own bottom status bar; the shell shows both. Local exceptions stay, for example "FOOTPRINT: OHLCV APPROX".
  - On Compact, its six-item workspace bottom bar is not shown, so the phone has one bottom bar. Workspaces are switched from a "Trading Focus ▾" selector in its header, which opens the existing More sheet (V-09).
  - The brand text, market badge and templates button leave the compact header to make room; templates remain in that sheet.
- **Quant OS.** Drops its synthetic badge row. Its notice strip keeps only what the shell does not show: "External AI provider NOT CONFIGURED. No brokerage or real-money execution."
- **Standalone.** Outside the shell (`shellHosted = false`, the default) both screens are unchanged, so the phase 2.2–2.4 UI tests and string scans still check the earlier presentation.

## 3. Acceptance criteria
| # | Criterion | Result | Evidence |
|---|---|---|---|
| 1 | One primary navigation on all routes; bottom bar has 5 items | PASS | `N02AppShellPhoneTest.bottomBarHasExactlyTheFiveGroupSlots` checks exactly `bottom_nav_home/trade/intelligence/research/more`. `everyCatalogRouteShowsOneProvenanceBadgeOneStatusBarAndOneBottomBar` visits every route in `FotDestinations.knownRoutes` (destinations, legacy aliases and the More hub, with sample parameters) and asserts exactly one `fot_bottom_bar` and no Institutional workspace bar. `N02AppShellExpandedTest` asserts the rail order and no bottom bar. |
| 2 | Provenance badge present on 100% of catalog routes (test) | PASS | The same route sweep at Compact and Expanded asserts exactly one `fot_shell_provenance` and one `fot_global_status` per route. At Compact it also asserts exactly one `fot_provenance_synthetic` and zero `fot_provenance_live` per route. |
| 3 | Chrome height budget met (measured values reported) | PASS | Measured in Robolectric as root height minus the content box, on the terminal route: **Compact 360×800: 120 of 800 dp = 15.0%** (top bar 48, status bar 16, bottom bar 56; budget ≤ 15%). **Expanded 1280×800: 72 of 800 dp = 9.0%** (budget ≤ 10%). Landscape phone 800×360: 20.0% (no budget; content keeps ≥ 70%). These are layout measurements, not baselines (§5). |
| 4 | Guard scans updated and passing; a deliberate badge removal fails the scan (proof run) | PASS | `python3 tools/v5/scan_shell.py`: PASS. Each proof test in `test_scan_shell.py` mutates a copy of the real sources, and each mutation fails the scan: badge removed, commented out or made conditional; `ShellTopBar` dropped or conditional; `ShellStatusBar` conditional; a second `NavHost`; provenance not from the policy; policy letting SYNTHETIC through; a screen hard-coding `FotProvenance.LIVE` or rendering a second badge. The first proof run found a gap, a brace-less `if (…) ShellStatusBar(` that passed, and the scan was fixed before commit. |
| 5 | CI green | See PR | The CI runs on this commit are listed in the PR body. |

**Required behaviour (prompt §7).** Exactly one provenance badge and one status bar on every route, and the phone never shows two bottom bars: acceptance 1–2.

**Security (prompt §10).** `FotShellTest.syntheticOrFixtureSourceNeverRendersLiveOrDelayed` checks every feed mode and both verification flags: SYNTHETIC, FIXTURE, HISTORICAL and UNKNOWN never produce LIVE or DELAYED. `liveNeedsALiveStreamingVerifiedSourceOtherwiseUnknown` covers the LIVE path. `ShellStatusSource` sets `liveVerified` only when the feed's quality report allows a live label, the feed is CONNECTED and the data is not synthetic.

**Failure behaviour (prompt §14).** `ShellStatusSource` wraps the computation in `runCatching` and falls back to `ShellStatus.UNKNOWN`, which shows the UNKNOWN badge and "RISK UNKNOWN", never an empty slot: `failingSourcesShowUnknownNeverOmittedAndCountsOverflow`.

**Edge cases (prompt §13).**
- **No instrument:** "No instrument".
- **Risk UNKNOWN on start:** there is no Risk Engine verdict until the simulated session decides, so the chip reads RISK UNKNOWN (`riskIsUnknownOnStartAndTappingItOpensRiskManagement`).
- **Degraded data mid-session:** the data line turns DEGRADED in the danger tone when the active feed's quality report has issues, missing bars or gaps.
- **Landscape phone:** `N02AppShellLandscapePhoneTest` checks that the badge, risk chip, search and status bar are displayed.
- **2.0× font:** `N02AppShellLargeFontTest` checks that the top bar wraps rather than clips and search stays on screen.
- **Notification count overflow:** "99+" (`ShellStatusText.count`). The count is 0 until W08 provides an event stream.

## 4. Tests
- NEW `core/model/.../shell/FotShellTest.kt` (7 tests): groups, landing routes, compact selection, breadcrumbs, provenance invariant, LIVE path, UNKNOWN fallback and count overflow.
- NEW `app/.../N02AppShellTest.kt` (11 Robolectric tests in four classes):
  - Compact: five slots, the route sweep, risk, chrome, the hosted Institutional terminal and breadcrumbs;
  - Expanded: rail, top-bar icons, chrome and the route sweep;
  - landscape phone;
  - 2.0× font.
- NEW `tools/v5/test_scan_shell.py` (12 proof tests).
- **Existing tests changed, with reasons:** `NavigationAndShellTest` (phone, 3 tests), `TabletShellTest` (1 test) and `P22UiTest` (1 test, below). V5-DEC-02 renamed the bottom-bar slots from Dashboard · Workspace · Signals · Virtual · More to Home · Trade · Intelligence · Research · More:
  - The tests now click `bottom_nav_trade` where they clicked `bottom_nav_workspace`, with the same terminal route and assertions.
  - Signal Center and Virtual Trading are opened through the More hub, which is still asserted to list all 25 legacy screens.
  - The rail test uses the new `rail_nav_*` tags.
  - The old tablet check for the absence of `bottom_nav_dashboard` would now pass vacuously, so it checks for `fot_bottom_bar` instead.
  - Each change has a comment in the test. No assertion was removed without a replacement.
- **`P22UiTest.chartTerminalOpensQuantOsAndBackReturnsToSharedChart` changed, with reason.** It opens Quant OS inside the app, where the synthetic badge row is replaced by the shell badge. It now asserts the shell badge exists, is SYNTHETIC and is not LIVE, and that the Quant OS strip remains. NEW `standaloneQuantOsKeepsItsSyntheticBadgeAndFullHonestyStrip` keeps the old badge assertion for the standalone screen.
- **Full CI unit-test command** (this container, `--continue`), JUnit XML totals excluding `testReleaseUnitTest`: **1,663 tests, 1 failure, 10 skipped**. The failure was the P22 assertion above. After the change, `P22UiTest` was rerun at 10 / 0 / 0, so the corrected total is 1,664 / 0 / 10. N04 ended at 1,645 / 0 / 10, so this is +19 tests.
- **Lint:** `lintDebug` on `core:designsystem`, `feature:autonomous` and `app` gave 0 errors. The lint summary is unchanged at 0 errors, 38 warnings, 23 hints.

## 5. Visual evidence
At the owner's instruction (no screenshot work), the per-route baselines at Compact, Expanded and Large, and the before/after copies of the V-05 and V-10 screens, were not produced. Chrome is measured from the layout instead (§3 #3). Every existing G01 baseline that shows the app shell changes: it gains the top bar and status bar and the new bars. These are re-recorded by the CI `record_baselines` run and committed separately.

## 6. Performance evidence
- **Status updates do not recompose the chart (prompt §11).** This is by construction: `FotApp` never reads `ShellStatusSource.status`. Only the private `ShellTopBar`, `ShellStatusBar` and `ShellBottomBar` composables read it, so a change to the status invalidates only those bars. `status` is a `derivedStateOf`, so it changes only when the computed value changes.
- No recomposition counter test was added. This is noted in §8.

## 7. Guard scans
All PASS:
- phase 2–2.4 scans;
- `verify_artifacts.py` (all phases);
- `fot-p1/tools/validate_p1.py`;
- `contrast_check.py`;
- `scan_tokens.py`: dp count unchanged at 651, and the new shell code uses tokens only; four layout tokens were added: `shellTopBarHeight`, `shellStatusBarCompactHeight`, `shellStatusBarHeight` and `shellBottomBarHeight`;
- the `tools/v5` unit tests, including the shell proof tests;
- NEW `scan_shell.py`.

**Guard scan change log.**
- **Added:** `tools/v5/scan_shell.py`. It checks the honesty *components* on every route: the badge and risk chip are unconditional in `FotTopBar`; one `NavHost` sits between the unconditional `ShellTopBar` and `ShellStatusBar`; provenance comes from `ShellProvenancePolicy`; the policy keeps SYNTHETIC and FIXTURE; no screen hard-codes LIVE or DELAYED or renders a second badge. It runs in the CI "V5 static checks" step.
- **Unchanged:** the phase 2.2–2.4 string checks. They still pass because the standalone screens keep their strings, so no rule was removed or relaxed.

## 8. Deviations and open items
1. **More stays on the rail.** `05 §1` lists six groups on the rail. More was kept as a seventh item because groups land on one route each, and the More hub is how every legacy destination stays reachable until N03 and the W packages add per-group workspace switchers.
2. **Product-boundary statement.** It is not yet in Settings › About (`06 §6.4`). The status bar's "NO LIVE TRADING" shows it on every route.
3. **Two layouts for two screens.** Quant OS and Institutional keep their standalone layout behind `shellHosted = false`. This lets the older UI tests and string scans run unchanged. The app always passes `true`. N03 merges these shells and can then remove the flag.
4. **Duplicate instrument display.** The Institutional header keeps its own instrument and timeframe pickers as workspace-local controls, so the instrument also appears in the global top bar. N03 unifies the terminal state.
5. **No recomposition counter test** for prompt §11 (§6).
6. **No baselines or before/after images** (§5).
7. **No notification source yet.** Notifications are always 0 until W08, and research jobs read "idle" because there is no queue yet. Both are honest absences, not fabricated counts.

## 9. Honesty statement
- No live execution, broker or network path added: yes.
- SYNTHETIC data can never render LIVE: enforced by `ShellProvenancePolicy`, its unit tests, the per-route Robolectric sweep and the static scan.
- Missing status is UNKNOWN, never omitted or guessed.
- Results above are from commands actually run in this container.
