# 02 — Historical Intelligence, Learning and Strategy Audit

Scope: directive §1 (Historical Data Intelligence), §2 (Strategy Learning and Adaptive Intelligence). Evidence rules: `00 §2`.

## 1. Verdict

The research *machinery* the directive asks for largely exists, and it is more rigorous than the directive assumes. FOT already has pre-registered hypotheses with frozen criteria, an append-only SHA-256-hashed experiment store, a shared point-in-time execution kernel, walk-forward with isolated test windows, Monte Carlo, a 12-gate promotion policy, immutable strategy versions with human-approval promotion and rollback, hash-verified Run Cards, and a research memory that keeps rejected, inconclusive and untested items separate from verified findings.

Three things stand between that machinery and the directive's goal ("FOT must learn from verified historical evidence"):

1. **There is no real historical data to learn from.** Every experiment runs on synthetic series. The only historical ingestor (Dukascopy) is an offline Python tool whose network path is BLOCKED by licence, and its outputs cannot be loaded into the Kotlin research engines. Existing decision **D13-04 (Historical data providers and coverage) is UNDECIDED**. Until a dataset path exists, every "finding" is a finding about the synthetic generator.
2. **The validation statistics stop short of overfitting-aware standards.** There is no probability of backtest overfitting (PBO/CSCV), no deflated Sharpe ratio, no multiple-testing accounting, no purging or embargo between walk-forward windows, no block bootstrap, no tail-risk metrics, and no cost/slippage stress sweep.
3. **Knowledge has no single tiered ledger.** Strategy promotion states, research-memory categories and evidence types are three separate vocabularies. None of them expresses the directive's seven-step ladder from historical observation to production-approved model to live-market observation, or enforces how a claim may move up it.

There is also internal duplication to resolve before extending anything (§5).

## 2. Inventory against directive §1 "Historical Intelligence Engine"

| Directive capability | Status | Evidence | Notes |
|---|---|---|---|
| Analyze extensive historical datasets | **BLOCKED** | `fot-v4/09 §1`: Dukascopy BLOCKED; Bitfinex NOT CONFIGURED; `MarketDataContracts.kt:32` defines `DataFeedMode.HISTORICAL` but no provider supplies it | Blocked by D13-04 for downloads. **V5 H01 (delivered):** user-provided CSV files now import into a versioned, content-addressed dataset catalog with manifest, licence, fingerprint v2 and quality report (`core/p23/marketdata/catalog/`, `delivery/H01_EVIDENCE.md`). Engines are not yet wired to the catalog (H02). |
| Multi-timeframe historical price action | **PARTIAL** | Shared kernel + indicators on synthetic series; `Timeframe` model | Works on any supplied candles; no real candles supplied. |
| Historical footprint and bid/ask volume | **PARTIAL / BLOCKED** | `FootprintEngine.kt` (717 lines); P2.3.1 reports OHLCV approximation on synthetic data | Engine exists; real trade-level data with aggressor side is absent. FX tick data (bid/ask quotes) cannot produce true footprint, which must be stated per dataset. **V5 H03:** `EventReplayer` (`core/p23/quant/replay/`) replays imported tick, trade and quote datasets event by event into footprint, big-trade, profile and liquidity-heat sinks. Each output carries a `CapabilityDecision`: GENUINE footprint only with provider aggressor side, INFERRED by the tick rule without it, APPROXIMATED from quotes, UNAVAILABLE otherwise. Replay equals batch processing per engine, and seek equals play (tests, `delivery/H03_EVIDENCE.md`). The engine is now PRESENT for historical data; no real tick dataset is committed (D13-04 governs network sources). |
| Delta and cumulative delta | **PARTIAL** | `OrderFlowAnalytics.kt`, `V4Market.kt` (CVD) | Same data limitation. |
| HVN / LVN / volume profile behaviour | **PRESENT (engine)** | `DualHvnEngine.kt` (975 lines), Profile A/B (`ProfileABIntelligence.kt`) | Historical *behaviour studies* (for example "how price reacts at HVN over N years") do not exist; only per-run computation. |
| Liquidity interactions | **PARTIAL** | `LiquidityMarketStructure.kt` (sweeps, structure) | Order book UNAVAILABLE. |
| Large-trade behaviour | **PARTIAL** | `BigTradeEngine.kt` (adaptive threshold, clustering); FX uses `FOREX_PROXY_MODE` | Proxy on FX by design. |
| Recurring market structures | **PARTIAL** | `StructureIntelligence.kt`, SMC in `:core:strategy` | Detection per run; no recurrence statistics across history. |
| Regime transitions | **PARTIAL / DUPLICATED** | Two vocabularies: 5-label causal ADX/EMA classifier (`Metrics.kt:264-293`) and 9-category `RegimeCategoryV4` (`V4Regime.kt:12-14`). Transition handling appears only in `MarketObserver.kt`. | No transition matrix or transition-conditioned performance. |
| Absorption / exhaustion / failed breakouts | **PARTIAL** | Absorption as hypothesis only ("never confirmed from trades alone", `fot-p2.3.1/11`); `FailureType.FALSE_BREAKOUT` (`FailureIntelligence.kt:17`) | Correctly cautious; no historical frequency or outcome studies. |
| Compare historical with current conditions | **MISSING** | No similarity or applicability service | Needed as the historical ↔ live interface (`07 §6`). |
| Statistically meaningful relationships | **PARTIAL** | Hypothesis engine tests pre-registered questions | No discovery screening with false-discovery control. |
| Patterns that fail under different regimes | **PARTIAL** | `MetricsSnapshot.regimePerformance` (`Metrics.kt:109`); `FailureType.INCORRECT_MARKET_REGIME` | Regime labels come from a single heuristic rule and are "not objective facts" (`Metrics.kt:44`). |

