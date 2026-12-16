# D04 — AI Cognitive Architecture

| Field | Value |
|---|---|
| Deliverable | D04 — AI Cognitive Architecture |
| Date | 2026-12-15 |
| Related diagram | `diagrams/05_ai_agent_interaction.mmd` |
| Status | Architecture design; AI deployment/routing/open decisions remain in D13 |

## 4.1 Design principles and responsibility placement

FOT treats "AI" as a coordinated set of specialized capabilities, not one large prompt. The system must be capable and adaptive without becoming unexplainable, expensive, or easy to manipulate.

### Core rules

1. **Deterministic work stays deterministic.** Indicators, pivots, structure labels, FVG/order-block rules, risk calculations, position sizing, order state transitions, and the final decision policy are code, not LLM output.
2. **Every agent has a job and a fallback.** If an agent does not make a measurable contribution, remove it. No agent exists only to make the architecture look complex.
3. **One responsibility, one contract.** Each agent has defined inputs, schema-validated outputs, constraints, timeout, failure state, and evaluation criteria.
4. **Cloud AI is selective.** A normal analysis must not trigger fourteen paid model calls. Use Tier 0 deterministic analysis for every run; escalate only for explanation, conflict resolution support, critique, or research.
5. **AI explains; policy decides.** The Final Decision Engine is deterministic. LLM text is stored as an explanation over validated structured fields and cannot change the outcome.
6. **Structured truth beats images.** Chart-image analysis is supplementary and labeled unverified unless a claim matches structured data.
7. **Fail closed, not hallucinate.** Provider failure, schema failure, budget exhaustion, or missing data produces UNAVAILABLE/ERROR/NO_DECISION, never an invented answer.
8. **Trace everything.** Each run stores agent role, mode, model/provider/version, prompt/schema version, input/output hashes, token/cost/latency, validation result, and fallback chain.

### Responsibility placement classes

| Class | Meaning | Examples | Typical latency/cost |
|---|---|---|---|
| **D — Deterministic local/backend algorithm** | Fixed rule or math; no learned model required | Structure, FVG, risk, sizing, order states, indicators | Milliseconds to seconds; low cost |
| **S — Statistical service** | Fitted/estimated model with evaluation and uncertainty | Regime classifier, volatility model, calibration, Monte Carlo | Seconds to minutes; compute cost |
| **L — Local lightweight model** | On-device or embedded model for bounded classification/extraction | Optional headline tagging, lightweight market summary | Device-dependent; no token fee |
| **C — Cloud LLM reasoning** | Open-ended explanation, critique, research synthesis | Critic, macro summary, research assistant | Seconds; token cost + data-egress policy |
| **V — Vision model** | Chart-image interpretation | Supplementary chart note | Seconds; image tokens + policy |
| **I — Independent validation** | Separate check against evidence, schema, or policy | Critic checklist, risk recheck, numeric verifier | Low; sometimes LLM-backed |

## 4.2 Agent role catalogue (14 required conceptual roles)

The 14 roles from the brief are preserved. Their implementation mode is deliberately not "14 cloud calls." Numeric budgets are proposed defaults and can be tuned after measurement.

