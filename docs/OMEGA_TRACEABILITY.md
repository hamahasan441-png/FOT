# OMEGA traceability

One row for each requirement of the OMEGA contract (2026-12-25). `python3 tools/omega/check_traceability.py` checks that every named file and test exists.

**States**

- **VERIFIED**: built, wired to the app, and its tests passed in a recorded run (`OMEGA_WORKLOG.md`). All of it on a computer: nothing here was seen on a phone (4.12, 12.3).
- **IMPLEMENTED**: built and wired, but a part of the check is still open. The last column says which. Six rows about documents and builds (1.1, 1.2, 1.4, 2.6, 12.1, 12.4) stay here for good: no test can stand beside them, so they name their evidence.
- **PARTIAL**: a part of the requirement exists. The last column names what is missing.
- **BLOCKED**: needs something from outside. The last column gives the evidence.
- **NOT STARTED**: nothing exists yet.

Class names in the columns are unique file names without `.kt`.

## 1 Audit

| ID | Requirement | State | Code | Tests | Evidence or gap |
|---|---|---|---|---|---|
| 1.1 | Audit of repository, routes, adapters, engines, call paths | IMPLEMENTED | - | - | `docs/OMEGA_AUDIT.md` |
| 1.2 | Baseline of builds and tests with exit codes | IMPLEMENTED | - | - | `docs/OMEGA_WORKLOG.md`: the unchanged code and each later run |
| 1.3 | Matrix from requirement to code and tests | VERIFIED | check_traceability | test_check_traceability | This file and its checker |
| 1.4 | Work log that a new session can go on from | IMPLEMENTED | - | - | `docs/OMEGA_WORKLOG.md` |

## 2 Architecture

| ID | Requirement | State | Code | Tests | Evidence or gap |
|---|---|---|---|---|---|
| 2.1 | Android standalone, no server needed | VERIFIED | AppContainer | NavigationAndShellTest | Services in `services/` are optional tools |
| 2.2 | One Master AI, one chosen provider and model at a time | IMPLEMENTED | AiSession, AiProviders, AiModelSection, PhoneModels, PhoneModel, PhoneModelStore | AiSessionTest, AiModelUiTest, PhoneModelTest, PhoneModelStoreTest, PhoneModelUiTest | OpenRouter, Anthropic, OpenAI, Gemini, or a model file on the phone (V5-DEC-28, run on a computer, on no phone yet). An answer of another model is refused. No real provider was asked: no key here |
| 2.3 | Exactly three main screens | VERIFIED | FotApp | N02AppShellTest |  |
| 2.4 | Fullscreen OMEGA Lab, opened by Start Research (named Start Backtest until 2026-12-26) | VERIFIED | OmegaLabScreen, FotApp | OmegaLabUiTest, N02AppShellTest | Five parts since 2026-12-30 (V5-DEC-29) |
| 2.5 | Voice and text everywhere | IMPLEMENTED | Speech, FotApp, OmegaLabScreen, ChartTerminalScreen | VoiceUiTest, MasterAiChatTest | A microphone in the bar of all three screens, in the full chart and in the Lab. What was understood stands in the text field and is sent only by the owner. No phone with a speech app was used |
| 2.6 | No dependency cycles | IMPLEMENTED | - | - | Gradle refuses cycles |

## 3 Data

