# D05 — Trading Intelligence Specification

| Field | Value |
|---|---|
| Deliverable | D05 — Trading Intelligence Specification |
| Date | 2026-12-15 |
| Covers | Market analysis, definitions, strategy selection, decisions, risk, signals, virtual trading, broker modes, learning, drift, quant research, decision replay |
| Status | Design for review; open parameters remain in D13 |

> **Boundary reminder:** FOT publishes intelligence and signals. It creates virtual orders only. It never submits a real-money order. No rule in this document authorizes live execution.

## 5.1 Market data, provenance, and configurable definitions

### 5.1.1 Canonical market-data record

Every market observation that can influence a decision must be stored with:

| Field group | Required fields |
|---|---|
| Identity | `instrument_id` (canonical), `provider_id`, `feed_id`, `original_symbol`, `asset_class`, `exchange_or_venue` |
| Time | `event_time_utc` (bar open/close or tick time), `known_at_utc`, `ingestion_time_utc`, `received_time_utc` |
| Value | `timeframe` (for bars), `open/high/low/close` or `bid/ask/last`, `volume` + unit, decimal precision |
| Provenance | `source_record_ref`, `raw_payload_hash`, `adapter_version`, `mapping_version` |
| Revision | `revision`, `supersedes_id`, `revision_reason`, `is_closed` |
| Validation | `validation_status`, `quality_flags[]`, `dq_event_ids[]` |

**Rules**

1. Prices and quantities use decimal representations at boundaries and in storage; binary floating point is not used for order sizing, cash, or risk.
2. A bar is usable for a decision only when `is_closed=true` and `known_at_utc <= decision_time_utc`. A higher-timeframe bar is unavailable before it closes.
3. A closed bar is never silently changed. A provider correction creates a new revision with a new `candle_id`/revision and a link to the prior record. Charts show a revision marker; backtests use the revision known at the simulated time.
4. Feeds never mix silently. A chart, feature snapshot, strategy run, decision, and backtest each reference explicit `feed_id`(s). A comparison view with multiple feeds must label them separately.
5. If the provider lacks ticks, volume, bid/ask, or depth, the corresponding capability returns `UNAVAILABLE`. FOT does not synthesize those values from candles.
6. Unknown or unverified timestamps block ingestion rather than being guessed.

### 5.1.2 Data-quality model (proposed defaults, configurable)

Data quality has two outputs: a **state** (human/UI) and a **score** (0..1, diagnostic only, never a probability).

| State | Trigger examples | Effect on analysis/risk |
|---|---|---|
| `GOOD` | Fresh, complete, validated, expected sessions | Normal operation |
| `DEGRADED` | Minor gaps, high latency, revision burst, optional fields missing | Analysis may run with warnings; critical strategies may be ineligible |
| `STALE` | Last update older than the freshness threshold | No new ENTER; risk = UNKNOWN/BLOCKED; UI shows stale |
| `INCOMPLETE` | Missing expected bars or required fields within window | Dependent calculations disabled or marked incomplete; risk blocks |
| `UNAVAILABLE` | Feed disconnected, no entitlement, no data | Feature disabled; cached data labeled with as-of time |
| `UNKNOWN` | Quality cannot be computed | Treated as unsafe for publication/execution (never PASS) |

Proposed default freshness threshold: `max(2 × timeframe interval, provider expected latency × 3)`, with a hard cap by timeframe (for example 5 s for tick/1 s, 2 min for 1 min bars, 15 min for 15 min bars). The exact threshold is per instrument/feed and subject to approval (D13-20 / Phase 3 config).

Proposed score components (versioned config, not a validated probability):
- Freshness 30%, completeness 25%, validation/schema integrity 20%, continuity/no unexplained gaps 15%, feed health/entitlement 10%.
- Any hard failure (stale, missing required field, invalid timestamp, unlicensed feed) overrides the weighted score and sets the state accordingly.
- Data-quality scores and events are stored in snapshots so replay shows the same quality state.

### 5.1.3 ICT/SMC and pattern definitions

Public ICT/SMC terms are community conventions, not a codified standard. FOT must make every definition explicit, versioned, and reproducible.

| Term | FOT working definition (configurable preset) | Main parameters that must be explicit | Known ambiguity |
|---|---|---|---|
| **Swing/pivot** | A candidate high/low with N bars on each side meeting a high/low rule | Left/right bars, wick vs body, internal vs external, equal-high/low tolerance | This is the base of most structure rules; different pivot lengths change counts materially |
| **BOS (Break of Structure)** | With-trend break beyond the most recent significant swing in the trend direction | Trend definition, swing source, close vs wick, displacement requirement | Some use BOS for any structural break; body vs wick differs |
| **CHoCH / MSS** | First counter-trend structural break after a confirmed swing sequence; optional MSS variant requires sweep + displacement | Confirmation mode, displacement threshold, relationship to sweep | CHoCH and MSS are used interchangeably by some educators |
| **Liquidity sweep** | Price trades beyond a defined liquidity pool (swing/equal highs/lows/session high-low), then fails to hold beyond it and closes/reclaims inside within a defined window | Pool definition, lookback, minimum penetration, reclaim timing, close rule | Lookback changes sweep counts sharply |
| **Displacement** | A fast directional move with large-bodied candles, usually breaking structure and often leaving an FVG | ATR/range multiple, candle count, body/wick ratio, whether break/FVG is required | No universal size threshold |
| **Fair Value Gap (FVG)** | Three-candle imbalance: bullish gap between candle 1 high and candle 3 low (bearish mirror) | Minimum gap size, wick vs body, fill definition (touch/midpoint/full/close-through) | Unfiltered gaps are frequent |
| **Order Block (OB)** | Last opposite-colour candle or group before a displacement that breaks structure; or a body/range zone variant | Single vs group, zone range (full candle/body/50%), required displacement/BOS, mitigation/invalidation | Zone construction and validity rules vary |
| **W / M pattern** | Registered multi-swing reversal/continuation formation anchored to swings; definition must be supplied as a pattern spec | Pivot lengths, neckline rule, symmetry tolerance, volume confirmation, target/invalidation | Different educators draw different necks/targets |
| **"N pattern"** | **BLOCKED.** Generic public uses describe a three-leg A–B–C–D continuation/breakout with adjustable pivots, but the user's meaning is not confirmed | User-supplied anchors, legs, entry trigger, invalidation, target, timeframe | Not a standard ICT/SMC term |
| **"ICT Adventure" / "ICT Madness"** | **BLOCKED.** No authoritative definition found. Do not implement until the user supplies rules and labeled examples | Rule description, examples, negative examples, invalidation, timeframe, provenance | Risk of invented meaning and misleading signals |

**Definition governance**

- Built-in presets have IDs, version numbers, parameter values, and fixture examples. A signal records the exact preset IDs/versions used.
- Users may create custom presets by cloning a built-in preset with a new name/version. A custom preset is always labeled "Custom preset — not a standard definition".
- Changing a preset never recalculates old signals. A new analysis/snapshot is created.
- The detector must state when an object is ambiguous (for example an FVG filled by a wick between two valid interpretations) and record the chosen rule.