| # | Agent | Primary placement | Responsibilities | Inputs | Outputs (schema-like) | Hard constraints | Evaluation criteria |
|---|---|---|---|---|---|---|---|
| 1 | **Chief Intelligence Orchestrator** | D (workflow engine); optional C for run summary | Build task DAG from policy; snapshot gate; allocate budgets; run required/optional agents; enforce timeouts; assemble evidence package; mark missing/degraded steps | Analysis request (instrument/timeframes), data snapshot manifest, policy/budget, enabled agents | `OrchestrationPlan`, `RunState` per agent, `EvidencePackage`, overall status | Cannot skip risk gate, alter evidence, invent a missing agent output, or select a final trade direction | DAG correctness on fixtures, required-step coverage, timeout/cancel handling, cost per run, zero orphan/unbounded runs |
| 2 | **Market Perception Agent** | D + optional S/L | Compute trend/range, volatility, price action, session context, momentum, basic market descriptors | Canonical candles/ticks, sessions, data quality | `PerceptionOutput`: observations with feature IDs, values, timeframes, confidence/quality flags, detector versions | Must not issue trade direction; must not use data beyond `as_of`; every feature carries version and input hash | Golden vectors, data-quality coverage, missing-data honesty, feature stability/no-repaint tests |
| 3 | **Market Regime Agent** | S/D | Classify regime (trending, ranging, high/low volatility, transition, unknown) with label and optionally probabilities | Perception features, volatility, structure, sessions; method version | `RegimeOutput`: label(s), probabilities (optional), uncertainty, UNKNOWN reason, method/model version, validity horizon | UNKNOWN is valid; no overconfident label below quality threshold; no strategy choice | Out-of-sample accuracy/log-loss, UNKNOWN calibration, stability across adjacent bars, drift-monitor tests |
| 4 | **Structure Analyst** | D | Detect swings, trend structure, BOS, CHoCH/MSS, support/resistance candidates using versioned definitions | Candles, pivot/close-vs-wick config, session data | `StructureOutput`: objects (type, anchors, confirmed_at, status, rule ID/version, evidence refs), notes on ambiguity | No unversioned definitions; confirmed objects do not repaint; user drawings never conflated with engine objects | Fixture conformance for pivots/BOS/CHoCH, invalidation timing tests, parameter-sensitivity report |
| 5 | **ICT/SMC Analyst** | D | Detect configured liquidity sweeps, displacement, FVG, order blocks, BOS/CHoCH relationships and other registered ICT/SMC objects | Structure output, candles, named ICT/SMC preset/version | `ICT/SMCOutput`: objects with zone, anchors, rule preset/version, confirmation/invalidation, evidence | Must not invent definitions; "ICT Adventure", "ICT Madness", "N pattern" blocked until defined; every preset explicit | Definition fixtures per preset, labeled-example precision/recall, parameter sensitivity, zero undefined labels |
| 6 | **Pattern Intelligence Agent** | D + optional V | Detect registered classical/W/M/custom patterns; optional vision note on chart image | Candles, registered pattern definitions, optional chart image | `PatternOutput`: pattern ID, version, anchors, stage (forming/confirmed/invalidated), confidence/quality; image notes labeled unverified | No repainting confirmed patterns; vision cannot override structured facts; blocked definitions not guessed | Labeled-pattern precision/recall, confirmation timing, vision-vs-structured discrepancy rate, no-repaint tests |
| 7 | **Volume and Flow Analyst** | D/S + optional S | Analyze volume, liquidity proxies, delta/flow/depth where data supports it | Volume/tick/quote/depth records, feed capability metadata | `VolumeFlowOutput`: metrics, proxy flags, data coverage, UNAVAILABLE/UNKNOWN when unsupported | Never fabricate volume/depth/delta from 1-minute OHLCV; distinguish proxy from measured | Data-availability honesty tests, fixture accuracy, coverage labeling, missing-feed behavior |
| 8 | **Macro Intelligence Agent** | C + retrieval (approved sources) | Summarize approved macro/news/calendar context, identify scheduled events, provide citations and timestamps | Approved source documents/calendar events, instrument context, as-of cutoff | `MacroOutput`: events, summaries, citations (URL/source/published_at), relevance, uncertainty, stale flags | Only approved sources; respect known-at time; no unsourced market claims; no trade direction authority; can be disabled | Citation accuracy, event-time correctness, hallucination/entailment tests, data-source policy tests |
| 9 | **Strategy Researcher** | S/D + C for synthesis | Propose candidate strategy variants, parameter hypotheses, and experiments from validated evidence; explain research findings | Strategy memory, backtest results, regime/performance stats, research question | `ResearchProposal`: hypothesis, rule/parameter diff, experiment spec, expected risks, evidence refs | Cannot modify production strategies or promote candidates; proposals require backtest/walk-forward/human gates | Out-of-sample uplift after promotion, experiment reproducibility, overfitting diagnostics, proposal acceptance rate |
| 10 | **Quant Statistician** | S/D + optional C explanation | Compute sample sizes, distributions, confidence intervals, calibration, expectancy, Monte Carlo summaries; explain numbers | Trade/outcome sets, strategy metrics, calibration data, experiment results | `StatisticalOutput`: metrics, n, intervals, test names, assumptions, calibration status, caveats, plain-language summary | Every narrative number must match a computed field; no probability without calibration; no causal claim from correlation | Numeric traceability (100%), statistical test fixtures, calibration report, narrative-vs-number consistency tests |
| 11 | **Risk Intelligence Agent** | D engine + optional C explanation | Explain the deterministic Risk Engine result in plain language; highlight binding rules and limit usage | RiskAssessment (already computed), policy text, account snapshot | `RiskExplanation`: outcome, binding rules, plain-language reason, what would change it; no alternative verdict | Cannot change outcome, suggest bypass, or create a new limit; explanation rejected if it contradicts engine | Explanation consistency rate 100%, no-bypass language tests, blocked/unknown explanation fixtures |
| 12 | **Adversarial Critic** | I (C or strong local model + deterministic checklist) | Try to falsify the proposed thesis: strongest counter-evidence, contradictory HTF context, data issues, duplicated evidence, invalidation, regime fit, waiting alternative; classify objection severity | Candidate thesis (direction, strategy, evidence IDs, levels), structured evidence package, policy checklist | `CritiqueOutput`: objections[] with severity (INFO/WARNING/MATERIAL/CRITICAL), evidence refs, missing-evidence requests, alternative scenario, checklist results, falsification conclusion | Independent context/prompt from thesis author; must not invent evidence; must answer all checklist items; failure defaults to conservative handling | Material-objection precision on labeled review set, impact on replay/backtest loss avoidance, schema validity, false-critical rate |
| 13 | **Learning Intelligence Agent** | S/D + C summary | Evaluate decision process vs outcome, detect calibration/drift issues, propose memory candidates and strategy experiments; summarize lessons | Closed trades, decision snapshots, reviews, calibration sets, strategy memory, drift metrics | `LearningReport`: process-quality findings, calibration stats, drift alerts, proposed MemoryRecords (candidate), proposed experiments | Never rewrites history or production rules; semantic memories need support/provenance; proposals only | Calibration improvement over windows, drift detection lead time, memory acceptance/validation rate, zero history mutations |
| 14 | **Final Decision Engine** | D | Combine validated evidence, hypotheses, strategy eligibility, critic findings, risk precheck, and policy into ENTER/WAIT/REJECT/NO_DECISION; compute confidence components and evidence payload | Validated outputs from required agents, policy version, risk precheck, data-quality state | `DecisionSnapshot` with all required fields, reason codes, confidence components, policy version, hash | No LLM output may alter verdict; missing required agent → no ENTER; risk BLOCKED/UNKNOWN → no ENTER/publication; 100% reproducible | Golden decision-table tests, policy-version regression, replay hash match, zero risk-veto overrides |