| ID | Requirement | State | Code | Tests | Evidence or gap |
|---|---|---|---|---|---|
| 3.1 | Dukascopy tick history | PARTIAL | Bi5Bars, QuoteArchive | DatasetFileImporterTest, QuoteArchiveTest | Files can be imported as bars and as bid and ask ticks. Direct download: see the audit, section 6 |
| 3.2 | JForex live and demo prices | BLOCKED | JForexSdk, JForexBridgeSource, JForexEngine, Brokers, BrokerHistory, LiveFeedController | JForexAdapterTest, BrokersTest, BrokerHistoryTest, DukascopyTest | Built. After the login the main pairs of the bank are added and the first one replaces the made-up prices on the chart; past bars can be kept as a dataset for research. Tested against a made bank only. Needs the owner's account to verify |
| 3.3 | Rithmic trades and depth | BLOCKED | JForexAdapter, ProviderMatrix, RithmicSection, Brokers | JForexAdapterTest, SourcesUiTest | Protocol files, a test login and the conformance test come only from Rithmic. The settings list its 34 CME Group futures and say what is missing; nothing connects |
| 3.4 | Myfxbook retail sentiment | IMPLEMENTED | MyfxbookOutlook, CrowdSection | MyfxbookOutlookTest, CrowdUiTest | The owner signs in with a free account. Tested against a made site only; the first real sign-in is still to be seen |
| 3.5 | XM sentiment | BLOCKED | - | - | No public interface found |
| 3.6 | ZIP and CSV import with protection and quotas | VERIFIED | BoundedZipExtractor, CsvDatasetImporter | BoundedZipExtractorTest |  |
| 3.7 | Canonical events, all ten kinds | IMPLEMENTED | FeedEvents, MarketDataContracts | FeedGateTest, MarketDataContractTest | All ten kinds. Account and order events come from the simulated broker only |
| 3.8 | Order, duplicates, gaps, reconnect, clock drift, backpressure | IMPLEMENTED | FeedGate, LiveBook, MarketStream | FeedGateTest, LiveBookTest, MarketStreamTest | Tested against made streams. The real exchange cannot be reached from here (DEF-015) |
| 3.9 | Instrument metadata: tick, multiplier, currency, sessions, expiry | VERIFIED | Contracts | ContractsTest | One record with tick, multiplier, currency, sessions and expiry |
| 3.10 | Futures rolls without a look ahead | IMPLEMENTED | Contracts | ContractsTest | A roll uses the volume of finished days only; the original contracts stay. No source delivers futures yet |
| 3.11 | GC order flow is never shown as XAUUSD order flow | VERIFIED | Contracts, FeedGate | ContractsTest, FeedGateTest | Trades carry their market and venue, and an engine refuses those of another one |
| 3.12 | Downloads that resume, with checksums, coverage, cancel | VERIFIED | ResumableDownloader | ResumableDownloaderTest, BinanceArchiveTest |  |
| 3.13 | Exact bid and ask for execution | IMPLEMENTED | EventEngine, QuoteArchive, QuoteFills, QuoteCheck, RunAccountSection | EventEngineTest, QuoteFillsTest, AccountCheckTest, RunReplayUiTest | The page of a tested rule fills its trades at the saved bid and ask. It needs imported tick files of these days |
| 3.14 | Screen with real capabilities and freshness | VERIFIED | ProviderMatrix, SourcesSection | SourcesUiTest |  |
| 3.15 | Real market or empty state at the first start | VERIFIED | FirstMarket, FotApp | FirstMarketTest |  |
| 3.16 | Markets come from the list of the provider, with search and favorites | VERIFIED | BinanceSpotProvider, LiveFeedController, LiveDataSection, WatchlistPanel, Brokers | LiveMarketFeedTest, LiveDataTest, ReplayTimeTest, DukascopyTest | The exchange answered this computer with 1,389 pairs. JForex and imported files bring their own names. The watchlist lists every pair of each connected broker, and only those can be chosen while one is connected |
| 3.17 | Parquet import, alone or in a ZIP | IMPLEMENTED | ParquetFile, DatasetFileImporter | ParquetFileTest | Flat tables; no compression, Snappy or Gzip; pages of version 1 and 2; dictionaries; INT96 times. Zstandard, LZ4, Brotli and nested columns are refused by name. The rows then pass the checks of every CSV. Compared value by value with what pyarrow 27 reads from five made files; no real file of a data vendor was read |

## 4 Interface and speed