### 5.1.4 Relationship intelligence

FOT evaluates relationships as testable evidence, not facts of causation:

- **Structure ↔ liquidity ↔ displacement ↔ FVG/OB:** for example, a sweep followed by displacement and CHoCH may strengthen a reversal hypothesis, but each object remains separately evidenced and versioned.
- **HTF context ↔ LTF confirmation:** a lower-timeframe trigger is stronger only if the higher-timeframe context is known at decision time and compatible with the strategy's rules.
- **Volatility ↔ sessions ↔ regime:** the same setup may be ineligible in a high-volatility news session or a range regime. Applicability is explicit (§5.2).
- **Correlation / cross-asset:** computed only on overlapping timestamps with a declared window and sample size; displayed with "correlation, not causation". Insufficient overlap ⇒ `UNKNOWN`.

## 5.2 Analysis pipeline and method applicability

### 5.2.1 Pipeline

1. **Snapshot creation:** sealed market-data snapshot (instrument, timeframes, feeds, revisions, quality, sessions).
2. **Quality gate:** classify as GOOD/DEGRADED/STALE/INCOMPLETE/UNAVAILABLE/UNKNOWN. Hard failures stop before analysis or force NO_DECISION.
3. **Regime and perception:** trend/range/volatility/transition classification plus feature observations.
4. **Structure and institutional analysis:** swings, BOS/CHoCH, S/R, supply/demand, liquidity, FVG/OB, patterns, session behavior, volume/flow where supported.
5. **Cross-asset and macro context:** only if enabled and licensed/approved; every item timed and cited.
6. **Hypothesis construction:** six competing hypotheses with evidence, contradictions, missing evidence, invalidation, confidence, and applicable strategies.
7. **Strategy applicability:** filter candidates by registered strategy rules, regime, instrument, timeframe, session, data, health, and conflicts.
8. **Candidate evaluation:** deterministic policy and quant evidence. Optional AI explanation/critique according to tier.
9. **Decision and risk gate:** deterministic decision + binding risk check.
10. **Review and learning feedback:** later outcome and process review are stored without changing the original snapshot.

### 5.2.2 Method applicability matrix

The values below describe **when a method is applicable**, not whether it is profitable. The Strategy Engine can further restrict them.

| Method | Trending | Ranging | High volatility | Low volatility | Transition / UNKNOWN | Data requirement |
|---|---|---|---|---|---|---|
| Trend following | High | Low | Conditional | Medium | Conditional | Trend features, structure, ATR/volatility |
| Reversal | Conditional | Medium | Conditional | Conditional | High (with confirmation) | Structure, liquidity/sweep, invalidation |
| Breakout | High with expansion | Low unless range boundary tested | Conditional (false-break risk) | High (compression) | Conditional | Range/compression, volume where available |
| Range / mean reversion | Low | High | Low | Conditional | Low | Range boundaries, volatility, mean/valuation metric |
| Momentum | High | Low | Conditional | Low | Conditional | Returns/momentum, volatility, cost awareness |
| Liquidity-based / ICT-SMC | Conditional | Conditional | Conditional | Medium | High | Versioned structure/ICT presets, sessions, ticks if claimed |
| Statistical / cross-asset | Conditional | Conditional | Conditional | Conditional | Conditional | Sufficient sample, aligned data, stationarity checks |
| Multi-timeframe | High | Medium | Conditional | Conditional | Conditional | Closed HTF context + LTF trigger |

**Applicability rules**

- In `UNKNOWN` regime, only methods that explicitly declare robustness to unknown regimes may run; otherwise WAIT/NO_DECISION.
- A method that requires volume/order flow is not applicable when data coverage does not include it.
- Spread and expected costs are checked before a breakout/scalping strategy is considered; wide spread can make a setup ineligible.
- Every applicability result is recorded with `eligible: true/false`, `score`, `reasons[]`, and `missing_requirements[]`.

## 5.3 Strategy framework and selection

### 5.3.1 Strategy families

| Family | Core idea | Typical regime | Example of required rule fields |
|---|---|---|---|
| Trend following | Join an established directional structure | Trending | Trend definition, pullback/entry trigger, stop structure, trailing exit |
| Reversal | Fade an exhausted/swept move after confirmation | Transition/high volatility | Exhaustion/sweep criteria, CHoCH confirmation, invalidation, targets |
| Breakout | Enter on acceptance beyond a defined range/level | Low-vol compression → expansion | Range definition, breakout close/retest, false-break filter, volume/flow rule |
| Range | Trade between established boundaries | Ranging | Boundary definition, mean-reversion trigger, rejection/confirmation, stop |
| Momentum | Follow accelerating price/relative strength | Trending/high momentum | Lookback return, cross-sectional/volatility filter, entry/exit timing |
| Mean reversion | Fade statistical stretch and revert to a reference | Ranging/low volatility | Reference mean, z-score/band, half-life, exit/stop |
| Liquidity-based | Use sweeps/stop runs and reclaim behavior | All with defined liquidity pools | Pool type, sweep/reclaim rule, confirmation, invalidation |
| ICT/SMC-based | Combine structure, liquidity, displacement, FVG/OB presets | Conditional | Preset IDs/versions, multi-timeframe rule, entry model, invalidation |
| Statistical | Test a measurable relationship (correlation, spread, seasonality) | Conditional on test validity | Hypothesis, sample, stationarity/regime test, entry/exit, decay monitoring |
| Multi-timeframe | HTF context + LTF confirmation | Trend/transition | HTF/LTF sets, alignment rule, confirmation, conflict rule |

### 5.3.2 StrategyVersion specification

Each registered strategy version contains:

| Group | Required content |
|---|---|
| Identity | `strategy_id`, `semver`, `name`, family, description, owner, code commit, `spec_hash` |
| Coverage | Asset classes, instruments/criteria, timeframes, sessions, min history/warm-up |
| Data | Required feeds, volume/tick/bid-ask needs, quality thresholds, optional data |
| Regime & context | Allowed regimes, regime-fit rules, HTF context rules, correlation/macro use |
| Parameters | Names, types, units, defaults, hard bounds, step/precision; no unbounded free parameters |
| Entry | Setup conditions, confirmation, entry order type, trigger timing, expiry, max spread/slippage |
| Exit | Stop rule, TP rules/targets, partial close allocation, break-even, trailing, time exit |
| Invalidation | Machine-checkable conditions and evaluation timing |
| Risk | Risk profile reference (not hard-coded account balance), max concurrent positions, exposure class |
| Conflicts | Priority/conflict policy; whether it may coexist with opposite-direction strategies |
| Lifecycle | State (candidate/production/deprecated/rejected), validation evidence, approval record, rollback pointer |