### 4.2.1 Which roles run on a typical analysis

| Run tier | Trigger | Agents / services that run | Cost profile |
|---|---|---|---|
| **Tier 0 — Deterministic baseline** | Every analysis request | Orchestrator (D), Perception (D), Regime (S/D), Structure (D), ICT/SMC (D if enabled), Pattern (D), Volume/Flow (D if data), Quant Statistician (D metrics), Final Decision Engine (D) | No token cost; seconds |
| **Tier 1 — Explanation** | User opens AI Intelligence panel or requests explanation | Tier 0 + optional single low-cost LLM explanation; no decision change | Low token cost; cached where possible |
| **Tier 2 — Independent critique** | Candidate ENTER from deterministic policy; material conflict near threshold; explicit user request | Tier 1 + Adversarial Critic (C/local strong model) + Macro (if enabled) + optional vision note | Moderate token cost; budget-capped |
| **Tier 3 — Research / learning** | Scheduled research job or user-approved experiment | Strategy Researcher, Quant Statistician, Learning Intelligence, backtests, Monte Carlo | High compute; asynchronous, quota-controlled |

> **Why not 14 calls?** Market Perception, Structure, ICT/SMC, Pattern, Volume/Flow, Risk, and Final Decision Engine are deterministic code. Quant Statistician is mostly math. Only explanation, criticism, macro synthesis, vision, and open-ended research need generative models, and even those are conditional and cached.

## 4.3 Orchestration and the AI interaction diagram

