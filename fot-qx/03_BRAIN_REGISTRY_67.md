# 03 — FOT QX 67-brain registry (reconciled v2)

**Status: design specification and QX-00 initial source inventory, not runtime implementation.** Base main: `5247b18f49f80fdde0851d0fa1968abc5f71b78b` (2026-12-20). The original 67-role proposal was recovered in summary, but the full numbered historical list was not retrievable verbatim. This is a deliberate consolidated specification: **1 Master + 66 specialists**, preserving prior capabilities, with eight functional domains and seven conceptual layers. Combined roles (e.g. execution alpha decay, falsification, order-flow reconstruction, adaptive sampling, temporal memory) are explicit; no separate LLM per role. This registry supersedes any ambiguous role count in the earlier QX docs. It does not supersede V5 product safety or owner decisions.

## Counts

| Domain | Count |
|---|---:|
| MASTER | 1 |
| MARKET | 12 |
| FLOW | 10 |
| QUANT | 9 |
| RESEARCH | 10 |
| VALIDATION | 9 |
| RISK | 6 |
| MEMORY | 5 |
| SYSTEM | 5 |
| **Total** | **67** |

## Readiness rule

56 entries have at least one path-matched reuse candidate; 11 have no direct candidate in this limited initial inventory. **Neither count is a completion percentage**. Review source, tests, wiring and actual device/data separately. Every role has a stable ID, execution type, input/output, acceptance case, package, model policy and memory requirement in [brain_registry_v2.json](brain_registry_v2.json). Paths are anchored to main at the above SHA. D = deterministic; H = AI-assisted (calculation remains deterministic where applicable).

## MASTER — Master layer

| ID | Specialist | Type | Input → output | Delivery | Acceptance |
|---|---|---|---|---|---|
| B00 | Master Brain | H | User command + specialist evidence + risk state → Task DAG, chart decision, contradictions, WAIT reason | QX-04 | Conflicting or missing evidence must produce WAIT; deterministic risk veto cannot be bypassed |

## MARKET — Market layer

| ID | Specialist | Type | Input → output | Delivery | Acceptance |
|---|---|---|---|---|---|
| B01 | Price Action | D | Closed OHLC and tick size → Causal candle/momentum observations | QX-05 | Prefix invariance and closed-bar signals |
| B02 | Market Structure | D | OHLC + swing config → HH HL LH LL BOS CHoCH with confirmation time | QX-05 | Swing confirmation never backdates actionable signal |
| B03 | Support & Resistance | D | Point-in-time OHLC, levels → Ranked SNR zones, retests, rejection/breakout hypotheses | QX-05 | Known level fixtures; no future touches |
| B04 | Supply & Demand | D | OHLC, optional trade events → Zone bounds, invalidation and provenance | QX-05 | Zones invalidated only by observed events |
| B05 | Liquidity Sweep | D | Structure and quote/trade events → Sweep vs breakout observations; liquidity proxy labels | QX-05 | Quote-only does not imply actual resting orders |
| B06 | Multi-Timeframe | D | Time-aligned candle series → As-of alignment and cross-timeframe context | QX-05 | No unfinished higher-timeframe leakage; DST boundary test |
| B07 | Regime & Transition | D | Historical returns, volatility, causal features → Regime label and transitions with minimum samples | QX-05 | Causal transition classification and unknown handling |
| B08 | Volatility Forecast | D | Returns, realized volatility → Volatility estimate and horizon-conditioned interval | QX-10 | Compare to simple OOS forecast baseline |
| B09 | Temporal & Session | D | UTC timestamps, venue session calendar → Session, time-of-day, seasonality stats | QX-05 | DST/holiday/missing calendar handling |
| B10 | Macro & News | H | Licensed point-in-time economic events and news → Event exposure, timestamped explanation, unknowns | QX-10 | No retrospectively revised data as past-known; unavailable if absent |
| B11 | Sentiment & Positioning | H | Timestamped source positions/sentiment → Provider-specific positioning and contrarian hypothesis | QX-10 | No fabricated buyer/seller share or market-wide inference |
| B12 | Cross-Market & Lead-Lag | D | Synchronized instrument/venue series → Lagged relationships, correlation breakdown, cross-venue lead-lag | QX-10 | Alignment tests; avoid spurious and future-known signals |