## 3. Backtesting as a learning environment: the 15-step loop

| # | Directive step | Existing component | Status | Gap |
|---|---|---|---|---|
| 1 | Generate a testable hypothesis | `HypothesisEngine` (11 templates), `V4Hypothesis` | PRESENT | Two hypothesis models (`core/model` `Hypothesis` and `core/autonomous` `Hypothesis`). |
| 2 | Select historical datasets | none | **MISSING** | No dataset catalog, manifest or selection; experiments read the current synthetic series. **V5 H01 + H02:** an immutable dataset catalog (H01) and one point-in-time access path, `DatasetSource` → `DatasetSourceResolver` (H02). Backtest Lab, walk-forward, Hypothesis engine, Institutional research and Replay take a resolved dataset; every artefact records `datasetId`, fingerprint version, fingerprint, licence and the synthetic flag. A dataset picker (chart series, seeded synthetic demo, catalog entries; quarantined entries shown but not selectable) serves Backtest Lab, walk-forward and dataset replay. A missing or quarantined dataset starts no run and never falls back to synthetic (`07 §2.3`, `delivery/H02_EVIDENCE.md`). |
| 3 | Define experiment and evaluation criteria | Frozen criteria, `frozenBeforeValidation = true` (`HypothesisEngine.kt:69`) | PRESENT | — |
| 4 | Execute the backtest | `SharedExecutionEngine`, `BacktestLab`; `InstitutionalBacktester` delegates to the shared kernel (`InstitutionalResearch.kt:407`) | PRESENT | Kernel convergence is real and parity-tested (`fot-p2.2.1`). |
| 5 | Analyze winning and losing trades | `FailureIntelligence` (14 failure types, `FailureIntelligence.kt:14-28`), `SuccessIntelligence` | PRESENT | Heuristic attribution; no counterfactual tests. |
| 6 | Identify conditions behind each outcome | Failure root cause + regime at entry | PARTIAL | Conditions limited to regime label and rule features. |
| 7 | Compare results across regimes | `regimePerformance` | PARTIAL | Single heuristic classifier; no minimum-sample guard per regime bucket recorded in the gate policy. |
| 8 | Detect overfitting and data leakage | Look-ahead guard, `PointInTime.kt`, WFO `overfitWarning`, return degradation (`WalkForwardOptimizer.kt:540-545`) | PARTIAL | **No PBO/CSCV, no deflated Sharpe, no multiple-testing count, no purge/embargo** between train/validation/test windows, which are contiguous (`FoldPlan`, `WalkForwardOptimizer.kt:46-56`). **V5 R02:** purge/embargo per fold, CSCV/PBO, deflated Sharpe with an append-only trial registry (`core/autonomous/.../stats/`, `delivery/R02_EVIDENCE.md`). Thresholds PROVISIONAL (V5-DEC-06). |
| 9 | Walk-forward optimization | `WalkForwardOptimizer` (rolling / anchored, frozen validation, isolated test) | PRESENT / **DUPLICATED** | Also `InstitutionalBacktester.runWalkForward` and legacy `core/strategy/walkforward/WalkForward.kt` (calls legacy `BacktestEngine.run`, lines 131/154). |
| 10 | Out-of-sample validation | Isolated test windows; `OUT_OF_SAMPLE_VALIDATED` state | PRESENT | — |
| 11 | Monte Carlo and sensitivity | `MonteCarloEngine` (`WalkForwardOptimizer.kt:551`); `ResearchEvolution.monteCarlo` (`ResearchEvolution.kt:187`); `SensitivityPoint` (`ResearchEvolution.kt:30`) | PARTIAL / **DUPLICATED** | Two MC engines with different units (R-multiples vs %) and result types. Both are IID trade bootstraps; the engine itself notes "path ordering and regime clustering are not modelled" (`WalkForwardOptimizer.kt:606`). Sensitivity covers `valueAreaPct` only. **V5 R02:** stationary block bootstrap (Politis–White block length) reported beside the IID bootstrap; cost and slippage stress; parameter-stability surface. |
| 12 | Record the experiment and evidence | `ExperimentStore` (append-only, SHA-256, `ExperimentStore.kt:80-92`); Run Cards (`RunCards.kt`) | PRESENT / overlapping | Two record systems; their relationship (one-to-one? one-to-many?) is not specified. |
| 13 | Compare with existing hypotheses | Research memory query (`RunCards.kt:115`) | PARTIAL | Retrieval only; no structured comparison or contradiction detection. |
| 14 | Produce a validated research finding | `ResearchMemoryCategory.VERIFIED_FINDING` requires a completed Run Card | PRESENT | Not tiered (§4). |
| 15 | Propose strategy or model improvements | V4 Evolution bounded optimizer + immutable draft candidates | PARTIAL | Optimizer allowlist approves only `valueAreaPct` (`fot-v4/09 §3`). |

