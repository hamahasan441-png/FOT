# 02 — Historical Recovery and Gap Analysis

Allowed statuses: `IMPLEMENTED_AND_VERIFIED`, `IMPLEMENTED_NOT_INTEGRATED`, `PARTIALLY_IMPLEMENTED`, `HISTORICAL_ONLY`, `MISSING`, `BLOCKED`, `UNKNOWN`.

## 1. Traceability matrix

| Capability | Historical source | Current source (V3 head) | UI path | Test evidence | Status |
|---|---|---|---|---|---|
| Shared chart engine/state | P2.1 delivery (`fot-p2.1/`), PR #7 | `TerminalController`, `FotChartPane`, `ChartTerminalScreen` | `terminal`, `LIVE_CHART`, Institutional screen | `P22UiTest`, `P231InstitutionalUiTest` | IMPLEMENTED_AND_VERIFIED |
| Quant OS destinations/modes | P2.2 PR #7 / `fot-p2.2` | `QuantOsScreen`, `AutonomousController` | `quant-os` | `P22UiTest`, `P23UiTest` | IMPLEMENTED_AND_VERIFIED |
| Five legacy template IDs | P2.1/P2.2 | `ChartTemplates.kt`; V3 `LegacyChartTemplateAdapter` | Template Studio, shared chart | `registryPreservesLegacyAndInstitutionalIdsFamiliesAndUserOps`, `P22UiTest.templateStudio...` | IMPLEMENTED_AND_VERIFIED |
| Template OS lifecycle/drafts | P2.2 | `TemplateOsService`; V3 `TemplateOsAdapter` | Template Studio existing + V3 sections | `P22ControllerTest.templateIntelligenceKeepsDraftsIsolated...`, V3 registry/AI draft tests | IMPLEMENTED_AND_VERIFIED |
| Six institutional template IDs | P2.3.1 PR #9 (`6a8e2fd`) | `InstitutionalTemplates.kt`; V3 `InstitutionalTemplateAdapter` | Institutional Terminal; V3 preview | `P231InstitutionalUiTest`, V3 registry/UI tests | IMPLEMENTED_AND_VERIFIED |
| Footprint / Big Trade / Dual HVN / Order Flow engines | P2.3.1 | `core/p23/.../quant/*.kt` | Institutional Terminal workspaces | `InstitutionalQuantEnginesTest` (P2.3.1); V3 cross-engine/profile tests | IMPLEMENTED_AND_VERIFIED (synthetic/proxy-limited) |
| Profile A/B unified interface | P2.3.1 (DualHvnEngine A/B; overlay) | `ProfileABIntelligence.kt` + `ChartLevelLine` metadata + `addProfile` | existing shared chart overlay / Institutional Terminal | `profileABLevelsCarryFullMetadataAndRenderThroughExistingChartLayer` | IMPLEMENTED_AND_VERIFIED |
| Causal structure + explicit MTF | P2.3.1 `MarketStructureAdapter`; SMC in `core:strategy` | `StructureIntelligence.kt` over `SmcDetector` prefix windows | V3 coordinator/contracts; existing chart structure overlays | `structureEventsAreCausalPointInTimeWithConfirmationTimestampsAndExplicitMtf` | IMPLEMENTED_AND_VERIFIED |
| Cross-engine evidence + explicit outcomes | P2.3.1 strategy evidence; V3 prompt | `CrossEngineIntelligence.kt` (`CrossEngineAggregator`) | core only (consumed via coordinator/tests; not yet a dedicated screen card) | `crossEngineOutcomeRiskVetoIsAbsoluteAndCoordinatorCoversAllTwentyLayers` | IMPLEMENTED_NOT_INTEGRATED (dedicated UI card not added) |
| 20-layer trace | V3 requirement | `IntelligenceCoordinator.kt` | core trace; not rendered as a full 20-row screen | same coordinator test asserts all 20 layers | IMPLEMENTED_NOT_INTEGRATED (UI panel not added) |
| Unified template registry | V3 W6 | `UnifiedTemplates.kt` (3 adapters + registry) | Template Studio "V3 Unified Template Registry" | registry + UI tests | IMPLEMENTED_AND_VERIFIED |
| Explainable resolver | V3 W7 | `TemplateIntelligenceResolver.kt` | Template Studio "V3 Explainable Resolver" | resolver core + UI resolver test | IMPLEMENTED_AND_VERIFIED |
| Unified Template Studio enhancements | V3 W8 | `QuantScreens2.kt` `V3TemplateRegistrySection` | `TEMPLATE_STUDIO` | `V3IntelligenceUiTest` (filters, preview, dependencies, parameters, diagnostics, validation, compare, import/export, AI draft, active status, phone/desktop) | IMPLEMENTED_AND_VERIFIED |
| Template parameter form editor | V3 W8 item "configuration editor" | Parameter schema is shown; native Template OS editing remains separate | Template Studio preview (read-only schema/ranges) + existing native edit flows | validation test; no inline form editor test | PARTIALLY_IMPLEMENTED |
| Template → Backtest/Research path | P2.2 Backtest Lab + P2.3.1 research; V3 W10 | `ResearchEvolution.kt`; `AutonomousController.runV3Research` | Template Studio "Run V3 research" + report | `researchEvolutionManifest...`, `v3ResearchManifestAndVerdictStayHonestAndNeverAutoPromote` | IMPLEMENTED_AND_VERIFIED (simplified manifest; WFO off by default in Studio run) |
| Strategy research / WFO / ablation | P2.2/P2.3.1 | `InstitutionalResearch.kt`, existing Backtest Lab | `BACKTEST_LAB`, Institutional Strategy & Research | `InstitutionalStrategyResearchTest`, `P22UiTest.backtestLab...` | IMPLEMENTED_AND_VERIFIED |
| DOM / heatmap / T&S | P2.3.1 observed-only services | `LiquidityMarketStructure.kt`; coordinator marks unavailable without book/trades | Institutional workspaces return UNAVAILABLE in demo | `InstitutionalQuantEnginesTest`; V3 cross-engine marks missing | IMPLEMENTED_NOT_INTEGRATED (no genuine book/trade feed) |
| Live OpenRouter / AI | P2.3 | `P23Facade` gateway client; deterministic drafts | Research & Data, AI Intelligence | `P23ControllerTest` | BLOCKED / NOT CONFIGURED externally (honest status) |
| Dukascopy / JForex / Bitfinex live / VectorBT parity | P2.3 / P2.3.1 | gateways/adapters/worker | Research & Data status | P2.3.1 service tests; V3 unchanged | BLOCKED / NOT CONFIGURED / INCONCLUSIVE externally |
| Physical-device validation | V3 W13/W15 | n/a | n/a | Not run (no emulator/device) | NOT TESTED (recorded in 17) |