## FLOW — Market layer

| ID | Specialist | Type | Input → output | Delivery | Acceptance |
|---|---|---|---|---|---|
| B13 | Footprint | D | Executed trades with price, size, aggressor side → Venue-specific bid/ask footprint; inferred/proxy otherwise | QX-05 | OHLC/quote-only never labeled genuine |
| B14 | Delta & CVD | D | Signed trades or explicitly inferred side → Signed volume and cumulative delta with reset policy | QX-05 | Exact signed sum, reconnect and session reset |
| B15 | Big Trade | D | Executed trades, size distribution → Large-trade clusters, side, threshold and source | QX-05 | Venue/size semantics and adaptive threshold parity |
| B16 | Dual HVN | D | Price/volume distribution + separate A/B windows → HVN/LVN profile comparison | QX-05 | Conservation and deterministic window isolation |
| B17 | Volume Profile & Auction | D | Trade or bar-volume distribution → POC, VAH, VAL, HVN/LVN; auction acceptance/failure | QX-05 | Volume conservation; approximation label for bar allocation |
| B18 | Order Book Reconstruction | D | L2 snapshot and sequence-numbered updates → Depth, DOM, heatmap; gap and resync state | QX-05 | Dropped update invalidates book; no inferred genuine depth |
| B19 | Absorption & Iceberg Hypotheses | D | Trade stream, optional verified book → Absorption and hidden-liquidity hypotheses, not facts | QX-05 | Distinguish observed executions from inferred absorption |
| B20 | Exhaustion & Auction Failure | D | Trades, price and volume history → Exhaustion or rejection evidence with uncertainty | QX-05 | Independent counterexamples and minimum samples |
| B21 | Imbalance | D | Bid/ask executions or L2 observations → Stacked/aggressor imbalance, clearly typed | QX-05 | Zero denominator and sparse book tests |
| B22 | Microstructure & Flow Reconstruction | D | Trades, quotes, event ordering, optional L2 → Time & Sales, cancellation/flow metrics and gap-aware replay | QX-05 | Batch/event replay parity; cancellation only on supported feed |

## QUANT — Quant layer

| ID | Specialist | Type | Input → output | Delivery | Acceptance |
|---|---|---|---|---|---|
| B23 | Statistical Evidence | D | Frozen samples, returns, feature outcomes → CI, effect size, distribution and significance | QX-08 | Minimum sample and multiple-test policy |
| B24 | Bayesian & Uncertainty | D | Explicit prior/likelihood and observed samples → Posterior and uncertainty intervals | QX-10 | Calibration on held-out data; sensitivity to priors |
| B25 | Causal Discovery | D | Time-ordered observational features plus assumptions → Causal hypotheses and confounding caveats | QX-10 | Never equate correlation with causality; negative controls |
| B26 | Counterfactual | D | Frozen model, explicit interventions and assumptions → Counterfactual scenario results and limits | QX-10 | Placebo and confounder sensitivity checks |
| B27 | Predictive & Sequential Decision | H | Causal features and trained OOS model → Scenario forecasts and abstention, sequential decision context | QX-10 | Walk-forward prediction vs naive baseline; no uncalibrated success % |
| B28 | Feature Attribution | D | Frozen model and point-in-time features → Attribution and feature contribution limits | QX-10 | Attribution stability under correlated inputs |
| B29 | Anomaly & Change Point | D | Time series and causal detector config → Anomaly/change point, detection timestamp | QX-10 | Synthetic shift injection; no future observations |
| B30 | Symbolic Regression & Formula Creator | H | Bounded features, allowed DSL operators → Validated candidate formula and complexity cost | QX-10 | Reject arbitrary code; compare OOS to simple baseline |
| B31 | Information Gain & Adaptive Sampling | D | Feature distributions, experiment history and budget → Entropy, MI, next experiment/sample prioritization | QX-10 | Estimator bias checks; never sample final holdout |

## RESEARCH — Research layer