V4's cycle runs one frozen hypothesis plus an audit Backtest Lab run, and its 12-gate readiness report correctly leaves WFO/OOS/MC/sensitivity **MISSING** unless that evidence is supplied (`fot-v4/09 §3`). No orchestrator yet runs the full loop end to end against a selected dataset.

**As built (V5 R04):** `ResearchProtocol` (`core/p23/.../v4/protocol/ResearchProtocol.kt`) now runs all 15 rows above end to end against one selected dataset, inside the V4 loop budgets (`ResearchLoopBudgets`: runtime and experiment caps). Each step commits a hashed record (`ProtocolStepRecord`) to a schema-1 run store before the next step starts. A halted run resumes by re-executing steps and proving each recomputed record hash equals the committed one; a mismatch aborts with `RESUME_MISMATCH`. Stop conditions are wired as listed in `07 §4`: criteria not frozen (1), capability mismatch (2), spec invalid or zero experiment budget (3), kernel error (4), leakage (8, abort), persistence failure (12, abort, no tier change). Step 14 records the claim at T4 and proposes T5 only when every gate passes and the claim is uncapped; synthetic data or an unknown licence caps it at T4. Step 15 creates a draft version only. The result is a `ResearchDossier` (JSON schema `fot-v5/schemas/research_dossier_v1.schema.json`, Markdown export `DossierExporter`). The committed example (`delivery/examples/R04_example_dossier.md`) shows the loop on a synthetic fixture: walk-forward INCONCLUSIVE, finding held at T4. Evidence: `delivery/R04_EVIDENCE.md`.

## 4. The learning distinction (directive "Important Learning Distinction")

