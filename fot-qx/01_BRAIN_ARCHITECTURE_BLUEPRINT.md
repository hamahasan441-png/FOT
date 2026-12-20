# FOT QX — Brain Architecture Blueprint

> **QX v2 revision:** the authoritative 67-role specification is [03_BRAIN_REGISTRY_67.md](03_BRAIN_REGISTRY_67.md), [brain_registry_v2.json](brain_registry_v2.json), [04_PRODUCT_UI_DATA_SPEC.md](04_PRODUCT_UI_DATA_SPEC.md), and [05_EXECUTION_BACKLOG_V2.md](05_EXECUTION_BACKLOG_V2.md). One Master + 66 specialist roles. This earlier document describes functional groupings and is retained for engineering context. QX-00 initial audit is in progress; no runtime delivery is implied.

**Status: Proposed design, not proof of implementation.** Derived from the user-shared FOT conversation dated 2026-12-20 and mapped against the FOT repository. The system has **one Master Brain + eight logical intelligence domains**. A domain is **not necessarily a separate LLM or network call**: deterministic Kotlin engines do most calculations; selected AI models explain, critique and propose bounded experiments.

## 1. System graph

```mermaid
flowchart TB
  U[Android User: chat + chart + controls] --> M[Master Brain: task planning, orchestration, arbitration]
  M --> D[Market Intelligence]
  M --> O[Order Flow Intelligence]
  M --> Q[Quant Intelligence]
  M --> R[Autonomous Research]
  M --> V[Scientific Validation]
  M --> X[Risk & Execution Simulation]
  M --> K[Memory & Learning]
  M --> S[System & Model Intelligence]
  P[Canonical Market Data + Provenance + Capability Gates] --> D & O & Q & R & V & X
  R --> E[Single shared execution kernel / existing research protocol]
  V --> E
  D & O & Q & R & V & X --> K
  S --> M
  M --> UI[Chart overlays / compact evidence cards / optional deep detail]
  K --> M
```

**Rule:** the Master Brain cannot forge measurements or override deterministic risk/data-quality gates. It arbitrates evidence, conflict and abstention, then generates a chart-visible decision plus a traceable explanation.

## 2. Brain registry and shared contracts

One versioned `BrainRegistry` defines for each domain/specialist: `brainId`, semantic version, objective, required input capabilities, supported asset classes/timeframes, calculation mode (`DETERMINISTIC`, `AI_ASSISTED`, `AI_ONLY`), optional user-assigned model ID, dependencies, cost/CPU/RAM budget, cancellation policy, accepted output schema, failure modes, and acceptance tests.

**Required request fields:**
- `runId`, `correlationId`, `brainId`, `instrument`, `timeframe`, `asOfUtc` and `dataCutoffUtc` (point-in-time boundaries);
- immutable `datasetId` / dataset fingerprint / source venue, `eventKinds`, volume semantics, source licence, timestamp freshness and quality report;
- model assignment snapshot and permissions, token/cost/runtime ceilings, deterministic seed and cancellation token;
- privacy boundary (no provider upload without explicit BYO provider configuration).

**Required result fields:**
- `schemaVersion`, `brainId`, `runId`, timestamps, `status` (SUPPORTED / DEGRADED / UNAVAILABLE / ERROR / ABSTAIN);
- structured observations, hypotheses and optional signal proposal; evidence references and input provenance;
- `confidenceKind` (uncalibrated judgement vs empirically calibrated probability), `qualityFlags`, uncertainty, contradictions, known limitations;
- derived metrics with exact calculation method/version, model ID actually used, token/cost/CPU spent;
- reproducibility hashes and chart annotation IDs.

Default `ABSTAIN` if an input is stale, incomplete, unlicensed, inconsistent or missing a required capability. Independent outputs are **not** forcibly averaged into an attractive score. `MasterDecision` carries a verdict (`BUY_CANDIDATE`, `SELL_CANDIDATE`, `WAIT`, `NO_DATA`, `RESEARCH_ONLY`) and explicitly says whether it is simulation-only. An AI judgement is never an executable order.

## 3. Logical domains, specialist duties, implementation mapping

