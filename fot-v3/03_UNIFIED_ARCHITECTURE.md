# 03 — Unified FOT Intelligence Architecture

One coherent chain over existing modules. No second chart renderer, execution engine, backtest kernel or Template OS was created.

```
MarketSeries / CanonicalDataset ──► LegacyMarketDataBridge / StreamStateResolver
        │                                   │
        ▼                                   ▼
InstitutionalReplayDataset ──► InstitutionalReplayEngine (existing) ──► ReplayStepReport
        │                                                                   │
        │                        ┌──────────────────┬───────────────────────┼────────────────────┐
        │                        ▼                  ▼                       ▼                    ▼
        │               ProfileABIntelligence   StructureIntelligence   CrossEngineAggregator  IntelligenceCoordinator
        │                        │                  │                       │                    │
        │                        ▼                  ▼                       ▼                    ▼
        │               ChartLevelLine metadata  StructureEventContract  CrossEngineOutcome  20-layer IntelligenceTrace
        │                        │
        │                        ▼
        │               existing FotChartPane / addProfile (shared chart)
        │
        ▼
UnifiedTemplateRegistry ──► TemplateIntelligenceResolver ──► Template Studio (AutonomousController)
        │                                   │
        │ native adapters:                  ▼
        │  LegacyChartTemplateAdapter   explicit confirmation ──► TerminalController.applyTemplateById
        │  TemplateOsAdapter
        │  InstitutionalTemplateAdapter
        │
        └──────────────► ResearchEvolution ──► existing InstitutionalBacktester.runVariant/runWalkForward
```

## 1. Files added/modified in V3

| Module | File | Role |
|---|---|---|
| `:core:p23` | `build.gradle.kts` | Added `implementation(project(":core:charts"))` so registry adapters read native `ChartTemplate` types. |
| `:core:p23` | `core/p23/src/main/kotlin/com/fot/core/p23/v3/IntelligenceContracts.kt` | `StreamState`, `StreamStateResolver`, `ConfidenceSemantics`, `IntelligenceContractHeader`, `EngineVersions`, `V3Hash`. |
| `:core:p23` | `.../v3/UnifiedTemplates.kt` | 14 `TemplateFamily` values, 3 native adapters, `UnifiedTemplateRegistry`. |
| `:core:p23` | `.../v3/TemplateIntelligenceResolver.kt` | Explainable, evidence-gated resolver. |
| `:core:p23` | `.../v3/ProfileABIntelligence.kt` | `ProfileLevelMetadata`, `DualProfileComparison`, `ProfileABSnapshot`, `ProfileABIntelligence`. |
| `:core:p23` | `.../v3/StructureIntelligence.kt` | Causal `StructureEventContract`, `MultiTimeframeStructure`. |
| `:core:p23` | `.../v3/CrossEngineIntelligence.kt` | `CrossEngineOutcome`, `CrossEngineResult`, `CrossEngineAggregator`. |
| `:core:p23` | `.../v3/IntelligenceCoordinator.kt` | 20 `IntelligenceLayer` values, `LayerTrace`, `IntelligenceTrace`, `IntelligenceCoordinator.buildTrace`. |
| `:core:p23` | `.../v3/ResearchEvolution.kt` | `ResearchVerdict`, `MonteCarloResult`, `SensitivityPoint`, `SegmentPerformance`, `ExperimentManifest`, `ResearchEvolutionReport`, `ResearchEvolution`. |
| `:core:p23` | `quant/InstitutionalChartLayer.kt` | Optional V3 metadata fields on `ChartLevelLine`; `addProfile` populates Profile A/B metadata. |
| `:feature:autonomous` | `AutonomousController.kt` | Registry/resolver/trace-free V3 state and actions (`updateV3FamilyFilter`, `selectV3Template`, `resolveV3Templates`, `activateV3SelectedTemplate`, import/export/duplicate/archive/restore/compare/draft/rollback, `runV3Research`). |
| `:feature:autonomous` | `QuantScreens2.kt` | `V3TemplateRegistrySection` inside existing `TemplateStudioDestination`. |
| `:feature:autonomous` | `QuantOsScreen.kt` | Passes existing `onOpenInstitutionalTerminal` callback to Template Studio; no new renderer. |
| `:app` tests | `app/src/test/java/com/fot/app/V3IntelligenceUiTest.kt` | 7 UI/controller/screenshot tests. |
| `:core:p23` tests | `core/p23/src/test/kotlin/com/fot/core/p23/V3IntelligenceTest.kt` | 7 core tests. |

