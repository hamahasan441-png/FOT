# Evidence Report — N01 Destination Registry and Typed Routes

## 1. Identity
- Branch: `ccr-7cd3c1ba-rzbei2`. Commit: the `feat(N01)` commit that adds this report.
- PR: #19 (draft, Wave 2).
- CI runs: listed in the PR body once they finish.

## 2. Scope delivered
| Scope item (prompt §6) | Done? | Where |
|---|---|---|
| 1. `FotDestination(id, group, title, route, deepLinkPattern, legacyIds, legacyRoutes, status)` with the seven groups and three statuses | YES | `core/model/src/main/kotlin/com/fot/core/model/FotDestination.kt`. Added fields: `number` (row in `05 §2`), `legacySurfaces` (`quant-os#<tag>`, `institutional-terminal#<tag>`), `note` |
| 2. Entries for all 30 workspaces, status set honestly | YES | `FotDestinations.all`. Only #13 Historical Intelligence Center is PLANNED. Twelve destinations have no route of their own (Footprint, Order Flow, Volume Profile, HVN, Big Trade, Liquidity, Specialist Agents, Historical Intelligence, Walk-Forward, Monte Carlo, Optimizer, Comparison); each `note` says where the capability lives today |
| 3. Every current route and all 25 `FotScreen` ids resolve | YES | `FotDestinations.resolveRoute` / `forLegacyId`. 31 NavHost routes: 30 resolve to a destination, `more` resolves as a `Hub` |
| 4. `FotScreen`, `FotTopDestination`, `QuantDestination` become views derived from the catalog (deprecated) | YES (as views) | Each enum is `@Deprecated` and gains a `destination` view property that resolves through the catalog; `InstitutionalWorkspace` gains the same view without deprecation (§8.1) |
| 5. Route-resolution tests; 25-screen test | YES | V5-DEC-03 is UNDECIDED, so `NavigationAndShellTest`'s 25-screen assertion is unchanged and "all 25 legacy ids resolve" is added in `N01DestinationRegistryTest` and `FotDestinationsTest` |

Deep links: `fot://<route>` (query and fragment ignored). Parameters must match `^[A-Za-z0-9][A-Za-z0-9._:-]{0,63}$`. An unknown route, an invalid parameter or another scheme returns `Fallback(HOME, requested, notice)` ("… opened Home."). Lookup is one hash lookup for exact routes plus one for parameterised routes (keyed by the prefix before `{`). Duplicate routes or template prefixes fail at class initialisation.

## 3. Acceptance criteria
| # | Result | Evidence |
|---|---|---|
| 1 30 target entries with groups and statuses matching `05 §2` | PASS | `catalog_has_the_30_target_workspaces_in_05_order_with_groups` checks the order and group membership; statuses follow the "Backing today" column, with the rule in §8.2 |
| 2 All 31 current routes and 25 legacy ids resolve | PASS | `N01DestinationRegistryTest.every_nav_host_route_resolves…` reads `FotApp.kt`, finds 31 `composable(...)` routes, resolves each, and checks that the catalog's known routes are exactly that set. `all_25_legacy_screen_ids_resolve`, `FotDestinationsTest.all_25_legacy_screen_ids_and_routes_resolve` |
| 3 Zero screenshot diffs; CI green | PASS locally (CI in the PR) | §5 |

## 4. Tests
- New: `core/model/.../FotDestinationsTest.kt` (9; first tests in `core:model`, already in the CI command), `app/.../N01DestinationRegistryTest.kt` (3).
- Covered: uniqueness of ids, routes, legacy ids and surfaces; kebab-case ids; non-navigable destinations have no deep link and carry a note; parameterised routes and templates; unknown, empty, path-traversal, markup and over-long parameters fall back to Home; `fot://` deep links with query strings; other schemes rejected; lookups by id and surface; resolution is stateless (restored back stacks resolve the same).
- Existing tests modified: none. `NavigationAndShellTest` (5) passes unchanged.
- Full CI unit-test command (this container): BUILD SUCCESSFUL in 14m 14s with `--continue`, so 0 failures. I did not total the app module's tests before the screenshot verify overwrote its results; the other modules total 616 tests (`core:model` 9 new).

## 5. Visual evidence
No UI change. `:app:verifyRoborazziDebug --tests '*ScreenshotsTest*'`: 811 tests, **0 diffs**, 2 documented skips. Lint: 13 modules, 0 errors, 38 warnings, 23 hints (unchanged).

## 6. Performance evidence
Lookup is O(1) by construction (hash maps built once at class initialisation). Not benchmarked: 30 entries.

## 7. Guard scans
Phase 2–2.4 scans (`scan_phase24` still finds the 10 `QuantDestination` entries after the view property was added), `verify_artifacts.py`, `validate_p1.py`, `contrast_check.py`, `scan_tokens.py`: PASS.

## 8. Deviations and open items
1. **`InstitutionalWorkspace` is not deprecated.** It is an engine type in `core:p23` used by the Institutional controller and templates; the prompt's scope item 4 names only the three UI enums. It gets the `destination` view.
2. **Status rule.** `05 §2` lists mixed backing ("Real / fixture") for merged workspaces. The catalog records the backing of the destination's own route when it has one (the P2 fixture screens for AI Command Center, Backtesting Laboratory, Paper Trading, Research Center), and of the host section when it has none. So `backtesting-lab` is FIXTURE today even though the Quant OS Backtest Lab section (`quant-os#backtest_lab`, which resolves to it) runs the real engine. W02 rebinds the route.
3. **Choices for routes outside the 30** (`05 §2.1`): Market Watch → Advanced Chart Workspace (terminal watchlist); Signals → AI Command Center; Strategy Intelligence/Detail → Strategy Comparison; Chart Templates and Template Studio → Strategy Builder (Templates join the Strategy group); Broker Connections → Integration Management; `quant-os` → Advanced Chart Workspace (its default section is Live Chart); `institutional-terminal` → Trading Focus (its default workspace). These are PROVISIONAL with V5-DEC-02.
4. Deprecation adds Kotlin compiler warnings where the three enums are used; there are no `-Werror` settings, and lint does not count them.
5. The fallback notice is produced by the catalog; no UI shows it yet, because the NavHost only receives known routes. N02 wires it to the shell's notice area.

## 9. Honesty statement
- No live execution path added: yes (navigation metadata only).
- No synthetic data labelled live: yes; `LIVE_ENGINE` is documented as "real engine, data may be synthetic".
- Results are from commands actually run in this container.
