# FOT P2.2 — AI Learning and Failure Analysis

## 1. Autonomous market observer

`MarketObserver` runs on the visible candle prefix only (`PointInTimeSeries`). It reports:

- Structure: HH, HL, LH, LL; BOS, CHoCH, MSS.
- Regimes: trend, range, transition; volatility expansion/contraction.
- Liquidity: pools, sweeps, equal highs/lows.
- ICT/SMC: FVG, inverse FVG, order blocks, breakers, mitigation blocks, displacement, inducement, premium/discount.
- Multi-timeframe alignment/divergence when higher-timeframe series are supplied.
- Volume semantics, spread/data quality, session/time window, cross-asset context when valid data is supplied.
- Missing-data warnings and capability notes.

Every `MarketObservation` stores symbol, timeframe, timestamp, bar index, data source, feed status, category, rule id/description, polarity, objectivity, evidence, confidence, confirmation state/detail, invalidation condition, missing-data warnings and interpretive note. `OBJECTIVE_CALCULATION` and `SUBJECTIVE_INTERPRETATION` are separate counts. ICT/SMC output carries an explicit disclaimer that it is a rule-based interpretation, not a market fact.

Feed honesty: `sanitizeFeedStatus` downgrades a `LIVE` request on a synthetic/unconfigured feed to `SYNTHETIC` and adds a warning. Synthetic data is never labelled `LIVE`. Order-flow, tick, order-book, macro and cross-asset feeds are `NOT CONFIGURED`; no volume or order-book data is fabricated for OTC Forex.

## 2. Hypothesis discovery engine

`HypothesisEngine` generates 11 pre-registered research questions from `HypothesisTemplates`. They cover: liquidity sweep + displacement, FVG confirmation, EMA alignment in trending regimes, timeframe comparison (5m/15m/1H/4H), volatility filter and drawdown, stop-loss model comparison, ICT vs Quant template by regime, market structure + momentum combination, filters that create missed opportunities, market conditions behind largest losses, and walk-forward strategy comparison.

Each `Hypothesis` stores: id, template id, research question, proposed explanation, expected measurable effect, required datasets, strategy configurations, template configurations, baseline comparison, testing methodology, acceptance criteria, rejection criteria, limitations, reproducible experiment reference, planned experiment id, data feasibility, missing data requirements, creation time, `frozenBeforeValidation=true`, synthetic-only flag. Criteria are fixed before results are viewed; the hypothesis is never edited after validation.

`HypothesisEngine.runExperiment` runs the real baseline/candidate backtests and walk-forward through `ResearchStrategyFactory` proxies, evaluates acceptance and rejection criteria, and appends an `ExperimentRecord` to `ImmutableExperimentStore`.

## 3. Immutable experiment records

`ImmutableExperimentStore` is append-only and persists atomically. Each record carries a SHA-256 hash of canonical JSON content. Appending the same id with identical content returns `AlreadyExists`; appending the same id with different content returns `Rejected`. Records store datasets (symbol, timeframe, feed id/label, synthetic flag, candle count, fingerprint), strategy/template configurations, baseline comparison, methodology, acceptance/rejection criteria and checks, verdict, summary, metrics, baseline/candidate/OOS detail, alternative explanations, limitations, look-ahead guard and synthetic-only flag.

## 4. Failure Intelligence

`FailureIntelligence` analyzes every simulated trade and completed experiment. Failure types (16): Bad Entry, Late Entry, False Breakout, Liquidity Trap, Incorrect Market Regime, Poor Stop Placement, Premature Exit, Delayed Exit, Overtrading, Excessive Costs, Indicator Lag, Incorrect Multi-Timeframe Alignment, Data Quality Failure, Execution Model Failure, Strategy Overfitting, Insufficient Statistical Evidence.

Each `FailureFinding` stores observed event, supporting evidence, counter-evidence, possible causes, confidence, alternative explanations, reproducible test, proposed correction and verification status. The engine can conclude `ROOT_CAUSE_UNKNOWN` when evidence is insufficient; correlation is not presented as causation.

## 5. Success Intelligence

`SuccessIntelligence` analyzes winning trades with the same evidence discipline: repeated favorable conditions, entry patterns, confirmations, filters, exit logic, volatility regimes, timeframe dependencies, strategy/template compatibility and expectancy conditions. It records whether results were repeatable, statistically meaningful and robust across unseen data, and does not treat a winning trade as proof of a good strategy.

## 6. Learning store and Learning Center

