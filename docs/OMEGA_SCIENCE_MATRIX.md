# OMEGA science directive: capability matrix

This maps the 27 sections and the 18 acceptance scenarios of the directive "FOT OMEGA: Autonomous Scientific Market
Intelligence" (2026-12-26) to code and tests. The more detailed table of requirements is `docs/OMEGA_TRACEABILITY.md`.
The log of commands and results is `docs/OMEGA_WORKLOG.md`.

**Where things were checked.** Every test named here runs on the JVM of a Linux build machine, some of them with Robolectric.
None ran on a phone or an emulator. No real AI provider was asked, because no key is configured on this machine.
Whenever a test needs prices, it uses made-up prices. No finding here is a finding about a real market.

States:

- **IMPLEMENTED**: the code exists and the named tests exercise it on the build machine.
- **PARTIAL**: part of the requirement is built; the gap is named.
- **MISSING**: not built.
- **BLOCKED**: needs something this machine does not have.
- **NEEDS DEVICE**: built, but the claim can only be shown on a phone.

## Sections

| § | Requirement | State | Code | Tests | Evidence or gap |
|---|---|---|---|---|---|
| 1, 23, 25 | Engineering authority and the loop of audit, build, test, correction | IMPLEMENTED | - | - | Each slice is in `docs/OMEGA_WORKLOG.md` with its commands and exit codes. Failed runs are recorded as failed |
| 2, 3 | Three main screens; the live chart is kept; the Lab is fullscreen and is no fourth tab | IMPLEMENTED | FotApp, OmegaLabScreen | N02AppShellTest, OmegaLabUiTest | The button is now named Start Research |
| 4 | Standalone on Android: no server, owner's provider and model, keys in the Keystore | IMPLEMENTED | AppContainer, AiSession, QxCredentialVault | AiSessionTest, QxDevicePersistenceTest | The optional tools in `services/` are not needed |
| 5, 20 | One Master AI; typed tools; engines calculate, the model does not | IMPLEMENTED | ToolRegistry, MarketReadTools, AgentRunner | AgentToolRegistryTest, MarketReadToolsTest, AgentRunnerTest | 53 typed tools. A tool answers with a result or an error; a model's number is never stored as a result |
| 6 A | Autonomous discovery without a given strategy | IMPLEMENTED | MissionRunner, ResearchGoal, DnaSearch, Researcher | OmegaMissionTest, MissionRunnerTest, ResearcherTest | 16 steps from the goal to the report |
| 6 B | An owner's idea: text and voice; immutable baseline; improved, simplified, competing and opposite hypotheses with lineage | PARTIAL | MissionBaseline, HypothesisGraph, StrategyDna, DnaChanges | OmegaMissionTest, StrategyDnaTest, DnaSearchTest | Text, voice, formulas and earlier findings are read. New: the opposite of a rule (`against`) is a hypothesis and a trial of its own. Missing: images, screenshots, PDF files and source code as input |
| 6 C | Talking with Master AI during a mission | PARTIAL | OmegaLabScreen, AgentTask | OmegaLabUiTest, AgentRunnerTest | From the Lab, a message becomes a task of its own with its own trials and the same reserved bars. The running mission does not take the message into its own plan |
| 7 | Data laboratory: ZIP, CSV, Parquet, ticks, bid and ask, Dukascopy, checks, fingerprints, versions | IMPLEMENTED | DatasetFileImporter, CsvDatasetImporter, ParquetFile, Bi5Bars, BoundedZipExtractor, DatasetFingerprint | DatasetFileImporterTest, ParquetFileTest, BoundedZipExtractorTest, DatasetFingerprintTest | New: flat Parquet (none, Snappy, Gzip), compared value by value with pyarrow 27. Zstandard, LZ4 and Brotli are refused by name. Direct download from Dukascopy: see 3.1 of the traceability table |
| 8 | Mission form and one action, START RESEARCH | IMPLEMENTED | MissionForm, MissionPanel | MissionFormTest, OmegaLabUiTest | Instrument, days, idea, time, tries, storage and AI budget. One instrument and one timeframe for each mission |
| 9 | Concurrent loops (micro, strategy, discovery, meta) and a scheduler that knows its resources | PARTIAL | MissionRunner, ResearchDirector, MissionDirector, ResearchPower | MissionRunnerTest, ResearchDirectorTest, MissionDirectorTest, MissionPowerTest | All four loops exist and are scheduled by information, novelty and cost. They run one after the other inside a mission, not at the same time. Master AI tasks can run beside a mission |
| 10 | Open-ended discovery with negative examples and control groups | IMPLEMENTED | MoveStudy, QxMoveResearch, LevelStudy, StudyClaims | MoveStudyTest, MoveResearchTest, LevelStudyTest | New: conditions before large moves against controls of the same hour, with up against down as a second contrast. The earlier half finds, the later half confirms. Reported as association; the limits say that no cause is shown |
| 11 | Typed rule and formula language; evolutionary search; no native code from the AI | PARTIAL | StrategyDna, FactorExpression, FormulaSearch, DnaSearch, FactorUnits, VolatilityShifts, ShapeGroups | StrategyDnaTest, FormulaSearchTest, DnaSearchTest, FactorUnitsTest, PatternStudyTest | Genetic programming, symbolic formulas, mutation, crossover, a MAP-Elites grid, Pareto choice, change points and groups of shapes are built. Missing: Bayesian optimisation |
| 12 | Three levels of backtest with the same meaning, and differential tests | IMPLEMENTED | DnaBench, BacktestLabEngine, EventEngine, QuoteFills, ExecutionCosts | StrategyDnaTest, EventEngineTest, QuoteFillsTest, BarRulesTest | The fast screen and the backtest give the same trades, also for opposite rules. Level 3 needs imported ticks. No order book is claimed |
| 13 | Purged, nested walk-forward; frozen versions; a blind reserve | IMPLEMENTED | WalkForwardOptimizer, PurgedSplits, MissionRunner | WalkForwardTest, OmegaMissionTest, MoveResearchTest | Studies and drawings stop before the reserved bars |
| 14 | Independent validation: DSR, PBO, corrections, bootstrap, placebo, costs, stability | IMPLEMENTED | DeflatedSharpe, Cscv, MultipleTesting, CandidateChecks, CostStress, BlockBootstrap | StatisticalValidationTest, MultipleTestingTest, QxValidationDesignTest | New: Benjamini-Hochberg and Holm, checked against statsmodels. Every trial is counted, also discarded ones |
| 15 | Failure intelligence, controlled corrections, negative knowledge, rollback | IMPLEMENTED | MissionCritique, KnowledgeLedger, StrategyVersionStore, LevelModels | KnowledgeLedgerTest, OmegaMissionTest, LevelModelsTest | A failed rule keeps its cause and the condition for a new test |
| 16 | Persistent scientific memory with provenance; duplicates; a new provider loses nothing | IMPLEMENTED | ResearchMemoryStore, TrialRegistry, KnowledgeLedger, HypothesisGraph | KnowledgeLedgerTest, MoveResearchTest, AiSessionTest | Memory is files on the phone, not training of the model. A study that is run again stores nothing new |
| 17 | Research chart driven by real events, virtual hand, controls | IMPLEMENTED | OmegaLabScreen, LabSections, ResearchProbe, AiStage | OmegaLabUiTest, LabViewTest, LiveResearchTest | Draws saved results and events only. Frame rate: NEEDS DEVICE |
| 18 | Way from research to the live chart: candidate, validation, approved registry, shadow, eligibility | IMPLEMENTED | StrategyVersionStore, StrategyEvolution, PaperDesk, Researcher, DegradationMonitor, ApprovedRuleLayer, RuleLayer | StrategyEvolutionTest, ResearcherTest, R07GovernanceTest, ApprovedRuleLayerTest, RuleLayerUiTest | Candidate, validation, new bars, risk and critic review, approval by the owner, paper desk as the shadow, a CUSUM alarm on its trades, and rejection on worse new prices are built. The approved version of a market draws its signals on the live chart as its own labelled layer with its version, only on bars after those its research read, through the engine and costs of its tests. It stops, with the reason on its chip, when it is not the approved version any more, when its last decided test on new bars was worse, or while its alarm stands. A promoted version cannot be rejected, so these are the ways it stops. Only the approved version speaks, so scenario 16 holds. Robolectric on the build machine; not seen on a phone |
| 19 | Android performance and reliability | NEEDS DEVICE | PhoneLoad, ResearchPower, ChartPaneView, FotFrames | PhoneLoadTest, FrameMeterTest | Background work, limits, checkpoints and streaming import are built. New: Parquet is read one page per column at a time. No frame rate, memory or heat was measured on a phone |
| 21 | Upstream engineering research | IMPLEMENTED | - | - | `FOT_UPSTREAM_AUDIT.json` lists 57 repositories with commits, licences and decisions; `FOT_INTEGRATION_EVIDENCE.md` says which ideas run in FOT and where. No upstream code is bundled. The new Parquet reader follows the published format and was checked against pyarrow 27 |
| 22 | Audit before work and a matrix of capabilities | IMPLEMENTED | - | - | `docs/OMEGA_AUDIT.md`, this file, `FOT_CAPABILITY_MATRIX.json`. |
| 24 | Tests of every kind named | PARTIAL | - | - | Unit, integration, property, replay, parity, leakage, reserve, persistence and UI tests exist. Missing: tests on a phone or an emulator, and provider tests against a real provider |
| 26 | Persistent evidence | IMPLEMENTED | - | - | `docs/OMEGA_WORKLOG.md`, `FOT_DEFECT_REGISTER.json`, `FOT_EXECUTION_STATE.json` |
| 27 | Start now | IMPLEMENTED | - | - | Work began with the audit and continues by slices |

