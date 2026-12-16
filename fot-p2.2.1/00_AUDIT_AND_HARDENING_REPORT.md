# FOT P2.2.1 — Post-Merge Hardening, Integration & Production-Readiness Audit

Date: 2026-12-16
Repository: `hamahasan441-png/FOT`
Canonical starting `main`: `345c6a36c176e97bbbc50b44d35f283039329eca` (merge commit of PR #4, tree `6509c22335441e0f0c441a6da22ff3c8e8e10dff`).
Hardening branch: `fix/p2-2-1-integration-hardening`.
P2.2 PR: https://github.com/hamahasan441-png/FOT/pull/4 (merged; no human reviews were recorded; one bot comment only).
Main CI at start: run [49852742473](https://github.com/hamahasan441-png/FOT/actions/runs/49852742473) = `success`.
Hardening PR: https://github.com/hamahasan441-png/FOT/pull/5 (open; not auto-merged).

This phase is hardening only. It does not start P2.3, does not add live trading, does not add a live data provider, does not add an external AI provider, and does not resolve any D13 decision. All 20 D13 decisions remain **UNDECIDED**.

## 1. Independent architecture audit (source-based)

| Capability | Runtime path | Classification |
|---|---|---|
| Live Chart | `QuantOsScreen` → `ChartTerminalScreen` / `TerminalController` shared chart state | IMPLEMENTED AND INTEGRATED (existing P2.1 chart; synthetic/historical data only) |
| Historical Replay | `ReplayStrategySession` → `SharedExecutionEngine` prefix runs | IMPLEMENTED AND INTEGRATED (candle replay only; tick replay NOT CONFIGURED) |
| Backtest Lab | `BacktestLabEngine` → `SharedExecutionEngine` | IMPLEMENTED AND INTEGRATED |
| Strategy Evaluation / Strategy Lab | `AutonomousController` → `StrategyVersionStore` / `HypothesisEngine` | IMPLEMENTED AND INTEGRATED; manual evidence forms are PARTIALLY INTEGRATED (pipeline-driven) |
| Walk-Forward | `WalkForwardOptimizer` → `SharedExecutionEngine` | IMPLEMENTED AND INTEGRATED |
| Simulated Paper Trading | `AutonomousController` → `PaperTradingEngine` → `RiskEngine` + `PaperTradingStore` | IMPLEMENTED AND INTEGRATED; SIMULATED ONLY; risk policy is not user-editable in UI (PARTIALLY INTEGRATED) |
| Hypothesis & Learning | `HypothesisEngine`, `ImmutableExperimentStore`, `LearningStore`, `ContinuousLearningPipeline` | IMPLEMENTED AND INTEGRATED; deterministic rule-based intelligence only (not an LLM) |
| 23 AI roles / critic | `AiIntelligenceEngine`, `AdversarialCriticEngine` | IMPLEMENTED AND INTEGRATED; deterministic bounded roles; external AI provider NOT CONFIGURED |
| Template OS | `TemplateOsService` → `ChartTemplateRepository`; P2.1 `ChartTemplatesScreen` editor | IMPLEMENTED AND INTEGRATED; create/edit/duplicate/delete/import/export remain in the P2.1 editor |
| Quant OS UI | 9 destinations, 4 modes, shared `TerminalController` state | IMPLEMENTED AND INTEGRATED; research actions run synchronously (PARTIALLY INTEGRATED) |
| Live market data / broker / order flow / macro / cross-asset / backend | none | NOT CONFIGURED by design |
| On-device UI, emulator, FPS/memory/performance | none available in this environment | NOT TESTED |

## 2. Defects discovered and fixed (test-first)

| ID | Defect | Fix | Regression test |
|---|---|---|---|
| D1 | `RiskEngine` accepted invalid policy thresholds (`maxExposurePct`/`minRiskReward` NaN or Infinity, `maxDailyLossPct`/`maxDrawdownPct` > 100, negative drawdown input) and could return PASS. | Explicit UNKNOWN checks for every threshold and cost input; skip dependent checks when policy is invalid; policy version `fot-risk-engine-2.2.1`. | `HardeningRiskTest.invalid_policy_thresholds_never_pass` |
| D2 | `RiskEvaluation.approvedForSimulatedPaper` treated WARNING as approved; `PaperRiskPolicy.allowWarningEntries` defaulted to `true`. | Only exact PASS is approved by default; WARNING entries require explicit opt-in; default `allowWarningEntries = false`; policy version `fot-paper-risk-policy-2.2.1`; thresholds validated in `init`. | `HardeningRiskTest.warning_is_not_approved_by_default_and_valid_input_still_passes`, `HardeningRiskTest.paper_risk_policy_validates_thresholds_and_defaults_to_strict_warning_handling`, `PaperHardeningTest.paper_risk_policy_version_is_recorded_and_restored` |
| D3 | `PaperTradingEngine` partial-fill stop/target exit set `pendingAfterBar` but never assigned it to `pendingExit`, so the remainder was not exited at the next bar open. | Schedule `pendingExit` after a partial stop/target fill and cancel any unfilled entry remainder; dead branch removed. | `PaperHardeningTest.partial_stop_exit_schedules_remainder_at_next_bar_open_and_matches_shared_kernel`, `PaperHardeningTest.partial_target_exit_schedules_remainder_at_next_bar_open_and_matches_shared_kernel` |
| D4 | Paper fill risk sizing used the current bar close (`markEquity(bar)`) at bar-open fills, a look-ahead leak; partial-fill remainder ignored existing exposure and remaining risk budget; cost estimates were always zero; drawdown/daily PnL used stale/aggregate values. | `baseRiskInput` takes explicit `markPrice` (bar open for fills, bar close for close-of-bar decisions), `existingExposure`, current drawdown/daily PnL, and spread/slippage/commission/swap estimates; remainder re-checks total risk and exposure with a second evaluation. | `PaperHardeningTest.partial_fill_remainder_uses_bar_open_equity_not_future_bar_close`, `PaperHardeningTest.partial_fill_remainder_counts_existing_exposure`, `PaperHardeningTest.paper_cost_estimates_can_block_an_entry`, `CrossEngineParityTest.paper_engine_is_point_in_time_and_ignores_future_candle_changes` |
| D5 | `RiskEngine` ignored commission and slippage cost estimates; `ExecutionCosts`/`PositionManagement` accepted non-finite values (e.g. Infinity). | Added `commissionCostEstimate` and `slippageCostEstimate` to `RiskInput` and included them in `COST_RATIO`; finite validation in `ExecutionCosts` and `PositionManagement`; `SharedExecutionEngine` rejects invalid risk percentage/equity. | `HardeningRiskTest.commission_and_slippage_costs_are_checked_against_expected_reward`, `HardeningRiskTest.execution_cost_and_position_management_models_reject_non_finite_values` |
| D6 | Paper snapshot restore checked only strategy/symbol/timeframe/schema; it ignored template/version/data source/cost model/position management/risk policy and did not validate semantic corruption (negative position, duplicate IDs, counters behind records, non-finite values). | Added `validateRestoredSnapshot`; snapshot stores `riskPolicy`, `costs`, `positionManagement` (nullable for backward compatibility); mismatches or corruption start a fresh session with a warning; engine validates candle ordering/OHLC/equity/strategy risk. | `PaperHardeningTest.restore_rejects_semantically_corrupt_or_mismatched_snapshots`, `PaperHardeningTest.paper_engine_rejects_unordered_or_invalid_candles_and_invalid_equity`, `P22HardeningControllerTest.paperSessionRestoresAcrossRestartAndReportsSymbolTimeframeMismatch` |
| D7 | Closed trade `quantity`/`initialRiskAmount`/`rMultiple` used intended order size even when only part of the order filled and the remainder was cancelled. | Use actual filled entry quantity and actual initial risk in both `SharedExecutionEngine` and `PaperTradingEngine`; open-position snapshot R uses actual filled risk. | `PaperHardeningTest.partial_fill_remainder_counts_existing_exposure`, existing partial-fill tests |
| D8 | `HypothesisEngine` included the run clock in `createdAtEpochMs`, so rerunning the same frozen hypothesis at a later time produced a different hash under the same experiment id (`Rejected`), and `LearningStore.saveResult` returned `RESULT_IMMUTABLE`; experiment id did not include the configuration fingerprint. | Experiment id includes config fingerprint; `createdAtEpochMs` derives from the frozen hypothesis timestamp; reruns return `AlreadyExists`; changed config gets a new id. | `HypothesisHardeningTest.rerunning_same_hypothesis_at_a_later_clock_is_idempotent_and_config_changes_get_new_ids` |
| D9 | `ContinuousLearningPipeline` recreated derived hypotheses with the new clock on rerun, causing immutable hypothesis/result conflicts; risk review treated WARNING as passed. | Reuse stored frozen hypothesis by id; risk review passes only exact PASS (consistent with the adversarial critic). | `HypothesisHardeningTest.pipeline_rerun_with_later_clock_is_idempotent_and_reuses_frozen_hypothesis` |
| D10 | `AutonomousOrchestrator.runHypothesis` ignored `HYPOTHESIS_IMMUTABLE` and could run an altered hypothesis under a stored id. | Use the stored frozen hypothesis when the id already exists. | `P22HardeningControllerTest.orchestratorRunsFrozenHypothesisAndReportsActionErrors` |
| D11 | `ChartTemplateRepository.importTemplate` preserved `isBuiltIn = true` for crafted JSON with a non-conflicting id, and `save` could create a new built-in template. | Imports always force `isBuiltIn = false`; `builtin.*` ids are renamed to `user.*`; `ai.draft.*` ids are rejected as reserved; `save` cannot create new built-ins. | `TemplateHardeningTest.imported_template_cannot_become_builtin_or_use_reserved_namespaces`, `TemplateHardeningTest.imported_builtin_looking_template_is_preserved_as_user_template_with_history` |
| D12 | `JsonFileStore` deleted the old file before renaming the temp file, leaving a crash window with no file. | Atomic `Files.move` with `REPLACE_EXISTING` + `ATOMIC_MOVE` fallback; fallback write retained. | Existing persistence/restart tests (`PaperTradingTest`, `AiLearningTest`, `TemplateOsTest`) |
| D13 | Paper controller silently discarded a saved session for a different symbol/timeframe without saying so; UI action exceptions were swallowed. | Explicit mismatch/restore warning message; `reportActionError` surfaces failures in the UI message. | `P22HardeningControllerTest.paperSessionRestoresAcrossRestartAndReportsSymbolTimeframeMismatch`, `P22HardeningControllerTest.orchestratorRunsFrozenHypothesisAndReportsActionErrors` |
| D14 | No cross-engine parity tests for Backtest Lab, Replay, Shared kernel and Paper Trading on identical inputs; no replay/backtest divergence regression for partial-fill exits. | Added parity tests comparing economic trade fields, replay step/seek/prefix consistency, point-in-time replay and paper future-perturbation checks. | `CrossEngineParityTest` (4 tests) |
| D15 | Promoted strategy snapshots hardcoded `fot-risk-engine-2.2.0`; `SharedExecutionResult.ENGINE_VERSION` and walk-forward report version stayed `2.2.0` after execution accounting changed. | Promoted snapshots use `RiskEngine.POLICY_VERSION`; execution engine version is `fot-shared-execution-2.2.1`; walk-forward report version is `fot-walk-forward-2.2.1`. | `AiLearningTest.strategy_versions_are_immutable_gated_and_only_promoted_by_explicit_human_approval`; `HypothesisHardeningTest.rerunning_same_hypothesis_at_a_later_clock_is_idempotent_and_config_changes_get_new_ids` |
| D16 | `ChartTemplateRepository.save` still allowed promoting an existing user template to built-in, saving a user template with a `builtin.*` id, or saving a template with a reserved `ai.draft.*` id. | `save` rejects promotion, `builtin.*` user ids and `ai.draft.*` ids with `BUILTIN_READ_ONLY` / `RESERVED_ID`; legitimate edits of factory built-ins still work. | `TemplateHardeningTest.imported_template_cannot_become_builtin_or_use_reserved_namespaces` |
| D17 | Snapshot validation accepted accounting-inconsistent state (balance/equity/high-water mark/daily-start-equity mismatches), zero-quantity open positions and exposure inconsistent with the open position. | Added account identity checks, positive daily start equity, high-water mark >= equity, positive position quantity within intended quantity, and open-exposure consistency with the last processed close. Valid pending and open snapshots still restore. | `PaperHardeningTest.restore_rejects_semantically_corrupt_or_mismatched_snapshots` |
| D18 | Hypothesis config fingerprint omitted candidate strategy definitions, initial equity, engine version, multi-timeframe dataset fingerprints and template configuration; `PaperRiskPolicy` accepted any non-blank version label. | Fingerprint now includes all those inputs; `PaperRiskPolicy` requires `version == CURRENT_VERSION`; thresholds remain persisted and compared on restore. | `HypothesisHardeningTest.rerunning_same_hypothesis_at_a_later_clock_is_idempotent_and_config_changes_get_new_ids`; `HardeningRiskTest.paper_risk_policy_validates_thresholds_and_defaults_to_strict_warning_handling` |

## 3. Risk policy review and justification

- **Default exposure policy (`maxExposurePct = 1000.0`)**: kept as the documented P2.2 default for a single-symbol simulated research session. It is explicit, validated (finite and > 0), versioned, and shown in the Paper Trading UI and snapshot. It is not a live-risk limit and no live execution exists. Callers can set a tighter limit; tests cover 22% and 25% limits.
- **Warning-entry behavior**: changed from `allowWarningEntries = true` to `false` by default. WARNING is not PASS; a new simulated entry now requires an explicit policy opt-in. The existing opt-in test (`allowWarningEntries = true`) still passes, and the strict test (`false`) blocks entries. `RiskEvaluation.approvedForSimulatedPaper` now returns true only for PASS.
- **Policy versioning**: `RiskEngine.POLICY_VERSION = "fot-risk-engine-2.2.1"`; `PaperRiskPolicy.CURRENT_VERSION = "fot-paper-risk-policy-2.2.1"`; every `PaperDecision` records `riskPolicyVersion`; snapshots persist the policy and compare it on restore; promoted snapshots use the shared risk policy constant; execution engine versions are `fot-shared-execution-2.2.1` and `fot-walk-forward-2.2.1`.
- **Invariants verified**: UNKNOWN never PASS; BLOCKED never opens a simulated position; invalid inputs never silently become safe defaults; thresholds are explicit, validated, versioned and auditable; no safety policy was relaxed.

## 4. Paper trading reliability

Verified by tests: account state, equity curve, open positions, pending entry/exit orders, partial fills, closed trades, decisions, journal, audit history, pause state, strategy/template versions, risk policy/cost/position-management assumptions. Restart tests cover pause/resume, pending cancellation after restart, completed-session reload with no duplicate processing, corrupt JSON, unsupported schema, semantic corruption and mismatched template/data/cost/policy. The engine has no brokerage interface and never submits real orders.

## 5. Replay / backtest integration

- Backtest Lab, Replay, Shared kernel and Paper Trading use the same causal strategy evaluator, regime classifier, cost model and trade model.
- Parity test on identical inputs (partial exit at 1R, breakeven, stop exit) matches direction, indices, prices, quantity, risk, costs, net PnL, R multiple, exit reason, ambiguity flag, duration, regime and partial-exit flag across Backtest Lab, Replay and Paper.
- Replay step/seek/prefix and truncated-series tests confirm no future candle access; paper future-perturbation test confirms point-in-time decisions.
- Intrabar assumptions remain explicit: OHLC only, stop-first when both stop and target are touched, ambiguous flag set; no tick-level accuracy is claimed.

## 6. Template preservation

- User templates, built-in defaults, drawings and active configuration are preserved. Imports cannot become built-in; built-in namespace ids are renamed to user namespace; AI draft namespace is reserved and isolated. `save` cannot promote user templates to built-in or place user templates in reserved `builtin.*` / `ai.draft.*` namespaces; factory built-in edits still work.
- Existing tests cover create/edit/duplicate/delete, import/export, schema migration, history, undo/rollback, AI draft isolation, explicit apply, restart persistence, invalid imports, duplicate IDs and corrupt files. No hard artificial template limit was introduced.

## 7. Security and honesty audit

- No secrets, tokens or private keys in production sources, resources or workflows (Phase 2/2.1/2.2 guard scans PASS).
- No broker/live-trading SDK coordinates or order-execution entry points; paper trading is simulated only.
- Synthetic data is labelled synthetic; historical data is not labelled live; no fake ticks, order book or exchange volume; external AI provider `NOT CONFIGURED`; live data `NOT CONFIGURED`.
- All 20 D13 decisions remain UNDECIDED.

## 8. Performance and device status

- Emulator, device and system images are not available in this environment. On-device phone/tablet layout tests, accessibility device checks, FPS, memory, chart rendering, scrolling and interaction latency are **NOT TESTED**. No performance claim is made.
- Robolectric phone/tablet screenshot tests pass (existing 13 P2.2 screenshots and all app screenshot tests).

## 9. Remaining limitations

See `03_KNOWN_LIMITATIONS.md`. Key items: no device/emulator/performance testing; research actions run synchronously; candle replay only; no live data, broker, external AI, order flow, macro, cross-asset feed or backend; paper risk policy is not user-editable in UI; paper sessions are bound to symbol/timeframe/strategy and a mismatch starts fresh with a warning; local JSON stores are not encrypted at rest (synthetic research data only); old snapshots without policy/cost fields restore with current engine assumptions.

## 10. Verdict

**CONDITIONAL GO** for the P2.2.1 hardening PR ([#5](https://github.com/hamahasan441-png/FOT/pull/5)): code, unit/integration/screenshot tests, lint, APK builds and all phase guards pass locally; PR CI run [49865297217](https://github.com/hamahasan441-png/FOT/actions/runs/49865297217) completed `success` on final code commit `49424c82a11291112d51a0e5fd15b13fe7551828`. A human must still review and merge the PR. Conditions/limitations: on-device/emulator and performance testing remain NOT TESTED; live data, brokerage, external AI and other external providers remain NOT CONFIGURED by design. No P2.3 work was started.