**Implementation options:** strategies are **declarative, versioned rule specs** evaluated by a deterministic engine. Native code plugins are allowed only as reviewed, signed, version-controlled production releases; no user-supplied code runs on the backend. AI agents may propose specs or experiments; they never write production versions.

### 5.3.3 Selection algorithm (deterministic)

1. **Hard eligibility gate:** instrument/timeframe support, data sufficiency, quality threshold, session allowed, strategy state = production and user-enabled, not disabled/deteriorating, warm-up complete.
2. **Regime fit:** strategy's allowed regimes include the current regime; if regime is `UNKNOWN`, require explicit unknown-regime allowance.
3. **Setup match:** deterministic rule engine finds a valid setup; otherwise not a candidate.
4. **Evidence completeness:** required evidence items exist and data isn't stale; contradictions are within policy or must be explained.
5. **Health gate:** rolling out-of-sample/reliability metric above floor; no active drift/probation flag unless candidate-only.
6. **Conflict resolution:** if opposite-direction candidates exist, apply a registered conflict rule (for example higher timeframe context; explicit priority with same-instrument non-hedging policy). If unresolved, result = WAIT/NO_DECISION; do not average opinions silently.
7. **Deterministic ranking among remaining candidates:** compared lexicographically by (a) regime fit category, (b) reliability lower confidence bound, (c) cost-adjusted expected value estimate with uncertainty, (d) setup quality heuristic, (e) recency-weighted regime-specific performance. Exact formulas are policy-versioned; no single opaque "AI score".
8. **Explanation:** for each candidate, record `selected`/`rejected`/`temporarily_disabled`, reasons, missing requirements, and the exact rule versions.

### 5.3.4 Deterioration and disablement

- Track rolling performance, calibration, drawdown, hit rate, expectancy, cost ratio, and regime-specific stability for every production strategy.
- Apply a versioned deterioration policy (for example rolling window lower confidence bound below threshold, or a control-chart breach). The result is `PROBATION` or `DISABLED_AUTO`.
- A disabled strategy cannot publish. Its history stays intact. Re-enable requires review/new validation, not a silent flip.
- User disabling is separate from automatic disabling; both are recorded with actor, reason, and scope.

## 5.4 Decision model, hypotheses, and confidence

### 5.4.1 Final Decision Engine

The Final Decision Engine is a deterministic policy over validated structured outputs. It emits one of:

- **ENTER:** a setup passed eligibility, evidence, critic, and risk-gate policy; a signal may be published (subject to Risk PASS).
- **WAIT:** the setup is not yet invalid and may become valid if a defined trigger/confirmation occurs before expiry.
- **REJECT:** the setup failed a rule or evidence threshold.
- **NO_DECISION:** data is insufficient, required agents/snapshots are missing/degraded, or a conflict prevents a safe judgment. The reason is explicit.

Every decision includes the full payload required by `DIN-002`:

`decision_id`, `decision_version`, `instrument`, `direction`, `timeframe`, `market_regime`, `strategy_id/version`, `setup_classification`, `entry_proposal`, `stop_loss`, `take_profit[]`, `position_size_inputs`, `risk_estimate`, `estimated_costs`, `supporting_evidence[]`, `contradictory_evidence[]`, `invalidation_conditions[]`, `expiration_conditions[]`, `confidence_components`, `data_quality_status`, `analysis_timestamp`, `known_at`, `decision_policy_version`, `hypothesis_set`, `critic_summary`, `decision_hash`.

### 5.4.2 Confidence components (never collapse them into one unexplained number)

| Component | Definition | Range / form | Notes |
|---|---|---|---|
| **Pattern recognition confidence** | How well the observed price formation matches a registered pattern/definition | 0..1 or `UNKNOWN` | Definition-specific; not probability of profit |
| **Directional confidence** | Strength/consistency of evidence for the chosen direction vs opposite/neutral hypotheses | 0..1 | Derived from weighted independent evidence clusters; correlated indicators are deduplicated |
| **Setup quality** | Heuristic checklist score for rule fit, location, confluence, invalidation clarity, regime fit | 0..1, labeled **heuristic** | Not validated as a probability |
| **Estimated win probability** | Calibrated estimate for a defined outcome/horizon | Object or `null` (see below) | Only when calibration gates pass |
| **Data quality** | Freshness, completeness, validation, feed health | Score + state enum | `STALE`/`INCOMPLETE`/`UNKNOWN` block ENTER |
| **Model confidence** | Only for AI-derived components; confidence in validated output | 0..1 or `UNKNOWN` | Not used as a trade probability; deterministic components do not pretend to be model confidence |

#### Estimated win-probability gate

FOT may show `estimated_win_probability` only if all are true:

1. A calibration model exists and is versioned, with a defined outcome label and horizon (for example "TP1 before SL within 24 hours").
2. The calibration set has **at least 200 out-of-sample comparable outcomes** for that strategy/setup/horizon (or a pooled model with documented similarity).
3. Calibration diagnostics are acceptable (reliability curve and Brier score recorded; threshold set in Phase 12).
4. An uncertainty interval (for example Wilson 95% interval) and sample size are stored and shown.
5. The estimate is labeled as historical calibration, not a promise.

Otherwise the field is `null`, and the UI must state: **"No calibrated probability estimate is available."** A setup-quality score may never be relabeled as a win probability.

### 5.4.3 Decision policy example (principle, thresholds are config)

```
if data_quality in {STALE, INCOMPLETE, UNAVAILABLE, UNKNOWN}: NO_DECISION
if required_agent_missing or required_evidence_missing: NO_DECISION or WAIT
if conflict_unresolved or critic_severity == CRITICAL: WAIT or REJECT
if strategy not eligible or setup invalid: REJECT or WAIT
if evidence_score below threshold: WAIT or REJECT
if critic unavailable for ENTER candidate: WAIT (non-executable candidate)
if risk_gate1 in {BLOCKED, UNKNOWN}: WAIT or REJECT (never publish ACTIVE)
if risk_gate1 == WARNING and not policy_allows_human_review_only: WAIT (review candidate only)
if all gates pass and policy conditions for ENTER hold: ENTER
```

The exact thresholds and reason codes are versioned in the decision policy. A change to the policy is a production change and requires regression evidence.

## 5.5 Risk Intelligence Engine

### 5.5.1 Design

The Risk Engine is deterministic, pure (no AI calls), versioned, and independently testable. It is invoked at two gates:

1. **Gate 1 — publication:** after decision ENTER, before a signal can become ACTIVE.
2. **Gate 2 — order:** again when the user submits a TradePlan or a queued offline order reconnects.

Any material change in price, spread, account, exposure, data freshness, or policy requires a fresh assessment.

### 5.5.2 Risk rules and policy structure

Policy fields (proposed defaults for Phase 9 discussion, **not approved** — D13-19/20):