| ID | Requirement | State | Code | Tests | Evidence or gap |
|---|---|---|---|---|---|
| 4.1 | One dominant chart, portrait and landscape | VERIFIED | ChartPaneView | N02AppShellTest |  |
| 4.2 | Smart, Pro and X modes on the same state | VERIFIED | ChartReader, ReadingMarks, ChartReadings, ReadingLayer | ChartReaderTest, ReadingUiTest | One reading, three views of it. X also compares other markets |
| 4.3 | Smart: BUY, SELL, WAIT, NO TRADE with levels and invalidation | VERIFIED | WorldModel, ReadingLayer, ReadingSheet | WorldModelTest, ReadingUiTest | A reading by fixed rules, not a forecast |
| 4.4 | Tentative and confirmed signals, immutable IDs | VERIFIED | SignalLedger, WorldModel, ChartReader, ReadingSheet | WorldModelTest, ChartReaderTest, ReadingUiTest | Saved only while the chart of a live market is open |
| 4.5 | AI drawings with undo, owner's drawings kept | VERIFIED | AiStage | ChartControlTest, ChartDrawingToolsTest |  |
| 4.6 | Transitions of 120 to 250 ms, reduced motion | IMPLEMENTED | FotWindowClass | FotWindowClassTest |  |
| 4.7 | Frame times p50, p95, p99 and jank, measured in the app | IMPLEMENTED | FotFrames, MainActivity, DiagnosticsSection | FrameMeterTest, DiagnosticsUiTest, MainActivityTest | Counted in every build, on the phone only, with a copy as text. No phone was measured here |
| 4.8 | No heavy work on the UI thread, stable state | IMPLEMENTED | ChartPaneView, ChartChanges, ChartMotion | ChartMotionUiTest, ChartEngineTest | Layout once for each change, moving by parts of a bar. Measured on a computer: smoother at the same cost, not faster (`docs/OMEGA_WORKLOG.md`). 60, 90 or 120 FPS on a phone is not proven |
| 4.9 | Research form with instrument, timeframe, dates, idea, budgets | VERIFIED | MissionForm, MissionPanel, OmegaLabScreen | MissionFormTest, OmegaLabUiTest | Instrument, first and last day, idea, time, tries, storage and AI budget are chosen before the start |
| 4.10 | Lab: replay, graph, queue, lineage, equity, folds, rejections, resources | IMPLEMENTED | OmegaLabScreen, LabSections, LabView | OmegaLabUiTest, LabViewTest, LiveResearchTest | Whole screen; it draws saved results and events of the mission only. Frame rate on a phone not measured |
| 4.11 | Settings without dead controls | VERIFIED | SettingsCategories, PowerSection, AlertsSection, StorageSection | DiagnosticsUiTest, OwnerAlertsTest | Profiles, notifications, storage and deletion are there. Each control was followed to its effect in code |
| 4.12 | Frame rate on a real device | BLOCKED | - | - | No phone or emulator here |
| 4.13 | Follow the newest bar, automatic price scale, reset, light touch | IMPLEMENTED | TerminalController, ChartPaneView | TerminalControllerTest, TerminalUiTest | A button leads back to the newest bar. The light touch cannot be felt here |

## 5 Engines

