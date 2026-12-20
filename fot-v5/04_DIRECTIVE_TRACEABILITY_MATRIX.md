# 04 — Directive Traceability Matrix

Every requirement of the Extended Master Directive is mapped to its status at baseline (`b61b08d`), the evidence, and the roadmap package (`08`) that closes it. Status vocabulary is defined in `00 §2`: PRESENT, PARTIAL, FIXTURE-ONLY, DUPLICATED, MISSING, BLOCKED, NOT VERIFIED.

Rows marked "Invariant" are already true and must stay true. Packages carry them through the Global Preamble (`09 §3`).

## §1 Historical data intelligence

| Requirement | Status | Evidence | Package(s) |
|---|---|---|---|
| Use historical data as the foundation of learning | BLOCKED | No real dataset can enter the research engines; Dukascopy network path licence-gated; `02 §2` | H01, H02 |
| Analyze extensive historical datasets | BLOCKED | `02 §2` row 1 | H01, H02, C03 (LOD) |
| Multi-timeframe price action | PARTIAL | Works on supplied candles only | H02, C03 (HTF overlay) |
| Historical footprint, bid/ask volume, delta, CVD | PARTIAL / BLOCKED | Engines exist; no trade-level data; `02 §2` | H01, H03, C02 |
| HVN/LVN/profile behaviour across history | PARTIAL | Per-run computation only | H03, R04, W01 (pattern studies) |
| Liquidity interactions, large trades, recurring structures | PARTIAL | `LiquidityMarketStructure`, `BigTradeEngine`, SMC; no recurrence statistics | H03, R04 |
| Regime transitions | PARTIAL / DUPLICATED | Two classifiers (`02 §5`) | R05 |
| Absorption, exhaustion, failed breakouts | PARTIAL | Hypothesis-only absorption; `FailureType.FALSE_BREAKOUT` | R04 (frequency and outcome studies) |
| Compare historical with current conditions | MISSING | No applicability interface (`02 §7`) | R06 |
| Statistically meaningful relationships | PARTIAL | Pre-registered tests; no false-discovery control | R02 (trial registry, DSR), R03 (T2) |
| Patterns that fail in other regimes | PARTIAL | Single heuristic classifier | R05, R04 |
| 15-step loop, step 1: hypothesis | PRESENT / DUPLICATED | `HypothesisEngine`; three hypothesis models | R01 |
| Step 2: select historical datasets | MISSING | No catalog | H01, H02 |
| Step 3: define experiment and criteria | PRESENT | `frozenBeforeValidation` (`HypothesisEngine.kt:69`) | Invariant; R04 wires it |
| Step 4: execute backtest | PRESENT | Shared kernel, parity-tested | Invariant; H02 adds dataset source |
| Step 5: analyze winners and losers | PRESENT | Failure and success intelligence | R04 |
| Step 6: conditions behind outcomes | PARTIAL | Regime label and rule features | R05, R04 |
| Step 7: compare across regimes | PARTIAL | No minimum-sample rule | R05 |
| Step 8: overfitting and leakage | PARTIAL | No PBO, DSR, purge/embargo | R02 |
| Step 9: walk-forward optimization | PRESENT / DUPLICATED | Four walk-forward paths (`02 §5`) | R01, R02 |
| Step 10: out-of-sample validation | PRESENT | Isolated test windows | Invariant |
| Step 11: Monte Carlo and sensitivity | PARTIAL / DUPLICATED | Two MC engines; IID only | R01, R02 |
| Step 12: record experiment and evidence | PRESENT / overlapping | `ExperimentStore` + Run Cards | R03 (relationship defined) |
| Step 13: compare with existing hypotheses | PARTIAL | Retrieval only | R04 (contradiction check) |
| Step 14: validated finding | PRESENT (not tiered) | `VERIFIED_FINDING` | R03 |
| Step 15: propose improvements | PARTIAL | One-parameter optimizer | R07 |
| The whole loop as one auditable run | MISSING | No orchestrator | R04 |
| Learning distinction: 7 tiers | PARTIAL | Three vocabularies (`02 §4`) | R03 |
| A discovered pattern never automatically becomes a trading rule | PRESENT | Autonomous pipelines stop at `PAPER_FORWARD_TESTED` | Invariant; R03 (no T6 write), R07 tests |
| Knowledge is evidence-based, reproducible, versioned | PRESENT / PARTIAL | Run Cards, hashes; findings not versioned | R03 |
| Leakage and overfitting protected | PARTIAL | `02 §3` step 8 | R02, H02 (point-in-time guard) |
| Historical intelligence creates knowledge; live intelligence evaluates applicability; defined interfaces | MISSING | `02 §7` | R06 |
| Live observation never silently upgrades knowledge | MISSING (no live tier) | — | R03 (T7 rule), R06 |

## §2 Strategy learning and adaptive intelligence