| Rule | What it checks | Proposed default template | Outcome if violated |
|---|---|---|---|
| R01 Data quality/freshness | Snapshot state/time vs instrument threshold | Policy-defined max age | UNKNOWN or BLOCKED |
| R02 Instrument/session | Instrument tradeable, market open, session allowed, not halted/closed | Per instrument/session policy | BLOCKED |
| R03 Entry/SL validity | Direction, SL on correct side, tick precision, min stop distance, entry type allowed | Instrument specs + policy | BLOCKED |
| R04 Position size/margin | Size > 0, lot/contract rounding valid, margin/account limits, min size | Instrument specs + account config | BLOCKED |
| R05 Per-trade risk | Worst-case planned loss incl. costs ≤ max risk % of equity | Example template: 0.5% per virtual trade | BLOCKED |
| R06 Reward/risk | Cost-adjusted reward/risk and multi-TP weighted R ≥ floor; TP levels valid | Example template: ≥ 1.5R to first target; policy-configurable | BLOCKED or WARNING if noncritical policy allows |
| R07 Spread | Current/projected spread ≤ instrument limit | Per instrument max spread | BLOCKED |
| R08 Daily loss & drawdown | Simulated daily loss ≤ daily limit; drawdown ≤ max | Example template: 2% daily; 8% max drawdown | BLOCKED; max drawdown engages trading halt |
| R09 Portfolio/correlated exposure | Per-instrument/asset/currency/cluster exposure within limits | Policy + correlation window | BLOCKED or WARNING per severity |
| R10 Duplicate order/signal | Idempotency key/duplicate signature check | Unique key + signature window | Returns existing / BLOCKED duplicate |
| R11 News/event restrictions | Optional scheduled-event blackout if enabled and licensed | Per calendar/policy | BLOCKED (if enabled) |
| R12 Account/kill switch | Account active, not halted, global switches enabled | Config | BLOCKED |
| R13 Instrument metadata | Symbol map, contract specs, tick/lot value, calendar present and current | Instrument master | UNKNOWN/BLOCKED |
| R14 Pending exposure | Pending orders/positions not double-counted; planned exposure included | Policy | BLOCKED or WARNING |

### 5.5.3 Position sizing (deterministic example)

Inputs: account equity in base currency, risk percent, entry price, stop price, instrument point/tick value, contract/lot size, minimum lot step, fees/spread/slippage estimate, FX conversion to account currency if needed.

1. `risk_amount = equity × risk_pct` (decimal).
2. `per_unit_risk = abs(entry_price − stop_price) × risk_per_price_unit_in_account_currency + estimated_round_trip_cost_per_unit`.
3. `raw_size = risk_amount / per_unit_risk`.
4. Round **down** to the nearest allowed lot/contract step; never round up above the risk limit.
5. Check `size ≥ min_size`, margin, exposure limits, and all R-rules.
6. If conversion, contract spec, or price precision is missing → `UNKNOWN`, not a guessed size.

The resulting position-size inputs, policy version, conversion rates, and calculations are stored in the RiskAssessment and TradePlan.

### 5.5.4 Risk outcomes and combination logic

| Outcome | Meaning | Publication/order effect |
|---|---|---|
| **PASS** | All required rules satisfied; data fresh; no warnings above policy threshold | Eligible for ACTIVE signal/order after all other gates pass |
| **WARNING** | No blocking rule fired, but one or more non-critical warnings exist | Never auto-published as executable; may produce a review-only candidate only if policy allows; critical warnings are reclassified as BLOCKED |
| **BLOCKED** | A hard rule or critical warning failed | Absolute veto; no publication or virtual order; UI shows reason and no bypass |
| **UNKNOWN** | Required input missing/stale/unavailable or engine cannot compute | Absolute veto; never treated as PASS; UI shows missing inputs |

Combination: any hard failure → `BLOCKED`; else any required input unknown → `UNKNOWN`; else any warning → `WARNING`; else `PASS`. The Risk Engine can veto any signal or order. AI output cannot change this outcome; an AI "Risk Intelligence Agent" only explains it.

### 5.5.5 TradePlan object (canonical trade-plan contract)

A `TradePlan` is the versioned, human-reviewable plan derived from a decision and a confirmed signal. **It is not an order.** Gate 2 risk and human confirmation must pass before any plan becomes a `VirtualOrder`; a confirmed plan hash is what the order references. This object is the authoritative definition for prompt §8.3 and is traced by DIN-002, UXS-010 and VTE-001.

| Field | Type / rule |
|---|---|
| `plan_id` | UUIDv7, immutable once created |
| `instrument_id` | Canonical `MarketInstrument` ID; provider symbol resolved via mapping version |
| `direction` | `LONG` or `SHORT` only; `WAIT`/`REJECT` decisions do not create a plan |
| `strategy_id`, `strategy_version` | Immutable `StrategyVersion` that generated the proposal |
| `timeframe` | Analysis timeframe; entry/chart anchors use the same feed and bar semantics |
| `setup_type` | Versioned setup classification (e.g., strategy-defined setup ID and pattern presets with version) |
| `entry_type` | `MARKET`, `LIMIT`, `STOP`, or an explicitly registered conditional entry type; unsupported types rejected |
| `entry_price` | Decimal string, tick-aligned; required for limit/stop/conditional, optional indicative price for market |
| `stop_loss` | Decimal price, tick-aligned, on the correct side of entry; mandatory |
| `take_profit_targets[]` | Ordered array of `{target_id, price, close_fraction, label}`; at least one required; fractions sum to 1.0 after rounding rules |
| `position_size` | `{units, lots, risk_amount, risk_percentage, inputs:{account_equity, risk_pct, stop_distance_ticks, tick_value, contract_size, min_lot, max_lot, lot_step, rounding_policy}, computed_at_utc, engine_version}` |
| `risk_amount`, `risk_percentage` | Decimal values in account currency and percent; derived deterministically from sizing and stop distance |
| `estimated_costs` | `{spread_cost, commission, slippage_estimate, swap_or_financing_estimate, total, currency, cost_model_version}`; labelled estimate |
| `invalidation_conditions[]` | Machine-readable conditions + human text; each has an evaluation rule ID and data requirement |
| `expiry_at_utc`, `expiry_conditions[]` | Time and/or rule-based expiry; expired plans cannot be ordered |
| `signal_version_id` | Published `SignalVersion` this plan follows; read-only levels remain anchored to the signal version |
| `decision_snapshot_id`, `evidence_snapshot_id` | Links to sealed decision and evidence bundle for replay |
| `data_feed_identity` | `{feed_id, provider_id, as_of_utc, freshness_ms, quality_score}` captured at plan creation |
| `venue_label` | `FOT_VIRTUAL` or (if approved later) `BROKER_DEMO`; a plan cannot target a live venue |
| `created_at_utc`, `created_by` | UTC timestamp and actor (`user`, `system`, or `policy`) |
| `status` | `DRAFT`, `CONFIRMED`, `SUPERSEDED`, `CANCELLED`, `EXPIRED`; only `CONFIRMED` can be submitted for Gate 2/order |
| `version`, `previous_version_id` | Monotonic version and link to prior draft; persisted edit history |
| `risk_assessment_id` | Gate 1 assessment ID used when the signal was published (historical context) |
| `content_hash` | SHA-256 over canonical serialization; recorded at confirmation and referenced by the order idempotency command |