| ID | Specialist | Type | Input → output | Delivery | Acceptance |
|---|---|---|---|---|---|
| B32 | Hypothesis Generator | H | User objective, evidence and failed hypothesis history → Frozen falsifiable hypothesis, baseline and acceptance criteria | QX-07 | Pre-register before observing validation |
| B33 | Strategy Creator | H | Hypotheses, DSL capabilities, user rules → Validated entry/exit/risk candidate Strategy DNA | QX-07 | No arbitrary code and no unapproved promotion |
| B34 | Indicator & Feature Creator | H | Causal data and DSL feature operators → Versioned indicator/feature specification | QX-07 | Bounded schema; prefix invariance; no repaint |
| B35 | Template Creator | H | Chart-layer capabilities and user objective → Versioned chart template and provenance rules | QX-07 | Unavailable layers never fabricate readings |
| B36 | Optimization | D | Training folds, parameter allowlist and budget → Trial registry, candidate parameters and stability | QX-07 | All trials logged; only approved bounded parameters |
| B37 | Strategy Evolution | H | Strategy lineage and failure evidence → New draft candidate with changes and rationale | QX-07 | Original strategy immutable; approval required |
| B38 | Strategy Composition | H | Validated candidate interfaces and risk constraints → Composed draft with conflict handling and provenance | QX-07 | Composite validated from scratch; no double counting |
| B39 | Strategy Transfer | D | Other instrument/venue/timeframe with explicit costs → Transfer validation and domain-shift report | QX-07 | Holdout isolation and no cross-asset guarantee |
| B40 | Experiment Planner & Scheduler | H | Objective, dataset manifest, compute budget → Frozen task DAG and priority queue | QX-04 | Budget enforcement; cancellation; idempotent scheduling |
| B41 | Discovery Director | H | Registry, rejected hypotheses, uncertainty and information gain → Next research questions or stop with reason | QX-07 | No repeated rejected trial without new evidence |

## VALIDATION — Evidence layer

| ID | Specialist | Type | Input → output | Delivery | Acceptance |
|---|---|---|---|---|---|
| B42 | Backtest | D | Frozen Strategy DSL and causal series/cost model → Trades, metrics, chart/evidence artifacts | QX-08 | Parity and deterministic replay |
| B43 | Walk-Forward & Embargo | D | Ordered folds, frozen parameters, costs → Chronological OOS results and embargo audit | QX-08 | Chronological folds; embargo and no overlapping labels |
| B44 | Purged Cross-Validation | D | Samples, label horizons and fold config → Purged splits and leakage report | QX-08 | Overlap rejection and causal boundaries |
| B45 | Overfitting, PBO & Deflated Sharpe | D | All trial outcomes and valid sample partitions → CSCV/PBO, DSR and trial-count evidence | QX-08 | All attempts counted; known reference fixtures |
| B46 | Monte Carlo & Stress | D | Trade returns, cost and regime assumptions → Block-bootstrap distribution, tail and cost stress | QX-08 | Seeded runs; clustered risk and costs |
| B47 | Falsification & Research Red-Team | H | Frozen claims, alternative models, counterexamples → Adversarial failures and rejection reasons | QX-08 | Known false claims rejected; cannot waive deterministic gates |
| B48 | Holdout Guardian | D | Locked final dataset and approval policy → Access audit and one-time final test receipt | QX-08 | Training cannot read final holdout; opening invalidates reuse |
| B49 | Probability Calibration | D | Strict OOS forecasts and labels → Reliability/Brier and sample-aware calibration status | QX-10 | No probability of profit without verified calibration |
| B50 | Reproducibility & Evidence | D | Dataset/config/algorithm hashes, seed, artifacts → Hash-linked Research Dossier and reproducibility verdict | QX-08 | Same frozen inputs produce same deterministic outputs |

## RISK — Strategic layer