| ID | Requirement | State | Code | Tests | Evidence or gap |
|---|---|---|---|---|---|
| 5.0 | Common typed contract, registry, event bus | VERIFIED | EngineContract, EngineRuntime, ReadingSheet | EngineTest, ReadingUiTest |  |
| 5.1 | Market structure | VERIFIED | MarketEngines, SmcDetector, ReadingSheet | EngineTest, SmcDetectorTest, ChartReaderTest |  |
| 5.2 | Regime | VERIFIED | MarketEngines, HiddenStates, ReadingSheet | EngineTest, ChartReaderTest | The hidden states are used only where they were better on later bars. |
| 5.3 | Levels | VERIFIED | MarketEngines, LevelStudy, ReadingSheet | EngineTest, LevelStudyTest, ChartReaderTest |  |
| 5.4 | Several timeframes, closed bars only | VERIFIED | MarketEngines, ReadingSheet | EngineTest, ChartReaderTest |  |
| 5.5 | Volume profile | VERIFIED | OrderFlowEngines, ReadingSheet | EngineTest, ChartReaderTest |  |
| 5.6 | Delta, CVD, imbalance | VERIFIED | OrderFlowEngines, OrderFlowAnalytics, ReadingSheet | EngineTest, OrderFlowTest, ChartReaderTest |  |
| 5.7 | Big trades | VERIFIED | OrderFlowEngines, ReadingSheet | EngineTest, ChartReaderTest |  |
| 5.8 | Absorption, exhaustion, iceberg candidates | VERIFIED | OrderFlowEngines, HiddenOrders, ReadingSheet | EngineTest, LiveBookTest, ChartReaderTest |  |
| 5.9 | Visible depth and inferred liquidity, apart | VERIFIED | LiquidityEngines, ReadingSheet | EngineTest, ChartReaderTest |  |
| 5.10 | Sweeps, failed breakouts, reclaim | VERIFIED | LiquidityEngines, ReadingSheet | EngineTest, ChartReaderTest |  |
| 5.11 | Auction acceptance, rejection, value migration | VERIFIED | LiquidityEngines, ReadingSheet | EngineTest, ChartReaderTest |  |
| 5.12 | Trap candidates | VERIFIED | LiquidityEngines, ReadingSheet | EngineTest, ChartReaderTest |  |
| 5.13 | Calibrated probabilities and abstention | VERIFIED | PredictiveEngines, ReadingSheet | EngineTest, ChartReaderTest |  |
| 5.14 | Scenarios with bands | VERIFIED | PredictiveEngines, ScenarioModel, ReadingSheet | EngineTest, ScenarioModelTest, ReadingUiTest |  |
| 5.15 | Sentiment, as known at the time | IMPLEMENTED | PredictiveEngines, CftcPositions, MyfxbookOutlook | EngineTest, CftcPositionsTest, MyfxbookOutlookTest | Large funds and the members of one site. A value counts from the moment when the phone had it, and an old one is not used |
| 5.16 | Anomaly and distribution shift | VERIFIED | PredictiveEngines, ReadingSheet | EngineTest, ChartReaderTest |  |
| 5.17 | Entry check | VERIFIED | ExecutionEngines, ReadingSheet | EngineTest, ChartReaderTest |  |
| 5.18 | Size, exposure, drawdown, tail risk | VERIFIED | ExecutionEngines, RiskEngine, ReadingSheet | EngineTest, HardeningRiskTest, ChartReaderTest |  |
| 5.19 | Structural, volatility and time exits | VERIFIED | ExecutionEngines, BarRules, ReadingSheet | EngineTest, BarRulesTest, EventEngineTest, ChartReaderTest | The stop behind the structure is the same in both simulators. |
| 5.20 | Spread, news, staleness, uncertainty filters | VERIFIED | ExecutionEngines, NewsList, NewsSection, ReadingSheet | EngineTest, ChartReaderTest, NewsListTest, NewsUiTest | The list of news comes from the owner, by hand or from a file. Without a list the filter says "unknown" |
| 5.21 | Strategy and feature discovery | VERIFIED | ResearchEngines, MarketResearch, ResearchDirector, ReadingWords | EngineTest, OmegaMissionTest, ChartReaderTest | Filled from the saved missions of the market on the chart. Without a mission it says so. Not seen on a phone |
| 5.22 | Symbolic formulas | VERIFIED | ResearchEngines, FormulaSearch, MarketResearch | EngineTest, FormulaSearchTest, OmegaMissionTest | Counts every tried formula from the registry of tries. Formulas of missions before this version have no correlation saved and are not listed |
| 5.23 | Mutation, crossover, simplification, diversity | VERIFIED | DnaSearch, DnaChanges, ResearchEngines, MissionRunner, MarketResearch | DnaSearchTest, OmegaMissionTest | A mission runs the search and stores every try; the engine on the chart reads the saved ones |
| 5.24 | Learning and negative knowledge | VERIFIED | ResearchEngines, KnowledgeLedger, MissionCritique, MarketResearch | EngineTest, KnowledgeLedgerTest, OmegaMissionTest, ChartReaderTest | Every failed rule of this market with its reason and what must change before a new test |
| 5.25 | Evidence graph without double counting | VERIFIED | EvidenceGraph, ReadingSheet | EngineTest, ChartReaderTest |  |
| 5.26 | World Model | VERIFIED | WorldModel, CrossMarkets, SwingSplits, ReadingSheet, SideBySide, SideBySideSection | WorldModelTest, CrossMarketsTest, SwingSplitsTest, ReadingUiTest, SideBySideTest, SideBySideUiTest | Other markets are compared at the same bars, with their time, shared hours, correlation and SMT divergence. On the chart they are context and give no vote. Two datasets put side by side let a mission test such rules |
| 5.27 | Time that each engine needs | IMPLEMENTED | EngineRuntime, ReadingWords, ReadingSheet | WorldModelTest, ReadingUiTest | The page of a reading names the three slowest. Times of a phone are not known here |
| 5.28 | Engines and signals judged on later real bars, corrected for the number of questions | VERIFIED | EngineExam, SignalExam, ExamDesk, ExamPanel, FalseDiscovery | EngineExamTest, ExamDeskTest, ExamUiTest, FalseDiscoveryTest, ReadingUiTest | Added after the contract by the owner. No engine has proof on ten markets: `docs/ENGINE_EXAM.md` |
| 5.29 | Volatility forecast for the width of the scenarios | VERIFIED | VolatilityForecast, PredictiveEngines, ReadingWords | VolatilityForecastTest, EngineTest | Added after the contract by the owner. Better than the old rule in 20 of 20 measurements: `docs/ENGINE_EXAM.md` |
| 5.30 | Engines that FOT makes from its own rules, silent until new prices speak for them and the owner gives them a voice | VERIFIED | FoundEngine, FoundEngines, FoundSides, FoundSpeakers, FoundVoice, SilentLook, FoundEnginePages | FoundEnginesTest, AutopilotUiTest | Added after the contract by the owner (V5-DEC-29). One voice for all of them. On made prices; no engine was found on real ones |

