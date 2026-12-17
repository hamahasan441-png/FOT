# 01 — V4 Architecture

> **Dated addendum — 2026-12-17T17:30:10Z (candidate `3335161`):** The bullet below describing `enforceAgentAllowlist` default `false` is historical. The default is now `true`; production callers enable it explicitly, custom/legacy test fixtures opt out explicitly, and `P23Facade.toolExecutor` is private behind `P23Facade.invokeTool(call, context)`. Risk freshness is now timeframe-aware (3 bars) with a 5 s clock-skew tolerance and separate market/account timestamps. See `fot-v4/12_CURRENT_STATE_ADDENDUM.md`.

## 1. Position in the existing FOT system

V4 is a typed intelligence layer added over the existing FOT Master Trader. It does not create a second application, agent framework, tool registry, memory database, Risk Engine, backtest kernel or Master Trader.

```text
Existing chart / shared state (TerminalController)
        │  active chart prefix (closed bars)
        ▼
Existing MarketSeries + P23Facade canonical validation / provenance
        │
        ▼
Existing MasterTraderOrchestrator (extended, NOT duplicated)
        ├── runV4Cycle(series, V4CycleRequest) ──► V4IntelligenceCoordinator (new typed layer)
        │        ├── V4Contracts: cycle state machine, decisions, evidence, specialist reports, timeline
        │        ├── V4Reasoning: CalibrationGate, ReasoningCore, ConflictResolver
        │        ├── V4Regime: multi-trait regime assessment + transitions
        │        ├── V4Hypothesis: validation, Jaccard dedup, priority, candidate generation
        │        ├── V4Market: provenance-first market context; Profile A/B comparison; regime
        │        ├── Existing InstitutionalReplayEngine / ProfileABIntelligence / Structure / Footprint / BigTrade / OrderFlow
        │        ├── Existing HypothesisEngine via AutonomousOrchestrator.runHypothesis (frozen legacy hypothesis)
        │        ├── Existing BacktestLabEngine (audit run; SharedExecutionEngine kernel)
        │        ├── Existing AdversarialCriticEngine (deterministic independent critic)
        │        ├── Existing deterministic RiskEngine + RiskContextEvaluator + V4RiskContextResolver
        │        ├── Existing AgentSkill/AgentToolRegistry (allowlist + capability report) + 24 tools
        │        ├── Existing RunCardBuilder + ResearchMemoryStore (schema-compatible V2)
        │        ├── Existing StrategyVersionStore (immutable metadata + archive; no auto-promotion)
        │        ├── Existing V3 IntelligenceCoordinator.buildTrace (extended 20-layer trace)
        │        └── Existing V4AiAssistService boundary over P23Facade gateway (offline-first, tool-free)
        └── runV4BoundedResearchLoop(series, budgets, cancellation) ──► V4AutonomousResearchLoop
                 └── Existing queued hypotheses + HypothesisEngine + critic + risk context + memory
```

`AutonomousController` exposes the V4 actions and UI state. The seven V4 views are rendered inside the existing `QuantDestination.AI_INTELLIGENCE` destination (`QuantScreens.kt` calls `V4IntelligenceSections`), so the ten destinations and screen identities are unchanged.

## 2. Existing components reused (not replaced)

| Concern | Existing component | V4 use |
|---|---|---|
| Canonical data / quality | `P23Facade.validateSeries`, `DataQualityEngine`, `LegacyMarketDataBridge` | V4 validates every series and abstains on unusable data before analysis. |
| Replay/profile/structure/order-flow | `InstitutionalReplayEngine`, `ProfileABIntelligence`, `StructureIntelligence`, `FootprintEngine`, `BigTradeEngine`, `OrderFlowEngine` | `V4MarketIntelligence.evaluate` composes their outputs; no new feature engine. |
| Hypotheses/experiments | `HypothesisEngine`, `AutonomousOrchestrator.runHypothesis`, `ImmutableExperimentStore` | V4 validates/generates typed hypotheses, then executes an existing frozen queued hypothesis through the existing engine. |
| Backtest/execution | `BacktestLabEngine`, `SharedExecutionEngine`, `ResearchEvolution` | Audit backtest and V3 research integration; unchanged kernel. |
| Critic | `AdversarialCriticEngine` | Deterministic critic called with explicit evidence/cost/risk context; translated to V4 critic verdicts. |
| Risk | `RiskEngine`, `RiskContextEvaluator`, `RiskPolicyConfig`, `P23Facade.evaluateV4PaperRisk` | Final authority; fail-closed dynamic context. |
| Tools/skills | `AgentToolRegistry`, `AgentToolCatalog` (24 tools), `AgentSkills` (9 specialists) | Allowlist enforcement, capability report, contracts and permissions preserved. |
| Memory/Run Cards | `RunCardBuilder`, `ResearchMemoryStore`, `ResearchRunCard` | Additive V4 categories/fields/query/integrity; schema v1 compatible. |
| Versions | `StrategyVersionStore` | Additive fields and `archiveVersion`; existing reject/rollback/promote flows untouched. |
| Trace | `IntelligenceCoordinator.buildTrace` (20 layers) | Additive fields and linking; existing call sites and V3 tests unchanged. |
| External AI | `P23Facade` gateway configure/execute, `ModelRouter`, budget/audit | Offline-first `V4AiAssistService` uses existing gateway config; no new provider abstraction. |