**Versioning and review rules:**

- Draft edits create a new `TradePlan` version; they never rewrite a confirmed plan or published signal levels. If a published signal's levels change, the signal gets a new `SignalVersion`/amendment and a new draft plan.
- Confirmation records the exact plan version hash, user/device actor, timestamp, displayed risk verdict, costs, data freshness, fill assumptions, and venue label. The UI must show `FOT_VIRTUAL` (or approved `BROKER_DEMO`) and "not real-money execution".
- Gate 2 risk is re-run at confirmation/submission. A plan whose `risk_assessment_id` is stale, whose feed is stale/unavailable, or whose hash differs from the confirmed version is rejected or requires re-confirmation.
- An `ACTIVE`/`TRIGGERED` signal can have multiple plan versions over time (e.g., re-sized after account change), but only one confirmed plan per submission command; idempotency keys connect plan hash + account + command.
- A `TradePlan` never contains credentials, live broker account IDs, or unvalidated AI narrative as binding fields. AI explanations may be attached as `evidence_snapshot_id` references only.

## 5.6 Signal Provider System

### 5.6.1 Lifecycle states

```mermaid
stateDiagram-v2
    [*] --> CANDIDATE: decision ENTER / draft created
    CANDIDATE --> VALIDATING: validation requested
    VALIDATING --> ACTIVE: confirmed + Risk PASS + published
    VALIDATING --> CANDIDATE: fixable issue (not published)
    VALIDATING --> CANCELLED: fails validation / risk BLOCKED or UNKNOWN
    ACTIVE --> TRIGGERED: entry condition met (linked order)
    ACTIVE --> EXPIRED: expiry condition met
    ACTIVE --> INVALIDATED: invalidation condition met
    ACTIVE --> CANCELLED: withdrawn with reason
    TRIGGERED --> COMPLETED: evaluation window/trade resolved
    EXPIRED --> [*]
    CANCELLED --> [*]
    INVALIDATED --> [*]
    COMPLETED --> [*]
```

**Important:** the diagram shows the status of the current published version. Status transitions are append-only `SignalEvent`s. An amendment creates a new `SignalVersion`; the previous version and its events remain immutable. `CANCELLED` and `INVALIDATED` are different: cancel is an explicit withdrawal before trigger; invalidation is a rule-defined failure of the setup.

### 5.6.2 Status definitions

| Status | Definition | Can create virtual order? | Notes |
|---|---|---|---|
| **CANDIDATE** | Unpublished draft created from a decision or preliminary intrabar analysis | No | Preliminary intrabar signals stay here and are private |
| **VALIDATING** | Validation/critic/risk checks are running | No | Short-lived; failures return to CANDIDATE or CANCELLED with reason |
| **ACTIVE** | Confirmed, immutable version published; Risk Gate 1 = PASS | Yes, subject to a fresh Gate 2 risk check and human review | Only ACTIVE signals appear in "actionable" lists |
| **TRIGGERED** | Entry condition was met and a linked virtual order/trade exists | No new order from this signal; manage linked position | Trigger evidence and timestamp stored |
| **EXPIRED** | Expiry time/condition reached before trigger | No | Evaluated deterministically; single transition |
| **CANCELLED** | Withdrawn before trigger (human/system/data/provider event) | No | Reason and actor required |
| **INVALIDATED** | A recorded invalidation condition was met | No | Evaluated deterministically against known-at data |
| **COMPLETED** | Evaluation window ended or linked trade closed/review complete | No | Outcome/evaluation stored separately; original levels unchanged |

Optional `DRAFT`/`REJECTED` statuses may be added only if documented; they must not create ambiguity with CANDIDATE/CANCELLED.

### 5.6.3 Preliminary, confirmed, expired, invalidated

| Type | Meaning | Visibility | Binding? |
|---|---|---|---|
| **Preliminary intrabar** | Forming-bar analysis; bar is not closed, values may change | Private draft/CANDIDATE only; clearly marked "Preliminary — not confirmed" | No. Cannot be published, notified as actionable, or ordered |
| **Confirmed** | Closed-bar/data snapshot validation complete; immutable version published | ACTIVE after risk PASS | Yes, as a signal; virtual order still needs Gate 2 + human review |
| **Expired** | Time/condition window ended before trigger | Visible in history, not actionable | No |
| **Invalidated** | Setup failed a recorded invalidation condition | Visible with invalidation evidence; not actionable | No; original version remains |

### 5.6.4 Publication, amendments, and historical integrity

- A published `SignalVersion` stores all required fields, evidence/decision snapshot IDs, strategy version, risk assessment, confidence components, data quality, chart anchors, content hash, previous version, amendment reason.
- Any change after publication (level adjustment, expiry change, narrative correction) creates a new version with an amendment event. The old version remains fully visible and linked.
- The UI shows version history; the chart keeps original markers at their original coordinates. Recomputing with a new strategy version creates a separate linked signal, never an overwrite.
- Duplicate prevention uses a dedupe key; retries return the existing signal.
- Signal performance is computed from linked virtual orders/trades and separately from "what the market did afterward" (outcome window), both stored as derived evaluations that never mutate the signal.
- Notifications use minimal payloads; delivery failure does not affect signal state.

## 5.7 Virtual Trading Engine

### 5.7.1 Venue isolation

`FOT_VIRTUAL` is FOT's own simulator. It is not a broker demo account. Every virtual account, order, execution, position, trade, ledger entry, and UI view carries the venue label. Broker demo (`BROKER_DEMO`) and read-only broker views (`BROKER_READ_ONLY`) are separate adapters and separate data. No position can move between venues.

### 5.7.2 Two-layer state model

The brief's example combines order and position states into one chain. FOT implements this as two linked aggregates with a combined UI projection:

**A. VirtualOrder states** (instruction lifecycle):

`CREATED → VALIDATING → APPROVED → PENDING → PARTIALLY_FILLED → FILLED`

Alternative/terminal order states: `REJECTED`, `CANCELLED`, `EXPIRED`, `FAILED`.

**B. Position/trade states** (exposure lifecycle, exists only after a fill):

`POSITION_OPEN → PARTIALLY_CLOSED → CLOSED`

**C. Combined lifecycle shown to users:**

`CREATED → VALIDATING → APPROVED → PENDING → [PARTIALLY_FILLED] → FILLED → POSITION_OPEN → [PARTIALLY_CLOSED] → CLOSED`, with alternatives `REJECTED`, `CANCELLED`, `EXPIRED`, `FAILED` on the order side.