| Directive tier | Closest existing representation | Gap |
|---|---|---|
| Historical observation | `MarketObserverReport` (per run, not persisted as knowledge) | Not a persisted, dataset-bound claim. **V5 R03:** ledger tier T1 (`KnowledgeTier`); engines that write T1 claims arrive with R04. |
| Statistical discovery | none | Missing tier. **V5 R03:** tier T2 defined; entry needs an R02 trial-registry entry. |
| Research hypothesis | `HypothesisEngine` queue; `UNTESTED_ASSUMPTION` memory category | Exists, separate store. **V5 R03:** T3; untested assumptions and rejected hypotheses migrate here. |
| Backtest result | `ExperimentRecord`, Run Card | Exists. **V5 R03:** T4; moving a claim into T4 cites `experiment:` and `runcard:` IDs, checked by `IntegrityGuardian.verifyResearchEvidence`. |
| Out-of-sample validated finding | `VERIFIED_FINDING` / `OUT_OF_SAMPLE_VALIDATED` strategy state | Split between two vocabularies. **V5 R03:** one ledger tier T5; needs `wfo:` and `r02:` evidence; synthetic or UNKNOWN-licence claims are capped at T4. |
| Production-approved model | `PromotionState.PROMOTED` via `promoteApprovedVersion(... explicitConfirmation ...)` (`StrategyVersionStore.kt:307`) | Exists for strategies only, not for analytical models or findings. **V5 R03:** T6 is written only by `KnowledgeLedger.mirrorPromotion` from a human-approved PROMOTED record. |
| Live-market observation | none (live data NOT CONFIGURED) | Missing; must exist as a dormant tier with a rule that live observations never upgrade a claim on their own. **V5 R03:** T7 observations attach to T5/T6 claims without changing the tier; dormant while live data is NOT CONFIGURED. |

Directive properties: *evidence-based* PRESENT (evidence refs, Run Cards); *reproducible* PRESENT (config hash, data fingerprint, seeds); *versioned* PRESENT for strategies and templates, PARTIAL for findings (V5 R03: findings now carry a hash-chained tier history in research memory schema 2); *leakage/overfitting-protected* PARTIAL (§3 step 8).

**A pattern discovered in historical data never automatically becomes a trading rule.** This holds today: autonomous pipelines stop at `PAPER_FORWARD_TESTED` and never promote (`QuantScreens.kt:252`). V5 must preserve it.

## 5. Duplication to resolve before extension

