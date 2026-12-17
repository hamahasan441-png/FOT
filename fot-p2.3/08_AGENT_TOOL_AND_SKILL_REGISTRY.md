# FOT P2.3 — Agent Tool and Skill Registry

## 1. Tool registry

`core/p23/src/main/kotlin/com/fot/core/p23/agent/ToolRegistry.kt` defines a typed registry of 24 authorized capabilities. Each tool has a unique name, typed input fields, output description, required permission, validation rules, timeout, resource limits (input bytes, bars, records), audit requirement, failure behavior, supported data sources and side-effect classification.

The 24 tools:
`GetMarketSnapshot`, `GetHistoricalCandles`, `GetMarketStructure`, `GetAvailableIndicators`, `CalculateIndicator`, `InspectLiquidity`, `InspectVolatility`, `CompareTimeframes`, `InspectSpread`, `GetOrderBook`, `RunBacktest`, `RunVectorBTResearch`, `RunWalkForward`, `RunReplay`, `EvaluateHypothesis`, `InspectPaperPosition`, `RequestPaperEntry`, `RequestPaperExit`, `RequestPaperCancellation`, `InspectRiskPolicy`, `CompareTemplates`, `ProposeChartLayer`, `ProposeTemplateDraft`, `InspectLearningHistory`.

Permissions (`ToolPermission`): MARKET_DATA_READ, MARKET_DATA_HISTORICAL, INDICATOR_READ, STRUCTURE_READ, RESEARCH_EXECUTE, VECTORBT_RESEARCH, PAPER_READ, PAPER_REQUEST, RISK_READ, TEMPLATE_PROPOSE, TEMPLATE_READ, CHART_PROPOSE, LEARNING_READ.

Enforcement on every call:
- Unknown tool name -> `UNKNOWN_TOOL`; missing permission -> `PERMISSION_DENIED`.
- Missing or invalid input field, disallowed value, unknown/extra field (for example `shell`) or input over byte limit -> `INVALID_INPUT`.
- Bar/record request over descriptor limit -> resource-limit failure.
- Unsupported data source for the tool -> `UNSUPPORTED_DATA_SOURCE`.
- Executor timeout -> `TIMEOUT`; exception -> `TOOL_ERROR`; all outcomes audited with input hash, outcome, duration and timestamp.
- There is no shell, SQL, arbitrary code execution, network fetch or unrestricted file tool. LLMs cannot invent tools or call outside the registry.

Tool execution backend: `P23Facade.toolExecutor` wires the supported subset to FOT engines: market snapshot and historical candles from the active canonical series, honest NOT_CONFIGURED results for spread and order book when no provider is connected, risk-policy inspection, simulated paper inspection/requests, learning-history summary, bounded indicator calculation, available-indicator listing and proposal-only chart layer/template drafts. Tools that require an external worker or service not attached in the Android runtime fail closed with a typed tool error that states the executor is not configured; no tool returns fabricated data. `ProposeChartLayer`/`ProposeTemplateDraft` create proposals only (`applied=false`); `InspectPaperPosition`/`InspectLearningHistory` read existing paper/learning summaries; `RequestPaperEntry` runs the deterministic `RiskEngine` first. If risk state is not PASS, the result is `DENIED_RISK_ENGINE`. If the user disabled simulated paper requests, the result is `DENIED_PAPER_TRADING_DISABLED`. Otherwise the result is `SIMULATED_PAPER_REQUEST_ACCEPTED` with explicit "simulated intent only" note. `RequestPaperExit` and `RequestPaperCancellation` are `SIMULATION_REQUEST_ONLY`; no broker path exists in FOT.

## 2. Skills (9 specialists)

`core/p23/src/main/kotlin/com/fot/core/p23/agent/Skills.kt` defines 9 specialists with explicit responsibility, least-privilege tool names and required evidence. `SkillRegistryValidator` checks references and uniqueness; no redundant agents exist just to increase agent count.

1. `market_structure_researcher` — point-in-time structure, liquidity and multi-timeframe context.
2. `quant_researcher` — reproducible experiment design and metric interpretation.
3. `strategy_researcher` — bounded strategy/template comparison and walk-forward evidence.
4. `chart_intelligence_analyst` — visible chart structure interpretation; can only propose layers, never mutate chart state directly.
5. `data_quality_analyst` — data quality, provenance, freshness, source comparison.
6. `risk_analyst` — risk policy inspection and pre-trade risk evidence; cannot change policy.
7. `independent_critic` — challenges hypotheses, looks for overfitting, bias, leakage and missing evidence.
8. `learning_researcher` — inspects learning history and failure/success lessons.
9. `paper_trading_operator` — only role permitted to call `RequestPaperEntry`, `RequestPaperExit`, `RequestPaperCancellation`; still bounded by user enablement and deterministic Risk Engine veto.

## 3. Master Trader orchestration

`MasterTraderOrchestrator` (`agent/MasterTrader.kt`) integrates the new infrastructure into the existing `AutonomousOrchestrator` without duplicating engines. It executes: observe/validate canonical data -> classify regime -> compute structure/indicator observations -> select typed tools -> create/evaluate hypothesis -> optional VectorBT research (UNSUPPORTED/INCONCLUSIVE preserved) -> independent critic gate (enabled by default) -> confidence separation -> deterministic Risk Engine -> simulated action (request simulated paper entry / wait / abstain / hold / request simulated exit or cancel) -> Run Card -> Research Memory outcome -> new measurable hypothesis suggestions.

Confidence separation: `ConfidenceBreakdown` keeps model confidence, pattern detection confidence, setup quality, estimated probability, data quality and risk status separate. `combinedScore` is always null. `estimatedProbability` is null unless calibrated (never in this phase). `modelConfidence` is null with an explicit NOT CONFIGURED note when no external model ran. Missing-data warnings and uncertainty notes are listed. Risk Engine state is copied into the report; when risk is not PASS, no simulated entry is requested.

## 4. Run Cards and Research Memory

- `RunCardBuilder` creates immutable `ResearchRunCard` records with SHA-256 `cardHash` covering all fields. `verify(card)` recomputes the hash and detects tampering. Required fields: run ID, research question, dataset fingerprint, instrument, timeframe, data-source identity, strategy version, template version, engine version, model identity, configuration hash, costs/assumptions, start/end timestamps, result metrics, errors/warnings, reproducibility info, status and synthetic-research flag.
- `ResearchMemoryStore` stores Run Cards and four memory categories: VERIFIED_FINDING, REJECTED_HYPOTHESIS, INCONCLUSIVE_EXPERIMENT, UNTESTED_ASSUMPTION. VERIFIED requires a stored, hash-valid, COMPLETED Run Card plus evidence references. Corrupt/tampered cards are rejected. Memory is persisted under `filesDir/p2.3` when persistence is enabled and survives restart.

## 5. Tests and status

- `AgentToolRegistryTest`: 24 tools/9 skills, unique names, no unrestricted capability, permission checks, input validation, resource limits, timeout/tool error, audit records, only paper operator can request paper actions.
- `MasterTraderTest`: full synthetic cycle, separate confidence dimensions with null combined score, critic gate, risk veto, paper enablement, Run Card + memory creation, and failure/low-quality abstain paths.
- `P23ControllerTest`: Android integration, risk-veto and disabled-paper tool requests, Master Trader cycle persistence/restart, Run Cards and memory.
- Status: registry, skills, MasterTrader, Run Cards and research memory IMPLEMENTED and tested with synthetic/deterministic data. External worker/AI-backed tools remain NOT CONFIGURED where no gateway or worker transport exists. No automatic strategy promotion exists.