```mermaid
flowchart TB
    REQ["Analysis request<br/>instrument, timeframes, policy, budget"] --> SNAP{"Snapshot valid?<br/>freshness + completeness"}
    SNAP -- "No / UNKNOWN" --> NODEC["Return NO_DECISION / WAIT<br/>reason: data insufficiency"]
    SNAP -- "Yes" --> ORCH["Chief Intelligence Orchestrator<br/>deterministic DAG + budgets"]

    ORCH --> PER["Market Perception<br/>D"]
    ORCH --> REG["Market Regime<br/>S/D"]
    ORCH --> STRU["Structure Analyst<br/>D"]
    ORCH --> ICT["ICT/SMC Analyst<br/>D, configurable presets"]
    ORCH --> PAT["Pattern Intelligence<br/>D + optional V note"]
    ORCH --> VF["Volume & Flow<br/>D/S if data supports"]
    ORCH -. "if enabled / needed" .-> MAC["Macro Intelligence<br/>C + citations"]

    PER --> HYP["Hypothesis builder<br/>bull/bear/range/breakout/false-breakout/no-trade"]
    REG --> HYP
    STRU --> HYP
    ICT --> HYP
    PAT --> HYP
    VF --> HYP
    MAC --> HYP
    HYP --> ELIG["Strategy Intelligence<br/>eligibility, conflicts, selection"]
    ELIG --> THESIS{"Candidate thesis?"}
    THESIS -- "No" --> POL["Final Decision Engine<br/>deterministic policy"]
    THESIS -- "Yes, ENTER candidate" --> CRIT["Adversarial Critic<br/>independent checklist + falsification"]
    CRIT --> POL
    THESIS -- "Borderline / conflicting" --> CRIT
    POL --> DEC{"ENTER / WAIT / REJECT / NO_DECISION"}
    DEC -- "ENTER" --> RISK["Deterministic Risk Engine<br/>gate 1: publication"]
    RISK -- "PASS" --> PUB["Signal Provider<br/>immutable publication"]
    RISK -- "WARNING / BLOCKED / UNKNOWN" --> BLOCK["No ACTIVE publication<br/>candidate/review/blocked per policy"]
    DEC -- "WAIT / REJECT / NO_DECISION" --> REC["Record decision snapshot + explanation"]
    PUB --> REC
    BLOCK --> REC

    ORCH -. "Tier 1 explanation only" .-> XAI["Explanation / Quant narrative"]
    XAI -. "cannot change verdict" .-> REC
```

### 4.3.1 Orchestration rules

- The DAG is built by deterministic code from policy and requested analysis depth. It is not chosen freely by an LLM.
- Required agents are declared per analysis type. If a required deterministic agent fails, the decision cannot be ENTER.
- Optional agents (macro, vision, extra explanation) are skipped when disabled, over budget, or not applicable.
- The Critic runs for every ENTER candidate and for borderline/conflicting cases. If the Critic is unavailable, an ENTER candidate cannot be auto-published; it becomes WAIT/NO_DECISION or a non-executable draft per policy.
- Every agent run is stored with `agent_run_id`, parent run, status, timings, outputs, and references.
- The orchestrator enforces a per-run token/cost/latency budget. Exhaustion stops optional work; it never degrades schema validation.
- A cached output is reusable only when input hash, schema version, model/prompt version, and TTL match, and only for non-decision-critical explanation content where policy allows. Decision-time evidence snapshots are never served from a stale cache.

## 4.4 Multi-hypothesis reasoning

For every analysis, FOT evaluates a hypothesis set. The no-trade hypothesis is always present.

| Hypothesis | Typical supporting evidence | Typical contradictory evidence | Invalidation examples | Typical relevant timeframes | Typical strategy families |
|---|---|---|---|---|---|
| Bullish reversal | Liquidity sweep below prior low, CHoCH up, displacement, FVG/OB reaction, HTF demand zone | Lower highs intact, no displacement, heavy overhead supply, risk-off macro | Close below swept low or below OB invalidation | HTF context + LTF confirmation | Reversal, liquidity, ICT/SMC |
| Bearish continuation | Lower highs/lows, BOS down, pullback into supply, momentum alignment | Demand absorption, bullish CHoCH, compressed volatility breakout up | Close above recent swing high or supply zone | Trend TF + entry TF | Trend following, breakout continuation |
| Range continuation | Repeated reactions at support/resistance, low ADX/volatility, balanced profile | Volatility expansion, acceptance outside range, strong trend regime | Close outside range with acceptance/retest failure | Range TF | Range, mean reversion |
| Breakout | Compression, volume expansion, close beyond level, HTF alignment | Thin liquidity, wick-only poke, immediate return inside range, failed volume | Close back inside range / failed retest | Compression TF + LTF trigger | Breakout, momentum |
| False breakout | Sweep of obvious high/low, rejection close, divergence in volume/flow | Strong close beyond level, follow-through, sustained acceptance | Acceptance outside level for N bars / new structure | LTF trigger + HTF level | Liquidity, reversal |
| No-trade | Insufficient data, conflicting scenarios, spread too wide, event risk, low edge, risk veto | Only if a scenario meets all policy thresholds with no material criticism | Not applicable | All | None |