## 3. New V4 components

| File | Responsibility |
|---|---|
| `core/p23/.../v4/V4Contracts.kt` | `CycleState`, `CycleStateMachine` (auditable, rejects skipped transitions), `CycleDecision`, `ReasoningStage`, `EvidenceItem`, `EvidenceType`, `SpecialistStatus`/`SpecialistReport`/`SpecialistOutput`, `SpecialistOpinion`, `CalibrationDecision`, confidence dimensions, timeline events. |
| `V4Reasoning.kt` | `CalibrationGate` (probability only with verified calibration record), `ReasoningCore.buildRecord` (8 deterministic stages; no hidden chain-of-thought), `ConflictResolver` (preserves opinions, compares quality/time/source/window/timeframe, abstain on material conflict; no averaging). |
| `V4Regime.kt` | Multi-trait closed-bar regime (`TRENDING_UP/DOWN`, `RANGE`, `HIGH/LOW_VOLATILITY`, `BREAKOUT`, `BREAKDOWN`, `TRANSITION`, `UNKNOWN`), ATR/ADX/structure/volatility features with source/quality, separate uncalibrated regime confidence, transition flags. |
| `V4Hypothesis.kt` | Typed measurable hypothesis contract, vague/forbidden-promise rejection, Jaccard similarity dedup/linking, explicit priority ranking and context-based candidate generation (with counter-hypothesis, costs, invalidation). |
| `V4Market.kt` | Provenance enums (`REAL_TRADE_DATA`, `REAL_ORDER_BOOK`, `OHLCV_PROXY`, `SYNTHETIC_DATA`, `UNAVAILABLE`), profile comparison statuses (`CONFLUENT/DIVERGENT/NEUTRAL/INSUFFICIENT_DATA`), order-flow/DOM/big-trade summary without fabrication. |
| `V4Risk.kt` | `V4RiskContextResolver.fromPaperSummary` (active simulated paper session only; absent/mismatched session leaves account null → UNKNOWN), `RiskAuditTrail` with precedence verification and fingerprint/inputs/missing inputs/checks/reasons/warnings/timestamp. |
| `V4Experiment.kt` | `CostModelV4`, `ExperimentSpecV4`, validation (missing fields, fingerprint mismatch, zero costs, windows, risk limits), `V4ExperimentMetrics.fromSnapshot` (null + explanation for missing), wrapper for existing `ResearchEvolution`. |
| `V4Evolution.kt` | Lifecycle mapping, 12-gate evaluator (`PromotionGateReport`; sequential evidence-supported lifecycle; missing evidence blocks; no auto-promotion), bounded optimizer over approved `valueAreaPct` only with eval/grid/bar/time budgets, timeout/cancellation, immutable draft candidate creation. |
| `V4Ai.kt` | Offline-first structured AI-assist contract using existing gateway config; untrusted-input boundary, injection markers, truncation, structured validation, no tools, never authoritative, NOT_CONFIGURED when gateway unconfigured. |
| `V4ResearchLoop.kt` | Bounded autonomous research loop over existing queued hypotheses; deduplicates already evaluated hypotheses, enforces cycle/experiment/time/failure budgets and cancellation, records memory, collects follow-up questions, never promotes or mutates strategies. |
| `V4IntelligenceCoordinator.kt` | Orchestrates the V4 cycle, data-quality abstain path, 9 specialist reports, experiment, critic, conflict, risk audit, confidence dimensions, Run Card, memory, trace, timeline and 12-gate readiness report. |

## 4. Modified existing files

- `agent/MasterTrader.kt`: creates one `V4IntelligenceCoordinator` inside the existing `MasterTraderOrchestrator`, adds `runV4Cycle`, `runV4BoundedResearchLoop`, `latestV4Report`, `latestV4LoopReport`; legacy `runCycle` behavior is preserved.
- `agent/Skills.kt`: additive defaulted contract fields (`inputContract`, `outputContract`, `timeoutMs`, `resourceLimits`, `failureBehavior`, `auditRequirements`).
- `agent/ToolRegistry.kt`: additive `enforceAgentAllowlist` context flag (default false preserves legacy callers), specialist allowlist/permission checks, `ToolCapabilityState`/`ToolCapabilityReport` and `capabilityReport(...)`.
- `agent/RunCards.kt`: 8 V4 memory categories (adds 4 new enum values), defaulted V4 contract fields, extended recording, bounded `query`, `findById`, `updateEntry`, `verifyIntegrity`; schema v1 files load with defaults. New category guards reject unsupported verification states and verified findings without a COMPLETED verified Run Card.
- `P23Facade.kt`: `toolBackend.activePaperSummary`, `v4RiskContextProvider`/`evaluateV4PaperRisk`, `executorConnectedTools`, `toolCapabilities()`, V4 memory helpers.
- `v3/IntelligenceCoordinator.kt`: additive fields on `LayerTrace`/`IntelligenceTrace` (layer id/name, inputs/outputs, timestamp/duration, warnings, invalidation, error details, trace links) and optional parameters on `buildTrace`; old call sites compile unchanged.
- `StrategyVersionStore.kt`: additive V4 version metadata (`parameterHash`, `logicHash`, `changeDescription`, `experimentReferences`, `validationStatus`, `approvalStatus`, `archived`, `archivedReason`), `archiveVersion` (active version protected), integrity check covers new fields; existing lifecycle methods preserved.
- `feature/autonomous/AutonomousController.kt`: V4 actions/state and paper-session risk bridge; `paperEngine?.summary()` connected to `activePaperSummary`.
- `feature/autonomous/QuantScreens.kt`: inserts `V4IntelligenceSections` at the top of `AiIntelligenceDestination`.
- `feature/autonomous/V4QuantScreens.kt` (new): seven V4 views with filters and test tags.
- `.github/workflows/android-ci.yml`: push branch `feat/v4-agent-intelligence`, PR base `feat/v3-intelligence-evolution`, V4 guard/verifier steps, `fot-v4/` artifacts.