### B0 — Master Brain (orchestration / evidence arbitration)
- **Input:** user chat command + current chart and run state + all domain outputs + provenance + risk status.
- **Output:** auditable task plan, conflicts, prioritized next tests, decision card, concise chart annotations, abstention reason.
- **Methods:** observe → understand → question → hypothesize → discover → experiment → challenge → validate → remember → improve; budgeted task DAG; dependency-aware retries; critic as independent evidence.
- **Reuse:** `core/autonomous/.../orchestration/AutonomousOrchestrator.kt`, `core/p23/.../v4/V4ResearchLoop.kt`, research protocol and existing role contracts.
- **Missing integration:** one domain output contract, durable workflow controller, UI conversation linkage, contradiction/evidence arbitration.
- **Acceptance:** identical inputs + frozen code/data → identical deterministic decision fields; AI uncertainty never becomes unsupported trade probability; cancellation checkpoint is durable.

### B1 — Market Intelligence (price/context)
- **Specialists:** price action; structure HH/HL/LH/LL/BOS/CHoCH; support/resistance; supply/demand; sweeps and liquidity pools; multi-timeframe; volatility; regime/transition; sessions/seasonality; macro/cross-market/sentiment/news when verified datasets exist; scenario builder and historical similarity.
- **Output:** `MarketStateVector` with method versions, confidence semantics, event timestamps and data-quality envelope.
- **Reuse:** `MarketObserver`, `core/p23/quant/LiquidityMarketStructure.kt`, V5 regime/applicability work; no duplicate classifiers.
- **Gate:** news/macro/sentiment modules remain `UNAVAILABLE` without provider-specific timestamped inputs. Correlation is not causal evidence.

### B2 — Order Flow Intelligence (trade/microstructure)
- **Specialists:** footprint bid/ask; signed delta/CVD; trade-size clusters and big trades; stacked imbalance; absorption/exhaustion (with conditions); Time & Sales; volume/market profile POC/VAH/VAL/HVN/LVN; auction acceptance/failure; order-book depth/heatmap; cancellations/iceberg *estimates*; cross-venue and liquidation measures when source permits.
- **Input gates:** `TRADE` with aggressor side for genuine signed volume; `QUOTE` only for quote-derived approximation; L2 snapshots + incremental book updates for order-book reconstruction. OHLC alone cannot generate genuine signed delta, footprint or DOM.
- **Output:** events, distributions, levels, capability class (`GENUINE/INFERRED/APPROXIMATED/UNAVAILABLE`) **per metric**, timestamped chart markers.
- **Reuse:** `core/p23/quant/{FootprintEngine,BigTradeEngine,DualHvnEngine,OrderFlowAnalytics,InstitutionalChartLayer}.kt`, `quant/replay/EventReplayer.kt`, `core/charts/orderflow/`.
- **Acceptance:** quote-only and OHLC-only inputs never produce a genuine delta or depth label; cross-timeframe replay agrees with causal event order.

### B3 — Quant Intelligence (math, not AI guesswork)
- **Specialists:** distribution/CI and Bayesian updating; anomalies/change-points; information theory; nonlinear and symbolic candidate models; feature attribution; lead/lag; volatility forecasting; Monte Carlo and portfolio-correlation analysis; causal/counterfactual *hypothesis testing*.
- **Output:** statistical evidence with assumptions, sample sizes, intervals and reproducible calculation IDs.
- **Reuse:** `core/autonomous/stats/`, `core/autonomous/regime/`, canonical backtest kernel.
- **Gate:** never claim causation from a backtest correlation, or a calibrated probability without out-of-sample calibration and checks.

### B4 — Autonomous Research (candidate discovery)
- **Specialists:** Research Planner; Hypothesis Generator; Strategy/Indicator/Template Creator; bounded parameter optimizer/evolution; strategy composition/transfer; counterexample generator; experiment scheduler; discovery direction and failure deduplication.
- **User commands:** “Study XAUUSD M5 for one year and find a candidate” or “Test my liquidity-sweep idea”. Select **one research target instrument per run**, while the catalog may contain data for other instruments.
- **Output:** immutable candidate specification (DSL rules, thresholds, entry/exit/stops, data requirements), `StrategyDNA` parent IDs, validation plan, audit trail. LLM-proposed DSL is schema-validated and sandboxed; **no arbitrary generated Kotlin code execution** on device.
- **Reuse:** `HypothesisEngine`, `StrategyBuilder`, `TemplateOs`, `V4AutonomousResearchLoop`, `V4ResearchProtocol`, experiment and version stores.
- **Gate:** stop when budget exhausted or data unavailable; never self-promote a candidate.