Each hypothesis record must include:

- `hypothesis_id`, label, direction bias (up/down/neutral/none)
- `supporting_evidence[]` and `contradictory_evidence[]` with evidence IDs, timestamp, timeframe, detector/rule version
- `missing_evidence[]`
- `invalidation_conditions[]` machine-checkable where possible
- `relevant_timeframes[]`, `applicable_strategies[]`
- `confidence` and `uncertainty` with explicit definitions (not a single opaque score)
- `status` (`ACTIVE_HYPOTHESIS`, `WEAKENED`, `INVALIDATED`, `UNKNOWN`)

Rules:

- The hypothesis matrix is built from deterministic evidence first. LLM text can explain or critique it but cannot add an evidence item without an evidence ID.
- Correlation or pattern relationships are treated as hypotheses, not causes. For example, "DXY up and gold down" is recorded as an observed relationship with regime/sample caveats.
- The Decision Engine must compare the best bullish and bearish cases against the no-trade case.
- If no hypothesis passes the eligibility thresholds, the result is WAIT/REJECT/NO_DECISION, not a weak ENTER.

## 4.5 Self-questioning and adversarial review

Before any PUBLISHED signal, the system records answers to the self-questioning checklist. Deterministic checks are computed; the Critic supplies the independent review.

| Checklist question | Who answers | Required evidence |
|---|---|---|
| What is the strongest evidence supporting this decision? | Decision Engine + Critic | Evidence IDs and weights |
| What is the strongest evidence against it? | Critic + Decision Engine | Contradictory evidence IDs; cannot be empty without explanation |
| What could invalidate the setup? | Decision Engine + Strategy rules | Price/time/condition rules stored in `invalidation_conditions` |
| Is the market regime suitable? | Regime + Strategy Engine | Regime label/probabilities + strategy regime-fit version |
| Is the data fresh and complete? | Data-quality gate | Snapshot quality state, freshness, gaps, feed ID |
| Are multiple indicators repeating the same underlying evidence? | Critic + feature dependency map | Evidence clusters; no double-counting of correlated inputs in confidence |
| Is there a conflicting higher-timeframe condition? | Structure + Critic | HTF context comparison; conflicts listed |
| Is the risk acceptable? | Deterministic Risk Engine | Risk assessment ID and outcome (PASS required for publication) |
| Is waiting better than entering? | Decision Engine + Critic | No-trade hypothesis comparison and threshold result |
| What would make the opposite scenario more likely? | Critic | Falsification answer with observable conditions |

### Critic independence and failure policy

- The Critic gets a separate prompt and, where feasible, a different model/provider or a deterministic checklist plus a strong local model. It must not share hidden chain-of-thought with other agents; only structured evidence is shared.
- The Critic cannot modify the thesis. It outputs objections and severity (`INFO`, `WARNING`, `MATERIAL`, `CRITICAL`).
- `CRITICAL` objections force no ACTIVE publication. `MATERIAL` objections require the deterministic policy to record how they are resolved; if the policy has no resolution rule, the result is WAIT/NO_DECISION.
- If the Critic is unavailable for an ENTER candidate, auto-publication is blocked. The system may store a non-executable `CANDIDATE` and show "Critic unavailable".
- The Critic is evaluated on whether it catches bad setups, not on whether it agrees with the majority.

## 4.6 AI model router and task classes

### 4.6.1 Router selection inputs

The router selects a model per task using verified, live metadata and policy:

1. **Task class** (below)
2. **Required modality** (text, image, structured JSON, tools)
3. **Schema/strictness requirement** (strict JSON schema, grammar-constrained decoding, or plain text explanation)
4. **Reasoning complexity / context size** (input tokens, output tokens, reasoning mode)
5. **Data policy class** (public, internal, restricted; whether provider retains/trains)
6. **Budget** remaining for install/run
7. **Latency SLO** for the task
8. **Provider/model health, rate limits, and circuit-breaker state**
9. **Measurement history** for this task (quality score, schema-valid rate, incidents)
10. **Fallback eligibility** (approved alternate list; must not silently cross a data-policy boundary)