## 5. Data flow and orchestration flow

1. **OBSERVE** — active chart prefix (`activeSeries()`) → canonical `validateSeries`; dataset fingerprint from existing VectorBT adapter; real observations only.
2. **VALIDATE** — unusable data (gap/duplicate/stale/invalid/out-of-order/etc.) → fail-closed `ABSTAINED` path: 2 specialists executed (data quality FAILED, risk COMPLETED), 7 SKIPPED, no experiment, INCOMPLETE Run Card, KNOWN_DATA_LIMITATION memory, trace with skipped layers. No synthetic/invalid data is treated as live.
3. **ANALYZE** — regime assessment, replay step (point-in-time last index), Market Structure/Profile A/B/Footprint/BigTrade/OrderFlow context with provenance; 9 specialist reports (structured output/status; idle specialists are SKIPPED, never RUNNING), tool invocations audited with truthful capability outcomes.
4. **HYPOTHESIZE** — context candidates generated and validated/deduplicated/ranked; one frozen existing queued hypothesis selected for experiment (criteria never modified).
5. **EXPERIMENT** — existing HypothesisEngine executes the frozen hypothesis; BacktestLabEngine audit run; V4 spec validation and metrics normalisation; absent metrics stay null with explanations.
6. **CHALLENGE** — deterministic `AdversarialCriticEngine` with explicit evidence refs, synthetic/OOS/cost flags, alternative explanations; V4 critic report with verdict, biases, missing evidence, failure scenarios; critic acceptance never production approval.
7. **RISK REVIEW** — `evaluateV4PaperRisk` using dynamic paper-session summary if available; `RiskAuditBuilder` records policy version, context fingerprint, input values (within assumptions), missing inputs, checks, final state, reasons, warnings, timestamp. Precedence verified: `BLOCKED > UNKNOWN > WARNING > PASS`.
8. **DECIDE** — deterministic decision logic; AI cannot override; `ENTER_PAPER` only under exact Risk PASS, complete context, usable data, critic acceptance and user paper enablement. A simulated entry tool call is only attempted when all conditions hold; on synthetic data entry is never authorized.
9. **RECORD** — COMPLETED/INCOMPLETE Run Card with metrics, warnings, provenance, reproducibility; 20-layer trace with V4 links (Run Card, risk audit, tool audit IDs, memory references, dataset fingerprint, config hash, strategy version); timeline; memory entry in V4 category with verification state; 12-gate readiness report.
10. **LEARN / REASSESS** — bounded research loop can run queued hypotheses within budgets, recording memory and follow-up questions; no auto-promotion, no production replacement, no live order.

## 6. Risk integration detail

- `V4RiskContextResolver.fromPaperSummary(symbol, series, summary, nowMs)` returns `null` when series is null; account is populated **only** when an active `PaperSessionSummary` matches symbol, is `simulatedOnly`, and has finite positive equity. A missing or mismatched session yields `account = null` and warnings; `RiskContextEvaluator` produces `UNKNOWN`.
- Instrument specs and costs come from the existing labelled `SimulationRiskContextModel`/`CostModel` (`SIMULATION_MODEL:explicit-cost-assumption`), not live venue data; this is stated in `assumptions` and evidence limitations.
- `RiskAuditTrail.allowsSimulatedEntry` requires final PASS, no missing inputs, no blockers, and verified precedence.
- `AutonomousController` sets `p23Facade.toolBackend.activePaperSummary = { paperEngine?.summary() }`; the legacy `MasterTrader.runCycle` path still uses its existing explicit simulation context so old tests remain green.

## 7. Determinism and preservation

- V4 cycle tests with identical series, fixed clock and fresh state produce identical dataset fingerprint, decision, verdict, metrics, risk context fingerprint, layer states, promotion gate statuses, critical decision fingerprint and Run Card hash; Run Card verification passes.
- No existing files were deleted. Existing V3 docs, screenshots, P2.3 artifacts, templates, stores and tests remain.