| Concept | Implementations | Recommendation (package) |
|---|---|---|
| Monte Carlo | `core/autonomous` `MonteCarloEngine` + `MonteCarloResult`; `core/p23/v3` `ResearchEvolution.monteCarlo` + its own `MonteCarloResult` | One engine with a result that carries both R and % views (R01) |
| Walk-forward | `WalkForwardOptimizer`; `InstitutionalBacktester.runWalkForward` (`InstitutionalResearch.kt:479`); the chart terminal's `SharedBacktestAdapter.runWalkForward` (`feature/workspace/terminal/SharedBacktestAdapter.kt:135`, which runs the shared kernel over legacy `SampleSplitter.rolling` windows and maps results into legacy report types); legacy `core/strategy/walkforward` | `WalkForwardOptimizer` canonical; others delegate or are deprecated (R01) |
| Regime | 5-label ADX/EMA rule (`Metrics.kt`); `RegimeCategoryV4` | One classifier interface, versioned; both vocabularies mapped (R05) |
| Hypothesis | `core/model` `Hypothesis` (`Trading.kt:124`); `core/autonomous` `Hypothesis` (`HypothesisEngine.kt:50`); `core/p23/v4` `V4Hypothesis`; `HypothesisStatus` in `core/autonomous` (`HypothesisEngine.kt:43`) and `core/p23/quant` (`OrderFlowAnalytics.kt:68`) | One canonical model; V4 and order-flow hypotheses adapt to it (R01) |
| Market-data provider / normalizer / quality report | `core/marketdata` and `core/p23/marketdata` each define `MarketDataProvider`, `MarketDataNormalizer`; `DataQualityReport` in `core/marketdata` and `core/autonomous` | `core/p23` canonical contract is the target; P2 types adapt to it (H01) |
| Cost model | `ExecutionCosts` (`core/autonomous/execution/ExecutionModels.kt:19`, used by the shared kernel and paper engine); `CostModel` (`core/p23/risk/RiskContext.kt:73`); `CostModelV4` (`core/p23/v4/V4Experiment.kt:11`); legacy `CostModel` (`core/strategy/backtest/BacktestEngine.kt:19`) | `ExecutionCosts` canonical (it is what the shared kernel uses); the other three adapt to it (R01) |
| Dataset type and fingerprint | `CanonicalDataset` (`core/p23/marketdata/MarketDataContracts.kt:174`); `ResearchDataset` (`core/p23/research/ResearchContracts.kt:26`); two fingerprint functions that hash the same candles differently: `BacktestLabEngine.fingerprintCandles` (`BacktestLab.kt:289`, no timeframe, `;` separator) and `VectorBtAdapter.datasetFingerprint` (`ResearchContracts.kt:219`, `tf=` prefix, newline separator) | One dataset manifest that references `CanonicalDataset`; one fingerprint function, with the other kept as a labelled legacy fingerprint so existing experiment records still verify (H01) |
| Experiment record | `ExperimentStore`; Run Cards | Define the relationship; Run Card references experiment IDs (R03) |
| Persistence | Room (`plans`, `watchlist`, `local_audit`, `cache_meta`, used only by `:app`), DataStore prefs, JSON file stores under `files/fot/`, a `.properties` file | No engine uses Room. Consolidation is a later decision (D13-18); V5 only requires one schema-versioned repository per domain (N05, R03). |

**V5 R01 status (delivered, see `delivery/R01_EVIDENCE.md`):** Monte Carlo — one engine, v3 delegates (DONE). Walk-forward — fold boundaries single-sourced in `TrainTestFoldPlanner`, legacy `core/strategy/walkforward` deprecated; per-fold selection still differs per engine pending owner sign-off (PARTIAL). Hypothesis — canonical model, V4 mapping, order-flow enum renamed `FlowHypothesisStatus` (DONE). Cost model — `ExecutionCosts` canonical with `toExecutionCosts()` on every other type (DONE).

**V5 R05 status (delivered, see `delivery/R05_EVIDENCE.md`):** Regime — one `RegimeModel` interface (`core/autonomous/regime/RegimeModel.kt`: `id`, `version`, `vocabulary`, causal `classify(candles, index)`, `classifyAll`, `tag = id@version`). Both classifiers implement it with unchanged outputs (parity tests): `AdxEmaRegimeModel` (`fot-adx-ema@1`, the default) and `RegimeIntelligenceV4Model` (`fot-v4-regime-intelligence@1`, in `core/p23` because the dependency runs p23 → autonomous). The canonical vocabulary `RegimeLabel` is `RegimeCategoryV4`'s nine values. Native → canonical mapping:

| Native label | `fot-adx-ema@1` (ADX/EMA, `RegimeClassifier`) | `fot-v4-regime-intelligence@1` (`RegimeCategoryV4`) |
|---|---|---|
| `TRENDING_UP` | `TRENDING_UP` | `TRENDING_UP` |
| `TRENDING_DOWN` | `TRENDING_DOWN` | `TRENDING_DOWN` |
| `RANGE` | `RANGE` | `RANGE` |
| `TRANSITION` (ADX 18–20, or ADX ≥ 20 without EMA/close alignment: the hysteresis band, unchanged) | `TRANSITION` | `TRANSITION` |
| `HIGH_VOLATILITY` / `LOW_VOLATILITY` (ATR vs 100-bar median ≥ 1.5 / ≤ 0.6) | — (never emitted) | same name |
| `BREAKOUT` / `BREAKDOWN` (close beyond the prior 19-bar extreme on a bar ≥ 1.35× average range) | — (never emitted) | same name |
| `UNKNOWN` (warm-up, indicator failure, unrecognised stored id) | `UNKNOWN` | `UNKNOWN` |

