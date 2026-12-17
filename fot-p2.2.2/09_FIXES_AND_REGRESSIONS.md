# FOT P2.2.2 — Fixes and Regression Evidence

Date: 2026-12-16
Base SHA: `2f1f26eef188b9e62f0ac0dc35135ba260f22419`

All tests below ran in the full local test command in `02_CI_TEST_EVIDENCE.md` (444 passed, 0 failed, 0 errors, 0 skipped).

## Verified fixes

| Finding | Severity | Status | Change | Regression tests |
|---|---|---|---|---|
| A-01 / R-03 partial-fill exposure double count | High | FIXED | `PaperTradingEngine.kt`: remainder risk checks use total resulting quantity with `existingExposure = 0.0` for this single-position engine. | `PaperHardeningTest.partial_fill_remainder_within_total_exposure_fills_and_matches_shared_kernel`, `partial_fill_remainder_blocked_when_total_exposure_exceeds_limit`, `partial_fill_remainder_warning_respects_allow_warning_entries` |
| A-02 paper max drawdown | Medium | FIXED | `PaperTradingEngine.kt`: `maxDrawdownPct = maxOf(account.maxDrawdownPct, dd)`. | `PaperHardeningTest.paper_max_drawdown_survives_recovery_and_restore` |
| A-03 heavy Quant OS actions on main thread | High | FIXED for Quant OS actions; residual limitation | `QuantOsScreen.kt`: action buttons run in `rememberCoroutineScope` on `Dispatchers.Default`, return state updates to the main thread, keep the busy guard and report errors. | `P22UiTest.researchActionRunsOffMainThreadAndCompletesThroughUi` |
| A-05 single paper session overwrite | Medium | FIXED | `AutonomousController.kt`: per-symbol/timeframe archive files, read-only legacy fallback, preserve mismatched archives, expose archive warnings. | `P22HardeningControllerTest.paperSessionBindsActiveTemplateAndPreservesArchivePerSymbolTimeframe`, `corruptPaperArchiveIsReportedAsWarningWithoutCrashingRestore`, `paperSessionRestoresAcrossRestartAndReportsSymbolTimeframeMismatch` |
| A-06 template persistence loss / silent failure | High | FIXED | `ChartTemplates.kt`, `TemplateOs.kt`: `.corrupt-*` backup, schema v0/flat legacy migration, write rollback with `PERSIST_FAILED`, history recovery for missing user templates, built-in protection. | `ChartTemplatesTest` new recovery tests; `TemplateHardeningTest` five tests; full `core:charts` and `core:autonomous` suites pass. |
| A-07 paper template binding | Medium | FIXED | `AutonomousController.kt`: paper engine uses active chart template id and schema version; restored session keeps recorded template. | `P22HardeningControllerTest.paperSessionBindsActiveTemplateAndPreservesArchivePerSymbolTimeframe` |
| R-01 new-session exposure default | High | FIXED | `RiskEngine.kt`, `PaperTradingEngine.kt`: default `maxExposurePct = 100.0`; `POLICY_VERSION = fot-risk-engine-2.2.2`; `PaperRiskPolicy.CURRENT_VERSION = fot-paper-risk-policy-2.2.2`. New recommended entry quantity is capped below 80% of the exposure limit when risk-budget size would breach the limit; explicit requested quantities keep strict WARNING/BLOCKED checks. | `HardeningRiskTest.new_session_defaults_to_100_percent_exposure_and_legacy_policy_migrates_explicitly`, `recommended_quantity_is_capped_to_fit_exposure_policy_while_explicit_quantity_keeps_strict_checks`, `P22ControllerTest.paperTradingIsSimulatedPausablePersistentAndRecordsLearning` |
| R-02 legacy snapshot decode / migration | High | FIXED | `PaperRiskPolicy.LEGACY_VERSION`, decode allows current or legacy label; `PaperRiskPolicy.migrate` preserves custom thresholds, migrates old 1000% default to 100%, records explicit `MIGRATION` audit note; engine restores legacy snapshots; restored over-limit session warns, keeps position/history and blocks new entries/exits stay allowed. | `PaperHardeningTest` migration tests, `legacy_session_above_new_limit_warns_blocks_new_entries_and_keeps_position`, `custom_legacy_policy_is_preserved`, `restored_session_above_policy_warns_preserves_position_and_blocks_pending_remainder` |
| R-04 risk evidence policy version | Medium | FIXED | `EvidenceRef.policyVersion` optional field; `ContinuousLearningPipeline` records current version; `StrategyVersionStore.promotedDefinitionSnapshot` preserves stored/reproducible-ref version instead of relabelling. | `AiLearningTest.promoted_snapshot_preserves_evidence_risk_policy_version` |
| R-05 AI WARNING advisory label | Low | FIXED | `AiEngine.kt`: WARNING label is `WARNING_REQUIRES_POLICY_OPT_IN`, not an authorization phrase. BLOCKED and UNKNOWN behavior unchanged. | `AiLearningTest` updated assertion plus existing precedence tests |
| R-06 account identity | Low | FIXED | `PaperEngineSnapshot.accountId` defaults to `local-paper`; restore rejects blank identity. | `PaperHardeningTest` restore validation cases |
| R-07 pending order restore validation | Low | FIXED | `PaperTradingEngine.kt`: reject invalid pending order state/direction/bracket and pending exit without open position. | `PaperHardeningTest` corrupt snapshot cases |
| F-PARITY-01 duplicate legacy terminal backtest/WFO | High | FIXED | New `SharedBacktestAdapter.kt` maps the shared execution kernel result to existing terminal report types; `TerminalController.runBacktest/runWalkForward` use it. `feature:workspace` depends on `core:autonomous`. | `TerminalControllerTest.terminalBacktestAndWalkForwardUseSharedExecutionKernel` compares terminal report trades and WFO engine version with `SharedExecutionEngine`. |