## 6 Master AI

| ID | Requirement | State | Code | Tests | Evidence or gap |
|---|---|---|---|---|---|
| 6.1 | Seven layers in one AI, Mission Director | VERIFIED | MissionDirector, MissionRunner, WorkSection | MissionDirectorTest, MissionQueueTest, MissionRunnerTest | One list of all work with state, turn, limits, tries and the last saved step. A queued mission starts by itself, also after a restart |
| 6.2 | Typed tools with time limits, permissions, errors | VERIFIED | ToolRegistry | AgentRunnerTest |  |
| 6.3 | Mission, compare, inventory and compute tools | VERIFIED | ResearchTools, EngineReadTool, RuleSheet, MarketReadTools, ChartControlTools, TerminalChartControl | ResearchToolsTest, ChartControlTest, MasterAiChartTest, AiProposalsUiTest | 52 typed tools. A mission and a download are written down only: the owner starts them, accepts the terms and pays for AI requests. Rules come from fixed parts and every test counts. Undo never touches a change of the owner |
| 6.4 | Provider adapters with streaming, limits, cost, usage | IMPLEMENTED | AiWire, AiHttp, AiSession, QxOpenRouterHttp, AgentRunner | AiSessionTest, AgentRunnerTest, QxOpenRouterHttpTest, AiModelUiTest | docs/OMEGA_AI_PROVIDERS.md. OpenRouter shows no progress while it answers. Tested with texts in the documented formats, not with a real provider |
| 6.5 | Outside text gives no permission | VERIFIED | AgentTools, ResearchTools, AgentPrompts | AgentRunnerTest, ResearchToolsTest | A model that obeys hostile text in a result or in a stored mission reaches no order, no risk limit, no cost and no terms. Such text stays on one line, so it cannot look like a result |
| 6.6 | AI cannot change risk limits, checks or holdout | VERIFIED | AgentTools, ResearchTools | AgentRunnerTest, ResearchToolsTest | There is no field for tests, costs, AI requests or the reserved part, and rules read no reserved bar |

## 7 Mission

