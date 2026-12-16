# FOT P2.2.2 — Independent Architecture Audit

- **Audit date:** 2026-12-16
- **Baseline:** `main` at `2f1f26eef188b9e62f0ac0dc35135ba260f22419` (merge of PR #5, P2.2.1)
- **Scope:** Real source code in `:core:autonomous`, `:feature:autonomous`, `:core:charts`, `:core:strategy`, `:core:indicators`, `:core:marketdata`, `:core:intelligence`, `:feature:workspace`, `app`, and module build files.
- **Method:** Static code audit with direct file and line inspection. This auditor did not run Gradle commands or change code. The main P2.2.2 runs Phase C and Phase J tests.
- **Result:** 8 verified findings (2 High, 4 Medium, 2 Low) and no Critical defect found in this audit. Verified areas are listed at the end.

## Findings summary

| ID | Severity | Status | Title |
|---|---|---|---|
| A-01 | High | VERIFIED | Partial-fill remainder risk check double-counts existing exposure |
| A-02 | Medium | VERIFIED | Paper `maxDrawdownPct` reports current drawdown, not maximum drawdown |
| A-03 | High | VERIFIED | Heavy research and paper actions run synchronously on the Compose main thread |
| A-04 | Medium | VERIFIED | Paper engine duplicates the shared execution state machine |
| A-05 | Medium | VERIFIED | Single paper session file is overwritten after a symbol/timeframe mismatch |
| A-06 | High | VERIFIED | Template persistence can lose user templates and ignores write failure |
| A-07 | Medium | VERIFIED | Paper decisions bind a hardcoded template, not the active chart template |
| A-08 | Low | VERIFIED | Chart analysis/SMC/order-flow caches grow without eviction per replay prefix |

---

## A-01 — Partial-fill remainder risk check double-counts existing exposure

- **Severity:** High
- **Status:** VERIFIED
- **File and lines:**
  - `core/autonomous/src/main/kotlin/com/fot/core/autonomous/paper/PaperTradingEngine.kt:659-674`
  - `core/autonomous/src/main/kotlin/com/fot/core/autonomous/ai/RiskEngine.kt:166-176`
  - `core/autonomous/src/test/kotlin/com/fot/core/autonomous/PaperHardeningTest.kt:187-205`
- **Reproduction steps:**
  1. Use the fixture in `partial_fill_remainder_counts_existing_exposure`: initial equity 100,000; strategy risk 1%; entry bar open 106; 5% stop at 100.7; partial fill is 50% of 188.68 units (10% notional exposure).
  2. Set `PaperRiskPolicy(maxExposurePct = 25.0, allowWarningEntries = true)`.
  3. Run 7 bars. Then process bar 7 (open 106) for the remaining 94.34 units.
  4. Expected correct total exposure: 10% existing + 10% add-on = 20%, which is inside the 25% limit. Actual code cancels the order with `BLOCKED` and reports about 30% exposure.
- **Root cause:** Line 662 calls `RiskEngine.evaluate` with `requestedQuantity = null` and `existingExposure = 10,000`. With `requestedQuantity = null`, `RiskEngine` sizes a full recommended position (about 20,000 notional) and then line 172 of `RiskEngine` adds `openExposure`, giving 30,000 (30%). Line 672 repeats the error: it passes `requestedQuantity = pos.quantity + addQty` (total position) **and** `existingExposure = pos.quantity * bar.open`. The existing test asserts the wrong outcome and therefore hides the defect.
- **Impact:** Valid partial-fill remainders are cancelled when the combined position is inside the exposure limit. Risk state, exposure percentage and paper/backtest parity become wrong for partial fills under exposure limits. The test suite gives false confidence for this path.
- **Proposed correction:** Use one consistent exposure calculation. Prefer evaluating the total target position (`requestedQuantity = pos.quantity + addQty`, `openExposure = 0`) or the incremental add-on (`requestedQuantity = addQty`, `openExposure = existingExposure`). Do not pass both total quantity and existing exposure. Use the same convention for the pre-check and the final check.
- **Test proving the correction:** Change `partial_fill_remainder_counts_existing_exposure` to assert that the remainder fills under a 25% limit (total 20%). Add a second case with `maxExposurePct = 15.0` where 10% existing + 10% add-on exceeds 15% and the remainder is cancelled with `RiskState.BLOCKED`. Add a parity assertion against `SharedExecutionEngine` for the allowed case.

## A-02 — Paper `maxDrawdownPct` reports current drawdown, not maximum drawdown

- **Severity:** Medium
- **Status:** VERIFIED
- **File and lines:** `core/autonomous/src/main/kotlin/com/fot/core/autonomous/paper/PaperTradingEngine.kt:1450-1468`
- **Reproduction steps:**
  1. Run a paper session whose marked equity first rises from 100,000 to 110,000 (high-water mark).
  2. Let equity fall to 99,000 (true drawdown 10%).
  3. Let equity recover to 105,000.
  4. Read `summary().maxDrawdownPct` or `snapshot().account.maxDrawdownPct`. Actual value is `(110000 - 105000) / 110000 = 4.55%`. The peak-to-trough maximum was 10%.
- **Root cause:** Line 1453 computes current drawdown `dd = (hwm - eq) / hwm`. Line 1465 writes that value directly to `account.maxDrawdownPct` instead of keeping the maximum of the previous value and `dd`. `PaperEquityPoint.drawdownPct` is also current drawdown, which is acceptable for a curve point, but `maxDrawdownPct` loses the historical maximum on recovery.
- **Impact:** Paper session summaries, paper-forward evidence and UI risk display understate the worst drawdown after any recovery. Saved snapshots also keep the understated value.
- **Proposed correction:** Keep `maxDrawdownPct = maxOf(account.maxDrawdownPct, dd)` in `PaperAccountState`. If a current drawdown value is needed, add a separate field or derive it from the equity curve; do not reuse the `maxDrawdownPct` name for current drawdown.
- **Test proving the correction:** Build a candle sequence with a new high followed by a drop, recovery and no larger drop later. Assert `summary().maxDrawdownPct` equals the peak-to-trough value and does not decrease after recovery. Also assert restore keeps the maximum.

## A-03 — Heavy research and paper actions run synchronously on the Compose main thread

- **Severity:** High
- **Status:** VERIFIED
- **File and lines:**
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantOsScreen.kt:52-61`
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantScreens.kt:150-152, 372-374, 589`
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/QuantScreens2.kt:293-295`
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/AutonomousController.kt:198-245, 444-449`
  - `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/TerminalController.kt:688-731`
  - `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartPaneView.kt:154-160`
- **Reproduction steps:**
  1. Open Quant OS on a slow device or with a larger candle series (the controller is not limited to 240 bars).
  2. Tap "Run Walk-Forward", "Run continuous learning cycle", "Run to end", or "Run Backtest Lab".
  3. The `onClick` handler calls `runAction`, which sets `busy = true`, calls the full synchronous backend function, then sets `busy = false`, all before returning to the frame loop. The "Working…" label cannot be drawn while the call runs.
  4. The same composition path also calls `analysisFor`, `smcEvidenceFor` and `indicatorResult` directly while chart panes compose.
- **Root cause:** `runAction` does not switch to a background dispatcher and does not use a coroutine scope. `AutonomousController` methods are blocking functions. `TerminalController.runBacktest`/`runWalkForward` are also blocking. The code comment at `QuantOsScreen.kt:53-54` records this as a known limitation, but it is still a real main-thread blocking defect.
- **Impact:** UI freeze and ANR risk on slower hardware or larger inputs. The busy indicator is ineffective. No progress or cancellation is possible. Repeated paper "Run to end" also calls full snapshot JSON persistence per bar (see A-04 and A-05).
- **Proposed correction:** Add an injected coroutine scope/dispatcher for research actions (default `Dispatchers.Default` for pure computation, state writes on main). Make controller actions suspend or start background jobs, expose busy/progress state, serialize actions with a mutex/flag, and keep UI state updates on the main dispatcher. Keep the pure core unchanged. Add cancellation checks between bars/windows where practical.
- **Test proving the correction:** Unit test with an injected test dispatcher: start `runBacktest`/`runWalkForward`/`runPaperToEnd`; assert the call returns before the computation finishes, `busy` is true during the job, state updates arrive on the test main dispatcher, and a second action is rejected while busy. A Compose UI test can assert the busy indicator is visible during a controlled fake action.

## A-04 — Paper engine duplicates the shared execution state machine

- **Severity:** Medium
- **Status:** VERIFIED
- **File and lines:**
  - `core/autonomous/src/main/kotlin/com/fot/core/autonomous/paper/PaperTradingEngine.kt:600-975, 977-1350`
  - `core/autonomous/src/main/kotlin/com/fot/core/autonomous/execution/SharedExecutionEngine.kt:242-580`
- **Reproduction steps:**
  1. Compare `PaperTradingEngine.stepNext`, `tryFillEntry`, `addEntryFill`, `closeQuantity`, `finalizeTrade`, `fillFraction`, `computeStop` and `computeTarget` with `SharedExecutionEngine.run` and its nested fill/close functions.
  2. The same fill-price, bracket, partial-fill, stop-first, partial-exit, breakeven, ATR trailing, swap and forced-close rules exist twice. The exposure drift in A-01 exists only in the paper copy.
- **Root cause:** P2.2 added a separate paper execution implementation to attach decisions, risk checks, journal entries and audit records, instead of wrapping or extending the shared execution kernel. The shared kernel is used by Backtest Lab and Replay, while Paper Trading uses a parallel state machine.
- **Impact:** Fixes and rule changes must be applied twice. The two engines can diverge in risk sizing, exposure checks, partial fills, costs or exit ordering. A-01 is an example of divergence in the paper copy. This conflicts with the requirement to avoid duplicate implementations or parallel engines.
- **Proposed correction:** Extract the common execution state machine/helpers (or use `SharedExecutionEngine` as the fill/trade source and add a paper layer for pre-trade risk, decisions, orders, journal and persistence). Keep the existing paper API and records stable. If full refactoring is too large for P2.2.2, move the duplicated sizing/exposure/close helper logic into one shared internal utility and cover it with parity tests. Record the remaining duplication as a known limitation.
- **Test proving the correction:** Add deterministic parity tests for: partial-fill entry with exposure limits, partial stop/target remainder across bars, planned partial exit, breakeven and trailing stop, and exit with latency. Compare entry, exit, quantity, stop, target, fees, slippage and final P&L between paper, backtest and replay with identical inputs.

## A-05 — Single paper session file is overwritten after a symbol/timeframe mismatch

- **Severity:** Medium
- **Status:** VERIFIED
- **File and lines:**
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/AutonomousController.kt:407-430, 476-488`
  - `core/autonomous/src/main/kotlin/com/fot/core/autonomous/paper/PaperTradingEngine.kt:349-403` (single `paper_session.json` store)
- **Reproduction steps:**
  1. Start a paper session on EURUSD 1H and process some bars. `paper_session.json` now holds that session.
  2. Change the chart to GBPUSD 1H and tap "Start / Load session". Lines 411-414 detect the mismatch and create a fresh GBPUSD engine.
  3. Tap "Step 1 bar" (or pause). The engine calls `onSnapshot`, which saves the fresh session to the same `paper_session.json` file (line 419).
  4. Change the chart back to EURUSD and load. The old EURUSD session is gone.
- **Root cause:** The app keeps one `paper_session.json` path and one in-memory engine. The mismatch branch does not archive or separate the previous snapshot. The next `persist()` overwrites the old file. There is no multi-session key or warning that the old snapshot will be replaced.
- **Impact:** Switching chart symbol or timeframe can destroy the previous simulated session history. This conflicts with the P2.2.2 rule to preserve existing session snapshots and history.
- **Proposed correction:** Store sessions by symbol/timeframe key (or archive the previous snapshot before saving a mismatch/start action). Keep a clear message when a fresh session starts; only overwrite the old session on explicit reset. Add a test for EURUSD -> GBPUSD -> EURUSD restore.
- **Test proving the correction:** Controller test with `persist = true`: run/step EURUSD session, switch chart to GBPUSD, start/load and step, switch back to EURUSD, start/load, and assert the EURUSD snapshot, trades and bar index are restored.

## A-06 — Template persistence can lose user templates and ignores write failure

- **Severity:** High
- **Status:** VERIFIED
- **File and lines:**
  - `core/charts/src/main/kotlin/com/fot/core/charts/template/ChartTemplates.kt:444, 462-483, 488-503, 608-635, 707-731`
  - `core/autonomous/src/main/kotlin/com/fot/core/autonomous/template/TemplateOs.kt:102-113, 227, 262-267, 295-300`
- **Reproduction steps:**
  1. Put a user template in `chart_templates.json`, then corrupt the JSON file (or write an unsupported/corrupt record). On startup `ChartTemplateRepository.loadFromFile` catches the error at lines 465-469 and keeps only built-ins. No backup copy is made.
  2. Create, edit or import any template. `save()` (line 633-634), `duplicate()` and `importTemplate()` update the in-memory map and call `persist()`. The return value is ignored. `persist()` writes `templates.values`, which now has only built-ins plus the new change, over the original file. Recoverable user templates are lost.
  3. Separately, if the disk write fails, `persist()` returns `false`, but `save()` still returns `TemplateOutcome.Ok` and the UI reports success. `TemplateOsService.persist()` only sets a warning string at line 298 and callers do not roll back history or report a failed template save.
  4. `TemplateOsService` keeps history snapshots in `template_os.json`, but its `init` (lines 102-113) never restores missing user templates from that history back into the repository.
- **Root cause:** The template repository treats corrupt files as empty user libraries without quarantine. It mutates memory before persistence and does not check the write result. The Template OS history is not used for recovery of the repository library.
- **Impact:** User templates are critical assets. A corrupt or unreadable file can lead to silent loss of all user templates after the next template action. A failed write can look successful and disappear after restart. This conflicts with Phase F requirements.
- **Proposed correction:** Before replacing an unreadable/newer-schema template file, copy or rename it to a timestamped `.corrupt`/backup file. When the repository has no user templates but Template OS history has user templates, restore the latest valid snapshot for each id (without overwriting built-ins). Make `save`, duplicate, delete, import and Template OS history operations check `persist()` and roll back the in-memory change on failure, returning a clear error. Use atomic replace (`Files.move` with `ATOMIC_MOVE`) consistently. Add tests for corrupt-file recovery and unwritable-file failure.
- **Test proving the correction:** Repository test: write user template, corrupt file, construct new repository + TemplateOsService, assert warning, backup file exists and user template is restored from history. Persistence-failure test: point the file at an unwritable path, call `save`, assert `TemplateOutcome.Error` and in-memory library unchanged.

## A-07 — Paper decisions bind a hardcoded template, not the active chart template

- **Severity:** Medium
- **Status:** VERIFIED
- **File and lines:**
  - `feature/autonomous/src/main/java/com/fot/feature/autonomous/AutonomousController.kt:407-420, 476-482`
  - `core/autonomous/src/main/kotlin/com/fot/core/autonomous/orchestration/AutonomousOrchestrator.kt:451-480`
- **Reproduction steps:**
  1. Select a non-default template (for example `builtin.ict_pro`) on the chart.
  2. Start a simulated paper session and process a bar.
  3. Read `snapshot().templateId` or any `PaperDecision`/`PaperJournalEntry` template field. The record shows `builtin.quant_flow` and version `v1`, not the active chart template.
- **Root cause:** `AutonomousController.startOrLoadPaperSession` and `paperReset` call `createPaperEngine` without `templateId`/`templateVersion`. `createPaperEngine` defaults to `"builtin.quant_flow"` and `"v1"`. The engine therefore records a fixed template identity for every chart state.
- **Impact:** Paper decisions and journal records do not match the chart template that the user sees. Snapshot restore validates against the same fixed template, so it does not detect the real chart/template context. Template/strategy binding evidence is inaccurate.
- **Proposed correction:** Pass the active chart template id and schema/version identity from `TerminalController` into paper engine creation and snapshot validation. If the paper engine intentionally uses a fixed research template, rename/label it as the paper research template and show that in the UI so it is not confused with the active chart template. Add a test that starts paper trading while a different template is active and checks the recorded template id.
- **Test proving the correction:** Controller test: apply `builtin.ict_pro`, start/step paper session, assert `snapshot().templateId == "builtin.ict_pro"` (or the explicitly chosen paper template) and decisions/journal use the same id. Restore after a different active template either succeeds with the recorded template or gives an explicit warning, per the chosen policy.

## A-08 — Chart analysis/SMC/order-flow caches grow without eviction per replay prefix

- **Severity:** Low
- **Status:** VERIFIED
- **File and lines:**
  - `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/TerminalController.kt:126, 130-132, 387-390, 448-478`
  - `feature/workspace/src/main/java/com/fot/feature/workspace/terminal/ChartPaneView.kt:154-160`
- **Reproduction steps:**
  1. Enter replay mode on a 240-bar series and step through bars.
  2. `analysisFor`, `smcEvidenceFor` and `orderFlowFor` build cache keys with the visible candle count/time and insert a new map entry for every step. No code removes entries from these maps.
  3. Repeat for several symbols/timeframes. Old entries remain in memory for the whole app session. The same calls run during chart composition and can trigger heavy recomputation when the key is new.
- **Root cause:** The four caches are plain `HashMap` objects with no size bound or invalidation path. The chart composable requests indicator, analysis and SMC results directly during composition.
- **Impact:** Memory grows with replay steps, symbols, timeframes and indicator parameter changes. Cache misses during replay recompute analysis/SMC on the main thread and add jank (related to A-03). Current demo data keeps the per-session growth moderate, so severity is Low.
- **Proposed correction:** Replace these caches with a small bounded LRU (or clear per symbol/timeframe when replay exits), and compute heavy analysis off the main thread or precompute once per replay step. Keep chart rendering data-only in composition.
- **Test proving the correction:** Controller test: step through replay and a second symbol, then assert cache size stays at or below the configured bound and a previously visited replay index still returns the same analysis result. Performance test can measure recomputation count.

---

## Areas verified without a defect in this audit

| Area | Status | Evidence |
|---|---|---|
| Module dependency graph has no cycle | VERIFIED | `settings.gradle.kts` lists modules; build files show `:core:autonomous` -> core model/common/indicators/strategy/marketdata/intelligence/charts; `:feature:autonomous` -> `:feature:workspace` + core; no reverse dependency. |
| Shared domain models | VERIFIED | `MarketSeries`, `StrategySignal`, `SimulatedTrade`, `ExecutionCosts`, `PositionManagement`, `RiskInput`/`RiskEvaluation` are single definitions in `core/autonomous`; Paper, Backtest Lab and Replay import them. |
| Shared strategy evaluation and causal boundary | VERIFIED | `SharedStrategyEvaluator`/`PointInTimeSeries` (`PointInTime.kt:17-111`) are used by `SharedExecutionEngine`, `ReplayStrategySession` and `PaperTradingEngine`. `IndicatorQualityTest.allIndicatorsAreCausalAndPrefixInvariant` exists (line 128). |
| Replay/backtest point-in-time behavior | VERIFIED | `CrossEngineParityTest` checks replay prefix equals shared kernel/backtest prefix and checks mutated future candle does not change replay/paper outputs (lines 139-247). `P22ControllerTest.replayPrefixIsUsedByResearchSeriesAndObserverNeverSeesFutureBars` (line 297) checks controller series and observer bar index. |
| Higher-timeframe observation has no future leak | VERIFIED | `MarketObserver.observe` filters higher-timeframe candles to `openTimeEpochMs + htfMs <= closeTimeMs` (`MarketObserver.kt:465-469`). Passing full 240-bar HTF series from `AutonomousController.higherTimeframes` does not expose future closed bars. |
| Risk engine independence and UNKNOWN handling | VERIFIED | `RiskEngine` is deterministic, has no AI input, gives state precedence BLOCKED > UNKNOWN > WARNING > PASS (`RiskEngine.kt:205-214`), and `RiskEvaluation.isPass`/`approvedForSimulatedPaper` accept only exact PASS (lines 57-61). |
| Version identity consistency | VERIFIED | `RiskEngine.POLICY_VERSION`, `SharedExecutionResult.ENGINE_VERSION`, `PaperRiskPolicy.CURRENT_VERSION`, Walk-Forward report version and promoted snapshot `RiskValidationRecord` use explicit 2.2.1 identifiers; tests cover snapshot/version mismatch rejection. |
| Experiment and strategy-version persistence | VERIFIED | `ImmutableExperimentStore.append` hashes content, refuses changed duplicates, and rolls back on persist failure (`ExperimentStore.kt:110-148`); `StrategyVersionStore` persists version state transitions and active pointers with rollback on failure; definition SHA-256 verified on load. |
| Template overwrite and AI-draft isolation | VERIFIED | `ChartTemplateRepository.save` rejects user promotion to built-in and reserved `builtin.*`/`ai.draft.*` ids (`ChartTemplates.kt:608-625`); `importTemplate` forces user copy and renames conflicts (lines 707-731); AI drafts live in Template OS separate list (`TemplateOs.kt:88-100, 236-257`). |
| Template apply preserves drawings | VERIFIED | `TerminalController.applyTemplate` only updates chart/layout/layers/visual and clears viewports (`TerminalController.kt:630-644`); drawing editors and `FileDrawingStore` are not touched. `ChartTemplateDefaults.apply` preserves pane ids/drawing scope (`ChartTemplates.kt:342-357`). |
| Navigation uses one shared chart state | VERIFIED | `AutonomousController.selectMode` delegates to `TerminalController.setMode`; `activeSeries` reads the shared active pane and replay prefix (`AutonomousController.kt:131-162`). No second chart engine was found. |
| Safe persistence helper | VERIFIED | `JsonFileStore` writes a temp file then atomically moves/replaces and falls back safely on corrupt JSON (`JsonFileStore.kt:37-77`). Gaps are in callers (A-05, A-06), not in the helper. |
| Bounded histories in observer/AI/replay | VERIFIED | `MarketObserver` history limit 64, `AiIntelligenceEngine` log limit 300, `ReplayStrategySession` prefix cache limit 96, `HypothesisEngine.wfoCache` limit 64. Paper and template history limits are not bounded (see A-05/A-06 and Phase H). |
| Coroutine lifecycle in core/app container | VERIFIED | No `GlobalScope`, `runBlocking` or `Thread.sleep` in production main sources. `DefaultAppContainer.applicationScope` uses `SupervisorJob + Dispatchers.IO` and starts background work once (`AppContainer.kt:96-97, 191-192`). UI action blocking is A-03. |
| No hidden duplicate market/SMC/indicator engines | VERIFIED | `IndicatorRegistry`, `SmcDetector`/`StructureAnalyzer`, `RuleEvaluator` and `RegimeClassifier` are the single calculation paths for their domains; `BacktestEngine` (P2.1) and `SharedExecutionEngine` coexist but P2.2 features use the shared engine. |

## Intentional differences and limitations

- Paper Trading intentionally adds pre-trade `RiskEngine` checks, decisions, simulated orders and a journal on top of execution rules. Backtest Lab and Replay intentionally do not apply `PaperRiskPolicy`. Parity means identical fills, costs and trade economics when risk policy allows the same entries; it does not mean forcing paper to ignore risk blocks.
- Chart templates change visual/layout state only. They do not change strategy entry/exit rules.
- This audit is static. Runtime tests for the findings must be added and executed in Phase J. No performance timing or device behavior was measured by this auditor.

## Recommended priority for Phase J

1. **A-06** (template data loss and false save success) — critical user asset protection.
2. **A-01** (wrong exposure rejection and existing test encoding the bug) — paper risk correctness.
3. **A-03** (main-thread blocking) — UI reliability; avoids ANR.
4. **A-02, A-05, A-07** — paper reporting, session preservation and template binding.
5. **A-04, A-08** — reduce duplication and bound caches if scope permits; otherwise document as accepted limitation with tests around the divergence.

## P2.2.2 closure status (Phase J)

| ID | Closure status | Evidence |
|---|---|---|
| A-01 | FIXED | Remainder risk checks use total resulting quantity with zero extra exposure; allowed and blocked partial-fill tests pass, including shared-kernel parity. |
| A-02 | FIXED | `maxDrawdownPct` keeps the peak-to-trough maximum across recovery and restore; tested in `PaperHardeningTest`. |
| A-03 | FIXED for Quant OS action buttons; ACCEPTED LIMITATION (Medium residual) | `QuantOsScreen.runAction` uses `rememberCoroutineScope` and `Dispatchers.Default`, with busy guard and main-thread error handling. Test: `P22UiTest.researchActionRunsOffMainThreadAndCompletesThroughUi`. Legacy live-chart panel buttons still call `TerminalController` functions synchronously; bounded synthetic inputs, device timing NOT TESTED. |
| A-04 | PARTIAL / ACCEPTED LIMITATION | Exposure and partial-fill drift fixed and parity-tested. Paper still owns a separate state machine for decisions, orders, journal and persistence. |
| A-05 | FIXED | Per-symbol/timeframe paper archive files; legacy file is read-only fallback; mismatched archive is preserved; archive load warnings surface. Tests in `P22HardeningControllerTest`. |
| A-06 | FIXED | Corrupt backup, legacy migration, write rollback/`PERSIST_FAILED`, history recovery, built-in protection. Tests in `ChartTemplatesTest` and `TemplateHardeningTest`. |
| A-07 | FIXED | New paper sessions bind the active chart template id and schema version; restored sessions keep recorded template. Test in `P22HardeningControllerTest`. |
| A-08 | ACCEPTED LIMITATION (Low) | Chart caches remain unbounded. Current demo data is bounded to 240 bars; no memory measurement on device. |

Full local run: 444 tests passed, 0 failed (`02_CI_TEST_EVIDENCE.md`). Device validation remains NOT TESTED — BLOCKED (`06_DEVICE_VALIDATION.md`).
