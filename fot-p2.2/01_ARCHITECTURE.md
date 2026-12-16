# FOT P2.2 — Architecture

Date: 2026-12-16
Branch: `feat/p2-2-autonomous-quant-intelligence`
Base: `main` at `967637ae2529bc972bece3e5ed36bddd96bfd3a5`

## 1. Module layout

| Module | Type | Role |
|---|---|---|
| `:core:autonomous` | pure Kotlin JVM | Shared execution kernel, point-in-time access, replay session, Backtest Lab, metrics, walk-forward optimizer, market observer, hypothesis engine, immutable experiment store, failure/success intelligence, learning store, strategy version store, continuous learning pipeline, 23 bounded AI roles, adversarial critic, deterministic risk engine, simulated paper trading engine, Template OS and template intelligence, orchestrator, JSON file store. |
| `:feature:autonomous` | Android Compose library | `AutonomousController` (wires core stores to the shared `TerminalController` and persists under `files/fot/p2.2/`) and the Quant OS shell: 9 destinations, 4 modes, AI Intelligence, Backtest Lab, Strategy Lab, Template Studio, Learning Center, Paper Trading, History & Reports, Settings. |
| `:feature:workspace` | Android Compose library | Existing P2.1 chart terminal. Added optional `onOpenQuantOs` parameter and `terminal_open_quant_os` button. No existing behaviour removed. |
| `:app` | Android application | Added `quant-os` route, `AutonomousController` instance, `:feature:autonomous` dependency, version `0.2.2-phase2.2-autonomous-quant` (versionCode 4). All 25 canonical screens and P2/P2.1 routes preserved. |

`settings.gradle.kts` includes `:core:autonomous` and `:feature:autonomous`.

## 2. Shared market-processing and strategy-execution architecture

One causal pipeline is used by Live Chart, Replay, Backtest Lab, Strategy Evaluation and Paper Trading:

```
MarketSeries (shared candles + feed metadata + warnings)
  → PointInTimeSeries (prefix-only access; no future bars)
  → SharedStrategyEvaluator (typed StrategyDefinition DSL, indicators via IndicatorRegistry)
  → SharedExecutionEngine (signals at bar close, next-open fills + latency, costs, stops/targets)
  → MetricsCalculator / RegimeClassifier / annotations
  → BacktestLabEngine / WalkForwardOptimizer / ReplayStrategySession / PaperTradingEngine
```

- `SharedStrategyEvaluator` evaluates the existing typed strategy DSL on visible candles only. Indicator values come from the existing `IndicatorRegistry`; there is no second indicator implementation.
- `SharedExecutionEngine` models: signal at bar close, eligible fill at next open plus latency bars, spread in ticks, slippage percent, commission per trade, swap/funding per bar, deterministic partial fills when volume-limited, stop-first `ambiguousIntrabar` handling, planned partial exit at R, breakeven move, ATR trailing stop, time exit, and optional `forceCloseAtEnd=false` with an `openPosition` snapshot. Intrabar ambiguity is exposed on every trade and in `SharedExecutionResult.INTRABAR_NOTE`; tick-level accuracy is never claimed for OHLC data.
- `ReplayStrategySession` provides candle-by-candle replay with step forward/back, pause/resume, speed control (`QUARTER`…`MAX`), seek, synchronized annotations, event timeline and trade explanations. It uses the same evaluator and execution kernel as the backtest.
- `MarketSeries` is built from the existing `MarketDataService` synthetic snapshot through `AutonomousOrchestrator.buildMarketSeries`. When the chart is in replay, `AutonomousController.activeSeries()` uses the visible prefix only, so research and observation never see future bars.
- `PointInTimeSeries` is the only access path used by the evaluator and observer; look-ahead guards are asserted in tests.

## 3. Backtest Lab and walk-forward