| ID | Requirement | State | Code | Tests | Evidence or gap |
|---|---|---|---|---|---|
| 7.1 | Exact dates, one instrument, coverage check | VERIFIED | MissionRunner, ResearchMission, MissionForm | OmegaMissionTest, MissionFormTest | Only bars between the chosen days are read; gaps and coverage stand in the mission |
| 7.2 | Frozen baseline with hashes, seed, costs, code, objective | VERIFIED | MissionBaseline, MissionRunner | OmegaMissionTest, MissionExportTest | Fixed before the first result: data hash, seed, costs, code version, objective, no trade, holding, simple trend rule |
| 7.3 | Contract state machine and five end states | VERIFIED | ResearchMission, ResearchGoal, MissionRunner | MissionRunnerTest, OmegaMissionTest | 16 steps in 9 phases; endings COMPLETE, INCONCLUSIVE, FAILED, CANCELLED, BLOCKED |
| 7.4 | Four loops | VERIFIED | DnaSearch, MissionRunner, ResearchDirector, SearchStore | DnaSearchTest, OmegaMissionTest, ResearchDirectorTest | Numbers, structure, discovery, and the choice of the method: a search begins with what finished searches of this phone learned, at most four uses for each method, and learns on. That start is saved, so a stopped search goes on in the same way |
| 7.5 | Hypothesis graph | VERIFIED | HypothesisGraph, LabSections | OmegaMissionTest, LabViewTest | Claim, falsification rule, parent, evidence, failure; drawn in the Lab |
| 7.6 | Strategy DNA compiled by a closed language | VERIFIED | StrategyDna, SearchStore, QxAiDiscovery | StrategyDnaTest, OmegaMissionTest | Closed language, 26 parts, both sides, two that compare another market, structural stop, time of day; built by missions |
| 7.7 | Mutation, crossover, simplification, ablation, Pareto | VERIFIED | DnaChanges, DnaSearch, MissionRunner | DnaSearchTest, OmegaMissionTest | Run by missions; every try counts in the corrected result |
| 7.8 | Director chooses by information, novelty, cost | VERIFIED | ResearchDirector, MissionRunner, QuestionBook | ResearchDirectorTest, QuestionBookTest, MissionRunnerTest | In a mission: what a test may teach, less for a kind that was tested. Between questions: room for a good result, least asked, then the least work. The return of a rule is never used |
| 7.9 | Exact resume from a checkpoint | VERIFIED | MissionRunner | MissionRunnerTest |  |
| 7.10 | Negative knowledge with conditions for a new test | VERIFIED | KnowledgeLedger, MissionCritique | KnowledgeLedgerTest, OmegaMissionTest | Every failed rule has a cause, a lesson and the condition for a new test |
| 7.11 | Champion and challenger, no silent change | VERIFIED | StrategyEvolution | StrategyEvolutionTest |  |
| 7.12 | Portfolio check of validated rules | VERIFIED | PortfolioRisk | PortfolioRiskTest |  |
| 7.13 | Formulas keep their units apart | VERIFIED | FactorUnits, FactorExpression, FormulaSearch, QxAiDiscovery, Artifacts | FactorUnitsTest, FormulaSearchTest, QxAiDiscoveryTest, QxFormulaDiscoveryTest, ArtifactFactoryTest | A price plus a volume is not searched, proposed or stored. 12 of the 443 published formulas do that; they stay readable and say so |
| 7.14 | Conditions before large moves, against controls of the same hour | VERIFIED | MoveStudy, QxMoveResearch, MissionRunner, MarketReadTools, MultipleTesting | MoveStudyTest, MoveResearchTest, MultipleTestingTest, MarketReadToolsTest | Earlier half finds with Benjamini-Hochberg, later half confirms with Holm. A planted condition is found; on 20 random walks, 400 tests, none held. An association, never a cause. No real market was studied here |
| 7.15 | The opposite of a claim is a hypothesis of its own | VERIFIED | StrategyDna, RuleSheet, MarketReadTools | StrategyDnaTest | `against`: sells where the rule buys. Counted as its own trial; the fast screen and the backtest give the same trades |
| 7.16 | One idea and one permission for many nights: data, hypothesis, test, decision, lesson, next hypothesis | IMPLEMENTED | Campaign, Campaigns, CampaignPlanner, CampaignReport, IdeaReader, CampaignController, CampaignPages, AutopilotPages, AutopilotSection | CampaignsTest, AutopilotUiTest, N02AppShellTest | Added after the contract by the owner (V5-DEC-29): `docs/AUTOPILOT.md`. A paid model and a phone were not tried |

## 8 Verification

