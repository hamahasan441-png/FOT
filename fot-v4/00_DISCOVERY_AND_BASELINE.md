# 00 — V4 Discovery and Baseline (W0)

> **Dated note — 2026-12-17T17:30:10Z:** This W0 file is the preserved historical baseline. Current canonical state after PR #11 and the integration-hardening mission is in `fot-v4/12_CURRENT_STATE_ADDENDUM.md`: PR #11 merged into `feat/v3-intelligence-evolution` at `cc3924`, `main` remains `8bc81ce`, and candidate branch `integration/v4-main-hardening` contains merge `e4b1414` plus hardening commit `3335161` (not merged into `main`).

Date: 2026-12-17 (UTC). Repository: `hamahasan441-png/FOT`. W0 was completed before any V4 source-code change. This file records what the canonical repository contained and what was observed.

## 1. Git and pull-request baseline

- Verified `main` HEAD: `14e14f3a82d7f7e63959181c4465dfa1d8083b0e` (merge of PR #9). Post-merge CI run `50036134345` was success (per V3 evidence).
- V3 branch `feat/v3-intelligence-evolution` was at `f409868ed207f11d948d95badf219948253da0e7`; working tree was clean before V4 work.
- V4 branch created from that V3 head: `feat/v4-agent-intelligence` (V4 depends on V3 modules and PR #10 is still open, so V4 is stacked on the V3 branch and does not rewrite `main`).
- Open pull request at W0: PR #10 (`feat/v3-intelligence-evolution` -> `main`, review only, `auto_merge = null`, not merged). V3 content commit `2846877` passed PR CI run `50050044857` at `2026-12-17T12:22:33Z`.
- Historical PRs #1–#9 are closed; the repository is at P2.3.1 institutional terminal plus V3 intelligence.
- V4 branch at W0 start: no changes to existing source, templates, data stores, charts, or user records.

## 2. Baseline build and tests (actually run before V4 edits)

Command:

```text
./gradlew :core:p23:test :core:autonomous:test --offline -q
```

Result: exit code `0` (BUILD SUCCESSFUL, no test failures).

Parsed JUnit XML at baseline:

| Module | Test files | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|---:|
| `:core:p23` | 12 | 60 | 0 | 0 | 0 |
| `:core:autonomous` | 12 | 89 | 0 | 0 | 0 |

Existing local baseline failures: none observed. Full Android unit/UI tests, Roborazzi, lint and APK build were not re-run in W0; the last recorded CI run for V3 content `2846877` completed success (run `50050044857`), including build, tests, screenshot recording and lint. No Android emulator or physical device is available; device tests are NOT TESTED.

## 3. Module and Gradle structure

`settings.gradle.kts` includes 25 modules: `:app`, `:core:common`, `:core:model`, `:core:charts`, `:core:indicators`, `:core:strategy`, `:core:marketdata`, `:core:intelligence`, `:core:autonomous`, `:core:p23`, `:core:fixtures`, `:core:designsystem`, `:core:database`, `:core:network`, `:core:security`, `:feature:dashboard`, `:feature:workspace`, `:feature:marketwatch`, `:feature:intelligence`, `:feature:research`, `:feature:virtual`, `:feature:settings`, `:feature:autonomous`, `:services:gateway`, `:spike:chartbench`.

`:core:p23` is a pure-Kotlin JVM module depending on `:core:model`, `:core:common`, `:core:marketdata`, `:core:autonomous`, `:core:charts`, `:core:strategy`, `:core:indicators`, `kotlinx.serialization.json`, `okhttp`, with JUnit/fixtures for tests. It is the natural home for V4 agent contracts and coordination. `:core:autonomous` owns the shared point-in-time execution kernel, backtest lab, walk-forward optimizer, hypothesis engine, strategy version store, learning store, paper engine and deterministic RiskEngine. `:feature:autonomous` owns the shared-state Quant OS controller and Compose destinations. `:app` owns the navigation host and Android UI tests.

## 4. File-level capability map (verified in source)

| V4 area | Existing file(s) / class(es) | Status at W0 |
|---|---|---|
| Canonical market data / provenance | `core/p23/.../marketdata/MarketDataContracts.kt`, `MarketDataRouter.kt`, `LegacyMarketDataBridge`; `core/marketdata/...` | Implemented over synthetic fixture and unconfigured/blocked providers. Live providers NOT CONFIGURED/BLOCKED. |
| Master Trader | `core/p23/.../agent/MasterTrader.kt` (`MasterTraderOrchestrator`, `MasterTraderCycleReport`, `ConfidenceBreakdown`) | Existing observe -> validate -> regime -> tools -> hypothesis -> experiment -> critic -> risk -> paper decision -> Run Card -> memory. Uses `facade.riskContextFor` (default explicit `SIMULATION_MODEL`). No V4 cycle-state machine, reasoning stages, conflict report, Specialist reports or trace linking. |
| Autonomous scheduler/orchestrator | `core/autonomous/.../orchestration/AutonomousOrchestrator.kt` | Owns observation, hypothesis queue/experiment, full learning cycle, template evaluation, deterministic AI roles. No bounded V4 autonomous research loop with stop reasons/budgets. |
| Tool registry | `core/p23/.../agent/ToolRegistry.kt` (`AgentToolRegistry`, `AgentToolCatalog`, 24 tools) | Typed/permission/bounds/timeout/cancellation/audit implemented. No truthful per-tool capability state report; agent allowlist is not enforced by `agentId`. |
| Skills/specialists | `core/p23/.../agent/Skills.kt` (9 `AgentSkill`) | Mission, tool names, permissions and required evidence exist. Missing explicit typed input/output contracts, timeout/resource limits, failure behavior and runtime specialist status/report. |
| Risk | `core/autonomous/.../ai/RiskEngine.kt`, `core/p23/.../risk/RiskContext.kt` | Deterministic `RiskEngine` with BLOCKED > UNKNOWN > WARNING > PASS. `RiskContextEvaluator` fail-closed. Default `SimulationRiskContextModel` supplies a labelled 100k paper simulation account; no V4 dynamic paper-session account bridge or structured risk audit with context fingerprint. |
| V3 intelligence | `core/p23/.../v3/*.kt` (8 files) | 20-layer coordinator, unified templates, resolver, Profile A/B metadata, causal structure, cross-engine aggregator, research evolution. Trace lacks duration/input/output/warnings/invalidation per layer and Run Card/tool/memory/config links. |
| Backtest / WFO / research | `core/autonomous/.../execution/SharedExecutionEngine.kt`, `BacktestLab.kt`, `WalkForwardOptimizer.kt`; `core/strategy/...`; `core/p23/.../quant/InstitutionalResearch.kt`; `core/p23/.../v3/ResearchEvolution.kt` | Existing shared kernel, Backtest Lab, WFO, institutional backtester, Monte Carlo, sensitivity. V4 needs experiment specification/cost validation, explicit OOS gate, bounded parameter optimization and promotion gates over these kernels (no new backtest engine). |
| Hypotheses | `core/autonomous/.../research/HypothesisEngine.kt` (11 templates) | Frozen hypotheses, experiments. V4 needs structured measurable hypothesis contract, vague rejection, counter-hypothesis, similarity dedup/linking, explicit research priority ranking. |
| Strategy versions | `core/autonomous/.../evolution/StrategyVersionStore.kt` | Immutable versions and human-primary promotion chain (DRAFT -> ... -> HUMAN_APPROVAL -> PROMOTED) with explicit phrase. Missing V4 lifecycle mapping (RESEARCH/ROBUSTNESS_REVIEWED/OOS_VALIDATED/etc.), 12-gate promotion matrix, parameter/logic hash fields, bounded optimizer. |
| Research memory / Run Cards | `core/p23/.../agent/RunCards.kt` (`ResearchMemoryStore`, `RunCardBuilder`) | Append-only hash-verified Run Cards and 4 memory categories with fail-closed VERIFIED_FINDING. Missing 8 V4 categories, V4 memory contract fields, bounded query retrieval and batch Run Card hash verification. |
| AI gateway | `core/p23/.../ai/*.kt`, `P23Facade.executeGateway`, `services/gateway` | Fail-closed gateway config, dynamic model routing, budgets, audit, structured validation, privacy checks, offline NOT_CONFIGURED. V4 needs an explicit offline/structured AI-assist boundary that exposes AI-dependent fields as unavailable and enforces prompt/output non-authority. |
| Order flow / Profile A/B | `core/p23/.../quant/FootprintEngine.kt`, `BigTradeEngine.kt`, `DualHvnEngine.kt`, `OrderFlowAnalytics.kt`, `LiquidityMarketStructure.kt`, `ProfileABIntelligence.kt` | Genuine/proxy/unavailable modes preserved; Profile A/B metadata in shared chart layer. Missing unified `OrderFlowProvenance` classification and `CONFLUENT/DIVERGENT/NEUTRAL/INSUFFICIENT_DATA` comparison mapping (V3 uses UNKNOWN). |
| Regime | `core/autonomous/.../execution/Metrics.kt` (`RegimeClassifier`), V3 coordinator | Existing regime strings and simple classifier. Missing explicit V4 regime categories, separate regime confidence, transition detection and feature sources. |
| UI | `feature/autonomous/.../AutonomousController.kt`, `QuantOsScreen.kt`, `QuantScreens.kt`, `QuantScreens2.kt`, `P23Screens.kt`, `InstitutionalTerminalScreen.kt` | 10 `QuantDestination` values (existing test asserts 10), shared chart state, AI Intelligence destination, Research & Data destination, V3 Template Studio section. No integrated V4 Agent Command Center, Activity Timeline, Trace Explorer, Specialist Workspace, Strategy Evolution Studio, Memory Explorer or Profile A/B comparison view. |
| Navigation/app | `app/src/main/java/com/fot/app/FotApp.kt` | Routes preserved; new V4 UI should live inside existing destinations to preserve screen identities and the 10-destination assertion. |
| Guards and CI | `tools/phase2`, `phase21`, `phase22`, `phase23`; `.github/workflows/android-ci.yml` | Guards/verifiers and full Android CI pass on V3 content `2846877`. No V4 guard/verifier yet. |

## 5. Baseline gaps and risks relative to V4

1. `MasterTraderOrchestrator` has no explicit V4 cycle states, decision vocabulary, evidence records, reasoning stages, conflict resolution, specialist audit, Trace V2 linking or autonomous research loop.
2. The default legacy risk context is an explicit simulation model. V4 needs a dynamic paper-account RiskContext path; missing critical inputs must produce `UNKNOWN` and never authorize a paper entry. Legacy P2.3 tests must remain green.
3. Tool descriptors do not expose truthful capability states and the registry does not enforce specialist allowlists by `agentId`.
4. `StrategyVersionStore` is immutable and human-gated, but V4 needs an explicit 12-gate promotion evaluator without bypassing or overwriting it, plus bounded parameter search over existing kernels.
5. `ResearchMemoryStore` needs additive V4 categories/fields/retrieval/integrity checks while preserving schema compatibility with existing `research_memory.json` files.
6. V3 `IntelligenceTrace` needs extra per-layer fields and Run Card/config/tool/memory/risk links while preserving existing V3 tests.
7. External services (OpenRouter, gateway, live Bitfinex, Dukascopy, JForex, real VectorBT worker), physical-device/performance tests and R8 remain NOT CONFIGURED / BLOCKED / NOT TESTED as documented in `fot-v3`.
8. UI must not add a second chart, engine, store or application; V4 UI goes into existing routes/destinations using the Obsidian/graphite/FOT-gold design system.

## 6. Baseline conclusion

W0 is complete: repository baseline, module map, capability map, tests and gaps are recorded before V4 source edits. Implementation will reuse existing engines/stores and add a typed V4 layer over them. No existing working code, templates, user data, public APIs, routes or safety boundaries will be deleted or overwritten.

## 7. Commit provenance note

- The initial W0 discovery document was committed as `f5a04fb` before any V4 source-code change. This provenance note was appended in a later commit for artifact verification; it does not change the recorded baseline or test evidence.
