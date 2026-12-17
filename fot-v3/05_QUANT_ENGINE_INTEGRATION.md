# 05 — Quant Engine Integration

V3 composes existing P2.3.1 engines. No engine, execution kernel or backtest kernel was duplicated.

## 1. Engine reuse map

| V3 class | Existing engines consumed | How |
|---|---|---|
| `ProfileABIntelligence` (`core/p23/.../v3/ProfileABIntelligence.kt`) | `InstitutionalReplayEngine.replayStep`, `DualHvnEngine` Profile A/B outputs, `VolumeProfileEngine` | Builds `ProfileABSnapshot` from a `ReplayStepReport`; converts `VolumeProfile` POC/VAH/VAL/HVN/LVN into `ProfileLevelMetadata` with profile tag, window ID/start/end, `computedAtMs`, version, `QuantDataQuality`, confidence semantics, invalidation rule and source-data note. |
| `StructureIntelligence` (`StructureIntelligence.kt`) | `SmcDetector` (existing SMC) via `MarketStructureAdapter` | Calls detector on prefix-only candles per timeframe (no look-ahead); builds `StructureEventContract` with event/confirmation timestamps, source timeframe, invalidation and evidence; higher timeframe uses only complete HTF candle groups. |
| `CrossEngineAggregator` (`CrossEngineIntelligence.kt`) | `FootprintEngine`, `BigTradeEngine`, `DualHvnEngine`/confluence, `OrderFlowAnalytics`, `LiquidityMarketStructure`, `MarketStructureAdapter`, `AdaptiveDualHvnBigTradeStrategy` output (`ReplayStepReport`, `StrategyDecision`) | Aggregates supporting, contradictory and missing evidence into one of `ENTER_PAPER`, `WAIT`, `REJECT`, `NO_DECISION`, `BLOCKED`, `UNKNOWN`; Risk `BLOCKED` always wins. |
| `IntelligenceCoordinator` (`IntelligenceCoordinator.kt`) | All of the above + paper/memory/template/reporting metadata | Builds one versioned `IntelligenceTrace` with exactly 20 `LayerTrace` entries and honest states. |
| `ResearchEvolution` (`ResearchEvolution.kt`) | `InstitutionalBacktester.runVariant`, `InstitutionalBacktester.runWalkForward`, existing `ExecutionCosts`/`SimulatedTrade` | Runs base variant, optional WFO, deterministic Monte Carlo bootstrap over closed trades, bounded value-area sensitivity grid, regime/session segments; emits manifest and verdict (`PASS`, `FAIL`, `INCONCLUSIVE`, `BLOCKED`, `INSUFFICIENT_DATA`). |
| `UnifiedTemplateRegistry` (`UnifiedTemplates.kt`) | Native `ChartTemplateRepository`, `TemplateOsService`, `InstitutionalTemplates` | Adapter catalog exposing engine dependencies per template (e.g. `DualHvnEngine`, `FootprintEngine`, `BigTradeEngine`, `OrderFlowAnalytics`, `MarketStructureAdapter`, `SharedExecutionEngine`, `RiskEngine`, `FotChartCanvas`). |
| `TemplateIntelligenceResolver` (`TemplateIntelligenceResolver.kt`) | `EngineVersions.implementedEngines` | Hard incompatibility when a declared dependency is absent; parameter recommendations bounded to schema. |

## 2. Profile A/B on the shared chart

`core/p23/.../quant/InstitutionalChartLayer.kt` extends `ChartLevelLine` with optional V3 metadata (all default `null`, so existing callers remain source/binary-compatible at the Kotlin level): `profileTag`, `windowId`, `windowStartMs`, `windowEndMs`, `computedAtMs`, `profileVersion`, `quality`, `confidence`, `confidenceSemantics`, `invalidationRule`, `sourceData`. `addProfile` populates these for both A and B lines. Rendering remains on the existing `FotChartPane`/`FotChartCanvas`; no second chart engine. Test: `profileABLevelsCarryFullMetadataAndRenderThroughExistingChartLayer`.

## 3. Cross-engine outcome model

`CrossEngineResult` includes: outcome, decision ID, timestamp, supporting/contradictory/missing evidence, data quality, engine versions, invalidation conditions, risk decision/status/veto flag, explanation, source action, confidence semantics.

Rules in `CrossEngineAggregator.evaluate`:

- Risk `BLOCKED` → `BLOCKED` regardless of any other evidence (`riskVetoApplied = true`).
- No decision: `UNKNOWN` when data quality is `UNAVAILABLE`/`UNKNOWN`, else `NO_DECISION`.
- `ENTER_PAPER` requires strategy action `ENTER_PAPER` + risk `PASS` + usable data quality; risk `UNKNOWN` → `UNKNOWN`; other risk → `WAIT`.
- `WAIT` → `WAIT`, `ABSTAIN` → `NO_DECISION`, `CANCEL` → `REJECT`, `EXIT_PAPER` → `WAIT`.
- It never upgrades an action to `ENTER_PAPER`.

Test: `crossEngineOutcomeRiskVetoIsAbsoluteAndCoordinatorCoversAllTwentyLayers` (includes risk veto, unknown, all 20 layers present).

## 4. Causal structure and MTF

`StructureEventContract` carries kind, direction, event/confirmation timestamps, source timeframe, evidence, confidence semantics, data quality, invalidation. `StructureIntelligence.multiTimeframe` uses only candles belonging to completed higher-timeframe groups (`completedGroupCount`) and marks alignment explicitly. Test: `structureEventsAreCausalPointInTimeWithConfirmationTimestampsAndExplicitMtf`.

## 5. Template → quant engine → research path

`AutonomousController.v3ResearchDataset()` builds an `InstitutionalReplayDataset` from the active shared chart series and selected template (institutional profile/adaptive configuration when selected, otherwise defaults), with footprint approximation explicitly allowed and data notes stating synthetic/no trades/no book. `runV3Research()` calls `ResearchEvolution.run(..., BacktestVariant.G_ADAPTIVE_FULL, templateId, monteCarloTrials = 60, sensitivityGrid = listOf(70.0))` and publishes `v3ResearchReport`; UI "Run V3 research" executes it off-main via `QuantOsScreen` `runAction`. Tests: `researchEvolutionManifestMonteCarloAndSensitivityStayHonestOnSyntheticData`, `v3ResearchManifestAndVerdictStayHonestAndNeverAutoPromote`.

## 6. Integration limits

- DOM/heatmap/Time & Sales have no observed events in the demo; cross-engine marks them missing, coordinator marks unavailable/degraded. No fabrication.
- Open positions and order-flow aggressor labels are proxy/ESTIMATED in synthetic data and are reported as missing/limiting evidence.
- Walk-Forward Optimization is implemented by `ResearchEvolution` option but the Studio quick-research path calls it with `includeWalkForward = false` to keep UI runs fast; WFO remains available through `InstitutionalBacktester.runWalkForward` and Backtest Lab / research tests.
- No quantitative performance claim beyond measured test times (see `16_PERFORMANCE_REPORT.md`).