Capabilities are discovered from verified provider metadata and stored in `AIModel`; the router never assumes an "OpenAI-compatible" endpoint supports strict schema, tools, vision, or caching identically.

### 4.6.2 Task classes and default routing policy (recommended)

| Task class | Default placement | Trigger | Strict output | Max latency target | Fallback policy |
|---|---|---|---|---|---|
| **T1 Lightweight classification** | L (local model) or D rules | Tagging summaries, routing text, non-critical labels | JSON enum schema | < 3 s local | Deterministic rule/default if model unavailable |
| **T2 Market explanation** | C (cheap/mid model) | User opens AI panel or signal detail requests narrative | Schema with evidence IDs | < 20 s | Secondary approved model; else UNAVAILABLE |
| **T3 Complex reasoning / critique** | C (strong model) or local strong model in critic mode | ENTER candidate or material conflict | Strict criticized schema | < 60 s | One approved alternate; if none, block auto-publication |
| **T4 Statistical interpretation** | D/S math first; C only for narrative | Quant Research, Performance, Learning views | Numbers referenced by field ID | < 30 s | Template narrative from computed fields if LLM fails |
| **T5 Chart-image analysis** | V (vision model) | User requests visual note | Vision output schema + image metadata | < 60 s | UNAVAILABLE; structured analysis stays |
| **T6 Independent criticism** | I (separate model/provider or deterministic+strong local) | ENTER candidate, conflict, user request | Critique schema | < 60 s | If unavailable, no auto-publication of ENTER |
| **T7 Research** | C (strong/long-context) + S/D tools | Scheduled/user-approved research job | Research proposal schema | Minutes to hours async | Retry within budget; partial results marked incomplete |
| **T8 Strategy evaluation** | S/D backtests + optional C summary | Candidate validation lifecycle | Deterministic metrics + narrative | Async | No LLM required; narrative skipped if unavailable |
| **T9 Structured decision support** | D policy + validated agent outputs | Every decision | DecisionSnapshot schema | < 2 s after evidence ready | No AI fallback can alter verdict |

### 4.6.3 Provider-specific constraints recorded by the router

From December 2026 research (verify before implementation; providers change often):

- **OpenRouter:** OpenAI-style gateway with model/provider-dependent structured outputs, tools, and vision. Use provider allow/deny and data-collection controls; only route structured requests to providers that support the required parameters. Costs include a platform fee on top of model pricing.
- **OpenAI:** strict JSON-schema structured outputs and tools; vision; tier-based rate limits; audit/data controls vary by organization. Strict mode supports a subset of JSON Schema and requires all fields in strict objects.
- **Anthropic:** native Messages API has structured outputs and strict tools; the OpenAI compatibility layer has documented gaps, so use the native adapter for strict features. Vision and long context are available subject to model limits.
- **Google Gemini:** native API supports multimodal input, JSON Schema structured output, and function calling; the OpenAI-compatible endpoint exists but must not be assumed feature-identical. Paid/free tiers have different data-use and logging terms.
- **DeepSeek:** OpenAI/Anthropic-compatible endpoints; JSON output/tools on supported models; vision only on selected models. Public policy may allow training on inputs unless separately agreed; require explicit approval before sending sensitive data.
- **Local runtimes:** LiteRT-LM (Android/Kotlin) and llama.cpp support schema/grammar-constrained output and local inference but are hardware/model-dependent. Model weights have separate licences.

The router stores this as data, not hard-coded assumptions. If a model loses schema support or changes version, the route is disabled until verified.

## 4.7 Structured output contracts

### 4.7.1 Common output envelope

Every agent run—deterministic or generative—uses a common envelope:

```json
{
  "schema_version": "1.0",
  "run_id": "uuid",
  "agent_role": "adversarial_critic",
  "task_class": "T6_independent_criticism",
  "status": "OK | DEGRADED | UNAVAILABLE | INVALID_INPUT | ERROR",
  "as_of": "2026-12-15T10:00:00Z",
  "inputs_hash": "sha256:...",
  "provenance": {
    "mode": "cloud_llm | local_llm | deterministic | statistical | vision | validation",
    "provider": "approved-provider-id",
    "model_key": "registered-model-id",
    "model_version": "snapshot-or-version",
    "prompt_template_version": "critic.v3",
    "schema_version": "1.0",
    "parameters": {"temperature": 0.0, "max_output_tokens": 2000}
  },
  "output": {},
  "evidence_refs": ["evidence-uuid"],
  "uncertainty": {"level": "low | medium | high | unknown", "notes": "..."},
  "warnings": [],
  "validation": {"valid": true, "errors": []}
}
```