| ID | Specialist | Type | Input → output | Delivery | Acceptance |
|---|---|---|---|---|---|
| B51 | Position Sizing | D | Paper balance, stop distance and risk policy → Simulated size or risk rejection | QX-08 | Zero stop, invalid data and limits fail closed |
| B52 | Execution Simulation & Market Impact | D | Quotes/trades, latency, depth if supported → Simulated fills, partial fills and explicit impact assumptions | QX-08 | Conservative fill tests; no actual order submission |
| B53 | Costs, Slippage & Execution Alpha Decay | D | Spread/commission/funding, time delay and venue context → Cost-adjusted outcomes and decay curve | QX-08 | Widen spreads and delay entries; costs never omitted |
| B54 | Drawdown & Tail Risk | D | Simulated equity/trade returns → Drawdown, CVaR, recovery and loss clusters | QX-08 | Exact underwater and risk-of-ruin assumptions |
| B55 | Portfolio Risk & Optimization | D | Multiple candidate/exposure histories and correlations → Exposure, correlation limits and hypothetical allocation | QX-10 | No look-ahead; concentration and correlation stress |
| B56 | Risk Guardian | D | Proposed paper action, fresh inputs and policy → Exact PASS or veto with evidence | QX-04 | Any non-PASS blocks simulated entry; no bypass by LLM |

## MEMORY — Evidence layer

| ID | Specialist | Type | Input → output | Delivery | Acceptance |
|---|---|---|---|---|---|
| B57 | Strategy DNA | D | Immutable strategy spec, parents, data and tests → Version lineage and unique fingerprint | QX-09 | Immutable parent, audit and rollback lineage |
| B58 | Negative Knowledge | D | Rejected/inconclusive trials and conditions → Searchable failure memory with scope | QX-09 | Never turn failed trial into verified finding |
| B59 | Market DNA & Temporal Memory | D | Market state fingerprints and time-indexed evidence → Historical similarity and context retrieval | QX-09 | As-of retrieval excludes future and OOD conditions |
| B60 | Experiment & Decision Memory | D | All trials, Run Cards, model and decisions → Append-only registry, knowledge references | QX-09 | Corruption detection and no overwritten history |
| B61 | Adaptive Learning & Degradation | H | Validated results, paper-forward changes, prior failures → Review recommendation and draft only | QX-09 | No autonomous strategy promotion; reconcile open PR #25 |

## SYSTEM — Data layer

| ID | Specialist | Type | Input → output | Delivery | Acceptance |
|---|---|---|---|---|---|
| B62 | Provider Intelligence | D | User-selected source/API, licence and capabilities → Connection/coverage/quality status and explicit unavailable | QX-02 | No synthetic fallback; real endpoint tests only when configured |
| B63 | Model Intelligence | D | Manual provider/model and policy snapshot → Exact model route, spend and capability check | QX-02 | Fallback default OFF; no silent switching |
| B64 | Data Integrity | D | Raw events, dataset manifests and clocks → Canonical normalized data, fingerprint and quarantine | QX-03 | Bad data quarantined; missing rights and sequence gaps labeled |
| B65 | Resource & Checkpoint Management | D | Queue, Android constraints, artifacts and fingerprints → Persistent state, resume/cancel and resource budgets | QX-09 | Kill/restart resumes committed step; layout store not research store |
| B66 | Meta Intelligence | H | Brain status, calibration, costs and contradiction history → Health/quality diagnostics and bounded improvement proposals | QX-11 | Never overrides risk/holdout; no fake competence score |

## Universal evidence and operational contract

- Every specialist registers its required data capabilities, algorithm/version, supported venue/timeframe, freshness, latency budget, and result schema. Missing capabilities produce typed UNAVAILABLE/WAIT; never fabricated data. Use shared evidence IDs and deterministic Risk Guardian.
- Seven layers are conceptual; domain labels are orthogonal. Master calls only required registered roles. No 67 concurrent AI requests. Same deterministic evidence does not get counted twice. User selects model for H roles; no automatic switching or silent fallback. D roles have no LLM for the arithmetic.
- Shared point-in-time clock, experiment registry, Strategy DNA, tiered knowledge ledger, provenance and risk remain canonical. Never execute arbitrary generated code or broker orders. Human promotion only.
- Every result contains UTC cutoff, dataset/source fingerprint, capability/provenance, quality, evidence, limitations and a reason if abstaining. Calibrated probability is optional and forbidden unless OOS validation supports it.
- Per-role acceptance is mandatory; current path matches are preliminary. The final gate requires reviewed tests, UI integration, physical Android verification and appropriate real data where applicable.