- `BacktestLabEngine.run` returns metrics, trades, equity curve, bar annotations, scenario analysis (bullish/bearish/neutral), reproducibility record (run id, config hash, data fingerprint, engine version, look-ahead guard, point-in-time flag, intrabar note), warnings and note.
- `BacktestLabEngine.compare` compares multiple strategies on the same series and costs.
- `BacktestLabExporter` exports JSON and Markdown reports.
- `WalkForwardOptimizer` implements rolling and anchored windows, multiple train/validation ratios, training-only parameter selection with `RiskAdjustedObjective` (minimum trades and drawdown constraints), a frozen validation gate, and a single independent test evaluation only after validation passes. It aggregates out-of-sample metrics, selection/parameter stability, train/validation/test degradation, training-only sensitivity, regime/scenario breakdowns and deterministic Monte Carlo bootstrap. Verdicts: `RESEARCH_SUPPORTED`, `REJECTED`, `INCONCLUSIVE`.
- Default rolling step is non-overlapping (`inSampleBars + testBars`); anchored folds expand training history only with past bars.

## 4. Observer, hypotheses and immutable evidence

- `MarketObserver` is deterministic and point-in-time. It reports structure (HH/HL/LH/LL), BOS/CHoCH/MSS, regimes, liquidity pools/sweeps, equal highs/lows, FVG/inverse FVG, order blocks/breakers/mitigation, displacement, inducement, premium/discount, multi-timeframe alignment, volatility, volume semantics, spread/data quality, session and cross-asset context when supplied. Each observation carries symbol, timeframe, timestamp, data source, rule id/description, evidence, confidence, confirmation state/detail, invalidation condition, missing-data warnings, objectivity (`OBJECTIVE_CALCULATION` vs `SUBJECTIVE_INTERPRETATION`) and interpretive note.
- `MarketObserver.sanitizeFeedStatus` prevents a synthetic/unconfigured feed from being reported as `LIVE`; a `LIVE` request is downgraded to `SYNTHETIC` with a warning.
- `HypothesisEngine` generates 11 pre-registered research questions (`HypothesisTemplates`). Each hypothesis stores id, question, explanation, expected measurable effect, datasets, strategy/template configurations, baseline, methodology, acceptance criteria, rejection criteria, limitations and reproducible experiment reference. Criteria are frozen before validation (`frozenBeforeValidation=true`).
- `ImmutableExperimentStore` is append-only, SHA-256 hashes canonical JSON content, rejects a duplicate id with different content, and persists atomically. `ExperimentRecord` stores datasets, configurations, baseline/candidate/OOS detail, acceptance/rejection checks, verdict, metrics, alternative explanations, limitations and look-ahead guard.
- `FailureIntelligence` classifies 16 failure types, links findings to observed events, evidence, counter-evidence, possible causes, confidence, alternative explanations, reproducible test, proposed correction and verification status. It can return `ROOT_CAUSE_UNKNOWN` when evidence is insufficient. `SuccessIntelligence` applies the same evidence discipline to winning trades.

## 5. Continuous learning and strategy evolution

`ContinuousLearningPipeline` runs: simulated trades → failure/success analysis → root cause → derived hypothesis → bounded experiments (max 1..5) → backtest → walk-forward → out-of-sample → paper forward → critic review → accept/reject. It ends at `AWAITING_HUMAN_APPROVAL` with the candidate in `PAPER_FORWARD_TESTED`; it never calls promotion.

`StrategyVersionStore` keeps immutable versioned definitions with reason, change summary, previous/new parameters, parent, rollback reference, experiment ids, evidence, validation results, approval, state history and rejection/quarantine reason. States:

`DRAFT → CANDIDATE → BACKTESTED → WALK_FORWARD_VALIDATED → OUT_OF_SAMPLE_VALIDATED → PAPER_FORWARD_TESTED → HUMAN_APPROVAL → PROMOTED` plus `REJECTED` / `QUARANTINED`.

Human approval requires an explicit `OwnerApproval` and passed evidence for backtest, walk-forward, out-of-sample, paper-forward, risk review and critic review. Promotion requires the exact phrase `PROMOTE_APPROVED_VERSION` and a recorded human approval. A rejected/quarantined candidate never changes the active strategy pointer; rollback history is preserved.

## 6. AI intelligence architecture