| Requirement | Status | Evidence | Package(s) |
|---|---|---|---|
| Compare strategy versions | PRESENT | Backtest Lab comparison (`QuantScreens.kt:396`) | W03 (UI) |
| Learn from winning and losing trades | PRESENT | Failure and success intelligence | W04 (UI) |
| Conditions where a strategy becomes unreliable | PARTIAL | Regime and failure buckets | R05, R07 |
| Detect performance degradation | PARTIAL | No paper-forward vs OOS monitor | R07 |
| Measure regime changes | PARTIAL | Labels only; no change detection | R05, R07 |
| Evaluate parameter stability | PARTIAL | Training-only sensitivity | R02 (stability surface), R07 |
| Recommend modifications | PARTIAL | One-parameter optimizer | R07 |
| Test modifications before approval | PRESENT | 12 gates (`V4Evolution.kt:35-48`) | R02 (statistical evidence) |
| Maintain version history | PRESENT | Immutable `StrategyVersionStore` | Invariant |
| Roll back to a validated version | PARTIAL | Engine method only; no UI; no confirmation argument (`02 §6`) | R07, W03 |
| No silent modification of a production strategy | PRESENT (weakness) | Code-supplied confirmation phrase (`AutonomousController.kt:583`) | R07 (`HumanConfirmation`) |
| Metrics: expectancy, PF, Sharpe, Sortino, MDD, recovery factor, win rate, avg win/loss, exposure | PRESENT | `MetricsSnapshot` (`Metrics.kt:79-111`) | Invariant |
| Metric: trade frequency | PARTIAL | Count only | R02 |
| Metric: tail risk | MISSING | No CVaR, skew, kurtosis | R02 |
| Metrics: slippage and fee sensitivity | MISSING | No stress sweep | R02 |
| Metric: performance by regime | PARTIAL | Single heuristic | R05 |
| Metric: OOS stability | PARTIAL | No dispersion statistic | R02 |
| Metric: walk-forward consistency | PARTIAL | No positivity ratio or efficiency | R02 |

## §3 Institutional-grade UI/UX