## 2. Genuine gaps identified at W0 and addressed

1. **Three template worlds had no canonical catalog view or shared metadata.** Legacy `ChartTemplateRepository`, Template OS drafts/versions and `InstitutionalTemplates.catalog()` are now adapted into one `UnifiedTemplateRegistry` with 14 families and 11 base entries (5 legacy + 6 institutional, plus user templates/drafts when present), without a second Template OS.
2. **No evidence-gated template resolver.** `TemplateIntelligenceResolver` now returns explainable dimensions, bounded parameter proposals and `UNKNOWN`/null score when historical/OOS evidence is absent or weaker than ≥10 OOS trades with verdict `PASS`/`RESEARCH_SUPPORTED_OOS`.
3. **Profile A/B chart levels lacked full audit metadata.** `ChartLevelLine` is backward-compatible with new optional fields; `ProfileABIntelligence` populates them for both profiles through the existing chart layer.
4. **No multi-timeframe causal structure contract.** `StructureIntelligence` adds confirmation timestamps, source timeframe and complete-HTF-only logic over existing `SmcDetector`.
5. **No unified cross-engine outcome/explanation.** `CrossEngineAggregator` consumes existing `ReplayStepReport`/`StrategyDecision` and enforces Risk BLOCKED final veto.
6. **No single 20-layer trace.** `IntelligenceCoordinator.buildTrace` covers all 20 layers with honest `LayerState` values.
7. **No V3 research manifest with Monte Carlo/sensitivity/segments.** `ResearchEvolution` composes existing `InstitutionalBacktester` kernels; never auto-promotes.

## 3. Remaining gaps and why

- **Live market data / genuine trades / order book**: no configured providers or captured events. Fabricating them is forbidden; demo remains SYNTHETIC/DEGRADED and footprint demo is labelled OHLCV approximation.
- **Inline parameter configuration editor & full 20-layer trace UI card**: not implemented; existing native edit flows and Backtest Lab remain, and core APIs are tested. This is an explicit partial item for review.
- **Dedicated screen for cross-engine outcome**: core aggregator exists and is tested; coordinator trace is not yet rendered in a dedicated UI panel.
- **External parity/connectivity**: Dukascopy license, JForex SDK/credentials, live Bitfinex, real Python vectorbt parity, OpenRouter key remain NOT CONFIGURED / BLOCKED / INCONCLUSIVE.
- **Physical-device performance/accessibility**: NOT TESTED; only Robolectric UI renders and JVM tests were run.