V4's non-trend labels appear only where the ADX/EMA trend is `UNKNOWN` (first ~49 bars of a series), because `assessCandles` checks the trend first; this precedence is unchanged. Backtest Lab reports now carry `regimeModel`, a `RegimeTransitionMatrix` (historical counts, not a forecast) and a `TransitionConditionedEvaluation` (trades entered ≤ 5 bars after a change vs. stable, PROVISIONAL window) with the R02 minimum-sample rule (`StatPolicy.minTrades`). Open: `SuccessIntelligence` keeps its own ≥ 2-trade regime threshold, and `TemplateOs.regimeCompatibility` and the walk-forward scenario field still use native strings (`R05_EVIDENCE.md §8`).

### 5.1 Data-integrity finding found while re-checking contracts

`CanonicalMarketEvent.candleOrNull()` (`core/p23/marketdata/MarketDataContracts.kt:142-149`) builds a `Candle` with `volume ?: 0.0`. A quote-only or volume-less source therefore produces candles whose volume reads as a real zero. That conflicts with the rule that missing data stays missing. Volume-dependent engines (profile, footprint, big trade) cannot tell "no volume" from "no data". H01 fixes it: the candle carries volume availability and the order-flow engines check it (`07 §2.1` capability honesty).

**V5 H01 status (delivered, see `delivery/H01_EVIDENCE.md`):** `candleProjectionOrNull()` returns the candle plus `volumeAvailable`; `candleOrNull()` keeps the non-null `Candle` (volume set to the named placeholder `VOLUME_ABSENT_PLACEHOLDER`) so the model does not break. `RoutedCandles.volumeAvailable`, `MarketSeries.volumeAvailable` and `VolumeSemantics.ABSENT` carry the fact forward; footprint, big-trade and profile engines skip ABSENT bars and report UNAVAILABLE or a warning instead of computing on zeros. One fingerprint (`DatasetFingerprint.v2`) with both legacy algorithms kept for verification (DONE).

## 6. Strategy learning and adaptive intelligence (directive §2)

| Directive capability | Status | Evidence / gap |
|---|---|---|
| Compare multiple strategy versions | PRESENT | Backtest Lab strategy comparison on the same series and costs (`QuantScreens.kt:396`) |
| Learn from losing and winning trades | PRESENT | Failure and success intelligence; learning store |
| Identify conditions where a strategy becomes unreliable | PARTIAL | Regime and failure buckets only |
| Detect performance degradation | PRESENT (needs a baseline) | WFO return degradation between validation and test. **V5 R07:** `DegradationMonitor`: lower CUSUM on paper-forward R-multiples against the version's OOS baseline (policy `fot-degradation-policy-0.1-PROVISIONAL`, 0.2 since step O2). It emits DEGRADATION_SUSPECTED with evidence, never acts, and is INACTIVE with a reason when there is no baseline. No R04 run writes the baseline yet. |
| Measure changes in market regimes | PARTIAL | Regime labels; no change-point detection **V5 R07:** REGIME_UNFAMILIAR when the current regime has fewer OOS trades than the policy minimum. |
| Evaluate parameter stability | PARTIAL | WFO training-only sensitivity (`WalkForwardOptimizer.kt:219`); no stability surface **V5 R02:** neighbourhood surface at ±1/±2 grid steps with a FRAGILE verdict (`ParameterStabilitySurface`); WFO wiring of the grid is R04. **V5 R07:** the surface is stored with each version; FRAGILE fails gate SENSITIVITY and raises a review flag. |
| Recommend strategy modifications | PRESENT | V4 bounded optimizer (one parameter). **V5 R07:** the allowlist is a versioned policy file (`policy/optimizer_allowlist.json`, `valueAreaPct` only, owner-approved additions per V5-DEC-07); other keys fail with PARAMETER_NOT_ALLOWED. A review flag creates a DRAFT candidate that must pass the protocol, 12 gates and human approval. **Step O3:** the researcher tests rules of its own at night, within fixed limits, and its candidates need the approval of the owner as well. |
| Test modifications before approval | PRESENT | 12 promotion gates (`V4Evolution.kt:35-48`) |
| Maintain version history | PRESENT | Immutable `StrategyVersionStore` |
| Roll back to a validated version | PRESENT | **V5 R07:** Strategy Lab "Roll back to this version": required reason, consequence text and a two-step confirm. `rollbackTo` requires a `HumanConfirmation`; the record keeps reason, confirmation and ledger warnings. |
| No silent modification of production strategy | PRESENT | **V5 R07:** `promoteApprovedVersion` and `rollbackTo` require a single-use `HumanConfirmation` bound to the target. Only the confirmation panel can issue one (opt-in marker at ERROR level; source-scan test); promotion needs the typed phrase `PROMOTE`. The `PROMOTE_CONFIRMATION` string overload is deprecated and test-only. |