### B5 — Scientific Validation (critic / truth maintenance)
- **Specialists:** point-in-time look-ahead; purged/embargoed CV; walk-forward; untouched final holdout; CSCV/PBO; deflated Sharpe and multiple-testing ledger; block bootstrap and Monte Carlo; realistic transaction costs; parameter sensitivity; regime stability; adversarial critic; replication.
- **Output:** research dossier with `ACCEPT/REJECT/INCONCLUSIVE` and precise reasons, all tried candidates including failures, hash-linked dataset/trial versions.
- **Reuse:** `SharedExecutionEngine`, `WalkForwardOptimizer`, `StatPolicy`, `TrialRegistry`, `core/p23/v4/protocol/`, research dossier schema.
- **Gates:** prevent train/validation/test leakage; run each untouched holdout only under explicit final-gate policy; comparisons must use compatible cost/data assumptions; no claimed “guaranteed profitable strategy”.

### B6 — Risk & Execution Simulation
- **Specialists:** spread/commission/slippage, swap/funding, latency/gap/partial fill and queue estimates where data supports; sizing, max drawdown, tail/CVaR, exposure, risk-of-ruin, daily-loss and correlation limits.
- **Output:** simulated fill assumptions + rejected/not-tradable result when evidence or risk gate fails.
- **Reuse:** canonical Risk Engine, `BacktestLab`, `SharedExecutionEngine`, existing paper engine.
- **Gate:** cost models clearly tag inferred fills and limitations; the deterministic Risk Engine's final veto cannot be reversed by a model.

### B7 — Memory & Learning
- **Specialists:** Strategy DNA + version lineage; negative knowledge/failure memory; market memory; single Experiment Registry; knowledge graph/claim lineage; model/decision history; research checkpoints.
- **Output:** append-only experiment/claim references, searchable failed hypotheses and capability-aware evidence, resumed task state.
- **Reuse:** `ExperimentStore`, `LearningStore`, `StrategyVersionStore`, existing knowledge ledger and Run Cards, V5 `LayoutStore`.
- **Gate:** no second competing experiment repository. Store rejected, inconclusive, unavailable and verified distinctly. Retention and deletion stay subject to D13-18.

### B8 — System & Model Intelligence (Android + BYO models)
- **Specialists:** provider and user-selected model registry; local task scheduler; retry/budget/circuit breaker; secret management; data provenance and quality monitoring; app/CPU/RAM/battery/network health; diagnostics.
- **Models:** OpenAI, Anthropic, Gemini, OpenRouter, DeepSeek, Mistral, Groq, xAI and custom compatible APIs **only when the user has configured them and they support the needed capability**. This list expresses extensibility, not preconfigured integrations.
- **Reuse:** `core/p23/ai/ModelRouter.kt`, `GatewayTransport.kt`, `core/security`, `feature/settings/ProviderScreens.kt`, Room/DataStore/WorkManager.
- **Required change:** current `TaskRoutePolicy.allowFallback=true` is inconsistent with user preference; effective runtime policy must be **fallback OFF unless explicitly enabled**, and must never route to another model silently.
- **Android-only:** no mandatory FOT-hosted gateway, PC/VPS or Docker. Implement direct HTTPS/BYO adapters where provider policies permit; preserve optional gateway for compatible users but no gateway-only lock-in. Secrets in Android Keystore-backed encrypted storage, not plaintext logs or APK. Android network is not guaranteed after force-stop; durable resume remains available.

## 4. Data truth and canonical market-data contract

| Input | Genuine analytical claims possible | Claims NOT justified |
|---|---|---|
| OHLC | candle/structure, coarse volatility, historical price levels | genuine trades, signed delta, DOM |
| OHLCV exchange volume | per-bar volume/profile approximations at bounded resolution | true bid/ask footprint from bars |
| FX bid/ask quote ticks | spread, quote flow, *labelled approximation* of microstructure | actual aggressive fills or exchange depth |
| Executed trade feed with side | true signed-volume delta/footprint for that venue | full market depth or universal FX liquidity |
| L2 snapshots + book deltas | reconstructed observable venue depth/heatmap with quality caveats | hidden orders, guaranteed iceberg/whole-market liquidity |