## Acceptance scenarios

| # | Scenario | State | Tests | Note |
|---|---|---|---|---|
| 1 | Import a historical ZIP or CSV dataset | IMPLEMENTED | DatasetFileImporterTest, ParquetFileTest, BoundedZipExtractorTest | Also Parquet, alone or in a ZIP |
| 2 | Validate and fingerprint the dataset | IMPLEMENTED | DatasetFingerprintTest, DatasetFileImporterTest | SHA-256 of the file the owner chose, a quality report, versions |
| 3 | Research without a given strategy | IMPLEMENTED | OmegaMissionTest, MissionRunnerTest | |
| 4 | Several executable hypotheses | IMPLEMENTED | DnaSearchTest, OmegaMissionTest, StrategyDnaTest | Including the opposite of a claim |
| 5 | Real numerical experiments | IMPLEMENTED | StrategyDnaTest, MoveStudyTest, OmegaMissionTest | Engines compute; a test checks that the fast screen and the backtest agree |
| 6 | Chronological walk-forward | IMPLEMENTED | WalkForwardTest | |
| 7 | Failed experiments are investigated | IMPLEMENTED | KnowledgeLedgerTest, OmegaMissionTest | |
| 8 | Improved hypotheses are made and tested | IMPLEMENTED | DnaSearchTest, OmegaMissionTest | |
| 9 | Knowledge survives a restart | IMPLEMENTED | QxDevicePersistenceTest, KnowledgeLedgerTest, MissionRunnerTest | Files on the build machine; not seen on a phone |
| 10 | Real research activity on the chart | IMPLEMENTED | OmegaLabUiTest, LiveResearchTest | Robolectric; not seen on a phone |
| 11 | A new idea during research | PARTIAL | OmegaLabUiTest | It becomes its own task; the running mission does not adopt it |
| 12 | An interrupted mission resumes | IMPLEMENTED | MissionRunnerTest | |
| 13 | Budgets of AI and computation are kept | IMPLEMENTED | QxBudgetLedgerTest, ErrorBudgetTest, MissionPowerTest | |
| 14 | The live chart is kept | IMPLEMENTED | N02AppShellTest, ChartEngineTest | |
| 15 | No access to the blind reserve | IMPLEMENTED | WalkForwardTest, OmegaMissionTest, MoveResearchTest, ResearchToolsTest | |
| 16 | Experimental findings do not silently reach live signals | IMPLEMENTED | StrategyEvolutionTest, KnowledgeLedgerTest | Only the owner approves; the ledger cannot write the production tier |
| 17 | A new AI provider keeps the knowledge | IMPLEMENTED | AiSessionTest | Memory is not stored with the provider |
| 18 | Reproducible results | IMPLEMENTED | MissionExportTest, MoveStudyTest | The export computes the rules again and compares them; studies are deterministic |

## Next work, in order

1. A running mission takes a message of the owner as a new branch of its graph, after the tests that already ran (§6 C).
2. Images, PDF files and source code as the start of an idea, read by the owner's chosen model into the closed rule language (§6 B).