### 6.1 Evaluation metrics (directive list)

| Metric | Status | Evidence |
|---|---|---|
| Expectancy, Profit Factor, Sharpe, Sortino, Max Drawdown, Recovery Factor, Win Rate, Avg Win / Avg Loss, Exposure | PRESENT | `MetricsSnapshot` (`Metrics.kt:79-111`); Calmar, MAE/MFE, turnover and cost attribution also present |
| Trade frequency | PARTIAL | `tradeCount`, durations; no per-period frequency |
| **Tail risk** | **MISSING** | No CVaR / expected shortfall, skew, kurtosis or worst-N statistics (grep for `cvar|expectedShortfall|tailRisk|valueAtRisk` finds none) **V5 R02:** DELIVERED: `MetricsSnapshot.tail` (CVaR 95/99 per trade and per period, skew, excess kurtosis, worst-5, Ulcer index, trades per period), null when not computable. |
| **Slippage sensitivity**, **fee sensitivity** | **MISSING** | Costs are explicit assumptions with attribution, but no stress sweep across cost multiples **V5 R02:** DELIVERED as a function: `CostStress` sweeps costs × {0.5…3} and +{0,1,2,4} ticks and reports the break-even multiple; callers supply the re-run. |
| Performance by market regime | PARTIAL | Single heuristic classifier |
| Out-of-sample stability | PARTIAL | Per-run OOS; no cross-fold dispersion statistic **V5 R02:** positive-OOS share, walk-forward efficiency and fold dispersion (`WfoConsistency`) on every WFO ratio report. |
| Walk-forward consistency | PARTIAL | Mean validation and test scores, degradation; no fold-positivity ratio or walk-forward efficiency |

Annualisation note already recorded in code: Sharpe/Sortino/Calmar use simple bar annualisation without a risk-free rate (`Metrics.kt:117`). V5 keeps that note and adds the deflated Sharpe as a separate figure rather than replacing the raw one.

## 7. Live-intelligence side

Live market data, live order book and external AI are NOT CONFIGURED by design (`fot-v4/09 §1`). The live-intelligence components (Market Observer, Master Trader, V4 coordinator, Risk Engine) run on the synthetic "current" series. The directive's requirement that *historical research creates and validates knowledge, and live intelligence evaluates whether that knowledge applies now* has no interface today. `07 §6` specifies one that works against replayed historical data now and against a live feed later, without code changes on the knowledge side.

**As built (V5 R06).** `core/p23/agent/knowledge/Applicability.kt` provides that interface:
- `KnowledgeApplicabilityService` returns T4–T6 claims ranked by "context similarity". This is a documented weighted match over instrument, timeframe, regime, volatility percentile and session. It is not a probability.
- Each result carries an out-of-distribution flag and its reasons. A claim with no recorded evidence range is flagged out of distribution, because the range cannot be checked.
- `recordObservation` appends T7 evidence to a T5/T6 claim and never changes its tier. Contradictions that reach the policy threshold and outnumber supports raise `REVALIDATION_SUGGESTED`, a derived flag for R07.
- The Master Trader cites applicable knowledge after its Risk Engine verdict and action are fixed, so a test can show both are identical with or without knowledge.
- Replay works today on `feedMode = HISTORICAL` or `SYNTHETIC`. `STREAMING` needs no code change on the knowledge side.
- Evidence: `fot-v5/delivery/R06_EVIDENCE.md`.