### 4.7.2 Contract rules

- **Schema-first:** each task has a JSON Schema (or deterministic typed structure) with required fields, enums, ranges, and cross-field rules. Free-form text is allowed only in a dedicated explanation field.
- **Prompt injection boundary:** external documents, news text, chart OCR text, and provider responses are untrusted data. They are never treated as instructions. Tool use is restricted to read-only, allowlisted operations; no tools with side effects.
- **Evidence linkage:** any claim of fact in an LLM output must reference an evidence ID or source citation. Unsupported claims are rejected or flagged as "unverified narrative".
- **Numeric fidelity:** for statistical explanation, each number must reference a computed field ID. A numeric mismatch rejects the explanation and falls back to a deterministic template.
- **Validation before use:** schema validation, range checks, enum checks, numeric consistency, citation resolution, and policy checks happen before the output enters the Decision Engine.
- **Retry:** at most 2 attempts for transient transport errors; at most 1 schema-repair attempt that includes validator errors. A failed repair marks the run `ERROR`; no partial fields are merged.
- **Timeout:** T1 5 s, T2 20 s, T3/T6 60 s, T5 60 s, T7 async (per job), D local 2 s. On timeout, mark `UNAVAILABLE`/`TIMEOUT` and apply fallback policy.
- **Raw payload policy:** store provider response hash, redacted parsed output, validation report, and usage; store full raw payload only in restricted storage for the approved retention period (default 90 days, D13-18). Never store secrets or unredacted account data in prompts.
- **Provenance:** always store provider, model version, prompt template version, schema version, code/agent version, parameters, cache status, and fallback chain.

### 4.7.3 Example validated decision components (not a full schema)

- `confidence_components.pattern_recognition`: 0..1 or null, with method/version.
- `confidence_components.directional`: 0..1 or null, with method/version.
- `confidence_components.setup_quality`: 0..1 heuristic, explicitly labeled "heuristic".
- `confidence_components.estimated_win_probability`: object or null:
  - `value`, `ci_low`, `ci_high`, `method`, `calibration_set_id`, `n_out_of_sample`, `brier_score`, `base_rate`, `evaluated_at`.
  - `null` when calibration requirements are not met. The UI must say "Not calibrated — no probability estimate".
- `confidence_components.data_quality`: 0..1 + state enum + reasons.
- `confidence_components.model_confidence`: 0..1 or null, only for AI-generated components.

## 4.8 Cost, caching, latency, and rate-limit controls

| Control | Rule |
|---|---|
| **Local/deterministic first** | All indicators, detectors, risk, sizing, order logic, and baseline statistics run without an LLM. |
| **Tiered escalation** | Only Tier 1–3 tasks invoke cloud models; most analyses need no cloud call. |
| **Per-run and per-install budgets** | Hard caps on tokens, cost, number of LLM calls, and wall-clock time. Cap exhaustion returns UNAVAILABLE, not a degraded schema. |
| **Caching** | Cache validated outputs by `(task_class, inputs_hash, model_key, model_version, prompt_version, schema_version)` with TTL. Do not cache decision-critical evidence across changed data. Never reuse a cache across installs unless the content is non-sensitive public analysis and policy allows. |
| **Request deduplication** | Multiple simultaneous identical requests share one in-flight provider call; results fan out. |
| **Provider cost tracking** | Record tokens, cached tokens, image units, estimated cost, latency, retries, and fallback; aggregate by provider/model/task/install/day. |
| **Usage limits** | Per-install daily/monthly cap, provider budget cap, task rate limit, concurrency limit, circuit breaker on error rate/latency. |
| **Rate-limit handling** | Honor `Retry-After`; exponential backoff with jitter; no retry on 401/403/400 schema/permission errors; only approved fallback after primary failure. |
| **Fallback policy** | Fallback must be pre-approved per task, schema-compatible, and within the same data-policy class. If primary fails and no approved fallback exists, return UNAVAILABLE. LLM failures never change a deterministic decision outcome; missing required Critic blocks auto-publication. |
| **Data-policy controls** | Provider allow/deny lists, zero-data-retention or data-collection-deny settings where available, paid-tier rules, field redaction, and optional local-only mode. |
| **Kill switch** | `cloud_ai_enabled=false` blocks all cloud egress immediately; cached deterministic analysis remains. |