```mermaid
stateDiagram-v2
    [*] --> CREATED
    CREATED --> VALIDATING
    VALIDATING --> APPROVED: risk PASS + plan valid
    VALIDATING --> REJECTED: business rule/risk fail
    APPROVED --> PENDING: accepted into simulator
    PENDING --> PARTIALLY_FILLED: partial execution
    PENDING --> FILLED: full execution
    PENDING --> EXPIRED: expiry before fill
    PENDING --> CANCELLED: user/system cancel
    PENDING --> FAILED: engine/data error
    PARTIALLY_FILLED --> FILLED: remainder filled
    PARTIALLY_FILLED --> CANCELLED: remainder cancelled (filled part remains)
    PARTIALLY_FILLED --> EXPIRED: remainder expires (filled part remains)
    FILLED --> POSITION_OPEN: position projection created
    POSITION_OPEN --> PARTIALLY_CLOSED: partial exit/TP1
    POSITION_OPEN --> CLOSED: full exit/SL/TP/manual
    PARTIALLY_CLOSED --> CLOSED: remainder closed
    REJECTED --> [*]
    CANCELLED --> [*]
    EXPIRED --> [*]
    FAILED --> [*]
    CLOSED --> [*]
```

Allowed transitions are enforced by code; an illegal transition raises an audited error and does not change state. Order events are immutable; the current state is a projection.

### 5.7.3 Price source and fill model

Every fill records `fill_model_id`, `price_source_feed_id`, `price_source_type` (bid/ask/mid/last/candle), latency, slippage, cost schedule, and data-quality/coverage flags.

**Price-source priority**
1. **Tick/quote mode:** if complete tick/quote coverage exists for the relevant bar/session, simulate against those events in time order.
2. **Candle mode:** if only OHLCV exists, use declared conservative bar rules. A candle high/low never proves intrabar order.
3. **No data:** reject/expire/park the order; never use a synthetic price.

**Buy/sell mapping:** a market buy fills at the ask (or ask + slippage); a market sell at the bid (or bid − slippage). If only mid/last is available, the declared fill model adds the spread assumption and labels the source.

**Order rules (proposed deterministic defaults; D13-20)**
- **Market order:** fill at first eligible price at/after simulated arrival plus latency and slippage. A gap opens at the first tradable price, not the requested level.
- **Limit order:** buy limit fills only if ask (or eligible traded price) ≤ limit; sell limit fills only if bid ≥ limit. Without quotes, conservative bar rule applies. Remainder may stay pending until filled/expired/cancelled.
- **Stop order:** triggers when price trades through the stop; becomes a market order with slippage/gap handling. Stop-limit may fail to fill if price gaps beyond the limit.
- **Partial fills:** enabled only when a declared volume/liquidity model has the required data. Example: cap participation at P% of bar volume, rounded down to lot step, with any remainder pending/expired. If volume data is absent, default is all-or-nothing; the model label says so.
- **SL/TP:** stop-loss and take-profit are linked orders/exit rules. Buy-side exits hit bid; sell-side exits hit ask. Multiple TPs close declared percentages/quantities in order. A break-even/trailing rule moves the stop only as its formula allows and records every change.
- **Gap-through stop:** fill at the first available price after the gap plus slippage; this can be worse than the stop.
- **Swap/financing:** applied per declared schedule for instruments that have it; rollover timestamps and triple-charge conventions are part of the cost preset (never assumed generic).
- **Commissions/slippage:** per-lot/notional/fee schedule + ticks/bps; recorded separately from spread.
- **Expiry/TIF:** GTC/day/time expiry/market-hours aware; expired pending orders do not execute.
- **Position adjustments:** add/reduce/flip only where the policy allows; otherwise a reversing instruction is split into close + new order with audit links.

### 5.7.4 Ambiguous intrabar execution

When only OHLCV is available and a bar contains multiple triggers (for example entry, SL, and TP), FOT applies an **adverse-first deterministic rule**:

1. If the bar touches both an active SL and a TP, assume **SL first** unless tick data proves otherwise.
2. If a new entry and its SL are triggered within the same ambiguous bar, assume **entry then SL** (a loss), not entry then a favorable exit unless tick data proves the path.
3. Record `AMBIGUOUS_INTRABAR=true` on the trade/execution and store an `outcome_range` (best/worst possible under bar bounds) for research.
4. The UI explains: "Intrabar order unknown from OHLCV. Conservative rule used: stop before target. Tick data is required for exact simulation."
5. If complete tick/quote coverage exists for the bar, use the exact event order and do not flag ambiguity.

This prevents virtual results from looking better than the data can prove.

### 5.7.5 Ledger, positions, and trades

- Ledger entries are append-only, double-entry-style (cash, realized P&L, fees, swap, position cost basis, margin/reserve where applicable). The current account summary is a projection.
- A VirtualTrade is created from closed exposure with entry/exit legs, costs, net P&L, R multiple, MAE/MFE, exit reason, linked signal/decision/risk/plan IDs, and ambiguity flags. Corrections create linked adjustment records, not edits.
- Account reset creates a new account (or audited reset snapshot); trade history is never deleted by a reset.
- Given the same data snapshot, config, policy, and seed (for probabilistic models only), the engine must reproduce the same results.

## 5.8 Broker integration modes and selection

### 5.8.1 Three distinct modes

| Mode | What it is | Where orders go | Example capability | Default data use |
|---|---|---|---|---|
| **Local Virtual Simulation** | FOT's own simulator + virtual account/ledger | Nowhere; simulated fills only | Always available; no broker required | Licensed FOT market data (or user-linked licensed data) |
| **Broker Read-only Integration** | Permissioned read of broker account, symbols, prices, and/or spread | No order submission path exists | cTrader `accounts` scope; Alpaca OAuth read-only; TWS Read-Only API; MT5 investor password | Only for the account holder's own view; not a shared market-data backbone |
| **Broker Demo/Paper Integration** | Broker-hosted simulated account with its own API order lifecycle | To the broker's verified demo/paper endpoint/account only | cTrader demo endpoint; Alpaca paper env; OANDA practice; broker MT5 demo | Broker-specific demo data; always labeled BROKER_DEMO |

### 5.8.2 Comparison of A, B, and C

| Criterion | A. Read-only broker integration | B. Broker demo/paper integration | C. Local virtual engine + broker market data |
|---|---|---|---|
| Main value | Real account/positions/symbols view; reconciliation; personal read-only dashboard | Tests broker-specific order types, margin, and demo account behavior | Full simulation, custom risk/cost models, history, no broker dependency |
| Control of execution model | None (no execution) | Broker's demo engine; less transparent/controllable | FOT-controlled, declared, reproducible, versioned |
| Data/licence | Broker account data only for own use; display rights limited | Demo data and broker terms; not a general data feed | Broker market data may be used only as licensed; it is not automatically a shared backbone |
| Advantage | Lowest execution risk; easy to explain; useful account context | Realistic broker API/order lifecycle in sandbox | Always available; deep audit/replay; works with licensed independent data; no credentials needed |
| Limitation | No order lifecycle; capability varies; some brokers lack true read-only scopes | Still permits orders if misconfigured; demo ≠ live; broker-specific; credentials needed | Must implement matching, costs, contract specs, corporate actions; cannot prove real fills |
| Security implications | Read-only scopes + backend vault + no order method; strongest when broker enforces scope | Demo credentials can still place orders at broker; requires strict demo-host allowlist, capability gate, monitoring | No broker credentials; main risks are local/backend data integrity and model misuse |
| Dependencies | Broker app/sandbox, OAuth/consent, backend egress, licence review | Broker demo account, separate endpoints, demo API, sandbox tests | Licensed market data, instrument specs, cost/fill models, calibrated simulator |
| Verdict | Optional; recommended first if broker link is wanted | Optional, later, separate; only if real broker lifecycle testing is needed | **Default mandatory core** |