## Accepted limitations after P2.2.2 fixes

These items are documented and are not hidden. They do not include an open Critical defect.

| Item | Severity | Decision | Evidence / impact |
|---|---|---|---|
| A-03 residual live-chart panel actions | Medium residual | ACCEPTED LIMITATION | Quant OS actions are off-main now. The P2.1 Live Chart strategy panel and strategy builder still call `TerminalController.runBacktest/runWalkForward` directly. Inputs are bounded synthetic series, but a slow device can still block during these legacy panel actions. Device timing is NOT TESTED. |
| A-04 duplicated paper state machine | Medium | ACCEPTED LIMITATION | Paper Trading keeps a separate state machine for decisions, risk gates, orders and journal. Exposure/partial-fill drift was fixed and parity tests cover matching cases. Full state-machine merge is deferred. |
| A-08 unbounded chart caches | Low | ACCEPTED LIMITATION | Chart analysis/SMC/order-flow caches have no eviction. Current demo data is small. |
| F-PARITY-02 replay UI not wired | Medium | ACCEPTED LIMITATION | `ReplayStrategySession` is tested in core, but Quant OS has no Replay destination or replay trade overlay. Chart replay truncates candles only. |
| F-PARITY-03 live chart replay indicator cache | Low | ACCEPTED LIMITATION | Indicators are computed on the full series during chart replay; all registered indicators pass prefix-invariance tests. The cache key lacks replay index. |
| F-PARITY-04 paper-only partial-fill risk checks | Medium | INTENTIONAL, DOCUMENTED | Paper keeps stricter risk checks at partial-fill remainders. Allowed cases match shared economics; blocked cases intentionally diverge. |
| F-PARITY-05 candle validation and risk-cap differences | Medium | ACCEPTED LIMITATION | Paper does not call `MarketDataNormalizer` or reject unsupported strategy timeframe directly; paper risk cap (5%) can reduce size versus shared kernel for high-risk strategies. |
| F-PARITY-06 SMC not in strategy DSL | Medium | ACCEPTED LIMITATION | `SmcDetector` is chart evidence only; no duplicate SMC engine exists. SMC execution parity is NOT VERIFIED. |
| F-PARITY-07 missing source bars in aggregation | Low | ACCEPTED LIMITATION | Higher-timeframe aggregation does not flag missing source bars inside a complete bucket. |
| TPL-01 P2.1 editor bypasses Template OS history | Medium | ACCEPTED LIMITATION | Template Studio history does not capture P2.1 editor changes until the next Template OS action. |
| TPL-02 undo/rollback not re-applied to active chart | Medium | ACCEPTED LIMITATION | Template Studio undo/rollback updates the library but does not re-apply the active chart template. |
| TPL-05 / TPL-06 validation and built-in edit policy gaps | Low | ACCEPTED LIMITATION | Unknown panel-order ids and missing layer keys are accepted; P2.1 editor built-in policy differs from Template OS policy. |
| DEV-02 full snapshot write per bar | High static / Medium residual | ACCEPTED LIMITATION | Quant OS paper actions now run off-main, but each bar still writes a full JSON snapshot. Large sessions can cause I/O delays. Device performance NOT TESTED. |
| DEV-03 synchronous startup load | Low | ACCEPTED LIMITATION | Persisted stores load synchronously during app container creation. |
| DEV-04 process recreation loses transient Quant OS view state | Medium | ACCEPTED LIMITATION | Selected destination/mode and latest research views are not saved across process death. |
| DEV-05 promotion confirmation hardcoded in controller | Medium | ACCEPTED LIMITATION | `AutonomousController.approveOrPromote` passes the constant confirmation phrase. Promotion still requires a separate human action and evidence gates. |
| DEV-06 / DEV-07 recomposition and reset confirmation | Low | ACCEPTED LIMITATION | Paper screen copies summaries/lists per recomposition; reset is one tap without confirmation. |
| PERF-01..05 | Medium/Low | ACCEPTED LIMITATION | Static performance risks remain; no device or JVM benchmark claims are made. |
| SEC-01..03 | Low | ACCEPTED LIMITATION | Chartbench debug activity/WebView bridge, unbounded template import text, unbounded history, and non-atomic identity metadata write remain. No high-confidence secrets found in APKs. |
| SEC-04 dependency advisories | Informational | NOT VERIFIED | No dependency vulnerability scanner exists in the repository. |

## Guard and diff checks

- `git diff --check`: exit code `0`.
- All seven Phase 2, Phase 2.1, Phase 2.1 P1, and Phase 2.2 guards/verifiers: exit code `0`.
- No existing features, delivery documents, built-in templates or user data were deleted.
- No P2.3 features, live brokerage, real-money execution or external AI provider were added.