`LearningStore` persists 12 sections: Active Research, Hypothesis Queue, Completed Experiments, Successful Patterns, Failed Patterns, Root Cause Reports, Strategy Evolution, Walk-Forward Results, Out-of-Sample Results, Paper Trading Results, Rejected Candidates, Approved Strategy Versions. Each `LearningRecord` stores what was learned, evidence trade/experiment/hypothesis ids, market regime, cause, supporting evidence, alternative explanations, strategy change, validation state, remaining uncertainty, strategy version id, paper trade ids and creation time. Counts are computed from stored records; no fabricated counts or success statistics are shown.

## 7. Continuous learning and strategy evolution

`ContinuousLearningPipeline` runs a bounded cycle from real simulated trades:

`TRADE RESULT → FAILURE/SUCCESS ANALYSIS → ROOT CAUSE → NEW HYPOTHESIS → EXPERIMENT GENERATION → BACKTEST → WALK-FORWARD → OUT-OF-SAMPLE → PAPER FORWARD TEST → INDEPENDENT CRITIC REVIEW → ACCEPT/REJECT`

Outcomes include `AWAITING_HUMAN_APPROVAL`, `CANDIDATE_QUARANTINED`, `CANDIDATE_REJECTED`, `HYPOTHESIS_INCONCLUSIVE`, `HYPOTHESIS_REJECTED`, `DIAGNOSTIC_ONLY_NO_CANDIDATE`, `NO_EXPERIMENT`, `VERSION_CREATE_FAILED`, `ALREADY_RECORDED`. The pipeline stops at `PAPER_FORWARD_TESTED` and never calls human approval or promotion (`autoPromoted=false`).

`StrategyVersionStore` keeps immutable versioned definitions with original strategy, previous/new parameters, reason, change summary, evidence, experiment ids, validation results, approval, state history and rollback reference. Promotion states: `DRAFT → CANDIDATE → BACKTESTED → WALK_FORWARD_VALIDATED → OUT_OF_SAMPLE_VALIDATED → PAPER_FORWARD_TESTED → HUMAN_APPROVAL → PROMOTED`, plus `REJECTED` and `QUARANTINED`. Human approval requires `OwnerApproval` and passed evidence for backtest, walk-forward, out-of-sample, paper-forward, risk review and critic review. Promotion requires the exact phrase `PROMOTE_APPROVED_VERSION`. A failed candidate never overwrites an accepted strategy; rollback history is preserved.

## 8. 23 bounded AI roles

Roles: Chief Intelligence Orchestrator, Market Perception AI, Market Structure AI, ICT/SMC AI, Indicator Intelligence AI, Quantitative Research AI, Market Regime AI, Pattern Recognition AI, Order Flow AI, Macro Intelligence AI, Cross-Asset AI, Strategy Research AI, Backtesting Intelligence AI, Walk-Forward Intelligence AI, Failure Analysis AI, Success Pattern AI, Hypothesis Discovery AI, Learning Intelligence AI, Template Intelligence AI, Risk Intelligence AI, Scenario Analysis AI, Adversarial Critic AI, Final Decision Engine.

Each role has a bounded responsibility, typed input/output, evidence requirements, error handling (`ERROR` with `MISSING_REQUIRED_EVIDENCE`), confidence, uncertainty, warnings and logs. The engine is deterministic and rule-based. External AI provider status is `NOT CONFIGURED`; no external model is called and no credentials exist. Order Flow AI and Macro Intelligence AI return `NOT_CONFIGURED` unless `dataCapability=CONFIGURED`. The Final Decision Engine defers promotion to human approval.

`AdversarialCriticEngine` independently challenges proposals with 8 checks: C1 sample size, C2 OOS survival, C3 overfit degradation, C4 look-ahead, C5 cost realism, C6 alternative explanations, C7 evidence refs, C8 risk review. It approves only when all checks pass and defaults to rejection when evidence is missing.

`RiskEngine` is deterministic with precedence `BLOCKED > UNKNOWN > WARNING > PASS`. `UNKNOWN` is never treated as `PASS`.

## 9. Verification

- `MarketObserverTest`: observation schema, objective/subjective split, synthetic feed never LIVE, data quality/staleness, MTF/cross-asset, empty data.
- `AiLearningTest`: hypothesis schema, experiment append-only/hash/tamper rejection, failure classification and root-cause uncertainty, success analysis, learning persistence, version immutability, critic rejection, no automatic unapproved promotion, 23 roles and risk states.
- `P22ControllerTest`: observation/hypotheses/AI roles/learning persist across restart; learning cycle never auto-promotes; two-step human approval promotes only after explicit confirmation.
- `P22UiTest`: AI Intelligence shows `NOT CONFIGURED` and 23 roles; Learning Center shows real persisted counts; Strategy Lab shows rejected candidate does not promote.
- Observed: `:core:autonomous:test` 52 tests, 0 failures; full suite 402 tests, 0 failures.