**Current decision:** none of A/B/C activation beyond C is approved. D13-01/02 remain UNDECIDED. The architecture keeps all three separate so the user can choose later without rework.

### 5.8.3 Data from broker as market data

Using a broker's market-data feed for the local virtual engine is allowed only when the broker's terms permit that use and the feed is registered as a distinct FOT `feed_id` with its own provenance and entitlements. It must never be silently substituted for another feed, and it must not become the general multi-user data source unless a commercial agreement explicitly permits it.

## 5.9 Learning, memory, and controlled strategy evolution

### 5.9.1 Memory types

| Memory | Stores | Example | Promotion/validation |
|---|---|---|---|
| **Episodic Memory** | One market event/decision/trade episode with context and outcome | "EURUSD London sweep setup, decision D-123, virtual trade T-456, review R-789" | Written when episode closes; immutable record |
| **Semantic Memory** | A general pattern/relationship learned from validated observations | "FVG fills during high-volatility sessions have different continuation rates in this sample" | Candidate → validated only with support, uncertainty, multiple episodes/regimes, provenance |
| **Strategy Memory** | Strategy versions, parameters, experiments, validation, performance, promotions, rollbacks | "S v2 failed forward test; rollback to v1" | Every promotion/rollback is an audited versioned event |

No memory record may be written directly by an LLM as "truth." The Learning Intelligence Agent proposes `MemoryRecord` candidates with evidence references; deterministic statistical gates and/or human review promote them.

### 5.9.2 Decision quality vs outcome

Every closed virtual trade gets a `TradeReview` with two separate sections:

1. **Outcome:** win/loss/breakeven, net P&L, R multiple, MAE/MFE, costs, ambiguity flags.
2. **Decision process quality:** data quality at decision time, evidence completeness, contradictions acknowledged, regime/strategy fit, risk compliance, invalidation defined, execution adherence, calibration correctness, and whether the process followed policy.

| | Good process | Poor process |
|---|---|---|
| **Won** | Deserved win; reinforce process if repeatable and calibrated | Lucky win; do not reinforce. Record process defect. |
| **Lost** | Acceptable loss within plan; evaluate whether calibration/edge was wrong over a sample | Avoidable loss; record process defect and corrective action. |

The learning system must not label a decision "good" only because it made money. Process metrics are stored separately from P&L and never merged into a single hidden score.

### 5.9.3 Controlled strategy evolution lifecycle

```mermaid
flowchart LR
    P["Production Strategy<br/>version P"] --> C["Candidate Generation<br/>new spec / parameter / rule"]
    C --> B["Backtest<br/>train window + costs + guards"]
    B --> WF["Walk-forward Validation<br/>rolling unseen windows"]
    WF --> OOS["Out-of-sample Validation<br/>locked holdout once"]
    OOS --> FWD["Paper / Forward Validation<br/>FOT_VIRTUAL only"]
    FWD --> HR["Human Review<br/>evidence package + risks"]
    HR -->|"Promote"| PROM["New Production Version<br/>P+1"]
    HR -->|"Reject"| REJ["Rejected / Archived<br/>reason recorded"]
    PROM --> MON["Monitor & Drift Detection"]
    MON -->|"Deterioration / rollback trigger"| RB["Rollback to prior Production<br/>audited, no history deletion"]
    RB --> P
```

**Promotion gates (proposed; exact numbers require approval in D13 / Phase 12):**
- Backtest, walk-forward, and out-of-sample results pass minimum sample, cost-adjusted performance, and stability criteria.
- No look-ahead violations; dataset/split/code hashes recorded; overfitting diagnostics acceptable.
- Forward virtual validation meets a minimum activity sample (for example ≥100 closed virtual trades or ≥3 months across relevant regimes; exact threshold pending) with acceptable drawdown and calibration.
- No unresolved critical risk/policy violations; human review approves the promotion.
- Rollback pointer exists and has been tested.

**Safeguards**
- No AI direct modification of production rules. Candidate generation can be AI-assisted, but the spec diff, validation, and approval are explicit.
- Production and candidate versions are separate; candidate cannot publish.
- Promotion/rollback events are append-only; historical signals keep their original strategy version.

## 5.10 Market regime, drift, and structural change

### 5.10.1 Detections

| Detection | Method (examples) | Output | Action |
|---|---|---|---|
| Regime classification | Trend/range/volatility features + statistical classifier/rules | Label/probabilities + UNKNOWN | Strategy applicability |
| Regime transition | Change in volatility/trend/range probability over rolling windows | Transition warning | Restrict strategies that require stable regime |
| Strategy deterioration | Rolling expectancy, drawdown, hit rate, calibration, control-chart/CUSUM | PROBATION/DISABLED_AUTO | Stop publication; require review |
| Data distribution drift | Feature distribution shift (for example PSI/KS) vs reference window | Drift score + features | Warn; recalibrate/revalidate strategy |
| Model performance degradation | Rolling Brier/log-loss/accuracy vs baseline for regime/probability models | Degradation alert | Disable/retrain as new version; never silent overwrite |
| Data-feed drift | Revision rate, spread anomalies, quote gaps, coverage change | DQ event | Feed health action |

### 5.10.2 UNKNOWN and conservative behavior

- Every detector may return `UNKNOWN` when sample size, stationarity, or data quality is insufficient.
- `UNKNOWN` regime blocks strategies that require a known regime; it may allow only strategies explicitly allowed for unknown regimes.
- Drift alerts never alter historical records. They change eligibility for future decisions and create audit events.

## 5.11 Quant Research and Backtesting Engine

### 5.11.1 Engine model

- **Event-driven simulation** with a deterministic simulation clock over canonical bars/ticks; candle-by-candle replay; tick/quote replay where licensed.
- **Shared kernel:** order state machine, cost/fill models, risk rules, and instrument specs are the same versioned specs used by virtual trading. Research workers call the same deterministic library where practical to avoid semantic drift.
- **Immutable run manifest:** `experiment_id`, strategy version/spec hash, code version, dataset snapshot/hash, instrument universe, timeframe, session calendar, cost/fill model IDs, seed, split manifest, parameter set, environment image digest, start/end timestamps, result hashes.
- **Artifacts:** metrics JSON + equity/drawdown series + trade ledger + logs stored in object storage; UI reads by run ID.