## 2. The explicit 20 layers

Defined in `IntelligenceLayer` (`IntelligenceCoordinator.kt`). `IntelligenceCoordinator.buildTrace` produces one `LayerTrace` per layer with a `LayerState` (`IMPLEMENTED`, `VERIFIED`, `DEGRADED`, `UNAVAILABLE`, `NOT_CONFIGURED`, `NOT_TESTED`, `BLOCKED`), `detail`, `engineVersion` and `evidenceRefs`. State is derived from actual inputs; for example synthetic data marks market/data layers `DEGRADED`, provider/AI layers `NOT_CONFIGURED`, missing DOM/heatmap `UNAVAILABLE`, and paper/risk layers reflect the existing decision path.

| # | Layer | Wired to existing implementation | V3 contract/trace |
|---|---|---|---|
| 1 | Market Data Engine | canonical router / `LegacyMarketDataBridge` | `StreamState`, header provenance |
| 2 | Data Quality and Provenance | `DataQualityReport`, quality state | `StreamStateResolver` |
| 3 | Market Intelligence | `MarketSeries`/candles, regime classifier in controller | context summary |
| 4 | Market Structure Intelligence | `SmcDetector` via `MarketStructureAdapter` | `StructureEventContract`, `MultiTimeframeStructure` |
| 5 | Volume Profile Intelligence | `DualHvnEngine`, `VolumeProfileEngine` | `ProfileABSnapshot` |
| 6 | Footprint Intelligence | `FootprintEngine` (via replay step) | supporting/missing evidence |
| 7 | Big Trade Intelligence | `BigTradeEngine` | mode-aware evidence/limits |
| 8 | Order Flow Intelligence | `OrderFlowAnalytics` | supporting/contradictory evidence |
| 9 | Liquidity Intelligence | `LiquidityMarketStructure` (observed-only) | unavailable/missing evidence when no book |
| 10 | Strategy Intelligence | `AdaptiveDualHvnBigTradeStrategy` | `StrategyDecision` source |
| 11 | Quant Research | `InstitutionalBacktester` | `ResearchEvolution` manifest |
| 12 | AI Cognitive System | deterministic roles / gateway status | `NOT_CONFIGURED` when external AI absent |
| 13 | Decision Intelligence | `CrossEngineAggregator` | `CrossEngineOutcome` |
| 14 | Risk Engine | canonical `RiskEngine`, `RiskState` | final veto (`riskVetoApplied`) |
| 15 | Signal Provider | signal/decision evidence | layer trace detail |
| 16 | Paper Trading | simulated `PaperTradingEngine` | paper-only note |
| 17 | Memory and Learning | orchestrator stores | memory count |
| 18 | Template Intelligence | `UnifiedTemplateRegistry` + resolver | template count/context |
| 19 | Chart Intelligence | shared `FotChartPane` / `ChartLevelLine` | profile metadata |
| 20 | Reporting and Audit | `V3Hash`, manifests, trace IDs | experiment manifest/report |

## 3. Contract boundaries

- **Every V3 output** carries (directly or via report `engineVersion`, `timestamp`, provenance) contract version `fot-v3-intelligence-contract/1`, engine version constants in `EngineVersions`, honest stream state and confidence semantics saying "not a probability of profit".
- **Timestamps**: structure events carry event + confirmation timestamps; research manifest carries `createdAtMs` + point-in-time/look-ahead flags; trace carries `asOfMs`.
- **Market/instrument/timeframe identity**: resolver context and dataset; manifests record symbol, timeframe, market, session.
- **Error states**: `StreamState`, `LayerState`, `TemplateFitStatus`, `ResearchVerdict`, `CrossEngineOutcome`; explicit missing-evidence lists.
- **Version compatibility**: `EngineVersions.implementedEngines` drives resolver engine availability; native template schema versions are surfaced; contract constant is versioned.

## 4. What was deliberately not changed

`core:charts` chart engine, `FotChartPane` rendering, `SharedExecutionEngine`/`RiskEngine` logic, `InstitutionalBacktester` kernels, `TemplateOsService` persistence format, `ChartTemplateRepository` format, legacy/institutional IDs, existing routes and screens, paper session files, gateway/auth boundaries, and all prior docs/screenshots/fixtures. `ChartLevelLine` changes are additive optional fields with default `null`.