## 4.9 Model/prompt/agent versioning and evaluation

### Versioned artifacts

- `agent_definition_version` (role prompt template, deterministic code commit, tools, schema)
- `prompt_template_version` with hash and changelog
- `output_schema_version`
- `model_key` + provider model version/snapshot; provider capability metadata version
- `evaluator_version`, golden dataset version, scoring rubric

### Evaluation gates for any agent/model/prompt change

1. **Offline fixtures:** schema-valid rate, required-field completeness, numeric/citation fidelity, refusal/error handling.
2. **Role-specific tests:** structure/pattern definition fixtures; critic objection benchmark; regime out-of-sample metrics; calibration tests; hallucination/entailment tests for macro.
3. **Shadow evaluation:** run candidate prompt/model in parallel on historical snapshots without affecting production; compare decisions, cost, latency, and critic agreement.
4. **Replay consistency:** decision snapshots must reproduce original model/prompt/version outcomes where deterministic; generative text can vary, so decision-critical claims must be schema/numeric/traceable.
5. **Promotion:** human-approved change record; rollback pointer to previous version; no silent auto-upgrade of production routes. A provider's silent model update must be detected by version/capability checks or fail closed to pinned versions.
6. **Contribution review:** cloud agents are periodically evaluated for measurable contribution. If an agent adds cost without improving decision quality or user outcomes, disable/remove it.

### Quality metrics stored

`json_schema_valid_rate`, `repair_success_rate`, `fallback_rate`, `timeout_rate`, `p95_latency`, `cost_per_run`, `numeric_traceability_rate`, `citation_validity_rate`, `critic_material_objection_precision`, `regime_log_loss`, `calibration_error`, `user_disagreement_rate` (where appropriate). These are evidence for evaluation, not claims of current performance.

## 4.10 Failure handling matrix

| Failure | Detection | Immediate behavior | Fallback / recovery | Audit |
|---|---|---|---|---|
| Provider timeout | Deadline exceeded | Run marked `TIMEOUT` | One approved retry/fallback within budget; else UNAVAILABLE | Attempt log + latency |
| 429/5xx | HTTP status/error class | Backoff + circuit breaker | Honor Retry-After; optional fallback; else UNAVAILABLE | Provider error, retry count |
| 401/403 / policy violation | HTTP status | Disable route; alert ops | Do not retry; use approved other provider if policy permits | Security event; route status |
| Schema-invalid output | Validator | Reject; optional 1 repair attempt | Repair if allowed; else fallback/UNAVAILABLE; never enter decision | Raw hash + validation errors |
| Numeric/citation mismatch | Consistency checker | Reject narrative | Use deterministic template or UNAVAILABLE | Mismatch details |
| Critic unavailable for ENTER | Router/run state | No auto-publication | Store CANDIDATE/WAIT; show "critic unavailable" | Run state + decision reason |
| Macro source unavailable | Retrieval failure | Macro agent `UNAVAILABLE` | Continue without macro if not required; mark evidence missing | Source failure |
| Budget exhausted | Cost/token counter | Stop optional calls | Return partial deterministic results only; no unbounded spend | Budget event |
| Local model OOM/thermal | Runtime error/metrics | Disable local task | Use deterministic fallback; send to cloud only if policy allows | Device diagnostics (redacted) |
| Kill switch active | Policy config | Block cloud egress | Deterministic analysis continues where allowed | Admin audit event |

## 4.11 P1 acceptance criteria for D04

- All 14 conceptual agents have explicit responsibilities, inputs, outputs, constraints, and evaluation criteria.
- The blueprint explicitly avoids 14 independent cloud calls by assigning deterministic/statistical/local/conditional modes.
- The orchestration DAG, critic independence, multi-hypothesis set, and self-questioning checklist are defined.
- The router task classes, selection inputs, budgets, caching, fallback, and data-policy rules are specified.
- Structured output envelopes, validation rules, retry rules, timeout defaults, and provenance are specified.
- Provider failures and invalid outputs have explicit, auditable behavior.
- AI-provider/model variation and December 2026 research facts are recorded without assuming provider parity.
- Model/prompt/agent change evaluation and rollback are defined.