### 5.11.2 Walk-forward and out-of-sample protocol

1. Define the dataset window and universe before optimization.
2. Split into training/validation/holdout. Use **purged/embargoed splits** where label horizon overlaps future bars (drop or embargo observations whose outcome uses data from the next window).
3. Optimize parameters on a training window; test on the immediately following walk-forward window; roll forward. Never fit scalers/indicators/calibration on test data.
4. Keep a locked holdout untouched until the candidate is final; evaluate once and record the result even if poor.
5. For live-like validation, run the candidate in a **FOT_VIRTUAL forward environment** only; no live trading.
6. Log the number of trials/search space and report overfitting diagnostics (for example deflated Sharpe or comparable trial-adjusted metric, parameter plateau stability, OOS degradation). Thresholds are policy-configured.

### 5.11.3 Bias and integrity controls

| Risk | Mechanism in FOT | Test / evidence |
|---|---|---|
| Look-ahead bias | Data access keyed by `known_at`/`available_at`; simulation clock hides future events; higher-timeframe bars closed only; point-in-time universe | AT-21 access detector; zero future reads |
| Data leakage | Feature/calibration fit inside training folds only; purge/embargo; no target-derived features; dataset snapshot hashes | Fold manifest; leakage unit tests |
| Survivorship bias | Keep delisted/expired instruments; point-in-time constituents and contract chains; record missing data | Universe reconstruction fixture |
| Repainting | Closed-bar immutability; signal/pattern confirmation timestamps; revision known-at; no recalculation of historical signals | AT-04, AT-21, AT-25 |
| Overfitting | Trial counting, holdout discipline, robust plateaus, complexity penalty, OOS report | Experiment manifest + review checklist |
| Unrealistic fills | Declared fill models, tick coverage requirement, spread/slippage/commission/swap/latency/partial fills, adverse-first ambiguity | AT-11–15 |
| Timestamp misalignment | UTC storage, session/DST calendars, exact alignment rules, overlap-only correlations | DQ/timezone fixtures |
| Data snooping across experiments | Experiment registry and multiple-testing diagnostics; no silent re-use of holdout | Audit + metrics report |

### 5.11.4 Required metrics and breakdowns

- Equity curve, drawdown curve and max drawdown, expectancy, profit factor, win rate, average win/loss, R-multiple distribution, MAE/MFE, exposure, turnover.
- Cost attribution: spread, commission, slippage, swap/financing, total costs; gross vs net.
- Breakdowns by instrument, timeframe, session, market regime, strategy version, cost scenario, and direction.
- Sample sizes and confidence intervals for key metrics; calibration diagnostics for probability models.
- Monte Carlo resampling of trade sequences/paths with declared seed and resampling scheme; parameter sensitivity grids with plateau/instability flags.
- Strategy comparison on cost-adjusted, out-of-sample metrics, correlation of returns, and drawdown behavior.

### 5.11.5 Look-ahead verification (mandatory)

FOT proves historical decisions only use known data through four controls:

1. **Data-layer gate:** every feature/series query accepts `as_of`/`known_at` and physically filters by it; a request for future data raises an error.
2. **Clock-layer gate:** the simulation engine advances a clock; strategies can only receive events with event time and known-at time ≤ clock now.
3. **Manifest/hash check:** the decision/result manifest records the data cutoff and hashes; recomputation with the same snapshot reproduces the result.
4. **Adversarial test:** AT-21 injects future bars/leaks and confirms the engine raises violations and logs them. A backtest with any violation is invalid and cannot be promoted.

## 5.12 Decision Replay

### 5.12.1 What replay preserves

For every decision, FOT stores an immutable `DecisionSnapshot` containing:

- market data available at the time (snapshot ID/manifest, feed IDs, revisions, quality),
- market regime and features (with versions),
- agent runs and validated outputs (deterministic and AI, prompt/model versions),
- competing hypotheses and evidence/contradictions,
- strategy selection/rejection reasons and version,
- risk assessment(s) and policy version,
- final decision, confidence components, and policy version,
- signal publication versions/events,
- virtual order events, fills, and position events,
- subsequent outcome (stored separately as forward evaluation).

### 5.12.2 Replay protocol

```mermaid
sequenceDiagram
    actor User
    participant Replay as Replay Service
    participant Snap as Decision & Event Store
    participant AsOf as Known-At Data Store
    participant Eng as Deterministic Engines
    participant UI as Replay UI

    User->>Replay: Open decision D at cutoff T
    Replay->>Snap: Load immutable DecisionSnapshot + manifest + hashes
    Snap-->>Replay: Snapshot, versions, policy/model refs
    Replay->>AsOf: Load market data/evidence where known_at <= T
    AsOf-->>Replay: As-of dataset + revisions (no future rows)
    Replay->>Eng: Reconstruct analysis/decision using recorded versions
    Eng-->>Replay: Reconstructed outputs + hash
    Replay->>Replay: Verify reconstructed hash == recorded decision hash
    Replay-->>UI: Replay timeline at cutoff T
    Note over UI: "What happened next" is a separate forward panel<br/>loaded only after the cutoff and never fed to reconstruction
    User->>UI: Open forward outcome
    UI->>Snap: Load outcome events after T (separate view)
    Snap-->>UI: Outcomes, trades, market moves after T
```

### 5.12.3 No-leak rules

1. Replay reconstruction is executed by the backend replay service with live/latest APIs disabled.
2. Only records with `known_at_utc <= decision_time_utc` (and dataset revision as-of) are admissible. Future market data is not merely hidden in UI; it is not loaded into the reconstruction process.
3. The outcome/forward panel is a separate read path with a visual boundary and distinct access log; it cannot modify the reconstructed snapshot.
4. If any required artifact is missing or the reconstruction hash mismatches, replay is **blocked** with an integrity error; the system does not silently substitute current data.
5. Replay tests (AT-20/AT-21) must prove zero future-data accesses and a hash match on the fixture set.

## 5.13 P1 acceptance criteria for D05

- Data provenance, quality states, and configurable definitions are explicit; blocked ICT labels are not guessed.
- Method applicability is regime/data dependent.
- Strategy framework, selection, conflict resolution, deterioration, and evolution lifecycle are specified.
- Decision outcomes, required payload, six confidence components, and probability calibration gates are defined.
- Risk rules, states, veto logic, two gates, sizing, and UNKNOWN handling are deterministic.
- The full signal lifecycle, status meanings, preliminary/confirmed/expired/invalidated definitions, immutability, and persistence are specified.
- The virtual order state machine, fill models, ambiguous intrabar handling, costs, partial fills, ledger, and labels are specified.
- Broker modes A/B/C are compared and kept separate; selection remains undecided.
- Memory types, decision-quality separation, and no-rewrite learning are specified.
- Quant research bias controls, metrics, splits, cost modeling, and known-at verification are specified.
- Decision replay is reconstructible without future-data leakage.