| Requirement | Status | Evidence | Package(s) |
|---|---|---|---|
| One coherent premium visual identity (Deep Obsidian/Graphite, restrained gold) | PARTIAL / DUPLICATED | Two token systems (teal P2, gold Institutional); `01 §5.1`, V-13 | D01, D02 (V5-DEC-01) |
| Pixel-level quality: alignment, spacing, typography, truncation, overlap | PARTIAL | V-01 to V-14 (`01 §6`) | C01, D02, D03, W* |
| Every state designed (loading, empty, error, degraded, synthetic, not configured…) | PARTIAL | States exist in places; no matrix | D03 (state matrix), W* (S1), `10 §3` |
| Information density without clutter | PARTIAL | 37% chrome (V-10); dumps (V-11) | N02, W05 |
| 30 target workspaces | 29 exist in some form, 1 MISSING | `05 §2` (only #13 is NEW) | N03, W01–W09 |
| "Map each requirement to existing screens first; no duplicate screens" | Applied | `05 §2` dispositions | N01, `09 §7` |
| Accessibility in every state | PARTIAL | `01 §8` | D02, Q01, `10 §5` |

## §4 Navigation and information architecture

| Requirement | Status | Evidence | Package(s) |
|---|---|---|---|
| One clear navigation model | DUPLICATED | Four stacked shells (`01 §2`) | N01, N02, N03 |
| Logical grouping of workspaces | MISSING | Flat 25-screen list + chips | N01, N02 (V5-DEC-02) |
| Global search / command palette | MISSING | — | N04 |
| Keyboard shortcuts | MISSING | Touch gestures only (`03 §3`) | N04, C01 |
| Breadcrumbs for drill-down | MISSING | — | N02 |
| Saved layouts and workspace restoration | PRESENT (N05) | One layout store (`core/model/.../layout/LayoutStore.kt`); legacy files migrated once | N05 |
| Single provenance and status system | DUPLICATED | Five badges on one screen (V-05) | N02 |
| Research ↔ trading context actions | MISSING | — | W02, N03 |

## §5 Charts and performance

| Requirement | Status | Evidence | Package(s) |
|---|---|---|---|
| Candlesticks, multi-timeframe | PRESENT / PARTIAL | `03 §2` | C01, C03 |
| Footprint, bid/ask, delta, CVD | PARTIAL | `03 §2` | C02, H03 |
| Volume profile, HVN/LVN, Dual HVN | PRESENT / PARTIAL | Label collisions (V-02); A/B by prefix only | C01, C02 |
| Liquidity, large trades, structure, sessions | PARTIAL / PRESENT | Raw enum labels (V-03) | C01, C02 |
| Historical replay | PRESENT | Point-in-time guard | W06, H03 |
| Research annotations | MISSING | No evidence links | C03 |
| Strategy entries/exits, risk and position overlays | PARTIAL | Inconsistent across shells | C03 |
| Correct time axis | FAIL (defect) | Day-index labels (V-01, `ChartPaneView.kt:763-770`) | D04, C01 |
| Large datasets responsive | NOT VERIFIED | 600-bar cap; no LOD | C03, Q02 |
| "Never claim smooth rendering without measurement" | PRESENT (as honesty) / MISSING (harness) | No benchmark harness (`03 §4`) | G02, Q02 |
| Efficient drawing (no per-frame allocation) | FAIL (defect) | `Paint` per label (`ChartPaneView.kt:750-761`) | C01 |

## §6 Design system and component library

| Requirement | Status | Evidence | Package(s) |
|---|---|---|---|
| Tokens: colour, type, spacing, radii, elevation, motion | DUPLICATED | Two systems; 427 literal `sp`, 594 literal `dp` in features (`01 §5.2`) | D01, D02, G03 |
| Shared component library | PARTIAL / DUPLICATED | 80 private composables in two modules (`01 §5.3`) | D03 |
| Component states documented and tested | MISSING | — | D03 |
| Formatting standards (prices, time, enums, missing values) | MISSING | Four local formatter sets (`D04 §3`) | D04 |
| Enforcement (no new literals) | MISSING | No guard | G03 |

## §7 Animation and micro-interaction

| Requirement | Status | Evidence | Package(s) |
|---|---|---|---|
| Purposeful, consistent motion tokens | PARTIAL | Ad hoc durations (`01 §9`) | D01 (motion tokens), D03 |
| Respect reduced motion | PARTIAL | Only the Institutional Terminal checks the animator scale (`InstitutionalTerminalScreen.kt:128`) | D05 (app-wide), Q01 (A8) |
| Motion never delays information | Rule | `06 §8` | D03, W* |

## §8 Responsive design

| Requirement | Status | Evidence | Package(s) |
|---|---|---|---|
| Large desktop, standard desktop, laptop, tablet, phone | PARTIAL | Three ad hoc breakpoint systems; 9 ad hoc `maxWidth` checks (`01 §5.4`) | D05 (window classes), G01 (matrix) |
| "Do not simply shrink desktop components on mobile" | PARTIAL | Phone Institutional bottom bar with 6 items (V-09); clipped chips (V-12) | D05, N02, W* (pane models) |
| Landscape, foldables, font scaling | NOT VERIFIED | No qualifiers (`03 §5.2`) | G01, Q01 |

## §9 Master QA

| Requirement | Status | Evidence | Package(s) |
|---|---|---|---|
| Functional verification | PRESENT | 22 app test files, core suites | Invariant; W* add per workspace |
| Visual verification with screenshot comparison | PARTIAL | Roborazzi records but never verifies (`03 §5.1`) | G01 |
| Responsive verification | PARTIAL | Four qualifiers | G01 |
| Accessibility verification | PARTIAL | 4 tests in `AccessibilityAndStatesTest.kt`; no device checks | Q01 |
| Performance verification | MISSING (device) | `03 §4` | G02, Q02 |
| Error-handling verification | PARTIAL | Hardening tests exist for engines | W* (E1), `10 §3` |
| Integration verification | PRESENT | Parity and contract tests | Invariant; R01, H02 extend |
| Regression verification | PARTIAL | Lint on `:app` only; CI on limited triggers | G03 |
| Per-screen certification | MISSING | — | Q04, `10 §7` |

## §10 Master prompt engineering standard

| Requirement | Status | Evidence | Package(s) |
|---|---|---|---|
| 20 mandatory sections per prompt | PRESENT (this delivery) | `09 §2`; all 39 prompts in `prompts/` | — |
| Do not assume missing functionality exists | PRESENT | Every prompt's §5 lists baseline commands; `09 §4` re-baselining | — |
| Preserve architecture; prevent duplicates | PRESENT | Global Preamble rules 7–9; R01, D01, N01 consolidate first | — |
| Evidence report required | PRESENT | `09 §5` template | — |

## §11 Final standard and final instruction

| Requirement | Status | Evidence |
|---|---|---|
| Audit the existing product and its complete visual architecture first | Done | `01`, `02`, `03` |
| Identify what must be improved, redesigned, completed or added | Done | `01`–`03` findings; this matrix |
| Dependency-aware roadmap | Done | `08` (39 packages, graph, waves, critical path) |
| Complete implementation prompt system | Done | `09` + `prompts/` (G, D, N, C, H, R, W, Q) |
| Do not begin uncontrolled implementation | Respected | This delivery changes no product code (`00 §1`) |
| Do not duplicate existing components | Respected | Every prompt names the existing component it extends |
| Do not sacrifice architecture, performance, data integrity, risk controls or usability for visual effects | Encoded | Global Preamble; budgets (`10 §4`); fail-closed rules in every prompt §14 |