| ID | Requirement | State | Code | Tests | Evidence or gap |
|---|---|---|---|---|---|
| 8.1 | Event simulator with order types, latency, partial fills | VERIFIED | EventEngine | EventEngineTest |  |
| 8.2 | Multiplier, margin, currency, sessions | VERIFIED | AccountTerms, SharedExecutionEngine, AccountCheck, RunAccountSection | AccountTermsTest, AccountCheckTest, RunReplayUiTest | Units of a lot, smallest order and step, deposit and stop out, exchange rate of each bar, trading hours. The owner applies it to a tested rule; the tests themselves count in multiples of the risk. Trading hours are known for FX, metals and datasets with a calendar |
| 8.3 | Careful rule when a bar touches stop and target | VERIFIED | BarRules | BarRulesTest |  |
| 8.4 | One alert for each confirmed signal, none from history | IMPLEMENTED | SignalLedger, SnrzLedger, ChartReader, SnrzReader, OwnerAlerts, AlertWork | WorldModelTest, ChartReaderTest, SnrzLedgerTest, OwnerAlertsTest, SnrzUiTest | Chart and closed app share one record. Android decides when a closed app may look, at best every 15 minutes |
| 8.5 | Results do not change when later bars come | VERIFIED | SharedExecutionEngine, EngineRuntime, StrategyDna, FactorEngine, KnownPatterns, LevelStudy | LaterBarsTest, ExecutionPropertiesTest, EngineTest, StrategyDnaTest, IndicatorQualityTest | The simulator, all indicators, the 24 engines, all formulas of the library and those that compare two markets, zones, breaks, named patterns, visits to levels and the parts of a strategy. Parts of volatility describe the past and are read by no rule |
| 8.6 | Purged walk-forward, single-use holdout | VERIFIED | WalkForwardOptimizer, TestSight | WalkForwardTest, TestSightTest, JudgePowerTest | A fixed rule is tested in every window. What the test can see is measured on planted effects |
| 8.7 | Deflated Sharpe, count of all trials | VERIFIED | DeflatedSharpe | StatisticalValidationTest |  |
| 8.8 | Stress tests, all nine kinds | VERIFIED | CostStress, MarketStress, CandidateChecks, BlockBootstrap, RuleParts | StatisticalValidationTest, MarketStressTest, QxValidationDesignTest, RunReplayUiTest | Spread and slippage: COST_STRESS. Latency, missing data: new gates. Regime shift: recorded, no gate. Parameters: PARAMETER_STABILITY. Bootstrap, placebo: BLOCK_BOOTSTRAP, RANDOM_ENTRY. Ablation: on the page of a rule, on demand |
| 8.9 | CSV and JSON export, report, same result on a rerun | VERIFIED | MissionExport, MissionExports, QxRunReplay | MissionExportTest | ZIP with trades, equity, settings, tries and SHA-256 of every file; the rules are computed again and compared. Prices are not exported |
| 8.10 | Sharpe, Sortino, turnover, exposure, tail loss, intervals, spread of windows | VERIFIED | RunNumbers, QxRunReplay, MissionReport, RunReplayPanel | RunNumbersTest, StatisticalValidationTest, MissionExportTest, RunReplayUiTest | Each number says how it is counted. Too few trades give no number |
| 8.11 | Own times for signal, confirmation, order, fill and exit | VERIFIED | SharedExecutionEngine, MissionExport, EventEngine | MissionExportTest, EventEngineTest | A test on bars sends the order when the signal bar closes, so confirmation and order have the same time there. The event simulator adds the delay |

## 9 Memory

| ID | Requirement | State | Code | Tests | Evidence or gap |
|---|---|---|---|---|---|
| 9.1 | Versioned stores, atomic writes, recovery | VERIFIED | P23JsonStore | AppBackupTest |  |
| 9.2 | No experiment twice, lineage | VERIFIED | TrialRegistry | MissionRunnerTest |  |
| 9.3 | Quotas, export, deletion by the owner | VERIFIED | AppBackup, MissionExport, StoredBytes, StorageSection, SearchStore | AppBackupTest, MissionExportTest, SearchStoreTest, OwnerAlertsTest | Lists of finished missions can be deleted; the missions stay, because they say which bars were already used. Everything can be deleted after the word DELETE |
| 9.4 | Drift stops trust in a rule | VERIFIED | DegradationMonitor, StrategyEvolution, Researcher, ApprovedRuleLayer, RuleLayer | R07GovernanceTest, StrategyEvolutionTest, ResearcherTest, ApprovedRuleLayerTest, RuleLayerUiTest | A CUSUM alarm on the paper trades of an approved version is shown under it in Strategy Lab. Every version is also tested again on prices that came after it. A candidate is rejected when it does worse than its opponent or loses. An approved version cannot be changed, so its signals on the live chart stop instead, with the reason on its chip, while its last decided test is worse or its alarm stands |
| 9.5 | Model registry with range, version, calibration, rollback | VERIFIED | LevelModels, LevelModel, LevelModelPanel | LevelModelsTest, LevelModelsUiTest | Versions, training range, features, calibration on new bars, and one button back to the model before |
| 9.6 | Ten kinds of memory | VERIFIED | AgentTask, ChatMessages, KnowledgePack, Artifacts, SearchStore, KnowledgeLedger, TrialRegistry, RunCards, QuestionBook, ResearchDirector | ConversationStoreTest, ArtifactFactoryTest, KnowledgeLedgerTest, QuestionBookTest, SearchStoreTest, AiModelUiTest | Section 11 of `docs/OMEGA_FINAL_REPORT.md` says where each kind stands. The owner can write a note that goes with every task of Master AI |