- 23 bounded roles in `AiRole`: Chief Intelligence Orchestrator, Market Perception, Market Structure, ICT/SMC, Indicator Intelligence, Quantitative Research, Market Regime, Pattern Recognition, Order Flow, Macro Intelligence, Cross-Asset, Strategy Research, Backtesting Intelligence, Walk-Forward Intelligence, Failure Analysis, Success Pattern, Hypothesis Discovery, Learning Intelligence, Template Intelligence, Risk Intelligence, Scenario Analysis, Adversarial Critic, Final Decision Engine.
- Each role has a bounded responsibility, typed input (`AiTaskInput`) and output (`AiRoleOutput`), evidence requirements, error handling (`ERROR` with `MISSING_REQUIRED_EVIDENCE`), confidence/uncertainty, warnings and logs.
- The engine is deterministic and rule-based. `externalProviderStatus = "NOT CONFIGURED"`; no external model is called and no credentials exist in the app or repository. Order Flow AI and Macro Intelligence AI return `NOT_CONFIGURED` unless `dataCapability=CONFIGURED`; the Final Decision Engine defers promotion to human approval.
- `AdversarialCriticEngine` independently challenges proposals with 8 checks (sample size, OOS survival, overfit degradation, look-ahead, cost realism, alternative explanations, evidence refs, risk review) and defaults to rejection when evidence is missing.
- `RiskEngine` is deterministic with precedence `BLOCKED > UNKNOWN > WARNING > PASS`. `UNKNOWN` is never treated as `PASS`.

## 7. Simulated paper trading

`PaperTradingEngine` shares the causal evaluator, regime classifier, cost model and risk engine. It supports simulated orders, deterministic partial fills, partial exits, stop-loss/take-profit, breakeven, ATR trailing, position sizing, exposure limits, daily loss limits, max drawdown limits, trade journal, simulated equity curve and full audit history. Every decision stores symbol, direction, entry, stop loss, take profit, position size, R/R, market regime, supporting evidence, counter-evidence, invalidation, risk status, risk reasons/warnings, strategy version, template version, timestamp and policy version. The user can pause/resume at any time; pause stops all bar processing. `PaperTradingStore` persists the session with schema checks and safe fallback on corrupt/newer files. No brokerage interface exists.

## 8. Template OS

`TemplateOsService` wraps the existing `ChartTemplateRepository` and adds a separate JSON store for AI drafts and version history. It supports library, create/edit/duplicate/delete (confirmed), export/import, validation, restore built-in defaults, version history, undo, rollback, default selection and isolated AI drafts. AI drafts use `ai.draft.*` ids and never enter the repository until `applyAiDraft(draftId, confirmed=true)`, which creates a NEW user template and never overwrites a personal template. Built-in templates are read-only for edits/undo. `TemplateIntelligenceEngine` evaluates templates with backtest, walk-forward/OOS, regime compatibility, indicator usefulness, readability and resource proxies; compares and recommends templates; generates draft templates. `AdaptiveLayoutEngine` produces layout plans from template and available size.

## 9. UI shell

- Route `quant-os` is opened from the chart terminal button `terminal_open_quant_os`; `quant_back` returns to the shared chart.
- 9 destinations: Live Chart, AI Intelligence, Backtest Lab, Strategy Lab, Template Studio, Learning Center, Paper Trading, History & Reports, Settings.
- 4 modes: Focus, Workspace, Research, AI Command Center. Mode selection sets the shared `TerminalController` chart mode and a default destination; all destinations read the same `TerminalController` chart state (symbol, timeframe, template, replay) and show a shared chart strip with "Open Live Chart".
- Live Chart destination embeds the existing `ChartTerminalScreen`; the chart is never reduced to a small dashboard widget.
- Research actions are bounded (240-bar synthetic series, bounded experiment counts) and run synchronously from the button handler in this build. Background execution is a known limitation.

## 10. Persistence and safety

Files under `files/fot/p2.2/`: `experiments.json`, `learning.json`, `strategy_versions.json`, `template_os.json`, `paper_session.json`. Existing P2.1 files (`chart_templates.json`, `terminal_session.json`, `drawings.json`) are untouched. All stores use schema checks and safe fallback with warnings. No secrets, no credentials, no arbitrary user code execution, no real-money execution.
