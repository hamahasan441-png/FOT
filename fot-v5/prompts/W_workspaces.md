# Track W — Workspace Prompts

Issue each prompt as: Global Preamble (`09 §3`) + prompt (re-baselined per `09 §4`) + Evidence Report (`09 §5`).
Baseline: commit `b61b08d`, 2026-12-18. Mapping: `05_TARGET_INFORMATION_ARCHITECTURE.md §2` (30 workspaces). Visual spec: `06`. QA: `10_QA_FRAMEWORK.md`.

## Rules shared by every W package

These apply in addition to each package's own sections; a package may tighten them, never relax them.

1. **Map before building.** Each workspace is built from the existing surfaces listed for it in `05 §2`. Only Historical Intelligence Center (#13) is NEW. Moving a surface means moving its composables and controller wiring, not copying them.
2. **Real engines only on primary navigation.** A workspace reachable from primary navigation reads engine or store output. Fixture data appears only when the user selects the Demo data source (W08), with the Demo banner shown.
3. **Layouts per window class** (`06 §4`, D05): Compact = single column with sheets; Medium = list + detail; Expanded = two panes; Large / Extra-large = three panes or a configurable split. Do not shrink the desktop layout onto a phone (directive §8).
4. **Shared components only** (D03): `FotDataTable`, `FotMetricTile`, `FotSplitPane`, `FotDecisionCard`, `FotDisclosure`, `FotBottomSheet`, `FotConfirmationDialog`, `FotEmptyState`, `FotSkeleton`, `FotToast`, `FotProvenanceBadge`. No new private `@Composable` helpers in `feature/*` unless the evidence report justifies why a shared component cannot serve.
5. **State matrix** (`06 §5.3`): every workspace has designed states for loading, empty, partial data, error, degraded data, synthetic data, not configured and success. Each state has a baseline.
6. **Copy** (`06 §7`): no raw enum names, no key-value dumps of machine strings, every number formatted by D04, missing values as "—" with reason.
7. **Provenance** (`06 §6`): the global badge from N02 plus local exceptions only. Never repeat the global message inside the workspace.
8. **Exit condition**: the workspace passes its `10_QA_FRAMEWORK §3` matrix on JVM/Robolectric. Device rows stay NOT TESTED until Q01 and Q02.

---

## W01 — Quantitative Research Center and Historical Intelligence Center

**Track** W · **Depends on** N02, D03, H01, R03 · **Owner decisions** — · **Size** L

### 1. Task objective
Give research one hub: datasets, hypotheses, running and recent experiments, and the knowledge ledger. Add the one genuinely new workspace, Historical Intelligence Center, where the user browses imported datasets, their quality and coverage, and the claims learned from them, by tier.

### 2. Product context
Directive §1 (historical intelligence), §3 workspaces #12 and #13. `05 §2` rows 12 and 13. Roadmap `08` W01.

### 3. Existing architecture
- P2 `research` route, `QuantResearchScreen` (`feature/research/ResearchScreens.kt:46`, fixture).
- Quant OS *Research & Data*, `ResearchDataDestination` (`feature/autonomous/P23Screens.kt:50`).
- Quant OS *Research* mode chip (`QuantOsScreen.kt:139-161`).
- H01 `DatasetCatalog`; R03 `KnowledgeLedger`; `HypothesisEngine` queue; `ExperimentStore`.

### 4. Relevant files and modules
`feature/research/ResearchScreens.kt`, `feature/autonomous/P23Screens.kt`, `AutonomousController.kt` (research actions), **NEW** `feature/research/.../ResearchCenterScreen.kt`, **NEW** `feature/research/.../HistoricalIntelligenceScreen.kt`, **NEW** `feature/research/.../ResearchCenterViewModel.kt` (or controller, following the module's existing pattern), N01 catalog entries #12 and #13.

### 5. Current implementation evidence
```
grep -n "^fun QuantResearchScreen" feature/research/src/main/java/com/fot/feature/research/ResearchScreens.kt
grep -n "fixture\|Fixture" feature/research/src/main/java/com/fot/feature/research/ResearchScreens.kt | head
grep -n "internal fun ResearchDataDestination" feature/autonomous/src/main/java/com/fot/feature/autonomous/P23Screens.kt
grep -rn --include=*.kt "HistoricalIntelligence" feature app      # no match
```

### 6. Exact scope
1. **Research Center hub**: dataset summary (count, coverage, licence mix), hypothesis queue (from `HypothesisEngine`), running and recent experiments (from `ExperimentStore`), ledger summary by tier, and quick actions: import dataset (H01 entry), new hypothesis, run protocol (R04, if merged; otherwise the action is hidden), open history (W04).
2. **Historical Intelligence Center** (NEW):
   - (a) dataset catalog browser with filters (instrument, resolution, range, capabilities, licence, synthetic);
   - (b) dataset detail: manifest, quality report (gaps timeline, duplicates, clock skew), capability flags, the experiments that used it;
   - (c) knowledge browser by tier T1–T7 with evidence links, transitions and invalidations;
   - (d) pattern study list: T1/T2 claims grouped by dataset and regime.
3. Retire `QuantResearchScreen` fixture content from primary navigation (keep it as a Demo-mode preview only if W08's Demo source exists; otherwise route `research` to the hub).
4. Quant OS *Research & Data* sections move into the hub (data-source status moves to W08).

### 7. Required behaviour
- Importing a dataset from the hub updates the catalog list without restart.
- Selecting a claim shows its tier, evidence and history. Selecting an evidence ID opens the Run Card or experiment (W04 if merged, a detail sheet otherwise).
- A licence-UNKNOWN dataset shows its tier cap on the dataset and on every claim that cites it.

### 8. UI/UX requirements
Compact: hub as a vertical list of `FotMetricTile` sections; catalog and ledger in tabs; details in `FotBottomSheet`. Expanded: list + detail `FotSplitPane`. Large: catalog | detail | claims three-pane. Quality report gaps drawn as a timeline strip using chart tokens. Tier badges use a defined tier colour ramp from `06` (add one if missing, through D01 tokens, with measured contrast).

### 9. Data and API contracts
Read-only over `DatasetCatalog`, `KnowledgeLedger`, `ExperimentStore`, `HypothesisEngine`. No new store. Paging for lists over 200 items.

### 10. Security requirements
Global invariants. Dataset delete (quarantine) requires `FotConfirmationDialog` and is refused for datasets cited by experiments (H01 rule).

### 11. Performance requirements
Catalog list with 500 datasets and ledger list with 10,000 claims scroll with lazy lists; first content within 300 ms of navigation on JVM/Robolectric (measured with test clock). Device budgets in `10 §4`, measured in Q02.

### 12. Dependencies
N02, D03, H01, R03. R04 optional (protocol action hidden without it).

### 13. Edge cases
Empty catalog (first-run guidance to import); only synthetic datasets; a dataset with zero claims; 10,000 claims; a claim citing a quarantined dataset; ledger integrity failure (R03) shown as a blocking banner; 2.0× font.

### 14. Failure behaviour
Store load failure → error state with retry and the store's own message; partial failure shows what loaded and marks the rest unavailable.

### 15. Testing requirements
Robolectric: hub sections render from stores; filters; claim → evidence navigation; tier cap display; each state of the matrix. Existing `P23UiTest` and `NavigationAndShellTest` updated only where routes moved (with reasons).

### 16. Visual verification requirements
Baselines for hub and Historical Intelligence Center in every state of the matrix at Compact, Medium, Expanded and Large; font 1.0 and 2.0.

### 17. Acceptance criteria
1. Both workspaces are reachable from the Research group and the command palette.
2. Neither shows fixture data outside Demo mode (test).
3. Every state of the matrix has a baseline and a Robolectric assertion.
4. Tier caps are visible on datasets and claims (test).
5. `10 §3` matrix rows for #12 and #13 pass on JVM/Robolectric.

### 18. Explicit exclusions
No backtest, WFO or MC views (W02). No experiment history (W04). No new research logic.

### 19. Documentation updates
`05 §2` rows 12 and 13 status; delivery record.

### 20. Final evidence report
Per `09 §5`, with the state-matrix baseline index.

---

## W02 — Backtesting Laboratory, Walk-Forward Research, Monte Carlo Analysis

**Track** W · **Depends on** N02, D03, C01, R02, H02 · **Owner decisions** — · **Size** L

### 1. Task objective
Merge the four backtest surfaces into one Backtesting Laboratory, and extract Walk-Forward Research and Monte Carlo Analysis as workspaces. Show results visually: equity and drawdown, fold charts, distribution fans and statistical verdicts.

### 2. Product context
Directive §1 (backtest as learning), §2 (metrics), §3 workspaces #14–#16. `01 §4` (four backtest surfaces). V-14 (provenance wrapping in Backtest Lab). Roadmap `08` W02.

### 3. Existing architecture
- Quant OS Backtest Lab: `BacktestLabDestination` (`feature/autonomous/QuantScreens.kt:367`), `BacktestReportBody` (`:443`), `MetricsBody` (`:497`), `WalkForwardBody` (`:531`), strategy comparison (`:396`).
- Institutional *Strategy Research* workspace (`StrategyResearchPanel`, `InstitutionalTerminalScreen.kt:1318`).
- V3 *Research & Backtest* sections.
- P2 `backtesting`, `BacktestingWorkspaceScreen` (`feature/research/ResearchScreens.kt:135`, fixture).
- Shell B walk-forward panel (`TerminalPanels.kt`, through `SharedBacktestAdapter`).
- Engines: `BacktestLabEngine`, `WalkForwardOptimizer`, `MonteCarloEngine` (after R01), the R02 statistics, the H02 `DatasetSource`.

### 4. Relevant files and modules
`QuantScreens.kt`, `InstitutionalTerminalScreen.kt` (strategy research section), `ResearchScreens.kt`, `TerminalPanels.kt`, **NEW** `feature/research/.../BacktestLabScreen.kt`, `.../WalkForwardScreen.kt`, `.../MonteCarloScreen.kt`, **NEW** chart components for equity, drawdown, fold bars and fan (in `core/designsystem` or `core/charts`, using C01 primitives).

### 5. Current implementation evidence
```
grep -n "internal fun BacktestLabDestination\|private fun BacktestReportBody\|private fun MetricsBody\|private fun WalkForwardBody" feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantScreens.kt
grep -n "^fun BacktestingWorkspaceScreen" feature/research/src/main/java/com/fot/feature/research/ResearchScreens.kt
grep -n "private fun StrategyResearchPanel" feature/autonomous/src/main/java/com/fot/feature/autonomous/InstitutionalTerminalScreen.kt
```

### 6. Exact scope
1. **Backtesting Laboratory**: run setup (strategy version, H02 dataset picker, costs, range), results (equity, drawdown, trade list linked to the chart via C03, `MetricsSnapshot` in `FotMetricTile`s including R02 tail metrics, regime table with R05 minimum-sample rule, cost-stress table, failure attribution), and export (existing Markdown exporter).
2. **Walk-Forward Research**: fold plan diagram (train, validation, test, purge, embargo), per-fold OOS bars, consistency metrics (positive-fold share, walk-forward efficiency, dispersion), PBO and DSR verdict cards with `policyVersion`.
3. **Monte Carlo Analysis**: block bootstrap fan chart of equity paths (percentile bands, not individual random paths by default), terminal distribution histogram, drawdown distribution, IID comparison toggle, "share of resampled runs ending negative" with its definition.
4. **Merge**: Institutional Strategy Research, V3 Research & Backtest, P2 `backtesting` and the shell B walk-forward panel route into these three workspaces. Their unique content moves; duplicates are removed.
5. **"Show on chart"** from any trade, and **"Research this"** from the terminal, both open these workspaces with context.

### 7. Required behaviour
- Every statistic shows its verdict (PASS, FAIL or INCONCLUSIVE) and the reason. INCONCLUSIVE is never styled as PASS.
- The run setup refuses to start without a dataset; synthetic runs are labelled synthetic in the result header.
- The same run opened from history (W04) renders identically.

### 8. UI/UX requirements
Compact: setup and results as steps; charts full-width with tap-to-inspect; tables collapse to cards. Expanded: setup rail + results. Large: setup | results | trade inspector. Charts use `06 §1.3` and C01 axis and label rules. Verdict cards: PASS uses `positive`, FAIL `negative`, INCONCLUSIVE `unknown` (not `warning`). V-14 fixed: provenance as one badge with a disclosure, not wrapped text.

### 9. Data and API contracts
Read-only over engine reports and stores. Run requests go through existing controller actions (`AutonomousController.runWalkForward` and others) refactored to accept `DatasetSource`.

### 10. Security requirements
Global invariants; no wording that implies future profit ("expected return" only as a labelled historical statistic).

### 11. Performance requirements
Rendering an equity curve of 100,000 points uses C03 LOD (no point dropping of extremes). Fan chart of 2,000 runs draws percentile bands, not 2,000 paths. Robolectric render ≤ 500 ms for the results screen with fixture-scale data. Device budgets in `10 §4`.

### 12. Dependencies
N02, D03, C01, R02, H02. C03 for trade-to-chart linking (optional; the action is hidden without it).

### 13. Edge cases
Zero trades; one fold; all folds INCONCLUSIVE; very long runs (process death mid-run: the run resumes or fails clearly); costs at zero; 2.0× font with wide tables; landscape phone.

### 14. Failure behaviour
Engine failure → result screen shows the failure code and message and keeps the setup intact; partial results are clearly marked.

### 15. Testing requirements
Robolectric: setup validation; verdict rendering for all three states; merge (old routes reach new workspaces); state matrix. Existing `P22UiTest`, `P231InstitutionalUiTest`, `V3IntelligenceUiTest` and `TerminalUiTest` updated with reasons where surfaces moved.

### 16. Visual verification requirements
Baselines for the three workspaces in each state, at Compact, Medium, Expanded and Large, font 1.0 and 2.0; before/after for V-14.

### 17. Acceptance criteria
1. One Backtesting Laboratory; the four legacy surfaces route to it (tests).
2. WFO and MC workspaces show R02 verdicts with `policyVersion` (tests).
3. INCONCLUSIVE is never rendered with PASS styling (test).
4. No fixture data outside Demo mode (test).
5. V-14 resolved (baseline review).
6. `10 §3` rows #14–#16 pass on JVM/Robolectric.

### 18. Explicit exclusions
No statistics implementation (R02). No strategy builder or optimizer (W03). No experiment history (W04).

### 19. Documentation updates
`05 §2` rows 14–16; `01 §4` duplication table; delivery record.

### 20. Final evidence report
Per `09 §5`.

---

## W03 — Strategy Group: Builder, Optimizer, Comparison, Evolution and Versions, Templates

**Track** W · **Depends on** N02, D03, R02, R07 · **Owner decisions** — · **Size** L

### 1. Task objective
Put strategy work in one group: build, optimize within governance, compare, review evolution and versions (with promotion and rollback through human confirmation), and manage templates. Merge the three template surfaces into one.

### 2. Product context
Directive §2 (versions, rollback, no silent modification), §3 workspaces #17–#19. `05 §2.1` (templates, strategies). Roadmap `08` W03.

### 3. Existing architecture
- Builder: `StrategyBuilderScreen.kt` (`feature/workspace/terminal`).
- Optimizer: V4 *Strategy Evolution Studio* (`V4QuantScreens.kt:307`).
- Comparison: Backtest Lab comparison (`QuantScreens.kt:396`).
- Versions: `StrategyLabDestination` (`QuantScreens.kt:589`), `StrategyVersionStore`.
- Templates: `ChartTemplatesScreen.kt`, `TemplateStudioDestination` (`QuantScreens2.kt:48`), `V3TemplateRegistrySection` (`QuantScreens2.kt:606`), and the Institutional template dialog.
- P2 `strategies` / `strategies/{strategyId}`: `StrategyIntelligenceScreen` (`feature/intelligence/AiAndStrategyScreens.kt:195`, fixture).
- R07 `HumanConfirmation` and rollback.

### 4. Relevant files and modules
The files above; **NEW** `feature/strategy` module or a `strategy` package in an existing feature module (choose the one with fewer cross-module dependencies and justify the choice).

### 5. Current implementation evidence
```
grep -n "Strategy Evolution Studio" feature/autonomous/src/main/java/com/fot/feature/autonomous/V4QuantScreens.kt
grep -n "internal fun StrategyLabDestination\|internal fun TemplateStudioDestination\|private fun V3TemplateRegistrySection" feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantScreens*.kt
grep -n "^fun StrategyIntelligenceScreen" feature/intelligence/src/main/java/com/fot/feature/intelligence/AiAndStrategyScreens.kt
```

### 6. Exact scope
1. **Builder**: keep the DSL builder; restyle; validation messages through D04; "Backtest this" opens W02.
2. **Optimizer**: shows the versioned allowlist (R07 policy), grid within bounds, the R02 stability surface heat map and FRAGILE flag. Results create draft candidates only.
3. **Comparison**: side-by-side metrics for two to four versions on the same dataset and costs, with significance-aware deltas (R02 verdicts) and an equity overlay.
4. **Evolution and Versions**: version timeline, gate status for all 12 V4 gates with evidence links, degradation and regime flags (R07), and promotion and rollback through `FotConfirmationDialog` → `HumanConfirmation`.
5. **Templates**: one workspace merging Chart Templates, Template Studio, the V3 registry and the Institutional dialog. Template categories, preview on chart, apply to terminal.
6. P2 `strategies` routes alias to Comparison and Versions.

### 7. Required behaviour
- Promotion and rollback are only possible through the confirmation dialog. The active version never changes otherwise.
- The optimizer cannot add a parameter outside the policy; the UI shows why.
- Applying a template from the Templates workspace updates the terminal (N03) without restart.

### 8. UI/UX requirements
Compact: list → detail navigation with breadcrumbs (N02). Expanded: list + detail. Large: list | detail | evidence. Gate status as a 12-row checklist with state glyphs and evidence links. Rollback dialog uses destructive styling and states consequences.

### 9. Data and API contracts
Read through existing stores; writes only through existing `StrategyVersionStore` methods with `HumanConfirmation`. Template store unchanged (if two template stores exist, merge them with a schema version and migration in this package, and list both in the evidence report).

### 10. Security requirements
Global invariants 2 and 4. Rollback and promotion never callable from AI or tool paths (R07 test still green).

### 11. Performance requirements
Comparison of four versions renders within 500 ms (Robolectric, fixture scale). Stability heat map ≤ 400 cells drawn in the static layer.

### 12. Dependencies
N02, D03, R02, R07. N03 for template apply-to-terminal (otherwise the action is hidden).

### 13. Edge cases
A strategy with one version; all gates failing; a version invalidated in the ledger; template conflicts on apply; 2.0× font; concurrent edits in builder and optimizer.

### 14. Failure behaviour
Store errors leave the active version unchanged and show the error. A template apply failure leaves the terminal unchanged.

### 15. Testing requirements
Robolectric: confirmation required for promote and rollback; gate checklist; comparison; templates merge (all old entry points reach it); state matrix. Existing `TemplateOsTest`, `TemplateHardeningTest`, `StrategyBuilderValidatorTest` and `StrategyLifecycleTest` green.

### 16. Visual verification requirements
Baselines for the five views in each state, at Compact, Expanded and Large, font 1.0 and 2.0; dialogs.

### 17. Acceptance criteria
1. Five strategy views reachable from the Strategy group.
2. One templates workspace; the three legacy template surfaces route to it.
3. No promote or rollback without the confirmation dialog (tests).
4. No fixture data outside Demo mode.
5. `10 §3` rows #17–#19 pass on JVM/Robolectric.

### 18. Explicit exclusions
No change to promotion gates or thresholds. No optimizer allowlist widening. No new strategy DSL features.

### 19. Documentation updates
`05 §2` rows 17–19 and `§2.1`; delivery record.

### 20. Final evidence report
Per `09 §5`.

---

## W04 — Research and Experiment History, Performance Analytics

**Track** W · **Depends on** N02, D03, R03 · **Owner decisions** — · **Size** M

### 1. Task objective
Give one place to find every experiment, Run Card, memory and ledger entry, lineage and dossier. Rebuild Performance Analytics on real `MetricsSnapshot` data from paper and backtest runs.

### 2. Product context
Directive §1 (reproducible, versioned learning), §3 workspaces #24 and #25. Roadmap `08` W04.

### 3. Existing architecture
- Quant OS *History & Reports* (`HistoryReportsDestination`, `QuantScreens2.kt:461`) and *Learning Center* (`LearningCenterDestination`, `QuantScreens2.kt:216`).
- Strategy Lab experiments; V4 *Memory Explorer* (`V4QuantScreens.kt:394`).
- P2 `learning`, `LearningMemoryScreen` (`feature/intelligence/RiskLearningReplayScreens.kt:274`, fixture).
- P2 `performance`, `PerformanceAnalyticsScreen` (`feature/research/ResearchScreens.kt:227`, fixture).
- Stores: `ExperimentStore`, `RunCardStore` (`RunCards.kt:388`), `ResearchMemoryStore` / ledger (R03), dossiers (R04).

### 4. Relevant files and modules
The files above; **NEW** `.../ExperimentHistoryScreen.kt`, `.../PerformanceAnalyticsScreen.kt` (replacing the fixture one in place, keeping the route).

### 5. Current implementation evidence
```
grep -n "internal fun HistoryReportsDestination\|internal fun LearningCenterDestination" feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantScreens2.kt
grep -n "Memory Explorer" feature/autonomous/src/main/java/com/fot/feature/autonomous/V4QuantScreens.kt
grep -n "^fun PerformanceAnalyticsScreen\|^fun LearningMemoryScreen" feature/research/src/main/java/com/fot/feature/research/ResearchScreens.kt feature/intelligence/src/main/java/com/fot/feature/intelligence/RiskLearningReplayScreens.kt
```

### 6. Exact scope
1. **History**: a unified, searchable, filterable list (type, strategy, dataset, tier, outcome, date) over experiments, Run Cards, memory and ledger entries and dossiers. Detail views with hashes, reproducibility record, dataset provenance and a lineage graph (hypothesis → experiment → Run Card → claim → version). Breadcrumbs (`05 §4`).
2. **Re-run** from a reproducibility record: opens W02 prefilled.
3. **Performance Analytics** on real data: paper session and backtest metrics (`MetricsSnapshot` plus R02 tail metrics), by period, by regime (R05), by strategy version; equity and drawdown charts; trade distribution. Fixture content removed from primary navigation.
4. Legacy surfaces (History & Reports, Learning Center, Memory Explorer, P2 learning and performance) route here.

### 7. Required behaviour
Searching an experiment ID, Run Card ID or claim ID finds it. Hash verification failures show as integrity warnings, not hidden. Performance numbers match the engine reports exactly (test).

### 8. UI/UX requirements
Compact: list → detail. Expanded: list + detail. Large: filters | list | detail. Lineage graph as a vertical chain on Compact and a horizontal graph on Large. Metrics in `FotMetricTile`s; tables in `FotDataTable`.

### 9. Data and API contracts
Read-only. Search index in memory, rebuilt on store change.

### 10. Security requirements
Global invariants; exports keep existing redaction rules.

### 11. Performance requirements
Search over 10,000 records ≤ 100 ms on JVM; list virtualization for 10,000 items (measured with test clock).

### 12. Dependencies
N02, D03, R03. R04 dossiers optional.

### 13. Edge cases
Empty history; records from older schema versions; a Run Card whose hash fails verification; a dataset no longer in the catalog; very long lineage chains.

### 14. Failure behaviour
A store that fails to load is shown as unavailable while other stores' records still show.

### 15. Testing requirements
Robolectric: search, filters, lineage, re-run navigation, integrity warning, performance-number parity, state matrix. Existing `AiLearningTest` and `V4IntelligenceTest` green.

### 16. Visual verification requirements
Baselines in each state at Compact, Expanded and Large; font 1.0 and 2.0.

### 17. Acceptance criteria
1. One history workspace covers all five record types (tests).
2. Performance Analytics shows engine numbers, not fixtures (parity test).
3. Integrity failures visible (test).
4. Legacy surfaces route here.
5. `10 §3` rows #24 and #25 pass on JVM/Robolectric.

### 18. Explicit exclusions
No new metrics (R02). No ledger rules (R03). No replay (W06).

### 19. Documentation updates
`05 §2` rows 24 and 25; delivery record.

### 20. Final evidence report
Per `09 §5`.

---

## W05 — AI Command Center, Specialist Agent Control Center, Signals

**Track** W · **Depends on** N02, D03, D04 · **Owner decisions** — · **Size** L

### 1. Task objective
Replace key-value dumps of machine strings with structured decision cards and timelines for the Master Trader, the V4 agents and the specialist agents. Rebuild Signals on real Master Trader decisions.

### 2. Product context
Directive §3 workspaces #10 and #11. V-11 (key-value dumps). `05 §2.1` (Signals). Roadmap `08` W05.

### 3. Existing architecture
- V4 *Agent Command Center* (`V4QuantScreens.kt:108`), *Activity Timeline* (`:186`), *Specialist Workspace* (`:262`).
- Quant OS *AI Intelligence* (`AiIntelligenceDestination`, `QuantScreens.kt:137`; `ObservationReportBody` `:290`, `RoleOutputBody` `:331`).
- Institutional *Master Trader* workspace (`MasterTraderPanel`, `InstitutionalTerminalScreen.kt:1205`).
- P2 `intelligence` (`AiIntelligenceScreen`, `AiAndStrategyScreens.kt:54`, fixture) and P2 `signals` / `signals/{signalId}` (`SignalCenterScreen`, `SignalScreens.kt:60`, fixture).
- Engines: `MasterTraderOrchestrator` (`core/p23/agent/MasterTrader.kt:137`), `MarketObserver`, `V4IntelligenceCoordinator`, `RiskEngine` (`core/autonomous/ai/RiskEngine.kt:69`).
- External AI is NOT CONFIGURED.

### 4. Relevant files and modules
The files above; **NEW** `.../AiCommandCenterScreen.kt`, `.../SpecialistAgentsScreen.kt`, `.../SignalsScreen.kt` (replacing fixtures in place, keeping routes).

### 5. Current implementation evidence
```
grep -n "// ------.* [0-9]*\. " feature/autonomous/src/main/java/com/fot/feature/autonomous/V4QuantScreens.kt
grep -n "verifyPrecedence\|realMoneyExecution\|synthetic=" feature/autonomous/src/main/java/com/fot/feature/autonomous/*.kt | head      # dump strings (V-11)
grep -n "^fun SignalCenterScreen\|^fun AiIntelligenceScreen" feature/intelligence/src/main/java/com/fot/feature/intelligence/*.kt
```

### 6. Exact scope
1. **Decision card** (`FotDecisionCard`): action, instrument, time, the Risk Engine verdict (exact PASS shown as Pass; anything else shows its state and reason), rationale bullets, evidence links (applicable knowledge from R06 if merged, labelled "context similarity"), data quality, and a raw-diagnostics disclosure (collapsed).
2. **Timeline**: chronological agent activity with filters (agent, outcome, risk state).
3. **Specialist Agent Control Center**: each specialist's role, last output as a card, enable state (existing settings), tool-call bounds, and status NOT CONFIGURED for external AI with setup guidance.
4. **Signals**: list and detail built from Master Trader decisions and observer reports; the P2 signal fixtures leave primary navigation.
5. Merge the four AI surfaces into these workspaces.

### 7. Required behaviour
- No screen shows `key=value` machine strings outside the raw-diagnostics disclosure (test).
- A WARNING risk verdict never renders as Pass (test).
- External AI shows NOT CONFIGURED, never "connected".

### 8. UI/UX requirements
Compact: card list → detail. Expanded: timeline + detail. Large: filters | timeline | detail. Risk verdict chip uses risk state colours from `06 §1.2`. Copy from D04 labels.

### 9. Data and API contracts
Read-only over engine outputs. A `DecisionCardModel` mapping layer (pure, testable) converts engine reports to card content.

### 10. Security requirements
Global invariants 2, 3 and 5. No path from these screens can create an order; the paper ticket stays in W07.

### 11. Performance requirements
Timeline of 5,000 events virtualized; mapping a report to a card ≤ 1 ms on JVM.

### 12. Dependencies
N02, D03, D04. R06 optional.

### 13. Edge cases
No decisions yet; all decisions vetoed; observer data degraded; very long rationales; AI NOT CONFIGURED; synthetic feed.

### 14. Failure behaviour
Engine failure → card shows "Decision unavailable" with reason; the timeline continues.

### 15. Testing requirements
Mapping-layer unit tests (every engine report type); Robolectric: no dump strings; WARNING not Pass; state matrix. Existing `V4IntelligenceTest`, `MasterTraderTest` and `P23UiTest` green.

### 16. Visual verification requirements
Baselines in each state at Compact, Expanded and Large; before/after for V-11.

### 17. Acceptance criteria
1. Four AI surfaces merged into three workspaces.
2. No machine key-value strings outside disclosures (test).
3. Risk verdict rendering correct for PASS, WARNING and REJECT (test).
4. Signals built from engine output; no fixtures outside Demo mode.
5. `10 §3` rows #10 and #11 pass on JVM/Robolectric.

### 18. Explicit exclusions
No change to agent logic, prompts or the gateway. No external AI activation.

### 19. Documentation updates
`05 §2` rows 10 and 11, `§2.1`; delivery record.

### 20. Final evidence report
Per `09 §5`.

---

## W06 — Decision Replay (Unified)

**Track** W · **Depends on** N03, C03 · **Owner decisions** — · **Size** M

### 1. Task objective
Merge the four replay surfaces into one Decision Replay workspace that steps through market data, decisions, risk verdicts and trades on one timeline, point-in-time correct.

### 2. Product context
Directive §3 workspace #23; `05 §2` row 23. Roadmap `08` W06.

### 3. Existing architecture
- P2 `replay` (`DecisionReplayScreen`, `RiskLearningReplayScreens.kt:377`, fixture).
- Shell B replay (`TerminalController`, step ±1/±5, point-in-time guard).
- Institutional *Replay* workspace (`ReplayPanel`, `InstitutionalTerminalScreen.kt:1408`).
- V4 *Trace Explorer* (`V4QuantScreens.kt:221`).
- `ReplayController` (`core/marketdata/TimeSeriesRepository.kt:84`); H03 `EventReplayer` if merged.

### 4. Relevant files and modules
The files above; the N03 unified terminal; **NEW** `.../DecisionReplayScreen.kt` (replacing the fixture in place).

### 5. Current implementation evidence
```
grep -n "^fun DecisionReplayScreen" feature/intelligence/src/main/java/com/fot/feature/intelligence/RiskLearningReplayScreens.kt
grep -n "Trace Explorer" feature/autonomous/src/main/java/com/fot/feature/autonomous/V4QuantScreens.kt
grep -n "fun replay\|replayIndex" feature/workspace/src/main/java/com/fot/feature/workspace/terminal/TerminalController.kt | head
```

### 6. Exact scope
1. One transport (play, pause, step ±1/±N, seek, speed) over a selected session: paper session, backtest run or catalog dataset.
2. A synchronized timeline: chart (C03 overlays), decision cards (W05 component), risk verdicts, trades, data-quality events.
3. Trace view: the V4 reasoning trace for the selected decision, as a structured tree.
4. Legacy replay surfaces route here; the terminal keeps a "Replay" layout that is this workspace embedded.

### 7. Required behaviour
At replay index i, nothing after i is visible anywhere (chart, cards, metrics). Point-in-time test across all panels.

### 8. UI/UX requirements
Compact: chart over a swipeable card strip; transport pinned. Expanded: chart + side timeline. Large: chart | timeline | trace.

### 9. Data and API contracts
Read-only; a session selection model shared with N05 persistence (replay position restored).

### 10. Security requirements
Global invariants; replay never triggers paper entries.

### 11. Performance requirements
Step and seek update all panels within one frame budget (`10 §4`); on JVM, a step update ≤ 16 ms with fixture-scale data (Robolectric measurement, labelled).

### 12. Dependencies
N03, C03. H03 optional (tick-level replay).

### 13. Edge cases
Session with no decisions; seek beyond the end; speed change while playing; dataset re-imported (fingerprint mismatch); process death (position restored by N05).

### 14. Failure behaviour
Missing session data → clear unavailable state; partial sessions replay what exists with gaps marked.

### 15. Testing requirements
Point-in-time test across panels; transport tests; legacy routes reach the workspace; state matrix. Existing `TerminalUiTest` and `P231InstitutionalUiTest` replay assertions green.

### 16. Visual verification requirements
Baselines at start, middle and end of a session, at Compact, Expanded and Large.

### 17. Acceptance criteria
1. One replay workspace; four legacy surfaces route to it.
2. Point-in-time test passes across all panels.
3. `10 §3` row #23 passes on JVM/Robolectric.

### 18. Explicit exclusions
No new replay engine logic beyond wiring. No tick replay implementation (H03).

### 19. Documentation updates
`05 §2` row 23; delivery record.

### 20. Final evidence report
Per `09 §5`.

---

## W07 — Paper Trading Terminal, Portfolio Intelligence, Risk Management Center

**Track** W · **Depends on** N02, D03, D04 · **Owner decisions** D13-19, D13-20 (defaults unchanged) · **Size** L

### 1. Task objective
Merge the paper-trading surfaces into one Paper Trading Terminal on the real paper engine, and rebuild Portfolio Intelligence and the Risk Management Center on paper-engine and Risk Engine output. The Risk Engine's veto stays final and visible.

### 2. Product context
Directive §3 workspaces #20–#22. `01 §4` (three paper surfaces). Roadmap `08` W07.

### 3. Existing architecture
- Quant OS *Paper Trading* (`PaperTradingDestination`, `QuantScreens2.kt:294`; `PaperSessionBody` `:332`).
- Institutional *Paper Trading* workspace (`PaperTradingPanel`, `InstitutionalTerminalScreen.kt:1448`); `RealRiskDisplay` (`:1300`).
- P2 `virtual`, `virtual/orders/{orderId}`, `virtual/positions/{positionId}`, `virtual/history` (`VirtualScreens.kt`, fixture).
- P2 `risk` (`RiskDashboardScreen`, `RiskLearningReplayScreens.kt:72`, fixture).
- Engines: `PaperTradingEngine` (`core/autonomous/paper/PaperTradingEngine.kt`), `RiskEngine` (`core/autonomous/ai/RiskEngine.kt:69`), V4 risk audit (`core/p23/v4/V4Risk.kt`).

### 4. Relevant files and modules
The files above; **NEW** `.../PaperTerminalScreen.kt`, `.../PortfolioScreen.kt`, `.../RiskCenterScreen.kt` (replacing fixtures in place, keeping routes).

### 5. Current implementation evidence
```
grep -n "internal fun PaperTradingDestination" feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantScreens2.kt
grep -n "^fun VirtualTradingScreen\|^fun RiskDashboardScreen" feature/virtual/src/main/java/com/fot/feature/virtual/VirtualScreens.kt feature/intelligence/src/main/java/com/fot/feature/intelligence/RiskLearningReplayScreens.kt
grep -n "object RiskEngine" core/autonomous/src/main/kotlin/com/fot/core/autonomous/ai/RiskEngine.kt
```

### 6. Exact scope
1. **Paper Trading Terminal**: paper ticket (simulated only), with the Risk Engine pre-check shown before submission. Only an exact PASS enables Submit; WARNING and REJECT show reasons and keep Submit disabled. Open positions, orders, history and session P&L, all from `PaperTradingEngine`.
2. **Portfolio Intelligence**: exposure by instrument and direction, concentration, correlation of open positions (from paper data), R-based P&L.
3. **Risk Management Center**: current risk state, limits and utilisation, recent veto log with reasons, V4 risk audit, kill-switch state (existing). It does not edit limits beyond existing settings.
4. P2 `virtual*` and `risk` routes alias here; fixtures leave primary navigation.
5. D13-19 and D13-20 defaults stay as today (paper account model and virtual execution model unchanged).

### 7. Required behaviour
- The Submit button is enabled only on exact PASS (test over every `RiskDecision` state).
- Every paper element is labelled simulated. No element uses brokerage terms that imply a real order ("Simulated order", not "Order sent").
- Positions and P&L equal engine values exactly (test).

### 8. UI/UX requirements
Compact: ticket as a bottom sheet over positions; risk state chip pinned. Expanded: positions + ticket. Large: chart | positions | ticket and risk. Risk states use `06 §1.2` colours; a veto is never styled as success.

### 9. Data and API contracts
Read through existing engines; paper submissions use the existing engine API unchanged. Snapshot persistence unchanged (the DEV-02 performance issue is recorded, not fixed here).

### 10. Security requirements
Global invariants 1 and 2 are central here. A test asserts no network or broker call is reachable from these screens. Guard scans for prohibited function names stay green.

### 11. Performance requirements
Ticket pre-check result shown within 100 ms of input change on JVM. Positions list virtualized. Device budgets in `10 §4`.

### 12. Dependencies
N02, D03, D04.

### 13. Edge cases
No session; Risk Engine UNKNOWN on start (Submit disabled); stale data (risk freshness rules); many positions; partial fills (if the engine models them); process death mid-ticket.

### 14. Failure behaviour
Risk check failure → treated as not PASS (fail-closed); engine error → ticket keeps input, shows error.

### 15. Testing requirements
Robolectric: Submit gating across all risk states; labels; parity with engine; state matrix. Existing `PaperTradingTest`, `PaperEntryRiskBoundaryTest`, `PaperHardeningTest`, `RiskFreshnessHardeningTest` and `P22UiTest` green.

### 16. Visual verification requirements
Baselines for each risk state on the ticket, positions empty and populated, Risk Center states, at Compact, Expanded and Large.

### 17. Acceptance criteria
1. Submit is enabled only on exact PASS (tests across states).
2. Three workspaces on real engines; fixtures out of primary navigation.
3. No broker or network path (test plus guard scans).
4. `10 §3` rows #20–#22 pass on JVM/Robolectric.

### 18. Explicit exclusions
No change to Risk Engine rules, paper engine fills or account model. No live execution of any kind.

### 19. Documentation updates
`05 §2` rows 20–22; delivery record.

### 20. Final evidence report
Per `09 §5`, with the Submit-gating test table.

---

## W08 — System Group: Data Providers, Integrations, System Health, Notification and Event Center, Settings

**Track** W · **Depends on** N02, D03 · **Owner decisions** D13-12 (alerts) · **Size** L

### 1. Task objective
Merge the system surfaces into five honest workspaces. Introduce one app event stream behind a Notification and Event Center, and the Demo data source that keeps fixtures out of real workspaces.

### 2. Product context
Directive §3 workspaces #26–#30, §4 (notifications). `05 §2` rows 26–30 and `§4` (Demo mode). Roadmap `08` W08.

### 3. Existing architecture
- P2 `data-providers`, `ai-providers`, `brokers`, `alerts` (`feature/settings/ProviderScreens.kt:52`, `:188`, `:260`, `:367`), `settings` and `backup-audit` (`SettingsAndMoreScreens.kt:53`, `:273`), all fixtures.
- Quant OS *Settings* (`SettingsDestination`, `QuantScreens2.kt:550`); *Research & Data* integration status (`P23Screens.kt:50`).
- `IntegrityGuardian` (`core/p23/integrity/IntegrityGuardian.kt:64`); `ProviderHealth` (`MarketDataContracts.kt:162`).
- V4 *Activity Timeline* (`V4QuantScreens.kt:186`).
- **No app-wide event stream exists** (grep finds no shared event bus).

### 4. Relevant files and modules
The files above; **NEW** `core/common/.../events/AppEventStream.kt` (or `core/model`, following module rules); **NEW** system workspace screens replacing fixtures in place.

### 5. Current implementation evidence
```
grep -n "^fun " feature/settings/src/main/java/com/fot/feature/settings/ProviderScreens.kt feature/settings/src/main/java/com/fot/feature/settings/SettingsAndMoreScreens.kt
grep -rn --include=*.kt "SharedFlow<.*Event\|class .*EventBus" core feature app | grep -v /test/      # no match
grep -n "class IntegrityGuardian" core/p23/src/main/kotlin/com/fot/core/p23/integrity/IntegrityGuardian.kt
```

### 6. Exact scope
1. **Data Provider Management**: real `ProviderHealth` for each provider (Bitfinex adapter, Dukascopy offline, JForex adapter, synthetic), connection state (NOT CONFIGURED shown as such), dataset import entry (H01).
2. **Integration Management**: AI gateway status (NOT CONFIGURED), VectorBT worker status, and brokerage shown as **PROHIBITED (research and paper only)**, not as "not connected".
3. **System Health and Integrity**: `IntegrityGuardian` audit trail, store load results (recovered from backup, quarantined), persistence warnings, app version and build info.
4. **Notification and Event Center**: an `AppEventStream` (typed events: research finished, risk state changed, data quality degraded, integrity warning, import finished). Toasts for transient events; history list; risk events never auto-dismiss. D13-12 governs alert *delivery* (push and so on), which stays UNDECIDED; this package is in-app only.
5. **Settings and Configuration**: one settings workspace merging P2 settings, Quant OS settings and the Institutional settings dialog; includes Data source = Real | Demo (fixtures) with a banner while Demo is active.

### 7. Required behaviour
- Brokerage never appears as connectable.
- Choosing Demo shows the banner on every route; switching back removes all fixture content.
- A risk state change produces an event that stays in the Event Center until acknowledged.

### 8. UI/UX requirements
Compact: list → detail. Expanded and wider: list + detail. Status uses `06 §1.2` semantic roles; NOT CONFIGURED uses `unknown`, PROHIBITED uses `negative` with explanatory text.

### 9. Data and API contracts
`AppEvent(id, kind, severity, title, detail, sourceRef, atMs, requiresAck)`, in-memory ring buffer (default 1,000) plus persisted acknowledgements (schema v1). Settings migrations for merged keys (schema version, migration, test).

### 10. Security requirements
Global invariants. No secret values displayed; API keys (if any) masked; the gateway stays NOT CONFIGURED unless the owner configures it outside this package.

### 11. Performance requirements
Event emission non-blocking; Event Center list virtualized; settings load ≤ 100 ms on JVM.

### 12. Dependencies
N02, D03. H01 for the import entry (otherwise hidden).

### 13. Edge cases
Event flood (rate-limit toasts; history keeps all within the buffer); acknowledgement persistence failure; settings migration from all three old sources with conflicting values (documented precedence); Demo toggled mid-run (runs keep their original data-source label).

### 14. Failure behaviour
Health check failure → UNKNOWN, never OK. Settings migration failure keeps old values and reports.

### 15. Testing requirements
Robolectric: brokerage shows PROHIBITED; Demo banner on all routes; event acknowledgement; settings migration tests; state matrix. Existing `ManifestAndConfigTest`, `IntegrityGuardianTest` and `P23UiTest` green.

### 16. Visual verification requirements
Baselines for the five workspaces in each state at Compact and Expanded; Demo banner on three representative routes.

### 17. Acceptance criteria
1. Five system workspaces on real status sources; P2 fixtures out of primary navigation.
2. Brokerage shown as PROHIBITED (test).
3. `AppEventStream` exists, with risk events requiring acknowledgement (test).
4. Demo mode isolates fixtures and shows a banner everywhere (test).
5. `10 §3` rows #26–#30 pass on JVM/Robolectric.

### 18. Explicit exclusions
No push notifications (D13-12). No provider activation. No change to provider adapters.

### 19. Documentation updates
`05 §2` rows 26–30; delivery record.

### 20. Final evidence report
Per `09 §5`.

---

## W09 — Main Dashboard on Real Aggregates

**Track** W · **Depends on** W04, W05, W07 · **Owner decisions** — · **Size** M

### 1. Task objective
Rebuild the Main Dashboard as a real overview: market and data state, the paper session, risk state, recent decisions, research in progress and recent findings. Every tile links to its workspace.

### 2. Product context
Directive §3 workspace #1; `05 §2` row 1 (fixture today). Roadmap `08` W09.

### 3. Existing architecture
`DashboardScreen` (`feature/dashboard/DashboardScreen.kt:71`, fixture); data sources from W04 (history and performance), W05 (decisions), W07 (paper and risk), W08 (events and health), R03 (ledger).

### 4. Relevant files and modules
`feature/dashboard/DashboardScreen.kt` (rebuilt in place), the shared components, the workspace view models above.

### 5. Current implementation evidence
```
grep -n "^fun DashboardScreen" feature/dashboard/src/main/java/com/fot/feature/dashboard/DashboardScreen.kt
grep -n "Fixture\|fixture" feature/dashboard/src/main/java/com/fot/feature/dashboard/DashboardScreen.kt | head
```

### 6. Exact scope
1. Tiles: data and provenance state; paper session P&L and open risk; Risk Engine state; latest decisions (three cards); research running and recent dossiers; newest ledger transitions; unacknowledged events.
2. Each tile deep-links to its workspace with context.
3. The tile layout adapts per window class; on Large the user can reorder tiles (persisted through N05 if merged).

### 7. Required behaviour
Every number equals its source workspace's number (parity tests). Tiles with no data show an empty state with the next action, never zeros.

### 8. UI/UX requirements
Compact: single column, priority order (risk, paper, events, decisions, research). Expanded: two columns. Large: three columns. `FotMetricTile` and `FotDecisionCard` only.

### 9. Data and API contracts
Read-only aggregation; no new store.

### 10. Security requirements
Global invariants; the risk tile shows the exact risk state.

### 11. Performance requirements
First content ≤ 300 ms after navigation on JVM/Robolectric; tiles load independently (one slow source does not block others).

### 12. Dependencies
W04, W05, W07 (and W08 for events if merged).

### 13. Edge cases
First run (all empty); one source failing; Demo mode; 2.0× font; landscape phone.

### 14. Failure behaviour
A failed tile shows unavailable with retry; the others render.

### 15. Testing requirements
Parity tests per tile; empty and failure states; deep links. Existing `NavigationAndShellTest` dashboard assertions updated with reasons.

### 16. Visual verification requirements
Baselines: first run, populated, partial failure, Demo, at Compact, Expanded and Large; font 1.0 and 2.0.

### 17. Acceptance criteria
1. Dashboard shows no fixture data outside Demo mode (test).
2. Every tile's numbers match their source (tests).
3. Every tile deep-links correctly (tests).
4. `10 §3` row #1 passes on JVM/Robolectric.

### 18. Explicit exclusions
No new metrics or engines. No customization beyond tile order.

### 19. Documentation updates
`05 §2` row 1; delivery record.

### 20. Final evidence report
Per `09 §5`.
