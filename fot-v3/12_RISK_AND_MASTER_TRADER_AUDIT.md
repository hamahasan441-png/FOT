# 12 — Risk Engine and Master Trader Audit

Scope: verify the existing Risk Engine/Master Trader authority is preserved and that V3 additions cannot bypass it. Existing files: `core/autonomous/...` risk/paper, `core/p23/.../risk/RiskContext.kt` (`RiskContextEvaluator`), `core/p23/.../agent/MasterTrader.kt` (`MasterTraderOrchestrator`), `core/p23/.../P23Facade.kt`, `AdaptiveDualHvnBigTradeStrategy.kt`. V3 files: `CrossEngineIntelligence.kt`, `IntelligenceCoordinator.kt`, `ResearchEvolution.kt`, `AutonomousController.kt`, `QuantScreens2.kt`.

## 1. Audit findings (existing implementation, unchanged by V3)

- `RiskContextEvaluator` is fail-closed: missing, stale or unknown inputs never produce PASS; non-simulation context/account yields BLOCKED; UNKNOWN/WARNING/BLOCKED never approve paper entries; deterministic `RiskEngine` remains authoritative (P2.3.1 `RiskContextHardeningTest` 2 tests, `MasterTraderTest` 4 tests, `InstitutionalStrategyResearchTest` risk-veto scenarios).
- `MasterTraderOrchestrator` pipeline: observe → validate → regime → hypotheses → critic → risk → paper decision; it records Run Cards/memory and fails closed if institutional strategy decision is absent or not `ENTER_PAPER` / Risk not PASS.
- Paper trading is simulated only; no live brokerage SDK, order endpoint or real-money execution path exists in repository (phase23 `no-live-execution` guard passes). Paper tickets are local simulated intent records.
- `P23ControllerTest` verifies Master Trader cycle persists Run Cards, respects paper toggle, and paper entries require Risk PASS; external statuses report NOT CONFIGURED/BLOCKED honestly.

## 2. V3 additions do not bypass Risk or promote automatically

- `CrossEngineAggregator`: risk `RiskState.BLOCKED` forces `CrossEngineOutcome.BLOCKED` with `riskVetoApplied = true` regardless of any other engine evidence. Risk `UNKNOWN` for an `ENTER_PAPER` action yields `UNKNOWN`; only strategy action `ENTER_PAPER` + risk `PASS` + usable data quality yields `ENTER_PAPER` (simulated paper semantics). Aggregator never upgrades any action into `ENTER_PAPER`.
- `IntelligenceCoordinator`: Risk Engine layer reports actual decision risk status and reason; outcome/explanation cite canonical `EngineVersions.RISK`. No layer overrides risk.
- `TemplateIntelligenceResolver`: if supplied `strategyConstraints["riskPolicy"]` contains BLOCKED or `riskStatus == "BLOCKED"`, template is hard `INCOMPATIBLE`. When no constraints are supplied, controller's resolver records a confidence limitation and uses a 0.7 placeholder risk dimension explicitly labelled "not approval"; resolver never applies templates or executes trades.
- `ResearchEvolution`: never modifies strategy versions or Risk; `autoPromotionApplied` is always false; report states "No automatic strategy promotion"; all synthetic results are `INCONCLUSIVE`; even non-synthetic PASS is research-only.
- `AutonomousController`: V3 research uses explicit simulation `initialEquity = 100_000.0` and `ExecutionCosts()` defaults as research manifest parameters; it does not feed a real decision path and is recorded in the manifest `costs`/`initialEquity`. V3 activation changes only chart templates (legacy/user) or explains institutional presets; it does not alter strategy rules or paper positions. Paper snapshot unchanged in UI test.
- No hard-coded demonstration equity, spread, slippage or freshness values were added to any MasterTrader/Risk decision path by V3.

## 3. Test evidence

| Test | Result |
|---|---|
| `V3IntelligenceTest.crossEngineOutcomeRiskVetoIsAbsoluteAndCoordinatorCoversAllTwentyLayers` | PASS — Risk BLOCKED final veto, unknown/no-decision honesty, all 20 layers, versions, missing evidence. |
| `V3IntelligenceUiTest.v3ResearchManifestAndVerdictStayHonestAndNeverAutoPromote` | PASS — no promoted strategy versions; `autoPromotionApplied=false`; synthetic verdict INCONCLUSIVE/INSUFFICIENT_DATA. |
| `V3IntelligenceUiTest.v3TemplateStudioFiltersPreviewsResolverAndExplicitActivation` | PASS — resolver nothing auto-applied; activation preserves paper session; validation does not alter chart. |
| `P23ControllerTest` (re-run in V3 session, see `15_TEST_AND_REGRESSION_REPORT.md`) | PASS — includes Master Trader cycle/paper toggle, gateway fail-closed config, honest statuses. |
| Existing `RiskContextHardeningTest`, `MasterTraderTest`, `InstitutionalStrategyResearchTest` | Baseline P2.3.1 passed; full `:core:p23:test` (60 tests) passes now. |
| Phase guards `no-live-trading`/`no-live-execution`/`secret-scan` | PASS. |

## 4. Remaining risk/limitations

- `AutonomousController.resolveV3Templates()` does not yet read live Risk Engine state into `strategyConstraints`; risk compatibility is a documented placeholder until supplied. Risk Engine itself is not bypassed because resolver never triggers execution.
- Master Trader and Risk Engine were audited and regression-tested, not rewritten; any pre-existing P2.3.1 limitations (e.g. dynamic live inputs not available in synthetic demo) remain.
- No live brokerage/real-money validation exists by design; paper only.