## 10 Safety

| ID | Requirement | State | Code | Tests | Evidence or gap |
|---|---|---|---|---|---|
| 10.1 | Paper by default, visible mode | VERIFIED | OrdersController, OrdersSection, Shell | OwnerOrdersTest, N02AppShellTest | The mode stands on every screen |
| 10.2 | Gate: position, daily loss, drawdown, exposure | VERIFIED | OrderGate, RiskEngine | OrderGateTest, HardeningRiskTest |  |
| 10.3 | Gate: leverage, spread, quote age, order rate, instrument | VERIFIED | OrderGate, OrderMarkets | OrderGateTest, OwnerOrdersTest | What is not known stops the order |
| 10.4 | Kill switch, cancel is not close | VERIFIED | OrderDesk, PaperBroker | OrderDeskTest, OwnerOrdersTest | On paper and against a made broker |
| 10.5 | Order IDs without duplicates, reconcile, no blind retry | VERIFIED | OrderDesk | OrderDeskTest | Against a made broker; no real broker was asked |
| 10.6 | Demo orders, separate consent | BLOCKED | JForexDemoBroker | JForexDemoBrokerTest | Written and locked. Needs a demo account: docs/DEMO_ORDER_TRIAL.md |
| 10.7 | Orders with real money | BLOCKED | - | - | Owner decisions V5-DEC-11 and V5-DEC-21, no verified account |
| 10.8 | Keystore, TLS, redacted logs, scans | IMPLEMENTED | QxCredentialVault, LogRedactor | QxDevicePersistenceTest, LogRedactorTest, ManifestAndConfigTest | `check_secrets.py` ran here. `check_dependencies.py` asked osv.dev about 158 libraries: 0 known problems. CI asks again on every push |
| 10.9 | Secure backup, deletion by the owner | VERIFIED | AppBackup, BackupLock, BackupSection, StorageSection | BackupLockTest, AppBackupTest, BackupUiTest, OwnerAlertsTest | A password can lock the file (PBKDF2 with 600,000 rounds, AES-256-GCM). Keys are never in it. FOT cannot open it without the password |

## 11 Resources

| ID | Requirement | State | Code | Tests | Evidence or gap |
|---|---|---|---|---|---|
| 11.1 | Eco, Balanced, OMEGA profiles | IMPLEMENTED | PhoneLoad, ResearchPower, ScreenRateEffect | PhoneLoadTest, MissionPowerTest, DiagnosticsUiTest | Screen rate, pause between readings, thread priority and budgets. A warm phone gets Eco. The effect on heat and battery is not measured |
| 11.2 | Limits, cancel, waits for heat, battery, storage | VERIFIED | ResearchPower, PhoneLoad | MissionPowerTest, PhoneLoadTest |  |
| 11.3 | Process death, rotation, permission denial tests | IMPLEMENTED | FotControllers, MissionForm, HandledErrors | MissionPowerTest, MissionUiTest, MainActivityTest, PaperDeskUiTest, PhoneLoadTest, LiveMarketFeedTest | Restart, turned phone, new activity, refused notifications, full storage and a lost connection, all on the computer and not on a phone |

## 12 Release

| ID | Requirement | State | Code | Tests | Evidence or gap |
|---|---|---|---|---|---|
| 12.1 | Clean build, lint, tests, release APK with checksum | IMPLEMENTED | - | - | Commands, results and SHA-256 in `docs/OMEGA_FINAL_REPORT.md`, sections 5 and 10. The release file is unsigned |
| 12.2 | Signed release | BLOCKED | - | - | The key belongs to the owner |
| 12.3 | Install and start on a device | BLOCKED | - | - | No device here |
| 12.4 | Final report, second pass over the contract | IMPLEMENTED | - | - | `docs/OMEGA_FINAL_REPORT.md`; the second pass is in the worklog, slices I2 and I3 |
