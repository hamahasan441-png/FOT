# FOT P2.3 — Integration Architecture

## 1. Goal and non-negotiable boundary

P2.3 connects market data, external AI, quantitative research and agent workflows into one coherent FOT system. FOT remains the owner of canonical market data, strategy definitions, shared execution (`SharedExecutionEngine`), deterministic `RiskEngine`, paper trading, data integrity and learning. External libraries and LLMs are adapters, never authorities.

No real-money execution, broker order path or second strategy engine exists. The deterministic Risk Engine always has final veto. Existing P1–P2.2.2.1 screens, engines, templates, storage and chart state are preserved.

## 2. Layer model

| Layer | Owner | Implementation | External authority? |
|---|---|---|---|
| Ingestion | P2.3 adapters | Dukascopy offline BI5 ingestor, Bitfinex public REST/WS adapter, synthetic demo provider | No |
| Normalization | FOT canonical contracts | `CanonicalDataset`, `CandleSeries`, metadata, UTC timestamps, provider identity, quality flags (`core/p23/marketdata`) | No |
| Storage | FOT | Existing stores + `P23JsonStore`, Run Cards, Research Memory, atomic writes/backups/quarantine | No |
| AI reasoning | External models via FOT gateway | `:services:gateway` + `OpenRouterClient`, model registry/router, budget, audit; app uses `P23GatewayHttpClient` | No: outputs are validated and never execute actions |
| Research execution | FOT + optional VectorBT | `VectorBtAdapter`/translator, `services/vectorbt_worker`, parity comparator | No: results are comparison evidence only |
| Strategy evaluation | FOT | Existing `SharedExecutionEngine`, Backtest Lab, Walk-Forward, Hypothesis Engine | No |
| Risk validation | FOT deterministic engine | Existing `RiskEngine`, policy versions `fot-risk-engine-2.2.1` / `fot-paper-risk-policy-2.2.1` | Final veto |
| Paper execution | FOT | Existing `PaperTradingEngine` via tool executor; simulated intent only | No broker path |

Data flow: `Provider/Adapter → CanonicalDataset (quality + provenance) → MarketDataRouter (explicit selection, no silent merge) → Tools/Orchestrator/MasterTrader → Hypothesis/Experiment → Independent Critic → RiskEngine → Simulated Paper Decision → Run Card + Research Memory`. A provider failure degrades only its own status; the chart, deterministic engines and Risk Engine continue to work on local/synthetic data.

## 3. Typed contracts (all in `:core:p23`)

- Market data: `CanonicalDataset`, `ProviderDescriptor`, `MarketDataProvider`, `MarketDataRouter`, `InstrumentMappingRegistry`, `CrossProviderComparison`, `DataQualityEngine`, `DataQualityState` (VALID, STALE, DELAYED, DISCONNECTED, GAP_DETECTED, DUPLICATE, CLOCK_SKEW, INVALID, SYNTHETIC, NOT_CONFIGURED), provenance and switch records. `LegacyMarketDataBridge` converts existing `MarketSeries` without changing the chart model.
- AI gateway: `AiExecutionRequest`/`AiExecutionResult`, `AiTaskKind` (main reasoning, independent criticism, chart interpretation, quant research support, secondary verification), `ModelRegistry`/`ModelCapabilityRegistry`, `ModelRouter` with deterministic policy, `RequestBudget`, `TokenCostMonitor`, `StructuredOutputValidator`, `AiAuditSink`, `ProviderHealthMonitor`, `PrivacyApplied`.
- Research: `QuantResearchProvider`, `ResearchDataset`, `ResearchConfiguration`, `ResearchExecutionRequest`, `ResearchExecutionResult`, `ResearchMetrics`, `ResearchArtifact`, `ResearchRunManifest`, `ParityReport`.
- Agents and research memory: 24-tool typed `AgentToolRegistry`, 9 `AgentSkill` specialists, `RunCardBuilder` (immutable SHA-256-hashed `ResearchRunCard`), `ResearchMemoryStore` (VERIFIED_FINDING, REJECTED_HYPOTHESIS, INCONCLUSIVE_EXPERIMENT, UNTESTED_ASSUMPTION), `MasterTraderOrchestrator` with separate confidence dimensions.
- Integrity and status: `StatusRegistry` with mandatory evidence for CONNECTED/VERIFIED, `IntegrityGuardian`, `P23JsonStore`, `P23Facade` as the single Android integration surface.

## 4. Android integration