Every provider must publish `capability`, `venue`, `latency`, `licence`, `clockQuality`, `freshness`, `gapCount`, `eventKinds`. Unknown licence/entitlement or missing credentials → `NOT_CONFIGURED` or `UNAVAILABLE`, never synthetic substituted as live.

Support user-imported ZIP/CSV through Android Storage Access Framework with zip-slip defense, size caps, streaming parsing, SHA-256 dataset fingerprint, quality/quarantine report. Prefer catalog-backed data before live adapters. Instrument resolution is user-scoped; don't automatically scan every pair at once.

## 5. AI connection & settings screen

The user selects: provider, exact model, API host (validated HTTPS/explicit custom), API key, per-brain overrides, max input/output tokens, estimated/max cost, temperature where supported, privacy/retention constraints, timeout, retries, model test button and optional **explicit** fallback model(s). Persist model IDs and policy snapshots with each experiment. Use validated JSON schemas/tool contracts; reject malformed AI output rather than trust it. Deterministic analysis must run even when AI is offline; AI chat then shows precise `NOT CONFIGURED` or connection error.

No hidden provider/model auto-switching. Separate model reasoning from deterministic calculations and from live market data acquisition.

## 6. User-facing experience

**One chart-first terminal** with switchable workspaces; preserve existing V5 shell and unified layout store. Default chart shows only useful layers; advanced layers appear on demand, with an always visible real/inferred/synthetic provenance state.

- **Main chart:** candlesticks, structure zones, VWAP, support/resistance, sweep and big-trade markers, stop/target/risk overlays. Timeframe and symbol choice are explicit.
- **Optional flow panes:** footprint, delta/CVD, profile, genuine-depth heatmap only if data supports it. Hidden if unavailable, not filled with fake values.
- **Chat/Command panel:** conversational Master Brain, compact decision/evidence chips on the chart, deep rationale in an expandable panel.
- **Research:** create candidate from prompt, run queue with live step states, replay and validation visualizations, result comparison and failure explanations.
- **Settings:** BYO AI/data providers, per-domain model, no-silent-fallback toggle OFF by default, budget/network/battery controls.
- **Mobile:** chart gets visual priority on Compact; multi-pane drag/resize on larger Android screens. Save/restore state through existing V5 layout store.

## 7. Persistence, scheduling & fault recovery

State machine: `CREATED → INPUT_VALIDATION → DATA_RESOLVE → PLAN → OBSERVE → HYPOTHESIZE → GENERATE → BACKTEST → ADVERSARIAL_TEST → WALK_FORWARD → FINAL_GATE → DOSSIER → COMPLETED`. Allow `PAUSED`, `CANCELLED`, `BLOCKED`, `FAILED`, `RESUMABLE` with explicit reason codes.

Each transition atomically commits: run definition; step index; immutable dataset/model/algorithm fingerprints; RNG seed; expenses; intermediate artifacts; decision evidence; failure reason. `Resume` checks hashes and version compatibility and continues from last committed step; if inputs changed, demand explicit fork/restart — no silent recalculation. Use local files/Room and WorkManager for deferrable work, foreground service only where appropriate and user-visible. Budget battery/RAM/CPU, input size and concurrency. The app cannot guarantee uninterrupted computation under OS process termination or force-stop.

## 8. Testing + falsification

Unit/property tests for contracts, gaps, non-repainting closed-bar signals, per-metric provenance, JSON/schema rejection, holdout leak prevention, fold chronology, cost models and deterministic replay. Integration tests for 1-year XAUUSD M5 import → candidate → backtest → walk-forward → dossier using owner-supplied licensed data; negative scenario uses OHLC only to verify true Delta/DOM remain unavailable. Add process-death/pause/resume and network/offline/Android battery tests. Verify on real devices, not just JVM. No screenshot tests (V5-DEC-08). CI green is necessary, not sufficient for live-data and device claims.

## 9. Definition of complete

Do not count names, mock screens or test totals as delivered intelligence. For **each** specialist record `SPECIFIED → CODE_PRESENT → WIRED → TESTED → DEVICE_VERIFIED → DATA_VERIFIED` with evidence links; `BLOCKED` remains distinct. The only acceptable completion claim includes this matrix and hard evidence for relevant devices/data.