- `P23Facade(filesDir, nowMs, persist, syntheticSeries)` constructs the router, status registry, gateway client, agent tools, research memory and integrity controls. Persisted files live under `filesDir/p2.3` (config, Run Cards/research memory, quarantine/backups). Restart loads persisted config, Run Cards and research memory.
- `AutonomousController` exposes `p23Facade`, `masterTrader`, gateway configuration/health/model refresh, Master Trader cycle, user paper-enable toggle, explicit data-source selection/compare, and merges P2.3 warnings into `loadWarnings()`. The tool backend reads the active chart series and existing paper/learning summaries so the new infrastructure feeds the existing engines.
- New `QuantDestination.RESEARCH_DATA` (tag `research_data`, label "Research & Data") makes 10 destinations. `QuantOsScreen` routes it to `ResearchDataDestination` in `P23Screens.kt`, keeping the chart strip, modes and existing 9 destinations intact. UI shows provider/data-quality status, data-source actions, gateway URL configuration (token in memory only), budget/cost/audit usage, model capability status, paper enablement, Master Trader report, Run Cards, research memory, hypothesis queue and integrity warnings. It never displays a fabricated connection state.

## 5. Service boundaries and deployment requirements

- `:services:gateway` is a small Kotlin/JVM process (`Main.kt`, default `127.0.0.1:8787`). It reads `OPENROUTER_API_KEY` only from server environment. Optional `FOT_GATEWAY_TOKEN` protects HTTP endpoints; `FOT_GATEWAY_HOST`/`FOT_GATEWAY_PORT` configure binding. Deployment needs JDK 17+ and outbound HTTPS to OpenRouter. No gateway deployment or key is configured in this phase (NOT CONFIGURED).
- `services/dukascopy_ingestor` runs locally as an offline/CLI Python module. Network sources require `FOT_DUKASCOPY_LICENSE_CONFIRMED=YES` after written license confirmation. No undocumented endpoint is scraped.
- `services/vectorbt_worker` runs as an isolated Python process speaking JSON on stdin/stdout. Mock mode is deterministic. Real mode imports optional `vectorbt` 1.2.2 and always labels parity INCONCLUSIVE.
- `services/bitfinex_adapter` is a bounded Go library/CLI package for public market data only, using official `bitfinex-api-go` REST and Gorilla WebSocket for public WS v2. No keys or private endpoints exist. Android does not embed the Go binary; transport from Android to external adapters is NOT CONFIGURED in this phase.

## 6. Threat and privacy controls

Keys are server-side only. The Android app stores only the gateway URL; its optional gateway token stays in memory. Privacy flags `data_collection=deny` and `zdr=true` are sent only when endpoint metadata or `/endpoints/zdr` verifies support; otherwise the endpoint is excluded fail-closed. No EU residency claim is made. All tools have bounded inputs, timeouts, resource limits and audit records. LLMs cannot run shell, SQL, arbitrary code or unrestricted file operations. All retries, downloads, budgets, channels and concurrency are bounded. See `09_SECURITY_AND_INTEGRITY.md`.

## 7. Work cards status

| Card | Scope | Status |
|---|---|---|
| P2.3-W0 | Architecture, licenses, contracts, threat/data provenance | IMPLEMENTED (docs 00–01, 09–11) |
| P2.3-W1 | Shared market-data contracts, router, quality, bridge | IMPLEMENTED; deterministic contract tests pass |
| P2.3-W2 | OpenRouter gateway, model registry/routing, privacy, budget, audit | IMPLEMENTED and mock/contract tested; live OpenRouter NOT CONFIGURED |
| P2.3-W3 | Dukascopy historical BI5 ingestion (ticks/candles, chunks, resume, checksums, JSON/CSV/optional Parquet, quality) | IMPLEMENTED and offline tested; network BLOCKED by license; Parquet NOT CONFIGURED unless pyarrow is installed |
| P2.3-W4 | Bitfinex public REST/WS adapter | IMPLEMENTED and mock tested; live NOT CONFIGURED / NOT TESTED |
| P2.3-W5 | VectorBT isolated worker, translator, normalizer, parity comparator, Run Cards | IMPLEMENTED; mock tests pass; real parity INCONCLUSIVE; Android worker transport NOT CONFIGURED |
| P2.3-W6 | Typed tool registry, 9 skills, critic, memory, Run Cards, MasterTrader | IMPLEMENTED and tested |
| P2.3-W7 | JForex supported live adapter (IClient/IHistory, async reads, reconnect, feature flags) | BLOCKED: SDK license/EULA and authorized credentials not available; no SDK jar bundled |
| P2.3-W8 | Android integration, unified pipeline, orchestrator/hypothesis/risk/paper, UI | IMPLEMENTED with synthetic/deterministic evidence; targeted tests pass; external provider transports NOT CONFIGURED |
