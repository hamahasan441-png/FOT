package com.fot.feature.autonomous

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.autonomous.evolution.LearningCycleOutcome
import com.fot.core.autonomous.evolution.LearningStore
import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.evolution.StrategyVersionRecord
import com.fot.core.autonomous.evolution.StrategyVersionStore
import com.fot.core.autonomous.evolution.VersionStoreResult
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabExporter
import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.execution.DatasetResolveResult
import com.fot.core.autonomous.execution.DatasetSource
import com.fot.core.autonomous.execution.DatasetSourceResolver
import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.ReplaySnapshot
import com.fot.core.autonomous.execution.ReplayStrategySession
import com.fot.core.autonomous.execution.ResolvedDataset
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.StrategyComparisonRow
import com.fot.core.autonomous.execution.WalkForwardOptimizationReport
import com.fot.core.autonomous.execution.WalkForwardOptimizationRequest
import com.fot.core.autonomous.execution.WalkForwardOptimizer
import com.fot.core.autonomous.execution.WalkForwardVariant
import com.fot.core.autonomous.observer.HigherTimeframeSeries
import com.fot.core.autonomous.observer.TimeframeAggregator
import com.fot.core.autonomous.orchestration.AutonomousOrchestrator
import com.fot.core.autonomous.orchestration.CommandCenterSnapshot
import com.fot.core.autonomous.paper.PaperBarStore
import com.fot.core.autonomous.paper.PaperEngineSnapshot
import com.fot.core.autonomous.paper.PaperRiskPolicy
import com.fot.core.autonomous.paper.PaperSessionRoll
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.core.autonomous.paper.PaperTradingStore
import com.fot.core.autonomous.research.HypothesisEngine
import com.fot.core.autonomous.research.ImmutableExperimentStore
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.template.TemplateOsService
import com.fot.core.charts.template.TemplateOutcome
import com.fot.core.common.noted
import com.fot.core.marketdata.ProviderResult
import com.fot.core.marketdata.SeriesKey
import com.fot.core.model.Candle
import com.fot.core.model.InstrumentId
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.autonomous.execution.RegimeClassifier
import com.fot.core.p23.agent.ResearchDesk
import com.fot.core.p23.marketdata.news.NewsList
import com.fot.core.p23.marketdata.sentiment.MyfxbookOutlook
import com.fot.core.p23.marketdata.sentiment.SessionKeeper
import com.fot.core.p23.omega.account.AccountQuestion
import com.fot.core.p23.omega.account.AccountResult
import com.fot.core.p23.omega.research.MarketResearch
import com.fot.core.p23.quant.replay.QuoteFills
import com.fot.core.p23.P23Facade
import com.fot.core.p23.agent.MasterTraderCycleReport
import com.fot.core.p23.agent.MasterTraderOrchestrator
import com.fot.core.p23.agent.MemoryQuery
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryEntry
import com.fot.core.p23.ai.RemoteCallResult
import com.fot.core.p23.marketdata.CrossProviderComparison
import com.fot.core.p23.marketdata.LegacyMarketDataBridge
import com.fot.core.p23.marketdata.RoutedResult
import com.fot.core.p23.omega.chart.ReadingContext
import com.fot.core.p23.omega.dna.SavedSearch
import com.fot.core.p23.omega.dna.SearchStore
import com.fot.core.p23.omega.engine.AccountState
import com.fot.core.p23.qx.mission.MissionBudget
import com.fot.core.p23.qx.mission.MissionForm
import com.fot.core.p23.qx.mission.MissionRunner
import com.fot.core.p23.qx.mission.MissionState
import com.fot.core.p23.qx.mission.MissionStore
import com.fot.core.p23.qx.mission.MissionTurn
import com.fot.core.p23.qx.mission.ResearchMission
import com.fot.core.p23.qx.mission.ofCampaign
import com.fot.core.p23.omega.director.MissionDirector
import com.fot.core.p23.marketdata.catalog.ChartDataset
import com.fot.core.p23.marketdata.catalog.ChartDatasets
import com.fot.core.p23.marketdata.live.LiveSources
import com.fot.core.p23.marketdata.live.LiveSeriesId
import com.fot.core.p23.marketdata.live.LiveSeriesState
import com.fot.core.p23.quant.AdaptiveProfileConfig
import com.fot.core.p23.quant.BacktestVariant
import com.fot.core.p23.quant.FootprintSettingsLibrary
import com.fot.core.p23.quant.InstitutionalReplayDataset
import com.fot.core.p23.quant.ProfileConfig
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.QuantTimeframe
import com.fot.core.p23.quant.SessionCalendar
import com.fot.core.p23.quant.quantTimeframeFor
import com.fot.core.p23.v3.EngineVersions
import com.fot.core.p23.v3.HistoricalValidationEvidence
import com.fot.core.p23.v3.ResearchEvolution
import com.fot.core.p23.v3.ResearchEvolutionReport
import com.fot.core.p23.v3.ResolverContext
import com.fot.core.p23.v3.StreamStateResolver
import com.fot.core.p23.v3.TemplateFamily
import com.fot.core.p23.v3.TemplateIntelligenceResolver
import com.fot.core.p23.v3.TemplateResolutionReport
import com.fot.core.p23.v3.TemplateValidationResult
import com.fot.core.p23.v3.TemplateVersionComparison
import com.fot.core.p23.v3.UnifiedTemplateRegistry
import com.fot.core.p23.v4.ApprovedParameterRange
import com.fot.core.p23.v4.BoundedOptimizationBudget
import com.fot.core.p23.v4.BoundedOptimizationReport
import com.fot.core.p23.v4.BoundedStrategyOptimizer
import com.fot.core.p23.v4.ResearchLoopBudgets
import com.fot.core.p23.v4.V4CycleReport
import com.fot.core.p23.v4.V4CycleRequest
import com.fot.core.p23.v4.V4ResearchLoopReport
import com.fot.core.p23.v4.protocol.ShownTrials
import java.math.BigDecimal
import com.fot.core.strategy.model.OwnerApproval
import com.fot.feature.workspace.terminal.LiveResearch
import com.fot.feature.workspace.terminal.TerminalController
import com.fot.core.autonomous.evolution.ConfirmationPurpose
import com.fot.core.autonomous.evolution.DegradationState
import com.fot.core.autonomous.evolution.HumanConfirmation
import com.fot.core.autonomous.evolution.StrategyReviewSignals
import com.fot.core.autonomous.evolution.StrategySignal
import com.fot.core.charts.activity.ChartActivity
import com.fot.core.p23.v4.V4ReviewCandidateFactory
import com.fot.feature.workspace.terminal.PaperChartOverlay
import com.fot.feature.workspace.terminal.ResearchEvidenceResolver
import com.fot.feature.workspace.terminal.TradeOverlayAdapters
import com.fot.core.charts.overlay.TradeSource
import com.fot.core.p23.agent.knowledge.KnowledgeBrief
import com.fot.core.p23.agent.knowledge.KnowledgePackStore
import com.fot.core.p23.agent.knowledge.KnowledgeQuery
import com.fot.core.p23.agent.knowledge.KnowledgeSearchResult
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.marketdata.catalog.DatasetManifest
import com.fot.core.p23.risk.InstrumentSpec
import com.fot.core.p23.risk.MarketContract
import com.fot.core.p23.risk.SimulationRiskContextModel
import com.fot.core.model.DestinationGroup
import com.fot.core.p23.agent.loop.AgentMarket
import java.io.File
import java.util.Locale

/**
 * The sections of the Research screen, by area. The chart and the settings are no sections, and the conversation
 * with Master AI is a sheet over every screen. Each section resolves to its catalog entry through [destination].
 */
enum class QuantDestination(val label: String, val tag: String, val hub: DestinationGroup, /** What it holds, in the list of sections. */ val about: String) {
    AUTOPILOT("Autopilot", "autopilot", DestinationGroup.RESEARCH, "Your idea, what FOT does with it by itself, and the engines that it found"),
    DISCOVERY("Discovery", "discovery", DestinationGroup.RESEARCH, "Research missions, pattern studies, scans and frozen plans"),
    BACKTEST_LAB("Backtest Lab", "backtest_lab", DestinationGroup.RESEARCH, "Backtest, comparison and walk-forward"),
    STRATEGY_LAB("Strategy Lab", "strategy_lab", DestinationGroup.RESEARCH, "Versions of rules, promotion gates and your approval"),
    TEMPLATE_STUDIO("Template Studio", "template_studio", DestinationGroup.RESEARCH, "Templates for charts and research"),
    PAPER_TRADING("Paper Trading", "paper_trading", DestinationGroup.RESEARCH, "Simulated orders and positions"),
    RESEARCH_DATA("Data", "research_data", DestinationGroup.RESEARCH, "Imports, archive downloads, live candles and data quality"),
    AI_INTELLIGENCE("Command Center", "ai_intelligence", DestinationGroup.MASTER_AI, "The market observer, the AI cycle and the evidence of both"),
    SPECIALISTS("Specialists", "specialists", DestinationGroup.MASTER_AI, "Reports and trace of each specialist"),
    RISK("Risk", "risk", DestinationGroup.MASTER_AI, "The last verdicts of the Risk Engine and what it did not know"),
    KNOWLEDGE("Knowledge", "knowledge", DestinationGroup.MEMORY, "Knowledge packs, own findings and what did not work"),
    SAVED_RESEARCH("Saved Research", "saved_research", DestinationGroup.MEMORY, "Run cards, dossiers and findings"),
    HISTORY_REPORTS("History", "history_reports", DestinationGroup.MEMORY, "Experiments and reports"),
    LEARNING_CENTER("Learning", "learning_center", DestinationGroup.MEMORY, "What each strategy version learned"),
    ;

    val destination: com.fot.core.model.FotDestination?
        get() = com.fot.core.model.FotDestinations.forQuantDestinationTag(tag)

    /** The route of this section, for example `research/discovery`. */
    val route: String get() = "${hub.key}/$tag"

    companion object {
        /** The section a route shows, or null when the route is no section of these screens. */
        fun forRoute(route: String?): QuantDestination? = entries.firstOrNull { it.route == route }
    }
}

/**
 * State holder for the P2.2 Quant OS shell. It wires the pure-Kotlin autonomous core to the
 * shared P2.1 chart terminal and persists experiments, learning records, strategy versions,
 * template OS state and the simulated paper session under files/fot/p2.2/.
 *
 * All capabilities are synthetic research and simulated paper trading only. Nothing here can
 * submit a real order, promote a strategy without explicit human approval, or label synthetic
 * data as LIVE.
 */
class AutonomousController(
    filesDir: File,
    val terminal: TerminalController,
    private val nowMs: () -> Long = { terminal.marketNowMs() },
    private val persist: Boolean = true,
    /** Transport of the dataset archive download; created only when the owner starts one. */
    private val archiveTransport: () -> com.fot.core.p23.marketdata.fetch.DownloadTransport = { com.fot.core.p23.marketdata.fetch.OkHttpDownloadTransport() },
    /** Transport of the live feed; created only when the owner uses live data. */
    liveTransport: () -> com.fot.core.p23.marketdata.fetch.DownloadTransport = { com.fot.core.p23.marketdata.fetch.OkHttpDownloadTransport() },
    bridgeTransport: () -> com.fot.core.p23.marketdata.fetch.DownloadTransport = { com.fot.core.p23.marketdata.live.LoopbackTransport() },
    jforexHooks: JForexInApp.Hooks = JForexInApp.Hooks(),
    /** The stream of trades and book changes, or null to ask the exchange for them. */
    marketStream: ((com.fot.core.model.Instrument) -> com.fot.core.p23.marketdata.live.BinanceStream)? = null,
    /** Where the session of the site with positions of small traders is kept. The app gives an encrypted place. */
    siteSession: SessionKeeper = SessionInMemory(),
) {
    private val home: File = filesDir
    private val dir: File = File(filesDir, "p2.2").apply { if (persist) mkdirs() }

    /** When long research waits for the phone, and how much storage market data may take. */
    val power: ResearchPower = ResearchPower(if (persist) File(dir, "power.json") else null)

    /** Shows running research on the chart while it runs, and keeps the steps of each run. */
    val research: LiveResearch = LiveResearch(if (persist) File(dir, "ai-visual.json") else null, if (persist) File(dir, "research-journal") else null)
        .also { it.openMarket = ::showResearchMarket; it.mayShow = ::researchDestination }
    private val labRuns = java.util.concurrent.atomic.AtomicInteger()

    val experimentStore: ImmutableExperimentStore = ImmutableExperimentStore(if (persist) File(dir, "experiments.json") else null, nowMs)
    val learningStore: LearningStore = LearningStore(if (persist) File(dir, "learning.json") else null, nowMs)
    val versionStore: StrategyVersionStore = StrategyVersionStore(if (persist) File(dir, "strategy_versions.json") else null, nowMs)
    val templateOs: TemplateOsService = TemplateOsService(terminal.templateRepo, if (persist) File(dir, "template_os.json") else null, nowMs)
    /** V3 unified registry over native adapters; only archive metadata is stored in its own v3/ file. */
    val unifiedTemplates: UnifiedTemplateRegistry = UnifiedTemplateRegistry(
        repository = terminal.templateRepo,
        templateOs = templateOs,
        metadataFile = if (persist) File(dir, "v3/template_metadata.properties") else null,
    )
    val templateResolver: TemplateIntelligenceResolver = TemplateIntelligenceResolver()
    /** Legacy single-session file kept read-only for migration; new/updated sessions use per-symbol/timeframe files. */
    val paperStore: PaperTradingStore = PaperTradingStore(if (persist) File(dir, "paper_session.json") else null)
    private val paperArchiveStores = HashMap<String, PaperTradingStore>()
    private var activePaperStore: PaperTradingStore? = null

    val orchestrator: AutonomousOrchestrator = AutonomousOrchestrator(
        clock = nowMs,
        hypothesisEngine = HypothesisEngine(experimentStore, nowMs),
        learningStore = learningStore,
        versionStore = versionStore,
        templateOs = templateOs,
    )

    /**
     * V5 H01 historical dataset catalog (`files/fot/datasets/v1/`). A dataset whose fingerprint an
     * experiment record cites cannot be quarantined. Null when persistence is disabled.
     */
    val datasetCatalog: com.fot.core.p23.marketdata.catalog.FileDatasetCatalog? =
        if (persist) {
            com.fot.core.p23.marketdata.catalog.FileDatasetCatalog(
                root = File(filesDir, "datasets"),
                isCited = { id -> datasetIsCited(id) },
                limitBytes = { power.rules.maxDatasetBytes },
                keepFreeBytes = com.fot.core.p23.qx.mission.PowerRules.MIN_FREE_BYTES,
            )
        } else {
            null
        }

    /** Bid and ask of imported tick files, unchanged. Null when persistence is disabled. */
    val quoteArchive: com.fot.core.p23.marketdata.quotes.QuoteArchive? = if (persist) com.fot.core.p23.marketdata.quotes.QuoteArchive(File(filesDir, "quotes")) else null

    /** What the last file import did with bid and ask; null when the file held none. */
    var lastQuotes: com.fot.core.p23.marketdata.quotes.QuoteSave? by mutableStateOf(null)
        private set

    /** Latest file-import outcome shown by the Research & Data import entry (V5 H01). */
    var lastDatasetImport: com.fot.core.p23.marketdata.catalog.ImportResult? by mutableStateOf(null)
        private set

    /** What became of the last dataset with two markets. */
    var lastSideBySide: com.fot.core.p23.marketdata.catalog.ImportResult? by mutableStateOf(null)
        private set
    var sideBySideRunning: Boolean by mutableStateOf(false)
        private set

    /** Live candles for the chart and the research roles. Off until the owner switches it on. */
    val live: LiveFeedController = LiveFeedController(terminal, liveTransport, ::publish, ::followLive, bridgeTransport, if (persist) File(dir, "jforex") else null, liveTransport, jforexHooks)

    /** Up to ten strategies on paper at the same time. */
    val desk: DeskController = DeskController(if (persist) File(dir, "desk") else null, this)

    /** Messages of the phone while the app is closed. Off until the owner switches them on. */
    val alerts: OwnerAlerts = OwnerAlerts(if (persist) File(dir, "alerts.json") else null, this)

    /** The paper orders of the owner, with their limits and the stop button. */
    val orders: OrdersController = OrdersController(if (persist) File(dir, "orders") else null, this).also { o -> live.held = o::holds }

    /** Announcements that the owner wrote down or read from a file. */
    val news: NewsController = NewsController(if (persist) File(dir, NewsList.FILE_NAME) else null, terminal::realNowMs, ::publish)

    /** How the members of a trading site stand. Nothing is asked before the owner signs in there. */
    val crowd: CrowdController = CrowdController(if (persist) File(dir, MyfxbookOutlook.FILE_NAME) else null, liveTransport, siteSession, terminal::realNowMs, ::publish)

    /** Positions of large traders. Off until the owner switches it on. */
    val positions: PositionsController = PositionsController(if (persist) File(dir, com.fot.core.p23.marketdata.positions.CftcPositions.FILE_NAME) else null, liveTransport, ::publish)

    /** Single trades and the order book of the live market on the chart. */
    val trades: TradeFlowController = TradeFlowController({ terminal.liveOnChart()?.takeUnless { LiveSources.isJForex(it.instrument) } }, { live.provider }, ::publish, openStream = marketStream)

    /** What the open paper positions, or the live markets, risk together. */
    val portfolio: PortfolioController = PortfolioController({ live.settings.instruments }, ::openLivePositions, ::shownPastMs, { market, days, asOf -> live.lastBars(market, Timeframe.D1, days, asOf) }, ::publish)

    private val archiveDir = File(filesDir, "archive-download")
    private val importDir = File(filesDir, "dataset-import")
    private val archiveCancelled = java.util.concurrent.atomic.AtomicBoolean(false)
    private val archiveRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Progress of a running archive download, or null. */
    var archiveProgress: com.fot.core.p23.marketdata.fetch.BinanceArchiveProgress? by mutableStateOf(null)
        private set
    var lastArchiveOutcome: com.fot.core.p23.marketdata.fetch.BinanceArchiveOutcome? by mutableStateOf(null)
        private set

    /** The download that was cancelled, failed or killed with the app; its verified months are kept. */
    var unfinishedArchive: com.fot.core.p23.marketdata.fetch.BinanceArchiveRequest? by mutableStateOf(archive()?.unfinished())
        private set

    private fun archive(transport: com.fot.core.p23.marketdata.fetch.DownloadTransport? = null): com.fot.core.p23.marketdata.fetch.BinanceArchive? {
        val catalog = datasetCatalog ?: return null
        val unused = com.fot.core.p23.marketdata.fetch.DownloadTransport { throw java.io.IOException("No transport.") }
        return com.fot.core.p23.marketdata.fetch.BinanceArchive(archiveDir, catalog, transport ?: unused)
    }

    /**
     * Downloads and imports [request] on its own thread, so other work stays available and leaving the
     * screen does not stop it. One download runs at a time; false when one is running already.
     */
    fun startArchiveDownload(request: com.fot.core.p23.marketdata.fetch.BinanceArchiveRequest): Boolean {
        if (!archiveRunning.compareAndSet(false, true)) return false
        archiveCancelled.set(false)
        suggestedDownload = null
        archiveProgress = com.fot.core.p23.marketdata.fetch.BinanceArchiveProgress(0, 0, "Starting")
        lastArchiveOutcome = null
        kotlin.concurrent.thread(name = "fot-archive", isDaemon = true) {
            val outcome = runCatching {
                archive(archiveTransport())?.run(request, archiveCancelled::get) { p -> publish { if (archiveRunning.get()) archiveProgress = p } }
                    ?: com.fot.core.p23.marketdata.fetch.BinanceArchiveOutcome.Failed("STORAGE_DISABLED", "Dataset storage is disabled in this build.", resumable = false)
            }.getOrElse {
                com.fot.core.p23.marketdata.fetch.BinanceArchiveOutcome.Failed("DOWNLOAD_FAILED", "The download stopped: ${it.javaClass.simpleName}.", resumable = true)
            }
            val unfinished = archive()?.unfinished()
            archiveRunning.set(false)
            publish {
                archiveProgress = null
                lastArchiveOutcome = outcome
                unfinishedArchive = unfinished
                if (outcome is com.fot.core.p23.marketdata.fetch.BinanceArchiveOutcome.Imported) lastDatasetImport = outcome.result
                revision++
            }
        }
        return true
    }

    /** Stops the running download at the next block. The files already received are kept. */
    fun cancelArchiveDownload() = archiveCancelled.set(true)

    private val brokerHistoryCancelled = java.util.concurrent.atomic.AtomicBoolean(false)
    private val brokerHistoryRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Progress of past bars of a broker that are being kept for research, or null. */
    var brokerHistoryProgress: com.fot.core.p23.marketdata.live.BrokerHistory.Progress? by mutableStateOf(null)
        private set
    var lastBrokerHistory: com.fot.core.p23.marketdata.live.BrokerHistory.Outcome? by mutableStateOf(null)
        private set

    /**
     * Keeps the bars of the last [days] of a live market of a connected broker as a dataset, so that missions, scans and
     * backtests can use them. One at a time; false when one is running or the market has no connected source.
     */
    fun startBrokerHistory(instrument: com.fot.core.model.Instrument, timeframe: Timeframe, days: Int): Boolean {
        val catalog = datasetCatalog ?: run { lastBrokerHistory = com.fot.core.p23.marketdata.live.BrokerHistory.Outcome.Failed("STORAGE_DISABLED", "Dataset storage is disabled in this build."); return false }
        if (!live.settings.activeFor(instrument)) { lastBrokerHistory = com.fot.core.p23.marketdata.live.BrokerHistory.Outcome.Failed("NOT_CONNECTED", "${instrument.displayName} has no connected source. Connect it first."); return false }
        if (!brokerHistoryRunning.compareAndSet(false, true)) return false
        brokerHistoryCancelled.set(false)
        lastBrokerHistory = null
        brokerHistoryProgress = com.fot.core.p23.marketdata.live.BrokerHistory.Progress(0, 0)
        kotlin.concurrent.thread(name = "fot-broker-history", isDaemon = true) {
            val outcome = runCatching {
                val source = live.sourceFor(instrument)
                val now = live.askedNow(instrument) ?: terminal.realNowMs()
                com.fot.core.p23.marketdata.live.BrokerHistory(catalog, importDir, terminal::realNowMs).save(source, instrument, timeframe, now - days * 86_400_000L, now, brokerHistoryCancelled::get) { p ->
                    publish { if (brokerHistoryRunning.get()) brokerHistoryProgress = p }
                }
            }.getOrElse { com.fot.core.p23.marketdata.live.BrokerHistory.Outcome.Failed("DOWNLOAD_FAILED", "The bars could not be kept: ${it.javaClass.simpleName}.") }
            brokerHistoryRunning.set(false)
            publish {
                brokerHistoryProgress = null
                lastBrokerHistory = outcome
                if (outcome is com.fot.core.p23.marketdata.live.BrokerHistory.Outcome.Saved) lastDatasetImport = outcome.result
                revision++
            }
        }
        return true
    }

    fun cancelBrokerHistory() = brokerHistoryCancelled.set(true)

    // ------------------------------------------------------------------ past bars that FOT downloads by itself

    /** What the automatic download of past bars does now or did last, in one sentence. */
    var autoHistoryNote: String? by mutableStateOf(null)
        private set

    /** Missions that FOT downloaded bars for in this session. A mission that still finds none is not downloaded for again. */
    private val autoFetched: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    /** What FOT does for [need]: use stored bars, download them, or say why it cannot. Reads the catalog. */
    internal fun historyPlan(need: com.fot.core.p23.marketdata.live.AutoHistory.Need): com.fot.core.p23.marketdata.live.AutoHistory.Plan =
        com.fot.core.p23.marketdata.live.AutoHistory.plan(need, datasetCatalog?.list().orEmpty(), live::historyReady, terminal.realNowMs(), live.offered())

    /**
     * Downloads [plan] and waits for it, so never on the main thread. It shares the one download of past bars with the form
     * of Research data. [instrument] is the market of the chart when it is known; otherwise the broker is asked for it.
     */
    internal fun fetchHistory(plan: com.fot.core.p23.marketdata.live.AutoHistory.Plan.Fetch, instrument: com.fot.core.model.Instrument? = null): com.fot.core.p23.marketdata.live.BrokerHistory.Outcome {
        val catalog = datasetCatalog ?: return com.fot.core.p23.marketdata.live.BrokerHistory.Outcome.Failed("STORAGE_DISABLED", "Dataset storage is disabled in this build.")
        if (!brokerHistoryRunning.compareAndSet(false, true)) return com.fot.core.p23.marketdata.live.BrokerHistory.Outcome.Failed("BUSY", "Another download of past bars is running. Try again when it is done.")
        brokerHistoryCancelled.set(false)
        val what = "${plan.symbol} ${plan.timeframe.label}, ${plan.days} days, from ${plan.broker.label}" + if (plan.shortened) " (the most that one dataset holds)" else ""
        publish { lastBrokerHistory = null; brokerHistoryProgress = com.fot.core.p23.marketdata.live.BrokerHistory.Progress(0, 0); autoHistoryNote = "Downloading $what." }
        val outcome = runCatching {
            val source = live.historySource(plan.broker)
            val market = instrument ?: when (val got = source.lookup(plan.symbol)) {
                is ProviderResult.Success -> got.value
                is ProviderResult.Failure -> return@runCatching com.fot.core.p23.marketdata.live.BrokerHistory.Outcome.Failed(got.code, "${plan.symbol}: ${got.message}")
            }
            com.fot.core.p23.marketdata.live.BrokerHistory(catalog, importDir, terminal::realNowMs).save(source, market, plan.timeframe, plan.fromMs, plan.toMs, brokerHistoryCancelled::get) { p ->
                publish { if (brokerHistoryRunning.get()) brokerHistoryProgress = p }
            }
        }.getOrElse { com.fot.core.p23.marketdata.live.BrokerHistory.Outcome.Failed("DOWNLOAD_FAILED", "The bars could not be kept: ${it.javaClass.simpleName}.") }
        brokerHistoryRunning.set(false)
        publish {
            brokerHistoryProgress = null
            lastBrokerHistory = outcome
            autoHistoryNote = when (outcome) {
                is com.fot.core.p23.marketdata.live.BrokerHistory.Outcome.Saved -> when (val r = outcome.result) {
                    is com.fot.core.p23.marketdata.catalog.ImportResult.Success -> "Saved ${outcome.bars} bars of $what."
                    is com.fot.core.p23.marketdata.catalog.ImportResult.Rejected -> "The bars of $what were not saved: ${r.message}"
                }
                is com.fot.core.p23.marketdata.live.BrokerHistory.Outcome.Failed -> "$what: ${outcome.message}"
            }
            if (outcome is com.fot.core.p23.marketdata.live.BrokerHistory.Outcome.Saved) lastDatasetImport = outcome.result
            revision++
        }
        return outcome
    }

    /** The dataset that a download saved, or null. */
    private fun com.fot.core.p23.marketdata.live.BrokerHistory.Outcome.savedId(): String? =
        ((this as? com.fot.core.p23.marketdata.live.BrokerHistory.Outcome.Saved)?.result as? com.fot.core.p23.marketdata.catalog.ImportResult.Success)?.manifest?.datasetId

    /** What a mission that found no bars needs, from its instruction: its market at its broker, its bars and its days. */
    private fun missionNeed(m: ResearchMission): com.fot.core.p23.marketdata.live.AutoHistory.Need? {
        val g = m.goal
        val symbol = com.fot.core.p23.marketdata.live.AutoHistory.symbolFor(g.symbols, g::matches, live.offered()) ?: return null
        val timeframe = g.timeframe ?: Timeframe.H1
        return com.fot.core.p23.marketdata.live.AutoHistory.Need(symbol, timeframe, g.days ?: com.fot.core.p23.marketdata.live.AutoHistory.defaultDays(timeframe))
    }

    /** True when a mission stopped only because no dataset of its market exists, and the owner chose none. */
    private fun starved(m: ResearchMission) = m.state == MissionState.NEEDS_DATA && m.data == null && m.datasetId.isEmpty()

    /**
     * Downloads the bars that mission [m] lacks, once in this session, and waits. True when a dataset was saved, so the mission
     * can go on. When the source is not connected, the note says what to do, and the mission goes on by itself after the login.
     */
    private fun fetchForMission(m: ResearchMission): Boolean {
        if (!live.settings.autoHistory || !starved(m) || m.id in autoFetched) return false
        val need = missionNeed(m) ?: return false
        return when (val plan = historyPlan(need)) {
            is com.fot.core.p23.marketdata.live.AutoHistory.Plan.Fetch -> {
                if (!autoFetched.add(m.id)) return false
                val saved = fetchHistory(plan).savedId() != null
                // A failed attempt must not disable explicit retries or a later reconnect.
                if (!saved) autoFetched.remove(m.id)
                saved
            }
            is com.fot.core.p23.marketdata.live.AutoHistory.Plan.Blocked -> { publish { autoHistoryNote = plan.reason }; false }
            // Stored bars that the mission did not take are refused by its own checks; another download would not change that.
            is com.fot.core.p23.marketdata.live.AutoHistory.Plan.Stored -> false
        }
    }

    /** What the data center brings up to date now, such as "2 of 8: EURUSD", or null. */
    var historyBatch: String? by mutableStateOf(null)
        private set
    private val batchRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    /** The pairs that the data center shows, by group, how many match its search, and how many FOT knows in all. */
    internal data class CenterPairs(val groups: List<Pair<String, List<String>>>, val matching: Int, val total: Int) {
        val shown: Int get() = groups.sumOf { it.second.size }
    }

    /**
     * The pairs of the data center, as in the directory of FoxTrader: without [search], what is followed, the directory of
     * Dukascopy, the main pairs of Binance and what is stored; with it, every pair that FOT knows, the lists of the brokers
     * included, whose symbol, name or other name holds it ("gold", "nas", "jpy", "dax").
     */
    internal fun dataCenterPairs(search: String = "", datasets: List<com.fot.core.p23.marketdata.catalog.DatasetManifest> = storedDatasets()): CenterPairs {
        val plain = { s: String -> s.uppercase().filter { it.isLetterOrDigit() } }
        val stored = datasets.filter { !it.isSynthetic && it.resolution.timeframe != null }.map { it.instrument.substringAfterLast(':') }
        val base = (live.settings.instruments.map(com.fot.core.p23.marketdata.live.Brokers::symbolAt) + com.fot.core.p23.marketdata.live.Brokers.DUKASCOPY_DIRECTORY.map { it.symbol } +
            com.fot.core.p23.marketdata.live.Brokers.main(com.fot.core.p23.marketdata.live.Broker.BINANCE) + stored).map { it.uppercase() }.distinctBy(plain)
        val all = (base + live.offered().values.flatten().map { it.uppercase() }).distinctBy(plain)
        val wanted = search.trim().uppercase()
        val found = if (wanted.isEmpty()) base else all.filter { symbol ->
            val known = com.fot.core.p23.marketdata.live.Brokers.dukascopy(symbol)
            plain(wanted).let { q -> q.isNotEmpty() && (q in plain(symbol) || known != null && (q in plain(known.short) || known.aliases.any { q in plain(it) })) } ||
                known != null && wanted in known.name.uppercase()
        }
        val shown = found.take(MAX_FOUND_PAIRS)
        return CenterPairs(shown.groupBy(::pairGroup).toList().sortedBy { PAIR_GROUPS.indexOf(it.first) }, found.size, all.size)
    }

    /** Every dataset of the catalog. Reads the storage of the phone, so a screen reads it once per [revision]. */
    internal fun storedDatasets(): List<com.fot.core.p23.marketdata.catalog.DatasetManifest> = datasetCatalog?.list().orEmpty()

    /** The longest stored history of [symbol] with [timeframe] bars that tests use, or null. Reads the catalog. */
    fun storedHistory(symbol: String, timeframe: Timeframe): com.fot.core.p23.marketdata.catalog.DatasetManifest? =
        com.fot.core.p23.marketdata.live.AutoHistory.best(symbol, timeframe, datasetCatalog?.list().orEmpty())

    /**
     * Brings the history of [symbols] with [timeframe] bars up to date, one pair after another, on its own thread. A stored
     * history that is long and fresh enough is kept. False when it is running already.
     */
    fun updateHistory(symbols: List<String>, timeframe: Timeframe): Boolean {
        if (symbols.isEmpty() || !batchRunning.compareAndSet(false, true)) return false
        brokerHistoryCancelled.set(false)
        historyBatch = "1 of ${symbols.size}: ${symbols.first()}"
        kotlin.concurrent.thread(name = "fot-data-center", isDaemon = true) {
            var current = 0
            val saved = ArrayList<String>()
            val missed = LinkedHashMap<String, MutableList<String>>()
            try {
                for ((i, symbol) in symbols.withIndex()) {
                    if (brokerHistoryCancelled.get()) break
                    publish { historyBatch = "${i + 1} of ${symbols.size}: $symbol" }
                    val need = com.fot.core.p23.marketdata.live.AutoHistory.Need(symbol, timeframe, com.fot.core.p23.marketdata.live.AutoHistory.defaultDays(timeframe))
                    when (val plan = historyPlan(need)) {
                        is com.fot.core.p23.marketdata.live.AutoHistory.Plan.Stored -> current++
                        is com.fot.core.p23.marketdata.live.AutoHistory.Plan.Fetch -> fetchHistory(plan).let { o -> if (o.savedId() != null) saved += symbol else missed.getOrPut((o as? com.fot.core.p23.marketdata.live.BrokerHistory.Outcome.Failed)?.message ?: "The bars were not saved.") { ArrayList() } += symbol }
                        // The pairs of one reason share one sentence, so the reason loses its pair.
                        is com.fot.core.p23.marketdata.live.AutoHistory.Plan.Blocked -> com.fot.core.p23.marketdata.live.AutoHistory.shown(symbol).let { name ->
                            missed.getOrPut(plan.reason.replace(" of $name", "").replace(" for $name", "")) { ArrayList() } += symbol
                        }
                    }
                }
            } finally {
                batchRunning.set(false)
                val text = listOfNotNull(
                    "${timeframe.label}: ${saved.size} downloaded, $current up to date already.",
                    saved.takeIf { it.isNotEmpty() }?.joinToString(prefix = "Downloaded: ", postfix = "."),
                    *missed.map { (why, which) -> "${which.joinToString()}: $why" }.toTypedArray(),
                    "Stopped.".takeIf { brokerHistoryCancelled.get() },
                ).joinToString(" ")
                publish { historyBatch = null; autoHistoryNote = text; revision++ }
            }
        }
        return true
    }

    /** After a login: the first mission that waits for bars of [broker] gets them and goes on. */
    private fun sourceReady(broker: com.fot.core.p23.marketdata.live.Broker) {
        if (!live.settings.autoHistory) return
        val ask = missionModel ?: ownerModel ?: return
        val waiting = missions.firstOrNull { starved(it) && it.id !in autoFetched && missionNeed(it)?.let { n -> com.fot.core.p23.marketdata.live.AutoHistory.brokerFor(n.symbol, live.offered()) } == broker } ?: return
        kotlin.concurrent.thread(name = "fot-auto-history", isDaemon = true) {
            if (missionToken.get() == null && fetchForMission(waiting)) continueMission(waiting.id, ask, byOwner = false)
        }
    }

    /** Deletes the kept files of an unfinished download. Ignored while one is running. */
    fun discardArchiveDownload() {
        if (archiveRunning.get()) return
        archive()?.discard()
        unfinishedArchive = null
        lastArchiveOutcome = null
    }

    private fun datasetIsCited(datasetId: String): Boolean {
        val fingerprint = datasetCatalog?.get(datasetId)?.fingerprint ?: return false
        return experimentStore.all().any { record -> record.datasets.any { it.dataFingerprint == fingerprint } }
    }

    /**
     * Imports a CSV, a Parquet file, or a ZIP with CSV, BI5 or one Parquet file, through the V5 H01 pipeline. Runs on the caller's (background) thread; the
     * result is published to [lastDatasetImport]. Nothing is registered unless the import succeeds.
     */
    fun importDataset(
        open: () -> java.io.InputStream?,
        sizeBytes: Long?,
        request: com.fot.core.p23.marketdata.catalog.CsvImportRequest,
    ): com.fot.core.p23.marketdata.catalog.ImportResult {
        val catalog = datasetCatalog
        var quotes: com.fot.core.p23.marketdata.quotes.QuoteSave? = null
        val result = if (catalog == null) {
            com.fot.core.p23.marketdata.catalog.ImportResult.Rejected("STORAGE_DISABLED", "Dataset storage is disabled in this build.")
        } else {
            val stream = open()
            if (stream == null) {
                com.fot.core.p23.marketdata.catalog.ImportResult.Rejected("NOT_READABLE", "The selected file could not be opened.")
            } else {
                val importer = com.fot.core.p23.marketdata.catalog.DatasetFileImporter(catalog, importDir, quotes = quoteArchive)
                stream.use { importer.import(it, request, sizeBytes) }.also { quotes = importer.savedQuotes }
            }
        }
        publish {
            lastDatasetImport = result
            lastQuotes = quotes
            revision++
        }
        return result
    }

    /** Makes a dataset of [firstId] with the bars of [otherId] beside it. Not for the main thread. */
    fun putSideBySide(firstId: String, otherId: String): com.fot.core.p23.marketdata.catalog.ImportResult {
        val catalog = datasetCatalog ?: return com.fot.core.p23.marketdata.catalog.ImportResult.Rejected("STORAGE_DISABLED", "Dataset storage is disabled in this build.")
        publish { sideBySideRunning = true; lastSideBySide = null }
        var result: com.fot.core.p23.marketdata.catalog.ImportResult = com.fot.core.p23.marketdata.catalog.ImportResult.Rejected("FAILED", "The dataset could not be made.")
        try {
            result = com.fot.core.p23.marketdata.catalog.SideBySide(catalog).make(firstId, otherId)
        } finally {
            publish { sideBySideRunning = false; lastSideBySide = result; revision++ }
        }
        return result
    }

    /** P2.3 integration facade: canonical router, AI gateway client/budget/audit, tools, run cards and research memory. */
    /** The screens around the chart. Set by the app; without them Master AI can open only the plain chart. */
    var institutional: InstitutionalTerminalController? = null
    /** The backup of everything the app stored. Set by the app. */
    var backups: BackupController? = null
    internal val chartControl = TerminalChartControl(this)

    val p23Facade: P23Facade = P23Facade(
        filesDir = filesDir,
        nowMs = nowMs,
        persist = persist,
        syntheticSeries = { symbol, timeframe, limit ->
            // A real instrument is refused by the demo feed, so this source stays empty for it.
            val instrument = terminal.instruments.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }
                ?: com.fot.core.model.Instrument(
                    id = InstrumentId(symbol),
                    symbol = symbol,
                    displayName = symbol,
                    assetClass = com.fot.core.model.InstrumentClassifier.classify(symbol),
                    quoteCurrency = "USD",
                    pricePrecision = 2,
                    tickSize = 0.01,
                )
            runCatching { terminal.marketData.loadDemoSeries(instrument, timeframe, limit).candles }.getOrDefault(emptyList())
        },
    ).also { facade ->
        facade.toolBackend.currentSeries = { activeSeries() }
        facade.toolBackend.drawings = object : com.fot.core.p23.agent.ChartDrawings {
            override fun add(drawing: com.fot.core.charts.drawing.DrawingObject) = onMain { terminal.addDrawing(terminal.state.activePaneIndex, drawing.copy(symbol = terminal.symbolOf(terminal.state.activePane()))) }
            override fun remove(id: String) = onMain { terminal.deleteDrawing(terminal.state.activePaneIndex, id) }
            override fun own() = onMain { terminal.drawingObjects(terminal.state.activePaneIndex).filter { it.id.startsWith(com.fot.core.p23.agent.ChartDrawingTools.PREFIX) } }
        }
        facade.toolBackend.chart = chartControl
        facade.toolBackend.research = if (persist) researchDesk() else null
        facade.toolBackend.reading = { onMain(::marketContext) }
        facade.toolBackend.snrz = { onMain { terminal.snrzRequest(hidden = true) } }
        terminal.readings.context = ::readingContext
        terminal.readings.trades = trades
        terminal.readings.reader.judge = facade.exams::judge
        // Asked on the thread of the reader. The list is read from the storage once.
        val speakers = com.fot.core.p23.omega.found.FoundSpeakers { foundEngines?.all().orEmpty() }
        terminal.readings.reader.found = speakers::of
        facade.toolBackend.found = speakers::of
        terminal.readings.costsPct = { price -> com.fot.core.p23.omega.exam.ExamDesk.roundTripPct(chartCosts(), price) }
        terminal.readings.costLimitPct = { orders.view?.limits?.costOfRiskPct }
        // Tools run on their own thread; this must not take the lock of the controller.
        facade.toolBackend.levelForecast = ::levelForecast
        facade.toolBackend.realClock = terminal::realNowMs
        facade.toolBackend.history = { series, count -> scenarios.history(series, count) }
        facade.toolBackend.positions = positions::read
        facade.toolBackend.quotes = quoteArchive?.let { com.fot.core.p23.quant.replay.QuoteFills(it) }
        facade.toolBackend.portfolio = portfolio::read
        facade.toolBackend.tradeFlow = trades::read
        facade.toolBackend.orderBook = trades::book
        facade.toolBackend.contract = ::contractFor
        facade.toolBackend.developmentLimit = { id -> if (persist) qxPlanStore?.developmentLimit(id) else Long.MAX_VALUE }
        facade.toolBackend.trials = { qxTrials }
        facade.toolBackend.paperPositionSummary = {
            paperEngine?.summary()?.let { s ->
                "Simulated paper session ${s.symbol} ${s.strategyId}: decisions=${s.decisionsCount}, orders=${s.ordersCount}, closed=${s.closedTradeCount}, equity=${"%.2f".format(Locale.ROOT, s.equity)}. Simulated only."
            } ?: "No simulated paper session loaded."
        }
        // V4 risk bridge reads only the active simulated paper session summary; missing session fails closed to UNKNOWN.
        facade.toolBackend.activePaperSummary = { paperEngine?.summary() }
        facade.toolBackend.hypotheses = com.fot.core.p23.agent.StoredHypotheses(orchestrator, ::chartCosts, nowMs)
        facade.toolBackend.templateDrafts = object : com.fot.core.p23.agent.TemplateDrafts {
            override fun base(id: String?) = onMain { templateOs.find(id ?: terminal.state.templateId) ?: if (id == null) templateOs.defaultTemplate() else null }
            override fun open() = onMain { templateOs.aiDrafts() }
            override fun store(draft: com.fot.core.autonomous.template.AiTemplateDraft) = onMain { templateOs.storeAiDraft(draft).also { revision++ } }
        }
        facade.toolBackend.paperOrders = object : com.fot.core.p23.agent.PaperOrders {
            override fun exit(positionId: String, reason: String) = paperClose(reason, positionId)
            override fun cancel(orderId: String, reason: String) = paperCancel(reason, orderId)
        }
        orchestrator.onTried = { series, strategies, hypotheses -> countShown(series, strategies, hypotheses) }
        terminal.onStrategiesTried = { strategies -> ShownTrials.count(qxTrials, activeSeries(), strategies) }
        facade.toolBackend.templateEvaluations = { orchestrator.latestTemplateEvaluations }
        facade.toolBackend.learningSummary = {
            "${learningStore.allRecords().size} learning record(s), ${learningStore.allResults().size} stored experiment result(s)."
        }
    }

    /** Autonomous Master Trader: observe, validate, research, critic, separate confidence, deterministic Risk Engine, paper decision, Run Card, memory. */
    val masterTrader: MasterTraderOrchestrator = MasterTraderOrchestrator(
        facade = p23Facade,
        orchestrator = orchestrator,
        nowMs = nowMs,
        paperTradingEnabled = { p23Facade.config.paperTradingEnabled },
        templateId = terminal.state.templateId,
        templateVersion = "v1",
        criticGateEnabled = true,
    )

    var revision: Int by mutableStateOf(0)
        internal set
    var message: String? by mutableStateOf(null)
        private set
    var destination: QuantDestination by mutableStateOf(QuantDestination.AI_INTELLIGENCE)
        private set

    /** The section that was open last, so that Research opens where it was left. */
    var lastSection: QuantDestination = QuantDestination.AUTOPILOT
        private set
    var selectedTemplateId: String by mutableStateOf(terminal.state.templateId)
        private set
    var latestBacktest: BacktestLabReport? by mutableStateOf(null)
        private set
    var latestComparison: List<StrategyComparisonRow> by mutableStateOf(emptyList())
        private set
    var latestWalkForward: WalkForwardOptimizationReport? by mutableStateOf(null)
        private set
    var latestExport: String? by mutableStateOf(null)
        private set
    var paperEngine: PaperTradingEngine? by mutableStateOf(null)
        private set

    init {
        // V5 C03: the chart reads research items for annotation evidence and the paper engine's position and
        // trades for its overlays. Both are read-only suppliers over the existing stores and engine output.
        terminal.evidenceResolver = ResearchEvidenceResolver(
            runCards = { p23Facade.runCards() },
            experiments = { experimentStore.all() },
            hypotheses = { orchestrator.hypothesisQueue() },
            ledgerClaim = { id -> p23Facade.memoryStore.findById(id) },
        )
        terminal.activity = ::activity
        live.onSourceReady = ::sourceReady
        terminal.paperOverlaySource = { symbol, timeframeLabel ->
            paperEngine?.snapshot()?.takeIf { it.symbol == symbol && it.timeframeLabel == timeframeLabel }?.let { snap ->
                PaperChartOverlay(
                    position = snap.position?.let { TradeOverlayAdapters.position(it) },
                    openTrade = snap.position?.let { TradeOverlayAdapters.openPaperTrade(it) },
                    closedTrades = snap.closedTrades.map { TradeOverlayAdapters.fromSimulated(it.trade, TradeSource.PAPER) },
                )
            }
        }
        terminal.ruleLayerSource = ::ruleLayerFor
        terminal.olderBarsSource = live::loadOlder
        terminal.datasetPart = { id, asOfMs ->
            worker.execute { loadChartDataset(id, open = false, untilMs = asOfMs?.let { chartPartEnd(id, it) }) { asOfMs?.let(terminal::replayUntil) } }
        }
    }
    var latestMasterReport: MasterTraderCycleReport? by mutableStateOf(null)
        private set

    // V4 Agent Intelligence state (views live inside the existing AI_INTELLIGENCE destination).
    var latestV4Report: V4CycleReport? by mutableStateOf(null)
        private set
    var latestV4LoopReport: V4ResearchLoopReport? by mutableStateOf(null)
        private set
    var latestV4OptimizerReport: BoundedOptimizationReport? by mutableStateOf(null)
        private set
    var v4TimelineFilter: String by mutableStateOf("ALL")
        private set
    var v4TraceFilter: String by mutableStateOf("ALL")
        private set
    var v4SpecialistFilter: String by mutableStateOf("ALL")
        private set
    var v4MemoryCategoryFilter: String by mutableStateOf("ALL")
        private set
    var v4MemorySymbolFilter: String by mutableStateOf("ALL")
        private set
    var v4MemoryTimeframeFilter: String by mutableStateOf("ALL")
        private set
    var v4MemoryRegimeFilter: String by mutableStateOf("ALL")
        private set
    var v4MemoryStrategyFilter: String by mutableStateOf("ALL")
        private set
    var v4MemoryVerificationFilter: String by mutableStateOf("ALL")
        private set
    var v4MemoryTextFilter: String by mutableStateOf("")
        private set
    var v4MemorySearchResult: List<ResearchMemoryEntry> by mutableStateOf(emptyList())
        private set

    // V3 Template Studio / resolver state
    var v3SelectedTemplateId: String? by mutableStateOf(null)
        private set
    var v3FamilyFilter: TemplateFamily? by mutableStateOf(null)
        private set
    var v3MarketFilter: QuantMarketType? by mutableStateOf(null)
        private set
    var v3Resolution: TemplateResolutionReport? by mutableStateOf(null)
        private set
    var v3Validation: TemplateValidationResult? by mutableStateOf(null)
        private set
    var v3CompareText: String? by mutableStateOf(null)
        private set
    var v3ResearchReport: ResearchEvolutionReport? by mutableStateOf(null)
        private set

    // ------------------------------------------------------------------ main-thread UI state

    private val mainHandler: Handler? by lazy {
        runCatching { Looper.getMainLooper()?.let { Handler(it) } }.getOrNull()
    }

    /**
     * Publishes observable UI state on the Android main thread. Calls made on the main thread apply
     * synchronously. Calls made from a background worker post to the main looper so Compose state is
     * never mutated directly by a worker thread. In plain JVM tests without a Looper, apply directly.
     */
    /** Lets an open Memory screen read the store again after a study wrote to it. */
    internal fun memoryChanged() = publish { revision++ }

    /** Reads the state of the screen from a worker, in one piece. */
    internal fun <T> onMain(read: () -> T): T {
        val handler = mainHandler
        if (handler == null || Looper.myLooper() == Looper.getMainLooper()) return read()
        val task = java.util.concurrent.FutureTask(read)
        handler.post(task)
        return try { task.get(20, java.util.concurrent.TimeUnit.SECONDS) } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e } finally { task.cancel(false) }
    }

    /** Short work with files, one after the other. */
    internal fun inBackground(work: () -> Unit) = worker.execute { runCatching(work).noted("Work in the background") }

    internal fun publish(block: () -> Unit) {
        val isMain = runCatching { Looper.myLooper() == Looper.getMainLooper() }.getOrDefault(true)
        val handler = mainHandler
        if (isMain || handler == null) block() else handler.post(block)
    }

    private fun appendPaperSaveWarning(base: String, engine: PaperTradingEngine): String {
        val engineWarning = engine.lastPersistWarning ?: return base
        val storeWarning = activePaperStore?.lastPersistWarning
        val detail = storeWarning?.takeIf { it.isNotBlank() && !engineWarning.contains(it) }?.let { " $it" }.orEmpty()
        return "$base Warning: $engineWarning$detail"
    }

    // ------------------------------------------------------------------ navigation

    /** Forces a recomposition after a background research action completes. */
    fun touch() {
        publish { revision++ }
    }

    /** V5 N04: the Run Card opened from the command palette, shown first in Research & Data. */
    var focusedRunCardId: String? by mutableStateOf(null)
        private set

    /**
     * Opens a stored Run Card by ID (V5 N04). The ID is matched against stored cards only; an
     * unknown ID changes nothing and returns false.
     */
    fun openRunCard(runId: String): Boolean {
        if (p23Facade.runCards().none { it.runId == runId }) return false
        focusedRunCardId = runId
        selectDestination(QuantDestination.SAVED_RESEARCH)
        return true
    }

    fun selectDestination(next: QuantDestination) {
        publish {
            destination = next
            lastSection = next
            if (next == QuantDestination.TEMPLATE_STUDIO) selectedTemplateId = terminal.state.templateId
            revision++
        }
    }

    // ------------------------------------------------------------------ shared market series

    /** Builds the research series from the shared chart state, respecting the replay prefix. */
    fun activeSeries(): MarketSeries {
        val pane = terminal.state.activePane()
        terminal.datasetFor(pane)?.let { return it.series.copy(timeframe = pane.timeframe(), candles = terminal.candlesFor(terminal.state.activePaneIndex, pane)) }
        val snapshot = terminal.snapshotFor(pane)
        val base = orchestrator.buildMarketSeries(snapshot)
        if (terminal.bankAnalysisPaused(pane)) return base.copy(candles = emptyList())
        val visible = terminal.candlesFor(terminal.state.activePaneIndex, pane)
        return if (visible.size == snapshot.candles.size) base else base.copy(candles = visible)
    }

    /** The visible bars of the chart, or of its replay, for the QX analysis. */
    internal fun visibleChartRequest(): com.fot.core.p23.qx.QxAnalysisRequest {
        val pane = terminal.state.activePane()
        val series = activeSeries()
        val bars = series.candles.takeLast(com.fot.core.p23.qx.QxAnalysisEngine.MAX_VISIBLE_BARS).toList()
        val step = series.timeframe.minutes * 60_000L
        val open = bars.lastOrNull()?.openTimeEpochMs ?: 0L
        val cutoff = if (open in 1L..(Long.MAX_VALUE - step)) open + step else 0L
        val (venue, kind, licence) = when {
            series.isSynthetic -> Triple("demo", com.fot.core.p23.qx.QxSourceKind.SYNTHETIC_DEMO, "SYNTHETIC")
            terminal.isDataset(pane) -> Triple("imported dataset", com.fot.core.p23.qx.QxSourceKind.DECLARED_HISTORICAL, "DECLARED")
            // The feed of FOT keeps finished candles only.
            terminal.isLive(pane) && LiveSources.isJForex(terminal.instrumentFor(pane)) ->
                Triple("Dukascopy", com.fot.core.p23.qx.QxSourceKind.EXCHANGE_CLOSED_BARS, "ACCOUNT MARKET DATA")
            terminal.isLive(pane) -> Triple("Binance Spot", com.fot.core.p23.qx.QxSourceKind.EXCHANGE_CLOSED_BARS, "PUBLIC MARKET DATA")
            else -> Triple("unverified chart", com.fot.core.p23.qx.QxSourceKind.UNVERIFIED_LIVE, "UNKNOWN")
        }
        return com.fot.core.p23.qx.QxAnalysisRequest(
            runId = "qx-preview-${series.symbol}-${series.timeframe.name}-$cutoff", symbol = series.symbol, timeframe = series.timeframe, asOfMs = cutoff,
            source = com.fot.core.p23.qx.QxSource(sourceId = series.feedId, venue = venue, kind = kind, licenceLabel = licence),
            candles = bars, extendedMarketEvidence = true,
        )
    }

    /** The conversation with Master AI. */
    /** What started last in this session: a task, stored steps, a question or a mission. */
    internal var latestWork: String? by mutableStateOf(null)

    /** The market of the active pane, without its bars. */
    private fun shownMarket(): AgentMarket {
        val pane = terminal.state.activePane()
        val set = terminal.datasetFor(pane)?.series
        return AgentMarket(set?.symbol ?: pane.instrumentId, pane.timeframeLabel, "", set?.datasetId.orEmpty(), asOfMs = terminal.state.replayAsOfMs ?: 0L)
    }

    /** The work of Master AI that the chart shows: what runs now, or else the end of what started last. */
    private fun activity(): ChartActivity? {
        // The conversation is read from the disk when it is needed first. The chart does not need it before something started.
        val latest = latestWork
        val found = if (latest == null) null else {
            val tasks = chat.tasks
            tasks.tasks.firstOrNull { it.id == latest }?.let { AiSteps.activity(it, shownMarket()) }
                ?: tasks.repeat?.takeIf { AiSteps.repeatId(it.number) == latest }?.let { AiSteps.activity(it, shownMarket()) }
                ?: chat.work?.takeIf { it.id == latest }
        }
        if (found != null && found.end == null) return found
        return mission?.takeIf { missionRunning || AiSteps.missionId(it.id) == latest }?.let { AiSteps.activity(it, missionRunning, shownMarket()) } ?: found
    }

    val chat: MasterAiChat by lazy { MasterAiChat(this, com.fot.core.p23.qx.chat.ConversationStore(if (persist) dir else null, nowMs), com.fot.core.p23.agent.loop.AgentTaskStore(if (persist) File(dir, "agent") else null, nowMs), nowMs) {
        com.fot.core.p23.agent.exam.ExamStore(if (persist) File(dir, "ai_exams.json") else null) } }

    /** The research run whose trades are open. */
    val replays: RunReplays by lazy { RunReplays(this) }
    val missionExports: MissionExports by lazy {
        MissionExports(this) {
            com.fot.core.p23.qx.mission.MissionExport(missionStore, ::missionSearches, { datasetCatalog?.get(it) }, { com.fot.core.p23.v4.protocol.ResearchProtocol.experiment(experimentStore, it) }, terminal::realNowMs) { id, interrupted -> replayQxPlan(id, forFile = true, interrupted) }
        }
    }
    val rules: RuleVersions by lazy { RuleVersions(this, forwardTests, errorBudget, evolution) }

    /** Makes candidates and compares them with new prices. It follows the clock of the exchange, whatever the chart shows. */
    private val evolution by lazy {
        val catalog = datasetCatalog
        val plans = qxPlanStore
        if (catalog == null || plans == null) null else com.fot.core.p23.qx.evolution.StrategyEvolution(
            versionStore, plans, qxBridge, experimentStore, missionStore, p23Facade.memoryStore, catalog, forwardTests, errorBudget, terminal::realNowMs)
    }

    /** Engines that FOT made from rules that passed every test. Nobody hears one before the owner gives it a voice. */
    private val foundEngines by lazy {
        val catalog = datasetCatalog
        val plans = qxPlanStore
        if (!persist || catalog == null || plans == null) null else com.fot.core.p23.omega.found.FoundEngines(File(dir, "found-engines.json"), silentLooks, plans,
            { com.fot.core.p23.v4.protocol.ResearchProtocol.experiment(experimentStore, it)?.verdict }, catalog, { errorBudget }, terminal::realNowMs)
    }
    private val researcherCore by lazy {
        val runner = missionRunner
        val made = evolution
        if (runner == null || made == null) null else com.fot.core.p23.qx.researcher.Researcher(
            File(dir, "researcher.json"), missionStore, runner, datasetCatalog!!, com.fot.core.p23.qx.mission.EarlierResearch(qxPlanStore!!, experimentStore, missionStore), versionStore, made, forwardTests::all, qxTrials,
            keeps = { symbol, timeframe -> foundEngines?.keepsFrom(symbol, timeframe) })
    }
    /** Researches at night without being asked. Off until the owner switches it on. */
    val researcher: ResearcherController by lazy { ResearcherController(this, researcherCore, File(dir.parentFile, "researcher-download"), archiveTransport) }
    /** Ideas of the owner that FOT works on by itself, inside of one permission. */
    val campaigns: CampaignController by lazy {
        val made = lazy {
            val runner = missionRunner
            val prices = researcherCore
            val engines = foundEngines
            if (runner == null || prices == null || engines == null) null else com.fot.core.p23.qx.campaign.Campaigns(File(dir, "campaigns.json"), missionStore, runner, datasetCatalog!!, engines, prices, terminal::realNowMs)
        }
        CampaignController(this, missionRunner != null && evolution != null, made, lazy { foundEngines }, lazy { researcherCore })
    }
    private val forwardTests by lazy { com.fot.core.p23.qx.evolution.forwardTests(File(dir, "forward-tests")) }
    private val silentLooks by lazy { com.fot.core.p23.omega.found.silentLooks(File(dir, "found-looks")) }
    private val levelModelTests by lazy { com.fot.core.p23.qx.evolution.levelModelTests(File(dir, "level-models")) }

    /** What all tests on new bars together may still get wrong. */
    private val errorBudget by lazy { com.fot.core.p23.qx.evolution.ErrorLedger(forwardTests::all, levelModelTests::all, silentLooks::all) }

    private val levelModels: com.fot.core.p23.qx.evolution.LevelModels? by lazy {
        val catalog = datasetCatalog
        val plans = qxPlanStore
        if (catalog == null || plans == null) null else com.fot.core.p23.qx.evolution.LevelModels(File(dir, "level-models"), catalog, ::qxDevelopmentLimit,
            com.fot.core.p23.qx.mission.SeenData(catalog, p23Facade.memoryStore, plans, missionStore)::until, p23Facade.memoryStore, levelModelTests, errorBudget, plans::developmentLimitFrom, nowMs)
    }
    val models: LevelModelVersions by lazy { LevelModelVersions(this, levelModels) }

    /** What FOT has, every thing once. It compares and reads, so it does not belong on the main thread. */
    internal fun catalogs(): List<com.fot.core.p23.zoo.Catalog> = com.fot.core.p23.zoo.Catalogs.read(
        p23Facade.toolCapabilities(), p23Facade.artifacts.all(), p23Facade.knowledge.everything(), versionStore.all().map { it.definition }, models.state?.versions.orEmpty())
    val patterns: PatternResearch by lazy { PatternResearch(this, { datasetCatalog?.let { com.fot.core.p23.qx.QxPatternResearch(it, qxTrials, ::qxDevelopmentLimit) } },
        { datasetCatalog?.let { com.fot.core.p23.qx.QxShapeResearch(it, qxTrials, ::qxDevelopmentLimit) } }) }
    /** Asks all markets of the app one question about their last bar. */
    val scans: MarketScans by lazy { MarketScans(this, nowMs) }
    /** What may come next on the chart, and the record of what was said before. */
    val scenarios: ScenarioResearch by lazy { ScenarioResearch(this, terminal::realNowMs) }
    /** Whether the engines of the chart help on its market. */
    val exams: ExamResearch by lazy { ExamResearch(this, terminal::realNowMs) }
    val formulas: FormulaResearch by lazy { FormulaResearch(this) { datasetCatalog?.let { com.fot.core.p23.qx.QxFormulaDiscovery(it, qxTrials, ::qxDevelopmentLimit) } } }

    /** What the level model in use says about [series], whose bars must be closed. */
    internal fun levelForecast(series: MarketSeries): com.fot.core.p23.qx.evolution.LevelAnswer =
        levelModels?.forecast(series) ?: com.fot.core.p23.qx.evolution.LevelAnswer.None("Level models need storage, which this session does not have.")

    /** The research that has the history in memory now, or null. */
    internal fun researchRunning(): String? = when {
        missionRunning -> "A research mission is running."
        researcher.busy -> "FOT is researching by itself."
        else -> otherResearch()
    }

    /** The same without the own work of the researcher, which asks this between two steps. */
    internal fun otherResearch(): String? = when {
        missionActive -> if (missionWaiting) "A research mission waits for the phone." else "A research mission is running."
        backups?.working != null -> "A backup is being saved or restored."
        replays.working != null -> "The trades of a rule are being computed."
        missionExports.working != null -> "The results of a mission are being saved."
        rules.working != null -> "A rule is being tested."
        models.working != null -> "A level model is being tested."
        formulas.working != null -> "A formula search is running."
        patterns.working != null -> "Patterns are being tested."
        exams.working -> "The engines are being tested."
        else -> null
    }

    /** What the bars of the chart are and where they come from. */
    private fun chartProvenance(series: MarketSeries): DatasetProvenance =
        terminal.datasetFor()?.provenanceOf(series.candles, series.timeframe) ?: DatasetProvenance.fromSeries(series)

    /** The next timeframe, built from the bars the chart shows. In a replay it ends where the replay is. */
    private fun higherTimeframes(series: MarketSeries): List<HigherTimeframeSeries> {
        val higher = Timeframe.entries.firstOrNull { it.minutes > series.timeframe.minutes } ?: return emptyList()
        val bars = TimeframeAggregator.aggregate(series.candles, series.timeframe, higher)
        return if (bars.isEmpty()) emptyList() else listOf(HigherTimeframeSeries(higher.label, higher, bars))
    }

    // ------------------------------------------------------------------ observer / hypotheses

    fun observe() {
        val series = activeSeries()
        val report = orchestrator.observeSeries(series, higherTimeframes = higherTimeframes(series), nowMs = nowMs())
        val msg = "Observation complete: ${report.observations.size} observations (${report.objectiveCount} objective, ${report.subjectiveCount} subjective). Feed=${report.feedStatus.name}. Data quality=${report.dataQuality.status}."
        publish { message = msg; revision++ }
    }

    fun seedHypotheses() {
        val queue = orchestrator.seedHypothesisQueue(nowMs())
        val msg = "Seeded ${queue.size} pre-registered hypotheses. Criteria are fixed before results are viewed."
        publish { message = msg; revision++ }
    }

    /** Set when a result could not be counted as a trial. The next message says so. */
    @Volatile private var uncounted: String? = null

    /** Results of the panels count for later tests, like those of the tools and searches. */
    private fun countShown(series: MarketSeries, strategies: List<com.fot.core.strategy.model.StrategyDefinition>, hypotheses: List<com.fot.core.autonomous.research.Hypothesis> = emptyList()) {
        ShownTrials.count(qxTrials, series, strategies, hypotheses)?.let { uncounted = it }
    }

    private fun withCount(text: String): String = uncounted?.let { uncounted = null; "$text $it" } ?: text

    fun runHypothesis(hypothesisId: String) {
        val hypothesis = orchestrator.hypothesisQueue().firstOrNull { it.id == hypothesisId } ?: return
        val outcome = orchestrator.runHypothesis(hypothesis, activeSeries(), costs = chartCosts(), nowMs = nowMs())
        val msg = "Experiment ${outcome.record.experimentId}: ${outcome.record.verdict}. ${outcome.record.summary.take(180)}"
        publish { message = withCount(msg); revision++ }
    }

    fun runResearchCycle(): LearningCycleOutcome {
        val outcome = orchestrator.runResearchCycle(activeSeries(), costs = chartCosts(), nowMs = nowMs())
        val msg = "Cycle ${outcome.cycleId}: ${outcome.outcome}. ${outcome.outcomeReason.take(200)}"
        publish { message = withCount(msg); revision++ }
        return outcome
    }

    // ------------------------------------------------------------------ backtest lab / WFO

    /** What a simulated trade on the chart costs. A live instrument pays the assumed costs of its source. */
    internal fun chartCosts(): ExecutionCosts = terminal.datasetFor()?.costs
        ?: activeLiveSeries()?.let { LiveSources.assumedCosts(it.instrument) } ?: AutonomousOrchestrator.DEMO_COSTS

    /** The contract behind [series]. A dataset has a price step and costs, but no amounts that an exchange accepts. */
    private fun contractFor(symbol: String, series: MarketSeries?): MarketContract? {
        if (series?.datasetId != null) {
            val set = terminal.datasetFor()?.takeIf { it.series.datasetId == series.datasetId } ?: return null
            val step = set.instrument.tickSize
            return MarketContract(
                InstrumentSpec(symbol.uppercase(), step, null, null, null, 1.0, set.instrument.assetClass.name, set.instrument.quoteCurrency, "dataset:${series.datasetId}", null),
                set.costs.copy(spreadTicks = set.costs.spreadTicks * set.costs.tickSize / step, tickSize = step), "dataset:assumed-costs", "Assumed costs of this market. Not observed fills.",
            )
        }
        return terminal.liveSettings.instruments.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }?.let(LiveSources::contract) ?: SimulationRiskContextModel.contractFor(symbol)
    }

    private fun runCosts(source: DatasetSource?): ExecutionCosts = when {
        source == null && (terminal.isLive() || terminal.isDataset()) -> chartCosts()
        source is DatasetSource.Catalog -> datasetCatalog?.get(source.datasetId)?.let(ChartDatasets::assumedCosts) ?: ExecutionCosts()
        else -> ExecutionCosts()
    }

    /**
     * The bars of Backtest Lab and walk-forward, and their source. On a live chart with automatic history, that is the long
     * history of its market: the stored bars when they are long and fresh enough, otherwise downloaded first. A chart that
     * cannot get it keeps its own bars, and the note says why. Waits for a download, so never on the main thread.
     */
    private fun labDataset(): Pair<ResolvedDataset, DatasetSource?>? {
        val chosen = selectedDataset
        if (chosen == null) chartHistory()?.let { return it }
        return resolveResearchDataset()?.let { it to chosen }
    }

    private fun chartHistory(): Pair<ResolvedDataset, DatasetSource>? {
        val pane = terminal.state.activePane()
        // A replay tests what was known at its time, so it keeps the bars of the chart.
        if (!live.settings.autoHistory || !terminal.isLive(pane) || terminal.state.replayAsOfMs != null) return null
        val instrument = terminal.instrumentFor(pane)
        val timeframe = pane.timeframe()
        val need = com.fot.core.p23.marketdata.live.AutoHistory.Need(com.fot.core.p23.marketdata.live.Brokers.symbolAt(instrument), timeframe, com.fot.core.p23.marketdata.live.AutoHistory.defaultDays(timeframe))
        val id = when (val plan = historyPlan(need)) {
            is com.fot.core.p23.marketdata.live.AutoHistory.Plan.Stored -> plan.datasetId
            is com.fot.core.p23.marketdata.live.AutoHistory.Plan.Fetch -> fetchHistory(plan, instrument).savedId() ?: return null
            is com.fot.core.p23.marketdata.live.AutoHistory.Plan.Blocked -> { publish { autoHistoryNote = plan.reason + " Until then the test uses the bars of the chart." }; return null }
        }
        val source = DatasetSource.Catalog(id)
        return when (val got = datasetResolver().resolve(source)) {
            is DatasetResolveResult.Resolved -> got.dataset to source
            is DatasetResolveResult.Unavailable -> { publish { autoHistoryNote = "The stored history cannot be read (${got.code}): ${got.message} The test uses the bars of the chart." }; null }
        }
    }

    /** Says which bars a test of the lab used, when they are not the bars of the chart. */
    private fun labBars(dataset: ResolvedDataset, source: DatasetSource?, chosen: DatasetSource?): String =
        if (source == null || source == chosen) "" else " On the stored history of ${dataset.series.symbol} ${dataset.series.timeframe.label}: ${dataset.series.candles.size} bars" +
            rangeLabel(dataset.series.candles.firstOrNull()?.openTimeEpochMs, dataset.series.candles.lastOrNull()?.openTimeEpochMs) + "."

    fun runBacktest() {
        val chosen = selectedDataset
        val (dataset, source) = labDataset() ?: return
        val now = nowMs()
        val base = ResearchStrategyFactory.baseTrend()
        val alt = ResearchStrategyFactory.structureMomentumCandidate()
        val ict = ResearchStrategyFactory.ictTemplateCandidate()
        // The shared chart path keeps its pre-H02 request (the engine derives provenance itself), so
        // chart-series runs keep their config hashes; a picked dataset carries its resolved provenance.
        countShown(dataset.series, listOf(base, alt, ict))
        fun request(strategy: com.fot.core.strategy.model.StrategyDefinition): BacktestLabRequest =
            (if (source == null && !terminal.isDataset()) BacktestLabRequest(strategy = strategy, series = dataset.series, generatedAtEpochMs = now)
            else BacktestLabRequest.on(dataset, strategy, now)).copy(costs = runCosts(source))
        val (report, comparison) = research.run("backtest-$now-${labRuns.incrementAndGet()}", "Backtest of three rules on ${dataset.series.symbol}", ending = { (r, _) -> "${r.metrics?.tradeCount ?: 0} trades with the base rule" }) {
            BacktestLabEngine.run(request(base)) to BacktestLabEngine.compare(
                listOf(
                    "Base trend" to request(base),
                    "Structure + momentum" to request(alt),
                    "ICT liquidity sweep FVG" to request(ict),
                ),
            )
        }
        val msg = "Backtest Lab run ${report.runId}: status=${report.status}, trades=${report.metrics?.tradeCount ?: 0}." + labBars(dataset, source, chosen)
        publish {
            latestBacktest = report
            latestComparison = comparison
            message = withCount(msg)
            revision++
        }
    }

    fun runWalkForward() {
        val chosen = selectedDataset
        val (dataset, source) = labDataset() ?: return
        countShown(dataset.series, listOf(ResearchStrategyFactory.baseTrend(), ResearchStrategyFactory.structureMomentumCandidate(), ResearchStrategyFactory.ictTemplateCandidate()))
        val report = research.run("walk-forward-${nowMs()}-${labRuns.incrementAndGet()}", "Walk-forward of three rules on ${dataset.series.symbol}", ending = { "Walk-forward: ${it.overallVerdict}" }) { WalkForwardOptimizer.run(
            WalkForwardOptimizationRequest(
                variants = listOf(
                    WalkForwardVariant("Base trend", ResearchStrategyFactory.baseTrend()),
                    WalkForwardVariant("Structure + momentum", ResearchStrategyFactory.structureMomentumCandidate()),
                    WalkForwardVariant("ICT liquidity sweep FVG", ResearchStrategyFactory.ictTemplateCandidate()),
                ),
                series = dataset.series,
                config = AutonomousOrchestrator.defaultWfoConfig(),
                costs = runCosts(source),
                generatedAtEpochMs = nowMs(),
                provenance = if (source == null && !terminal.isDataset()) null else dataset.provenance,
            ),
        ) }
        val msg = "Walk-forward verdict: ${report.overallVerdict}. ${report.verdictReasons?.firstOrNull().orEmpty()}" + labBars(dataset, source, chosen)
        publish { latestWalkForward = report; message = withCount(msg); revision++ }
    }

    // ------------------------------------------------------------------ V5 H02 dataset selection

    /**
     * Research dataset picked for Backtest Lab, walk-forward and dataset replay. Null means the shared
     * chart series (the behaviour before H02).
     */
    var selectedDataset: DatasetSource? by mutableStateOf(null)
        private set

    fun selectDataset(source: DatasetSource?) {
        val label = when (source) {
            null -> "the shared chart series"
            is DatasetSource.Catalog -> "catalog dataset ${source.datasetId}"
            is DatasetSource.Synthetic -> "${source.label} (seed ${source.seed})"
        }
        publish {
            selectedDataset = source
            closeDatasetReplayInternal()
            message = "Research dataset: $label."
            revision++
        }
    }

    /** Shows a bar dataset of the catalog in the active chart pane. Reads a file. */
    fun showDatasetOnChart(datasetId: String) = loadChartDataset(datasetId, open = true)

    /** Shows a dataset with [timeframe] bars. A replay on the chart goes on at its time. Reads the file on another thread. */
    fun showDatasetOnChart(datasetId: String, timeframe: Timeframe) {
        val asOf = terminal.state.replayAsOfMs
        worker.execute { loadChartDataset(datasetId, open = true, untilMs = asOf?.let { chartPartEnd(datasetId, it) }) { terminal.updateActivePane(timeframeLabel = timeframe.label) } }
    }

    /** Shows the bars that running research tests. A replay and the chart of another task of Master AI are left alone. */
    private fun showResearchMarket(market: com.fot.core.autonomous.live.LiveMarket, untilMs: Long?, shown: () -> Unit = {}) {
        if (terminal.state.replayAsOfMs != null || chat.tasks.working?.let { it != research.scene?.runId } == true) return
        val timeframe = Timeframe.entries.firstOrNull { it.label == market.timeframe } ?: return
        val held = terminal.datasetFor()?.takeIf { market.sameAs(terminal.liveMarket()) }
        val bars = held?.series?.candles
        if (bars != null && (untilMs == null || untilMs in bars.first().openTimeEpochMs..bars.last().openTimeEpochMs) && bars.size >= ChartDatasets.MAX_BARS) return shown()
        // Research on an older period needs the part of the file around it, not the newest one.
        worker.execute { loadChartDataset(market.datasetId, open = true, untilMs = untilMs?.let { chartPartEnd(market.datasetId, it) }, most = ChartDatasets.MAX_RESEARCH_BARS) { terminal.updateActivePane(timeframeLabel = timeframe.label); shown() } }
    }

    /** A disposable historical view. Even legacy stores that read on initialization use a
     * different directory. No live-feed subscription, layout or owner drawings are inherited. */
    private var labView: Pair<String, TerminalController>? = null
    val labTerminal: TerminalController get() {
        val id = mission?.id.orEmpty()
        return labView?.takeIf { it.first == id }?.second ?: TerminalController(File(dir, "lab-preview"), persist = false)
            .also { labView = id to it }
    }
    internal fun newPlaybackPane() = TerminalController(File(dir, "lab-playback"), persist = false)
    private fun researchDestination(id: String, on: TerminalController?): Boolean {
        val inLab = on != null && on === labView?.second
        if (inLab) return id == mission?.id
        return id != missionNow && id != mission?.id && missions.none { it.id == id }
    }

    /** Reads one verified window for playback. Holdout records have no playback route. */
    internal fun labRecord(id: String, index: Int) = missionStore.levelRecord(id, index)

    /** Opens a dataset and brings the bars from [fromMs] to [toMs] into view. Reads the file on another thread. */
    internal fun showPlacesOnChart(datasetId: String, timeframe: String, fromMs: Long, toMs: Long) {
        worker.execute { loadChartDataset(datasetId, open = true) { terminal.updateActivePane(timeframeLabel = timeframe); terminal.bringIntoView(fromMs, toMs) } }
    }

    /** Shows a dataset with [formula] as a line under it. Reads the file on another thread. */
    fun showFormulaOnChart(datasetId: String, formula: String) {
        worker.execute { loadChartDataset(datasetId, open = true) { terminal.addFormula(formula)?.let { message = it } } }
    }

    /** Shows the corners of a pattern on its dataset. Reads the file on another thread. */
    fun showPatternOnChart(series: MarketSeries, event: com.fot.core.p23.quant.pattern.PatternEvent) {
        val datasetId = series.datasetId ?: return
        val step = series.timeframe.minutes * 60_000L
        val drawing = com.fot.core.p23.qx.QxPatternResearch.drawing(series, event, nowMs())
        worker.execute { drawOnDataset(datasetId, listOf(drawing), drawing.anchors.first().timeMs..series.candles[event.knownAt].openTimeEpochMs + com.fot.core.p23.quant.factor.TimingStudy.HORIZON * step) }
    }

    /** Shows the last places of a shape without a name on its dataset. Reads the file on another thread. */
    fun showShapeOnChart(done: com.fot.core.p23.qx.QxShapeResearch.Result.Done, index: Int) {
        val datasetId = done.series.datasetId ?: return
        val found = com.fot.core.p23.qx.QxShapeResearch.evidence(done, index, nowMs())
        worker.execute { drawOnDataset(datasetId, found.drawings, found.period(EVIDENCE_BARS * done.series.timeframe.minutes * 60_000L)) }
    }

    /** Opens a dataset with [drawings] and moves the chart to [period]. Reads the file. */
    private fun drawOnDataset(datasetId: String, drawings: List<com.fot.core.charts.drawing.DrawingObject>, period: LongRange?, shown: () -> Unit = {}) =
        loadChartDataset(datasetId, open = true, untilMs = period?.let { chartPartEnd(datasetId, it.last) }) {
            val pane = terminal.state.activePaneIndex
            val there = terminal.editor(pane).state.objects.mapTo(HashSet()) { it.id }
            if (drawings.count { it.id !in there && !terminal.addDrawing(pane, it) } > 0) message = "The chart did not take every drawing."
            shown()
            if (period != null) terminal.showPeriod(period.first, period.last)
        }

    /** Puts one test window of a research run on the chart, on another thread. */
    fun openRunWindow(run: com.fot.core.p23.qx.QxRunReplay, number: Int) { worker.execute { showRunOnChart(run, number) } }

    private fun showRunOnChart(run: com.fot.core.p23.qx.QxRunReplay, number: Int) {
        val window = run.windows.getOrNull(number - 1) ?: return
        loadChartDataset(run.datasetId, open = true, untilMs = window.toMs) {
            terminal.showResearchRun(com.fot.feature.workspace.terminal.ResearchRunView(run, window,
                openWindow = { next -> openRunWindow(run, next) }, close = { worker.execute { showDatasetOnChart(run.datasetId) } }))
        }
    }

    /** The last bar to load for a replay that starts at [asOfMs], or null when the newest bars include it. */
    private fun chartPartEnd(datasetId: String, asOfMs: Long): Long? {
        val manifest = datasetCatalog?.get(datasetId) ?: return null
        val barMs = (manifest.resolution.timeframe ?: return null).minutes * 60_000L
        return (asOfMs + ChartDatasets.MAX_BARS / 2 * barMs).takeIf { it < manifest.timeRangeUtc.lastEventMs }
    }

    /** Reads the part of a dataset that a chart needs for a replay at [asOfMs], or its newest part. */
    internal fun readChartDataset(datasetId: String, asOfMs: Long?): ProviderResult<ChartDataset> = readChartPart(datasetId, asOfMs?.let { chartPartEnd(datasetId, it) })

    private fun readChartPart(datasetId: String, untilMs: Long?, most: Int = ChartDatasets.MAX_BARS): ProviderResult<ChartDataset> {
        val catalog = datasetCatalog ?: return ProviderResult.Failure("NO_CATALOG", "No dataset catalog is available.")
        return runCatching {
            val chart = ChartDatasets.load(catalog, datasetId, untilMs, most, ::qxDevelopmentLimit)
            if (chart is ProviderResult.Success && persist && !missionStore.viewed(chart.value, checkNotNull(catalog.get(datasetId))))
                ProviderResult.Failure("EXPOSURE_UNKNOWN", "The historical view could not be recorded. Check storage before opening these imported bars.")
            else chart
        }.getOrElse { ProviderResult.Failure("UNREADABLE", "The dataset cannot be read: ${it.message ?: it.javaClass.simpleName}") }
    }

    private fun loadChartDataset(datasetId: String, open: Boolean, untilMs: Long? = null, most: Int = ChartDatasets.MAX_BARS, shown: () -> Unit = {}) {
        val got = readChartPart(datasetId, untilMs, most)
        publish {
            when (got) {
                is ProviderResult.Success -> {
                    terminal.publishDataset(got.value, open)
                    if (open) message = "The chart shows ${got.value.instrument.displayName}." + if (got.value.reserved) " Bars that a frozen plan reserved are not shown." else ""
                    shown()
                }
                is ProviderResult.Failure -> {
                    // A pane keeps no bars that may no longer be shown.
                    if (!open || terminal.openedDatasets().any { it.datasetId == datasetId }) terminal.dropDataset(datasetId)
                    message = got.message
                }
            }
            revision++
        }
    }

    /** An earlier view came back: the live feed and the datasets follow the panes. */
    internal fun viewChanged() {
        publish { live.follow(terminal.liveWanted()) }
        worker.execute { refreshChartDatasets() }
    }

    /** Reads the datasets that saved panes show, and those whose reserved part changed. */
    private fun refreshChartDatasets() {
        val opened = terminal.openedDatasets().associateBy { it.datasetId }
        (terminal.datasetsWanted() + opened.keys).filter { opened[it]?.limitMs.let { limit -> limit == null || limit != qxDevelopmentLimit(it) } }
            .forEach { id -> loadChartDataset(id, open = false, untilMs = opened[id].let { if (it != null) it.untilMs else terminal.state.replayAsOfMs?.let { asOf -> chartPartEnd(id, asOf) } }) }
    }

    // QX uses the existing experiment, memory, strategy version and catalog stores.
    private val qxBridge by lazy { com.fot.core.p23.qx.QxResearchBridge(datasetResolver()) }
    private val qxPlanStore by lazy {
        if (persist) com.fot.core.p23.qx.QxFrozenPlanStore(File(dir, "qx-frozen-plans"), qxBridge, missionStore::developmentLimit,
            { datasetCatalog?.researchScope(it) ?: setOf(it) }, { datasetCatalog?.coverageEnd(it) }) else null
    }
    private val qxTrials by lazy {
        if (persist) com.fot.core.autonomous.stats.TrialRegistry(File(dir, "qx-trials/registry.jsonl")) else null
    }
    private val qxProtocol by lazy {
        com.fot.core.p23.v4.protocol.ResearchProtocol(
            experiments = experimentStore, memory = p23Facade.memoryStore,
            runs = com.fot.core.p23.v4.protocol.ProtocolRunStore(if (persist) File(dir, "qx-protocol-runs.json") else null),
            catalog = datasetCatalog,
            ledger = com.fot.core.p23.agent.knowledge.KnowledgeLedger(p23Facade.memoryStore),
            versions = versionStore,
            trials = qxTrials,
        )
    }

    // ------------------------------------------------------------------ research missions

    private val missionStore by lazy { MissionStore(File(dir, "qx-missions")) }
    private val searchLists by lazy { SearchStore(File(dir, "qx-searches")) }

    /** Everything that belongs to the app on this phone, by part. Reads the storage, so it is not for the main thread. */
    internal fun storedParts(): List<StoredPart> = StoredPart.of(home)

    /** Missions that are over: how many still have the list of what they tried, and what these lists take. Reads files. */
    internal fun finishedLists(): Pair<Int, Long> = missionStore.all().orEmpty().filter { it.state.finished && it.id != missionNow }.map { searchLists.bytes(it.id) }.filter { it > 0 }.let { it.size to it.sum() }

    /**
     * Deletes the lists of tried strategies of all missions that are over. The missions stay: they say which bars were already
     * used for a last test, and without them the same bars could be taken for unseen ones.
     */
    internal fun deleteFinishedLists(): Long = missionStore.all().orEmpty().filter { it.state.finished && it.id != missionNow }.sumOf { searchLists.delete(it.id) }

    /** Deletes everything of the app on this phone and ends it. The app sets it. False when Android did not do it. */
    @Volatile var eraseEverything: () -> Boolean = { false }
    /** Set while a mission runs. One mission runs at a time, and leaving the screen does not stop it. */
    private val missionToken = java.util.concurrent.atomic.AtomicReference<com.fot.core.p23.v4.OptimizationCancellation?>(null)
    /** The mission that waits for the phone, or null. */
    private val missionWaits = java.util.concurrent.atomic.AtomicReference<String?>(null)
    /** The mission that runs now, or empty. */
    @Volatile private var missionNow = ""
    @Volatile private var missionModel: MissionModel? = null
    /** How missions of the owner ask the AI model. The researcher asks none, so a mission after one of its own must not take over that rule. */
    @Volatile private var ownerModel: MissionModel? = null
    /** The mission that was written down last in this session. */
    internal var newestMission: ResearchMission? = null
        private set
    private val missionRunner by lazy {
        val catalog = datasetCatalog
        val plans = qxPlanStore
        if (catalog == null || plans == null) null else MissionRunner(missionStore, catalog, qxBridge, plans, experimentStore, p23Facade.memoryStore, qxTrials,
            knowledge = p23Facade.knowledge::search,
            runPlan = { id, token -> runQxFrozenPlan(id, com.fot.core.p23.v4.protocol.ProtocolRunOptions(cancellation = token)) },
            propose = { m, range, goal ->
                val direct = missionModel
                if (m.budget.aiCapUsd.isEmpty() || direct == null) proposeQxDraft(range, m.model, goal, m.goal.text)
                else directIdea(range, m.model, goal, m.goal.text)?.let { direct(it, m.budget.aiCapUsd) } ?: com.fot.core.p23.qx.QxDiscoveryResult.Blocked("The dataset cannot be used.")
            }, learn = { levelModels?.learn(it) }, artifacts = p23Facade.artifacts, searches = searchLists, storedBytes = storedResearch::bytes, quotes = quoteArchive, calendar = news.list.history)
    }
    /** What research keeps on this phone. The SDK of the broker and market data have limits of their own. */
    internal val storedResearch = StoredBytes(dir, setOf("jforex"))

    var mission: ResearchMission? by mutableStateOf(null)
        private set
    var missions: List<ResearchMission> by mutableStateOf(emptyList())
        private set
    var missionRunning: Boolean by mutableStateOf(false)
        private set

    /** Reads the saved missions on another thread and shows the newest one that is not finished. */
    fun loadMissions() {
        if (!persist) return
        worker.execute {
            val all = missionStore.all()
            publish {
                missions = all.orEmpty()
                if (all == null) message = "A saved research mission cannot be read. It may reserve data, so no new mission starts."
                if (mission == null) mission = missions.firstOrNull { !it.state.finished && !it.waitsForOwner }
            }
        }
    }

    fun showMission(id: String?) {
        if (!missionRunning) mission = missions.firstOrNull { it.id == id }
    }

    /** A download that Master AI proposed. It only fills the form of the owner. */
    var suggestedDownload: com.fot.core.p23.marketdata.fetch.BinanceArchiveRequest? by mutableStateOf(null)
        private set

    /** What Master AI can read and write down about data and missions. Its calls run on a thread of the tools. */
    private fun researchDesk() = object : ResearchDesk {
        override fun missions() = missionStore.all()
        override fun datasets() = datasetCatalog?.list().orEmpty()
        override fun propose(form: MissionForm, by: String): MissionRunner.Created {
            val runner = missionRunner ?: return MissionRunner.Created.Refused("Research needs storage, which this session does not have.")
            if (backups?.working != null) return MissionRunner.Created.Refused("A backup is being saved or restored.")
            return runner.create(form, by).also { made -> if (made is MissionRunner.Created.Saved) { val all = missionStore.all().orEmpty(); publish { missions = all; revision++ } } }
        }
        override fun suggest(request: com.fot.core.p23.marketdata.fetch.BinanceArchiveRequest, by: String) = publish { suggestedDownload = request.copy(termsAccepted = false) }
    }

    /** Saves and starts a mission. Returns why it cannot start, or null. */
    internal fun createMission(text: String, budget: MissionBudget, model: String, datasetId: String, ask: MissionModel,
        notBeforeMs: Long? = null, requestId: String = "", original: String = ""): String? {
        val runner = missionRunner ?: return "Research needs storage, which this session does not have."
        if (backups?.working != null) return "A backup is being saved or restored. Start the research when it is done."
        return begin(runner.create(text, budget, model, datasetId, notBeforeMs, requestId, original), ask)
    }

    /** Capture the reviewed inputs at the click. Catalog checks, historical reservations and the
     * durable write run on the controller worker. Only a saved result can join the existing queue.
     * A repeated callback (including after rotation) has the same durable request ID. */
    internal fun authorize(
        ask: MissionModel,
        create: (MissionRunner) -> MissionRunner.Created,
        complete: (String?) -> Unit,
    ) {
        inBackground {
            val result = try {
                val runner = missionRunner
                when {
                    runner == null -> MissionRunner.Created.Refused("Research needs storage, which this session does not have.")
                    backups?.working != null -> MissionRunner.Created.Refused("A backup is in progress. Try again when it finishes.")
                    else -> create(runner)
                }
            } catch (e: Exception) {
                MissionRunner.Created.Refused(e.message?.take(180) ?: "The mission could not be saved.")
            }
            publish { complete(begin(result, ask)) }
        }
    }

    private fun begin(made: MissionRunner.Created, ask: MissionModel): String? = when (made) {
        is MissionRunner.Created.Refused -> made.reason
        is MissionRunner.Created.Saved -> {
            newestMission = made.mission
            val time = made.mission.notBeforeMs
            if (made.reused) {
                if (!missionActive) mission = made.mission
            } else if (time != null) {
                ownerModel = ask
                if (!missionActive) mission = made.mission
                missions = listOf(made.mission) + missions.filterNot { it.id == made.mission.id }
                runCatching { power.scheduleStart(made.mission.id, time, made.mission.budget.aiProposals > 0) }
                    .onFailure { message = "Mission saved. Open the app at the scheduled time because Android could not schedule background work." }
            } else if (missionActive) queueMission(made.mission.id, MissionTurn.NORMAL, ask)
            else { mission = made.mission; if (!continueMission(made.mission.id, ask)) queueMission(made.mission.id, MissionTurn.NORMAL, ask) }
            null
        }
    }

    /**
     * Gives a mission a place in the queue, or takes it out with null. It starts when no other mission works. Only the owner
     * calls this: a mission that Master AI wrote down gets no place by itself.
     */
    internal fun queueMission(id: String, turn: MissionTurn?, ask: MissionModel) {
        val runner = missionRunner ?: return
        ownerModel = ask
        if (turn != null) power.holdQueue(false)
        worker.execute {
            if (missionNow == id) return@execute
            val m = runCatching { runner.queue(id, turn) }.getOrElse { e -> publish { message = "The queue could not be saved: ${e.message ?: e.javaClass.simpleName}" }; null }
            val all = missionStore.all()
            publish { if (m != null && mission?.id == id) mission = m; missions = all.orEmpty(); revision++ }
            if (m?.queued == true) goOn(ask)
        }
    }

    /** The queue goes on after the owner had paused a mission. */
    internal fun goOnWithQueue(ask: MissionModel) {
        power.holdQueue(false)
        resumeMissionLater(ask)
    }

    /** The datasets that a mission can use. */
    internal fun missionSources(includeLevelFixtures: Boolean = false): List<MissionSource> =
        datasetCatalog?.list().orEmpty().filter { MissionRunner.refuses(it) == null ||
            includeLevelFixtures && it.isSynthetic && it.resolution.timeframe == com.fot.core.model.Timeframe.M5 &&
            com.fot.core.p23.qx.mission.levels.LevelRequest.isGold(it.instrument) }.mapNotNull(MissionSource::of)

    /** Every strategy that the searches of a mission have tried. Reads files, so it is not for the main thread. */
    internal fun suggestBranch(id: String, idea: com.fot.core.p23.qx.mission.LabSuggestion, finished: (Boolean) -> Unit) {
        worker.execute {
            val accepted = runCatching { missionStore.suggest(id, idea) }.getOrDefault(false)
            publish {
                // A completion or another mission may have arrived in the meantime.
                if (accepted) mission?.takeIf { it.id == id && it.suggestion == null }?.let { mission = it.copy(suggestion = idea) }
                finished(accepted)
            }
        }
    }

    internal fun missionSearches(id: String): List<SavedSearch> = missionRunner?.searched(id).orEmpty()
    internal fun missionSavedAtMs(id: String): Long? = missionStore.savedAtMs(id)

    internal fun continueMission(id: String, ask: MissionModel, acceptShorter: Boolean = false, datasetId: String = "", byOwner: Boolean = true): Boolean {
        val runner = missionRunner ?: return false
        if (backups?.working != null) { publish { message = "A backup is being saved or restored. The research can go on when it is done." }; return false }
        val token = com.fot.core.p23.v4.OptimizationCancellation()
        if (!missionToken.compareAndSet(null, token)) return false
        if (byOwner) { ownerModel = ask; power.holdQueue(false) }
        missionWaits.set(null)
        missionNow = id
        missionModel = ask
        publish { missionRunning = true; latestWork = AiSteps.missionId(id) }
        kotlin.concurrent.thread(name = "fot-mission", isDaemon = true) {
            val end = runCatching {
                // Only an explicit Start now may remove the time gate early.
                if (byOwner && missionStore.load(id)?.notBeforeMs != null) runner.queue(id, null)
                if (acceptShorter || datasetId.isNotEmpty()) runner.answer(id, acceptShorter, datasetId)
                val saved = missionStore.load(id)
                if (!byOwner && saved?.waitsForOwner == true) return@runCatching saved
                saved?.let { if (power.rules.inBackground) runCatching { power.finishLater(it.budget.aiProposals > 0) }.noted("Asking Android to finish the mission later") }
                research.run(id, byOwner = byOwner, active = { !token.isCancelled }) { power.guard(token, { charger(saved) }) { runner.run(id, token) { now -> publish { mission = now } } } }
            }
            val waits = end.getOrNull()?.state == MissionState.WAITS
            if (waits) missionWaits.set(id)
            missionNow = ""
            missionToken.set(null)
            val all = missionStore.all()
            publish {
                missionRunning = false
                end.getOrNull()?.let { mission = it; alerts.missionEnded(it) }
                end.exceptionOrNull()?.let { message = "The mission stopped: ${it.message ?: it.javaClass.simpleName}" }
                missions = all.orEmpty()
                chat.tasks.artifactsChanged()
                chartResearch.changed()
                revision++
            }
            refreshChartDatasets()
            // A mission that found no bars gets them from the source of its market and goes on by itself.
            val starving = end.getOrNull()?.takeIf(::starved)
            if (starving != null && fetchForMission(starving) && continueMission(starving.id, ask, byOwner = false)) return@thread
            // The owner asked for it in the instruction. A replay or a task of Master AI that uses the chart goes first; then the buttons of the mission show it.
            val done = end.getOrNull()?.takeIf { it.state == MissionState.COMPLETE && it.goal.onChart && it.evidence.isNotEmpty() && it.viewBefore.isEmpty() }
            if (done != null) runCatching { if (onMain { terminal.state.replayAsOfMs == null && chat.tasks.working == null }) putEvidence(done.id, null) }.noted("Evidence of the mission on the chart")
            // Another mission may still wait for its turn.
            val state = end.getOrNull()?.state
            if (waits) goOnWhenThePhoneIsReady(id) else if (state != null && !(state == MissionState.PAUSED && power.rules.queueHeld)) goOn(ownerModel ?: ask)
        }
        return true
    }

    /** Shows findings of a mission on the chart: the one at [only], or all. The view of the owner is kept and [hideEvidence] brings it back. Reads files on another thread. */
    fun showEvidence(id: String, only: Int? = null) = worker.execute { putEvidence(id, only) }

    private fun putEvidence(id: String, only: Int?) {
        if (missionNow == id) return
        val m = missionStore.load(id) ?: return
        val data = m.data ?: return
        val shown = if (only == null) m.evidence else listOfNotNull(m.evidence.getOrNull(only))
        val place = shown.firstNotNullOfOrNull { it.period(EVIDENCE_BARS * data.timeframe.minutes * 60_000L) }
        val before = m.viewBefore.ifEmpty { chartControl.keep() }
        drawOnDataset(data.datasetId, shown.flatMap { it.drawings }, place) {
            shown.filter { it.formula.isNotEmpty() }.take(MAX_EVIDENCE_LINES).forEach { e -> terminal.addFormula(e.formula)?.let { message = it } }
            if (m.viewBefore.isEmpty()) keepMission(m.copy(viewBefore = before))
        }
    }

    /** Takes the evidence of a mission off the chart and shows again what the owner saw before. A drawing that the owner changed stays. */
    fun hideEvidence(id: String) {
        val m = (listOfNotNull(mission) + missions).firstOrNull { it.id == id && it.viewBefore.isNotEmpty() } ?: return
        if (missionNow == id) return
        val made = m.evidence.flatMap { it.drawings }.associateBy { it.id }
        for (pane in terminal.state.panes.indices) terminal.editor(pane).state.objects
            .filter { d -> made[d.id]?.let { it.anchors == d.anchors && it.label == d.label && it.style == d.style } == true }.forEach { terminal.deleteDrawing(pane, it.id) }
        if (!chartControl.bringBack(m.viewBefore)) message = "The earlier view cannot be read any more."
        keepMission(m.copy(viewBefore = ""))
    }

    /** Main thread. Saves a change that is not part of the research, and shows it. */
    private fun keepMission(m: ResearchMission) {
        if (mission?.id == m.id) mission = m
        missions = missions.map { if (it.id == m.id) m else it }
        revision++
        worker.execute { if (missionNow != m.id) runCatching { missionStore.save(m) }.noted("Saving the mission") }
    }

    /** True while a mission that FOT chose itself works or waits. */
    internal val researcherMission: Boolean get() = (missionNow.ifEmpty { null } ?: missionWaits.get())?.let(missionStore::load)?.question != null

    /** True while a mission of a campaign works or waits. */
    internal val campaignMission: Boolean get() = (missionNow.ifEmpty { null } ?: missionWaits.get())?.let(missionStore::load)?.ofCampaign == true

    /** A mission that FOT chose follows the rule for the charger of the researcher or of its campaign as well. */
    private fun charger(m: ResearchMission?): String? = if (m?.question != null) researcher.needsCharger(m.ofCampaign) else null

    private fun goOnWhenThePhoneIsReady(id: String) {
        val m = missionStore.load(id)
        while (missionWaits.get() == id) {
            Thread.sleep(power.checkEveryMs)
            if (missionWaits.get() == id && missionToken.get() == null && power.hold(waiting = true) == null && charger(m) == null) continueMission(id, missionModel ?: return, byOwner = false)
        }
    }

    /**
     * Goes on with a mission that the owner did not stop: the phone needed a rest or the app was ended. After those comes the
     * queue of the owner. Reads files. False when there is no such mission.
     */
    fun resumeMission(ask: MissionModel): Boolean { ownerModel = ask; return goOn(ask) }

    /** Called off the main thread by a delayed worker. Cancelled or already started missions have no wake-up. */
    fun scheduledStart(id: String): Long? = missionStore.load(id)?.takeIf { it.queued }?.notBeforeMs

    private fun goOn(ask: MissionModel): Boolean {
        if (missionActive) return true
        if (missionRunner == null) return false
        val all = missionStore.all() ?: return false
        if (all.any { it.queued && it.notBeforeMs != null }) publish { missions = all }
        val m = all.firstOrNull { it.goesOn && charger(it) == null } ?: (if (power.rules.queueHeld) null else MissionDirector.next(all)) ?: return false
        continueMission(m.id, ask, byOwner = false)
        return true
    }

    /** True while a mission works or waits for the phone. */
    val missionActive: Boolean get() = missionToken.get() != null || missionWaits.get() != null
    val missionWaiting: Boolean get() = missionToken.get() == null && missionWaits.get() != null

    fun resumeMissionLater(ask: MissionModel) = worker.execute { resumeMission(ask) }

    /** The mission stops at the next safe point and goes on only when the owner says so. Until then the queue rests as well. */
    fun pauseMission() {
        power.holdQueue(true)
        // Its campaign would begin the test again in the same night.
        if (campaignMission) return campaigns.pauseActive()
        stopMission()
    }

    /** The researcher stops its own mission. The queue of the owner is not a part of that. */
    internal fun stopMission() {
        missionToken.get()?.let { return it.cancel() }
        val id = missionWaits.getAndSet(null) ?: mission?.takeIf { it.goesOn }?.id ?: return
        worker.execute {
            val m = runCatching { missionRunner?.pause(id) }.noted("Pausing the mission").getOrNull()
            val all = missionStore.all()
            publish { if (m != null && mission?.id == id) mission = m; missions = all.orEmpty(); revision++ }
        }
    }

    fun cancelMission(id: String) {
        val runner = missionRunner ?: return
        if (missionNow == id) return
        missionWaits.compareAndSet(id, null)
        worker.execute {
            if (missionNow == id) return@execute
            val m = runCatching { runner.cancel(id) }.noted("Ending the mission").getOrNull()
            val all = missionStore.all()
            publish { if (m != null && (mission?.id == id || !missionRunning)) mission = m; missions = all.orEmpty(); revision++ }
        }
    }

    internal fun directIdea(selection: DatasetSource.Catalog, model: String, goal: String, topic: String = goal): com.fot.core.p23.qx.QxDirectIdea? {
        val manifest = datasetCatalog?.get(selection.datasetId) ?: return null
        val timeframe = manifest.resolution.timeframe ?: return null
        if (manifest.isSynthetic || manifest.licence.name == "UNKNOWN") return null
        return com.fot.core.p23.qx.QxDirectIdea(selection.datasetId, manifest.instrument, timeframe, model, goal, knowledgeFor(selection, manifest, topic))
    }

    /** Background for a proposal: only what was known before the end of the data that the research may read. */
    private fun knowledgeFor(selection: DatasetSource.Catalog, manifest: DatasetManifest, topic: String): KnowledgeBrief {
        val limit = qxDevelopmentLimit(selection.datasetId) ?: return KnowledgeBrief("", emptyList())
        return p23Facade.knowledge.brief(KnowledgeQuery(
            text = "$topic ${manifest.instrument}", instrument = manifest.instrument, assetClass = manifest.assetClass, timeframe = manifest.resolution.label,
            asOfMs = minOf(limit, selection.toMs ?: Long.MAX_VALUE, manifest.timeRangeUtc.lastEventMs),
        ))
    }

    fun proposeQxDraft(selection: DatasetSource.Catalog, model: String, goal: String, topic: String = goal): com.fot.core.p23.qx.QxDiscoveryResult {
        val manifest = datasetCatalog?.get(selection.datasetId)
            ?: return com.fot.core.p23.qx.QxDiscoveryResult.Blocked("Catalog dataset unavailable.")
        val timeframe = manifest.resolution.timeframe
            ?: return com.fot.core.p23.qx.QxDiscoveryResult.Blocked("A bar timeframe is required.")
        if (manifest.isSynthetic || manifest.licence.name == "UNKNOWN")
            return com.fot.core.p23.qx.QxDiscoveryResult.Blocked("Non-synthetic dataset with declared licence required.")
        return com.fot.core.p23.qx.QxAiDiscovery.propose(selection.datasetId, manifest.instrument, timeframe,
            model, goal, "qx-ai-" + java.util.UUID.randomUUID(), knowledgeFor(selection, manifest, topic), p23Facade::executeGateway)
    }

    private val qxDiscoveryLoop by lazy {
        qxPlanStore?.let { store ->
            com.fot.core.p23.qx.QxDiscoveryLoop(File(dir, "qx-discovery-batches"), qxBridge, store,
                // The first line of the goal is the question of the owner, the rest reports earlier attempts.
                propose = { request, model, goal -> proposeQxDraft(request.selection, model, goal, goal.lineSequence().first()) },
                runPlan = { id, token -> runQxFrozenPlan(id, com.fot.core.p23.v4.protocol.ProtocolRunOptions(cancellation = token)) })
        }
    }

    fun qxBatchIds(): List<String> = qxDiscoveryLoop?.ids().orEmpty()

    @Synchronized fun createQxBatch(request: com.fot.core.p23.qx.QxResearchRequest, model: String, question: String, maxAttempts: Int): com.fot.core.p23.qx.QxBatchResult =
        qxDiscoveryLoop?.create(request, model, question, maxAttempts)
            ?: com.fot.core.p23.qx.QxBatchResult.Blocked("Persistent discovery storage unavailable.")

    @Synchronized fun loadQxBatch(id: String): com.fot.core.p23.qx.QxBatchResult =
        qxDiscoveryLoop?.load(id) ?: com.fot.core.p23.qx.QxBatchResult.Blocked("Persistent discovery storage unavailable.")

    @Synchronized fun runQxBatch(id: String, token: com.fot.core.p23.v4.OptimizationCancellation): com.fot.core.p23.qx.QxBatchResult =
        (qxDiscoveryLoop?.run(id, token) ?: com.fot.core.p23.qx.QxBatchResult.Blocked("Persistent discovery storage unavailable.")).also { refreshChartDatasets() }

    /** Not locked by a running test: the chart asks this too. */
    internal fun labDevelopmentLimit(datasetId: String, fromMs: Long): Long? =
        if (persist) qxPlanStore?.developmentLimitFrom(datasetId, fromMs) else Long.MAX_VALUE

    fun qxDevelopmentLimit(datasetId: String): Long? =
        if (persist) qxPlanStore?.developmentLimit(datasetId) else Long.MAX_VALUE

    /** Compares the factors on this dataset and comparable ones, before every reserved holdout. */
    fun compareFactors(datasetId: String, cancelled: () -> Boolean, progress: (Int, Int) -> Unit): com.fot.core.p23.qx.QxFactorComparison.Result {
        val catalog = datasetCatalog
            ?: return com.fot.core.p23.qx.QxFactorComparison.Result.Unavailable("Catalog dataset unavailable.")
        val comparison = com.fot.core.p23.qx.QxFactorComparison(catalog, qxTrials, ::qxDevelopmentLimit)
        val result = comparison.run(datasetId, cancelled, progress)
        // A result that cannot be stored is still shown.
        if (result is com.fot.core.p23.qx.QxFactorComparison.Result.Done) runCatching {
            comparison.remember(result, com.fot.core.p23.agent.knowledge.KnowledgeLedger(p23Facade.memoryStore), p23Facade.memoryStore)
            memoryChanged()
        }.noted("Keeping the comparison of factors")
        return result
    }

    /** Asks why price levels break or reverse on this dataset, before every reserved holdout, and stores the answer. */
    fun studyLevels(datasetId: String): com.fot.core.p23.qx.QxLevelResearch.Result {
        val research = com.fot.core.p23.qx.QxLevelResearch(datasetCatalog ?: return com.fot.core.p23.qx.QxLevelResearch.Result.Unavailable("Catalog dataset unavailable."), qxTrials, ::qxDevelopmentLimit)
        val result = research.run(datasetId)
        if (result is com.fot.core.p23.qx.QxLevelResearch.Result.Done) runCatching {
            research.remember(result, com.fot.core.p23.agent.knowledge.KnowledgeLedger(p23Facade.memoryStore), p23Facade.memoryStore)
            levelModels?.learn(result)
            memoryChanged()
        }.noted("Keeping the study of levels")
        return result
    }

    fun qxFrozenPlanIds(): List<String> = qxPlanStore?.ids().orEmpty()

    @Synchronized fun freezeQxPlan(request: com.fot.core.p23.qx.QxResearchRequest): com.fot.core.p23.qx.QxPlanResult =
        (qxPlanStore?.freeze(request) ?: com.fot.core.p23.qx.QxPlanResult.Blocked("Persistent research storage is not available.")).also { refreshChartDatasets() }

    private val qxProtocolLock = Any()

    /** One test at a time, whoever started it. */
    fun runQxFrozenPlan(id: String, options: com.fot.core.p23.v4.protocol.ProtocolRunOptions): com.fot.core.p23.v4.protocol.ResearchDossier = synchronized(qxProtocolLock) {
        val store = checkNotNull(qxPlanStore) { "Persistent research storage is not available." }
        when (val restored = store.restore(id)) {
            is com.fot.core.p23.qx.QxPlanResult.Ready -> research.run("plan-$id-${labRuns.incrementAndGet()}", "Test of the frozen rule $id", active = { !options.cancellation.isCancelled }) { qxBridge.run(restored.prepared, qxProtocol, options) }
            is com.fot.core.p23.qx.QxPlanResult.Blocked -> error(restored.reason)
            is com.fot.core.p23.qx.QxPlanResult.Saved -> error("Unexpected plan state.")
        }
    }

    /** Tests a frozen plan again to show its trades. Nothing is written. Takes seconds for a year of bars. */
    internal fun replayQxPlan(id: String, interrupted: () -> Boolean): com.fot.core.p23.qx.QxReplayResult = replayQxPlan(id, false, interrupted)

    internal fun replayQxPlan(id: String, forFile: Boolean, interrupted: () -> Boolean): com.fot.core.p23.qx.QxReplayResult =
        when (val restored = qxPlanStore?.restore(id)) {
            is com.fot.core.p23.qx.QxPlanResult.Ready ->
                qxBridge.replay(restored.prepared, com.fot.core.p23.v4.protocol.ResearchProtocol.experiment(experimentStore, id), forFile, interrupted)
            is com.fot.core.p23.qx.QxPlanResult.Blocked -> com.fot.core.p23.qx.QxReplayResult.Unavailable(restored.reason)
            else -> com.fot.core.p23.qx.QxReplayResult.Unavailable("The plan is not available.")
        }

    /** The tested rule of the plan [id] with an account of the owner. */
    internal fun accountOf(id: String, question: AccountQuestion, rateId: String?): AccountResult {
        val catalog = datasetCatalog ?: return AccountResult.Unavailable("There is no list of datasets.")
        return when (val restored = qxPlanStore?.restore(id)) {
            is com.fot.core.p23.qx.QxPlanResult.Ready -> qxBridge.account(restored.prepared, question, catalog, rateId)
            is com.fot.core.p23.qx.QxPlanResult.Blocked -> AccountResult.Unavailable(restored.reason)
            else -> AccountResult.Unavailable("The plan is not available.")
        }
    }

    /** The trades of the plan [id] at the bid and ask that are saved for its days. */
    internal fun quotesOf(id: String, cancelled: () -> Boolean): QuoteFills.Answer {
        val archive = quoteArchive ?: return QuoteFills.Answer.Unavailable("No bid and ask are saved.")
        return when (val restored = qxPlanStore?.restore(id)) {
            is com.fot.core.p23.qx.QxPlanResult.Ready -> qxBridge.quotes(restored.prepared, QuoteFills(archive), cancelled)
            is com.fot.core.p23.qx.QxPlanResult.Blocked -> QuoteFills.Answer.Unavailable(restored.reason)
            else -> QuoteFills.Answer.Unavailable("The plan is not available.")
        }
    }

    private fun datasetResolver(): DatasetSourceResolver =
        DatasetSourceResolver(datasetCatalog?.let { com.fot.core.p23.marketdata.catalog.CatalogSeriesProvider(it) })

    /**
     * Resolves the selected dataset through the single point-in-time access path. An unavailable
     * source publishes a typed message and returns null: no run starts and nothing falls back to
     * synthetic data.
     */
    fun resolveResearchDataset(): ResolvedDataset? {
        val source = selectedDataset
        if (source == null) {
            val series = activeSeries()
            return ResolvedDataset(series, chartProvenance(series))
        }
        return when (val result = datasetResolver().resolve(source)) {
            is DatasetResolveResult.Resolved -> result.dataset
            is DatasetResolveResult.Unavailable -> {
                val msg = "Dataset unavailable (${result.code}): ${result.message} No run was started."
                publish { message = msg; revision++ }
                null
            }
        }
    }

    /** Picker rows: the shared chart series, the seeded synthetic demo, catalog entries, then quarantined ones. */
    fun datasetChoices(): List<DatasetChoice> {
        val chart = activeSeries()
        val rows = ArrayList<DatasetChoice>()
        rows += DatasetChoice(
            key = DatasetChoice.CHART_KEY,
            name = "Chart series",
            instrument = chart.symbol,
            resolution = chart.timeframe.label,
            range = "${chart.candles.size} bars" + rangeLabel(chart.candles.firstOrNull()?.openTimeEpochMs, chart.candles.lastOrNull()?.openTimeEpochMs),
            licence = chartProvenance(chart).licence,
            isSynthetic = chart.isSynthetic,
            source = null,
        )
        val demo = SYNTHETIC_DEMO
        rows += DatasetChoice(
            key = DatasetChoice.SYNTHETIC_KEY,
            name = "${demo.label} (seed ${demo.seed})",
            instrument = demo.symbol,
            resolution = demo.timeframe.label,
            range = "${demo.count} bars, reproducible",
            licence = DatasetProvenance.LICENCE_SYNTHETIC,
            isSynthetic = true,
            source = demo,
        )
        val catalog = datasetCatalog
        if (catalog != null) {
            catalog.list().forEach { m ->
                val eventLevel = m.resolution.timeframe == null
                rows += DatasetChoice(
                    key = m.datasetId,
                    name = com.fot.core.p23.marketdata.catalog.DatasetAdapters.provenance(m).name,
                    datasetId = m.datasetId,
                    instrument = m.instrument,
                    resolution = m.resolution.label,
                    range = "${m.recordCount} records" + rangeLabel(m.timeRangeUtc.firstEventMs, m.timeRangeUtc.lastEventMs),
                    licence = m.licence.name,
                    isSynthetic = m.isSynthetic,
                    source = if (eventLevel) null else DatasetSource.Catalog(m.datasetId),
                    unavailableReason = if (eventLevel) "Quotes or trades only: bar research needs a bar resolution (tick replay is H03)." else null,
                )
            }
            catalog.quarantined().forEach { m ->
                rows += DatasetChoice(
                    key = "quarantine:${m.datasetId}",
                    name = com.fot.core.p23.marketdata.catalog.DatasetAdapters.provenance(m).name,
                    datasetId = m.datasetId,
                    instrument = m.instrument,
                    resolution = m.resolution.label,
                    range = "${m.recordCount} records" + rangeLabel(m.timeRangeUtc.firstEventMs, m.timeRangeUtc.lastEventMs),
                    licence = m.licence.name,
                    isSynthetic = m.isSynthetic,
                    source = null,
                    unavailableReason = "Quarantined by the owner; it cannot be used for research.",
                    quarantined = true,
                )
            }
        }
        return rows
    }

    /** The picker row matching [selectedDataset]. */
    fun selectedDatasetChoice(choices: List<DatasetChoice> = datasetChoices()): DatasetChoice {
        val key = when (val s = selectedDataset) {
            null -> DatasetChoice.CHART_KEY
            is DatasetSource.Synthetic -> DatasetChoice.SYNTHETIC_KEY
            is DatasetSource.Catalog -> s.datasetId
        }
        return choices.firstOrNull { it.key == key && !it.quarantined }
            ?: choices.firstOrNull { it.quarantined && it.datasetId == key }
            ?: DatasetChoice.missing(selectedDataset)
    }

    /** The group of the data center that [symbol] belongs to. */
    private fun pairGroup(symbol: String): String = com.fot.core.p23.marketdata.live.Brokers.dukascopy(symbol)?.group ?: when (com.fot.core.model.InstrumentClassifier.classify(symbol)) {
        com.fot.core.model.AssetClass.FX -> "Forex"
        com.fot.core.model.AssetClass.METAL -> "Metals"
        com.fot.core.model.AssetClass.INDEX -> "Indices"
        com.fot.core.model.AssetClass.CRYPTO -> "Crypto"
        else -> "Other"
    }

    private fun rangeLabel(fromMs: Long?, toMs: Long?): String {
        if (fromMs == null || toMs == null) return ""
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        return " · ${fmt.format(java.util.Date(fromMs))} to ${fmt.format(java.util.Date(toMs))} UTC"
    }

    // ------------------------------------------------------------------ V5 H02 dataset replay

    /** Bar-by-bar replay of the selected dataset through the shared kernel (prefix only, no future bars). */
    var datasetReplay: ReplayStrategySession? by mutableStateOf(null)
        private set
    var datasetReplaySnapshot: ReplaySnapshot? by mutableStateOf(null)
        private set

    fun openDatasetReplay() {
        val dataset = resolveResearchDataset() ?: return
        val strategy = ResearchStrategyFactory.baseTrend()
        val session = ReplayStrategySession.fromDataset(
            strategy = strategy,
            dataset = dataset,
            config = ExecutionConfig(strategyId = strategy.id, strategyVersion = strategy.version),
        )
        val snapshot = session.snapshot()
        val msg = "Dataset replay opened on ${dataset.provenance.name} at bar ${snapshot.currentIndex + 1} of ${snapshot.totalBars}."
        publish { datasetReplay = session; datasetReplaySnapshot = snapshot; message = msg; revision++ }
    }

    fun stepDatasetReplay(bars: Int) {
        val session = datasetReplay ?: return
        val target = (session.currentIndex + bars).coerceIn(session.minIndex, session.snapshot().totalBars - 1)
        session.seek(target)
        val snapshot = session.snapshot()
        publish { datasetReplaySnapshot = snapshot; revision++ }
    }

    fun closeDatasetReplay() {
        publish { closeDatasetReplayInternal(); revision++ }
    }

    private fun closeDatasetReplayInternal() {
        datasetReplay = null
        datasetReplaySnapshot = null
    }

    fun exportLatestReport() {
        val report = latestBacktest
        if (report == null) {
            publish { message = "Run a Backtest Lab report before exporting." }
            return
        }
        val markdown = BacktestLabExporter.toMarkdown(report)
        val msg = "Exported markdown report for run ${report.runId}."
        publish { latestExport = markdown; message = msg; revision++ }
    }

    // ------------------------------------------------------------------ AI roles

    fun runAiRoles() {
        val outputs = orchestrator.runAllAiRoles(activeSeries(), nowMs = nowMs())
        val completed = outputs.count { it.status == "COMPLETED" }
        val notConfigured = outputs.count { it.status == "NOT_CONFIGURED" }
        val errors = outputs.count { it.status == "ERROR" }
        val msg = "Executed ${outputs.size} bounded deterministic roles: $completed completed, $notConfigured not configured, $errors error. External AI provider NOT CONFIGURED."
        publish { message = msg; revision++ }
    }

    // ------------------------------------------------------------------ templates

    fun evaluateTemplates() {
        val report = orchestrator.evaluateTemplates(activeSeries(), nowMs = nowMs())
        val count = orchestrator.latestTemplateEvaluations.size
        val msg = "Evaluated $count templates. Recommended: ${report.recommendedTemplateIds.joinToString().ifBlank { "none" }}."
        publish { message = withCount(msg); revision++ }
    }

    fun generateDrafts() {
        val drafts = orchestrator.generateAiDrafts(activeSeries(), nowMs = nowMs())
        val msg = "Generated ${drafts.size} isolated AI draft(s). Personal templates were not changed."
        publish { message = msg; revision++ }
    }

    fun applyDraft(draftId: String) {
        val result = templateOs.applyAiDraft(draftId, confirmed = true, nowMs = nowMs())
        val msg = when (result) {
            is TemplateOutcome.Ok -> "Applied draft as NEW user template '${result.value.name}' (${result.value.id}). Existing templates were not overwritten."
            is TemplateOutcome.Error -> "Apply failed: ${result.code} — ${result.message}"
        }
        publish {
            if (result is TemplateOutcome.Ok) terminal.notifyTemplatesChanged()
            message = msg
            revision++
        }
    }

    fun discardDraft(draftId: String) {
        val discarded = templateOs.discardAiDraft(draftId)
        publish {
            if (discarded) message = "Discarded AI draft $draftId."
            revision++
        }
    }

    fun selectTemplateForHistory(templateId: String) {
        publish {
            selectedTemplateId = templateId
            revision++
        }
    }

    fun applyTemplate(templateId: String) {
        publish {
            if (terminal.applyTemplateById(templateId)) {
                selectedTemplateId = templateId
                message = "Applied template '$templateId' to the shared chart state."
            }
            revision++
        }
    }

    fun undoTemplate(templateId: String) {
        val result = templateOs.undoLastChange(templateId, nowMs())
        val msg = when (result) {
            is TemplateOutcome.Ok -> "Undid last change to '${result.value.name}' (${result.value.id})."
            is TemplateOutcome.Error -> "Undo failed: ${result.code} — ${result.message}"
        }
        publish {
            if (result is TemplateOutcome.Ok) terminal.notifyTemplatesChanged()
            message = msg
            revision++
        }
    }

    fun rollbackTemplate(templateId: String, versionId: String) {
        val result = templateOs.rollbackToVersion(templateId, versionId, nowMs())
        val msg = when (result) {
            is TemplateOutcome.Ok -> "Rolled back '${result.value.name}' to $versionId."
            is TemplateOutcome.Error -> "Rollback failed: ${result.code} — ${result.message}"
        }
        publish {
            if (result is TemplateOutcome.Ok) terminal.notifyTemplatesChanged()
            message = msg
            revision++
        }
    }

    fun restoreBuiltInDefaults() {
        val count = templateOs.restoreDefaults(nowMs())
        publish {
            terminal.notifyTemplatesChanged()
            message = "Restored $count built-in template(s) to factory defaults. User templates were preserved."
            revision++
        }
    }

    // ------------------------------------------------------------------ strategy versions

    /** Creates a new immutable DRAFT version of the base research strategy. Never overwrites an existing version. */
    fun createDraftVersion() {
        val base = ResearchStrategyFactory.baseTrend()
        val existing = versionStore.versionsForStrategy(base.id).size
        var nextNumber = existing + 1
        var candidate = base.copy(version = "1.0.$nextNumber")
        while (versionStore.find("${candidate.id}@${candidate.version}") != null) {
            nextNumber++
            candidate = base.copy(version = "1.0.$nextNumber")
        }
        val result = versionStore.createDraftVersion(
            definition = candidate,
            reasonForModification = "User-created research draft from Strategy Lab",
            changeSummary = listOf("Created immutable draft version from the base trend research strategy"),
            parametersNew = mapOf("version" to candidate.version, "strategy" to candidate.id),
            nowMs = nowMs(),
        )
        val msg = when (result) {
            is VersionStoreResult.Ok -> "Created immutable DRAFT version ${result.record.versionId}. Submit it as a candidate to run validation evidence."
            is VersionStoreResult.Error -> "Draft creation failed: ${result.code} — ${result.message}"
        }
        publish { message = msg; revision++ }
    }

    fun submitCandidate(versionId: String) {
        val result = versionStore.submitCandidate(versionId, nowMs())
        val msg = when (result) {
            is VersionStoreResult.Ok -> "Submitted $versionId as CANDIDATE. It still needs backtest, walk-forward, out-of-sample, paper-forward, risk and critic evidence before human approval."
            is VersionStoreResult.Error -> "Submit failed: ${result.code} — ${result.message}"
        }
        publish { message = msg; revision++ }
    }

    fun approveOrPromote(versionId: String) {
        val version = versionStore.find(versionId)
        if (version == null) {
            publish { message = "Version $versionId not found."; revision++ }
            return
        }
        val msg = when (version.state) {
            PromotionState.PAPER_FORWARD_TESTED -> {
                val result = versionStore.submitForHumanApproval(
                    versionId = versionId,
                    approval = OwnerApproval(
                        approverId = "local-user",
                        approvedAtEpochMs = nowMs(),
                        reference = "Explicit human approval recorded in Strategy Lab UI",
                    ),
                    nowMs = nowMs(),
                )
                when (result) {
                    is VersionStoreResult.Ok -> "Human approval recorded for $versionId. State=${result.record.state}. Promotion still requires the separate confirmation action."
                    is VersionStoreResult.Error -> "Approval failed: ${result.code} — ${result.message}"
                }
            }
            PromotionState.HUMAN_APPROVAL -> {
                // V5 R07: promotion needs a HumanConfirmation from the confirmation dialog; this only opens it.
                pendingConfirmation = PendingConfirmation(
                    purpose = ConfirmationPurpose.PROMOTE,
                    strategyId = version.strategyId,
                    targetVersionId = versionId,
                    consequence = "Promoting makes $versionId the active version of ${version.strategyId}" +
                        (versionStore.activeVersionId(version.strategyId)?.let { " in place of $it (kept for rollback)" } ?: "") +
                        ". Research and simulated paper trading only; no live order is placed.",
                )
                "Confirm the promotion of $versionId in the confirmation panel. Nothing changes until you type the phrase."
            }
            else -> "Version $versionId is ${version.state}. Human approval is only available after PAPER_FORWARD_TESTED; the autonomous pipeline never promotes."
        }
        publish { message = msg; revision++ }
    }

    // ------------------------------------------------------------------ V5 R07 human confirmation, rollback, review

    /** The promotion or rollback awaiting a person in the confirmation panel. Never persisted: process death cancels it. */
    var pendingConfirmation: PendingConfirmation? by mutableStateOf(null)
        private set

    /** Last governance error (promotion or rollback refused); the active version is unchanged when set. */
    var lastGovernanceError: String? by mutableStateOf(null)
        private set

    fun cancelConfirmation() {
        pendingConfirmation = null
    }

    /** The controller clock, for timestamps the confirmation panel records. */
    fun clockMs(): Long = nowMs()

    /** Called by the confirmation panel with the token it issued. */
    fun promoteConfirmed(versionId: String, confirmation: HumanConfirmation) {
        val result = versionStore.promoteApprovedVersion(versionId, confirmation, nowMs())
        val msg = when (result) {
            is VersionStoreResult.Ok -> { lastGovernanceError = null; "Promoted $versionId after explicit human confirmation by ${confirmation.actorLabel}. Previous active version is preserved for rollback." }
            is VersionStoreResult.Error -> "Promotion failed: ${result.code} — ${result.message}. Active version unchanged.".also { lastGovernanceError = it }
        }
        pendingConfirmation = null
        publish { message = msg; revision++ }
    }

    /** Opens the rollback panel for [targetVersionId]. Warnings (a target invalidated in the ledger) are shown there. */
    fun requestRollback(targetVersionId: String) {
        val target = versionStore.find(targetVersionId) ?: run { publish { message = "Version $targetVersionId not found."; revision++ }; return }
        val active = versionStore.activeVersionId(target.strategyId)
        if (active == targetVersionId) { publish { message = "$targetVersionId is already the active version."; revision++ }; return }
        val warnings = p23Facade.memoryStore.all()
            .filter { it.strategyVersion.isNotBlank() && it.strategyVersion == target.strategyVersion && it.invalidations.isNotEmpty() }
            .map { "Ledger claim ${it.id} about this version is invalidated: ${it.invalidations.last().reason}" }
        pendingConfirmation = PendingConfirmation(
            purpose = ConfirmationPurpose.ROLLBACK,
            strategyId = target.strategyId,
            targetVersionId = targetVersionId,
            consequence = "Rolling back makes $targetVersionId the active version of ${target.strategyId}" +
                (active?.let { " and stops using $it" } ?: "") + ". Versions are not deleted; the change is recorded with your reason.",
            warnings = warnings,
        )
    }

    /** Called by the confirmation panel after the two-step confirm, with the required reason. */
    fun rollbackConfirmed(targetVersionId: String, reason: String, confirmation: HumanConfirmation) {
        val pending = pendingConfirmation
        val strategyId = versionStore.find(targetVersionId)?.strategyId ?: pending?.strategyId.orEmpty()
        val result = versionStore.rollbackTo(strategyId, targetVersionId, reason, confirmation, nowMs(), warnings = pending?.warnings.orEmpty())
        val msg = when (result) {
            is VersionStoreResult.Ok -> { lastGovernanceError = null; "Rolled back $strategyId to $targetVersionId (confirmed by ${confirmation.actorLabel}): $reason" }
            is VersionStoreResult.Error -> "Rollback failed: ${result.code} — ${result.message}. Active version unchanged.".also { lastGovernanceError = it }
        }
        pendingConfirmation = null
        publish { message = msg; revision++ }
    }

    /** The R-multiples of [version] on bars after its approval, and the latest regime label: from the paper session that trades it, or from its last test on new bars. */
    private fun forwardOf(version: StrategyVersionRecord): Pair<List<Double>, String?> {
        val snap = paperEngine?.snapshot()?.takeIf { it.strategyId == version.strategyId && it.strategyVersion == version.strategyVersion }
        // The desk follows a version for longer than a chart is open. The same trades must not count twice, so the longer record counts.
        val slot = desk.evidence(version.versionId).trades
        // A trade that the owner closed says nothing about the rule.
        val own = snap?.closedTrades.orEmpty().filter { it.trade.exitReason != PaperTradingEngine.OWNER_EXIT }
        if (slot.isNotEmpty() && slot.size >= own.size) return slot.map { it.rMultiple } to slot.last().regime
        if (snap != null && own.isNotEmpty()) return own.map { it.trade.rMultiple } to snap.decisions.lastOrNull()?.marketRegime
        val test = rules.tests.lastOrNull { it.versionId == version.versionId }
        return test?.rMultiples.orEmpty() to snap?.decisions?.lastOrNull()?.marketRegime
    }

    /** Review signals for a version (degradation, unfamiliar regime, fragile parameters). Reads only. */
    fun reviewSignals(versionId: String): Pair<DegradationState, List<StrategySignal>>? {
        val v = versionStore.find(versionId) ?: return null
        val (paperR, regime) = forwardOf(v)
        return StrategyReviewSignals.evaluate(v, paperR, regime)
    }

    /** "Start review": creates a DRAFT candidate from the signals. The active version is not touched. */
    fun startReview(versionId: String) {
        val v = versionStore.find(versionId) ?: return
        val signals = reviewSignals(versionId)?.second.orEmpty()
        val newVersion = "${v.strategyVersion}-review-${versionStore.versionsForStrategy(v.strategyId).size + 1}"
        val msg = when (val r = V4ReviewCandidateFactory.startReview(versionStore, v, signals, newVersion, nowMs())) {
            is VersionStoreResult.Ok -> "Review draft ${r.record.versionId} created from ${signals.joinToString { it.flag.label }}. It must pass the research protocol, all 12 gates and human approval; the active version is unchanged."
            is VersionStoreResult.Error -> "Review not started: ${r.code} — ${r.message}"
        }
        publish { message = msg; revision++ }
    }

    // ------------------------------------------------------------------ the approved rule on the live chart (§18)

    private class RuleAnswer(val stamp: String, val view: com.fot.feature.workspace.terminal.RuleLayerView?)

    /** The last answer for each market of a chart. The chart draws again when one comes. */
    private var ruleAnswers: Map<String, RuleAnswer> by mutableStateOf(emptyMap())
    private val ruleAsked: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val ruleWorker by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { task -> Thread(task, "fot-rule-layer").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    }

    /**
     * The approved rule of the market of [pane] on [bars]. Called while the chart draws: it answers with what it has, and
     * when the rule, its tests, its alarm or the bars changed, it works out a new answer on its own thread.
     */
    private fun ruleLayerFor(pane: com.fot.core.charts.engine.ChartPaneState, bars: List<Candle>): com.fot.feature.workspace.terminal.RuleLayerView? {
        val instrument = terminal.instruments.firstOrNull { it.id.value == pane.instrumentId } ?: return null
        val timeframe = pane.timeframe()
        val strategyId = com.fot.core.p23.qx.evolution.StrategyEvolution.strategyId(com.fot.core.p23.marketdata.live.Brokers.symbolAt(instrument), timeframe)
        val versions = versionStore.versionsForStrategy(strategyId)
        if (versions.isEmpty()) return null
        val active = versionStore.activeVersionId(strategyId)
        val version = com.fot.core.p23.qx.evolution.ApprovedRuleLayer.choose(versions, active) ?: return null
        val seen = rules.tests.filter { it.versionId == version.versionId }
        // Paper trades close on a new bar, so the bars stand for the alarm too.
        val stamp = listOf(version.versionId, version.state, version.archived, active, seen.size, seen.lastOrNull()?.id, bars.size, bars.lastOrNull()?.openTimeEpochMs).joinToString("|")
        val key = "${pane.instrumentId}|${pane.timeframeLabel}"
        val have = ruleAnswers[key]
        if (have?.stamp != stamp && ruleAsked.add("$key#$stamp")) {
            val alarm = reviewSignals(version.versionId)?.second?.firstOrNull { it.flag == com.fot.core.autonomous.evolution.StrategyFlag.DEGRADATION_SUSPECTED }?.evidence
            val series = orchestrator.buildMarketSeries(terminal.snapshotFor(pane)).copy(candles = bars)
            ruleWorker.execute {
                val view = runCatching { ruleView(instrument, version, active, series, alarm) }.getOrElse {
                    com.fot.feature.workspace.terminal.RuleLayerView(version.name, "Not on these bars", "The rule could not run on these bars: ${it.javaClass.simpleName}.", drawn = false, fromMs = null, trades = emptyList())
                }
                publish { ruleAnswers = ruleAnswers + (key to RuleAnswer(stamp, view)) }
                ruleAsked.remove("$key#$stamp")
            }
        }
        return have?.view
    }

    /** Runs [version] on [series]. Reads files, so never on the main thread. */
    private fun ruleView(
        instrument: com.fot.core.model.Instrument, version: StrategyVersionRecord, active: String?, series: MarketSeries, alarm: String?,
    ): com.fot.feature.workspace.terminal.RuleLayerView {
        val planId = version.parametersNew[com.fot.core.p23.qx.evolution.StrategyEvolution.PLAN]
        // The costs of its tests, so that the chart shows what was tested.
        val costs = runCatching { qxPlanStore?.all()?.firstOrNull { it.specHash == planId }?.request?.costs }.getOrNull() ?: LiveSources.assumedCosts(instrument)
        val tests = runCatching { forwardTests.all() }.getOrNull().orEmpty().filter { it.versionId == version.versionId }
        val title = "${version.name}, version ${version.strategyVersion}"
        fun price(p: Double) = String.format(java.util.Locale.ROOT, "%.${instrument.pricePrecision.coerceIn(0, 8)}f", p)
        return when (val got = com.fot.core.p23.qx.evolution.ApprovedRuleLayer.layer(version, active, series, costs, tests, alarm)) {
            is com.fot.core.p23.qx.evolution.ApprovedRuleLayer.Outcome.Stopped ->
                com.fot.feature.workspace.terminal.RuleLayerView(title, "Stopped", "Its signals are not drawn. ${got.reason}", drawn = false, fromMs = null, trades = emptyList())
            is com.fot.core.p23.qx.evolution.ApprovedRuleLayer.Outcome.Unavailable ->
                com.fot.feature.workspace.terminal.RuleLayerView(title, "Not on these bars", got.reason, drawn = false, fromMs = null, trades = emptyList())
            is com.fot.core.p23.qx.evolution.ApprovedRuleLayer.Outcome.Drawn -> {
                val open = got.open
                val trades = got.trades.map { t ->
                    val drawn = TradeOverlayAdapters.fromSimulated(t, TradeSource.RULE)
                    if (t === open) drawn.copy(exit = null, outcome = com.fot.core.charts.overlay.TradeOutcome.OPEN, rMultiple = null) else drawn
                }
                val side = open?.let { if (it.direction == com.fot.core.model.Direction.SHORT) "Short" else "Long" }
                val count = got.trades.size
                val now = if (open == null) "Now it is out of the market." else
                    "Now ${side!!.lowercase()} from ${price(open.entryPrice)}, stop ${price(open.initialStopPrice)}" + (open.targetPrice.takeIf { it.isFinite() && it > 0.0 }?.let { ", target ${price(it)}" } ?: "") + "."
                val signals = when (count) { 0 -> "No signal yet"; 1 -> "1 signal"; else -> "$count signals" }
                com.fot.feature.workspace.terminal.RuleLayerView(
                    title, state = side?.let { "$it now" } ?: if (count == 0) "No signal yet" else "Out of the market",
                    text = "$signals on bars that its research never read, since ${com.fot.core.p23.agent.knowledge.KnowledgePack.day(got.fromMs)}. $now " +
                        "Same engine and costs as its tests. Nothing here is an order, and no order leaves the phone.",
                    drawn = true, fromMs = got.fromMs, trades = trades,
                )
            }
        }
    }

    fun rejectVersion(versionId: String) {
        val result = versionStore.rejectVersion(versionId, "Rejected by user in Strategy Lab after reviewing evidence", nowMs())
        val msg = when (result) {
            is VersionStoreResult.Ok -> "Rejected $versionId. Active strategy pointer was not changed."
            is VersionStoreResult.Error -> "Reject failed: ${result.code} — ${result.message}"
        }
        publish { message = msg; revision++ }
    }

    // ------------------------------------------------------------------ paper trading (simulated only)

    private fun paperArchiveFile(symbol: String, timeframeLabel: String): File {
        val safe = (symbol + "_" + timeframeLabel).lowercase().map { if (it.isLetterOrDigit() || it == '.' || it == '-' || it == '_') it else '_' }.joinToString("").take(48)
        return File(dir, "paper_session_$safe.json")
    }

    private fun paperStoreFor(symbol: String, timeframeLabel: String): PaperTradingStore =
        paperArchiveStores.getOrPut(symbol + "|" + timeframeLabel) {
            PaperTradingStore(if (persist) paperArchiveFile(symbol, timeframeLabel) else null)
        }

    /**
     * Every open position on live candles: its signed amount as a share of the capital of the sessions that hold
     * one. Every session counts as the same capital, because they can be in different currencies.
     */
    private fun openLivePositions(): Map<String, Double> {
        val current = paperSession?.snapshot()
        val open = live.settings.instruments.flatMap { market ->
            Timeframe.entries.mapNotNull { t ->
                current?.takeIf { it.symbol == market.symbol && it.timeframeLabel == t.label } ?: savedPaperSession(market.symbol, t.label)
            }
        }.filter { !it.dataIsSynthetic && it.position != null && it.account.equity > 0.0 }
        return open.groupBy { it.symbol }.mapValues { (_, sessions) -> sessions.sumOf { (if (it.position!!.direction == Direction.SHORT) -1 else 1) * it.account.openExposure / it.account.equity } / open.size }.filterValues { it != 0.0 }
    }

    private fun savedPaperSession(symbol: String, timeframeLabel: String): PaperEngineSnapshot? {
        val file = paperArchiveFile(symbol, timeframeLabel)
        return if (persist && file.exists()) PaperTradingStore(file).load().snapshot?.takeIf { it.symbol == symbol && it.timeframeLabel == timeframeLabel } else null
    }

    /** End of the bars on the chart when it shows a replay or a dataset, or null when it shows the present. */
    private fun shownPastMs(): Long? {
        val replay = terminal.state.replayAsOfMs
        if (replay == null && !terminal.isDataset()) return null
        val series = activeSeries()
        return series.candles.lastOrNull()?.let { it.openTimeEpochMs + series.timeframe.minutes * 60_000L } ?: replay
    }

    private fun activeTemplateIdentity(): Pair<String, String> {
        val id = terminal.state.templateId
        val version = terminal.templateById(id)?.let { "v${it.schemaVersion}" } ?: "v1"
        return id to version
    }

    /** Paper actions come from the screen and, on live candles, from the feed. One at a time. */
    private val paperLock = Any()
    /** The session as the paper actions see it; [paperEngine] shows the same one on the screen. */
    @Volatile private var paperSession: PaperTradingEngine? = null
    /** The live series the session follows, or null for a session on a fixed set of bars. */
    @Volatile private var paperFollows: LiveSeriesId? = null
    private val paperBars = PaperBarStore(if (persist) File(dir, "paper_bars") else null)
    private val worker by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { task -> Thread(task, "fot-background").apply { isDaemon = true } }
    }
    private val paperContinued = HashSet<LiveSeriesId>()
    /** The last thing said about new candles, so that a problem is not repeated every minute. */
    private var paperNote: String? = null

    init {
        // Saved panes can show datasets. Their bars are read here and not on the main thread.
        if (terminal.datasetsWanted().isNotEmpty()) worker.execute { refreshChartDatasets() }
        worker.execute { com.fot.core.p23.agent.knowledge.FaultyRules.withdraw(p23Facade.memoryStore, nowMs) }
    }

    private fun paperBarKey(id: LiveSeriesId) = SeriesKey(LiveSources.identity(id.instrument).feedId, id.instrument.id, id.timeframe)

    /** The live series of the active pane, or null when it shows demo data. */
    private fun activeLiveSeries(): LiveSeriesId? {
        val pane = terminal.state.activePane()
        if (!terminal.isLive(pane)) return null
        return terminal.instruments.firstOrNull { it.id.value == pane.instrumentId }?.let { LiveSeriesId(it, pane.timeframe()) }
    }

    private fun say(text: String) = publish { message = text; revision++ }

    /** Why no paper session can start on [series] now, or null. */
    private fun paperObstacle(series: MarketSeries, live: LiveSeriesId?): String? = when {
        // A live chart can still be empty.
        terminal.isDataset() -> "This chart shows an imported dataset, which does not go on. Use the Backtest Lab or the replay for it; paper trading needs live or demo candles."
        series.candles.isEmpty() -> "There are no finished candles for ${series.symbol} ${series.timeframe.label} yet. No paper session was started."
        live != null && terminal.state.replayAsOfMs != null -> "Leave the replay first. A paper session on live candles starts now, not in the past."
        else -> null
    }

    /** A saved session goes on with its own rule. A new one trades [version], or the simple trend rule. */
    private fun newPaperEngine(series: MarketSeries, live: LiveSeriesId?, store: PaperTradingStore, restored: PaperEngineSnapshot? = null, version: StrategyVersionRecord? = null): PaperTradingEngine {
        val template = activeTemplateIdentity()
        val rule = version ?: restored?.let { versionStore.find("${it.strategyId}@${it.strategyVersion}") }?.takeIf(com.fot.core.p23.qx.evolution.StrategyEvolution::isRule)
        return orchestrator.createPaperEngine(
            strategy = rule?.definition ?: ResearchStrategyFactory.baseTrend(),
            positionManagement = rule?.let(com.fot.core.p23.qx.evolution.StrategyEvolution::management) ?: com.fot.core.autonomous.execution.PositionManagement(),
            series = series,
            templateId = restored?.templateId ?: template.first,
            templateVersion = restored?.templateVersion ?: template.second,
            costs = live?.let { LiveSources.assumedCosts(it.instrument) } ?: AutonomousOrchestrator.DEMO_COSTS,
            riskPolicy = PaperRiskPolicy.migrate(restored?.riskPolicy, PaperRiskPolicy()).policy,
            // On live candles the known bars only warm the indicators up. The first bar traded is the next one.
            startIndex = restored?.startIndex ?: if (live == null) 0 else series.candles.size,
            restored = restored,
            onSnapshot = { snapshot -> store.save(snapshot) },
            openEnded = live != null,
        )
    }

    private fun usePaperEngine(engine: PaperTradingEngine, live: LiveSeriesId?, store: PaperTradingStore, text: String) {
        paperSession = engine
        paperFollows = live
        orchestrator.recordPaperSummary(engine.summary())
        publish {
            activePaperStore = store
            paperEngine = engine
            message = text
            revision++
        }
    }

    fun startOrLoadPaperSession() = synchronized(paperLock) {
        val series = activeSeries()
        val live = activeLiveSeries()
        paperObstacle(series, live)?.let { say(it); return }
        val current = paperSession
        var switchedFrom: String? = null
        if (current != null) {
            val currentSnap = current.snapshot()
            if (currentSnap.symbol == series.symbol && currentSnap.timeframeLabel == series.timeframe.label) {
                orchestrator.recordPaperSummary(current.summary())
                publish { revision++ }
                return
            }
            val oldStore = activePaperStore
            if (oldStore != null && !oldStore.save(currentSnap)) {
                val warning = oldStore.lastPersistWarning ?: "previous simulated paper session snapshot could not be saved"
                say("Paper session switch failed: previous ${currentSnap.symbol} ${currentSnap.timeframeLabel} session could not be saved. $warning")
                return
            }
            switchedFrom = "${currentSnap.symbol} ${currentSnap.timeframeLabel}"
        }
        val archiveStore = paperStoreFor(series.symbol, series.timeframe.label)
        val archiveLoad = archiveStore.load()
        val legacyLoad = if (archiveLoad.snapshot == null) paperStore.load() else com.fot.core.autonomous.paper.PaperEngineLoadResult(null, null)
        val loaded = if (archiveLoad.snapshot != null || archiveLoad.warning != null) archiveLoad else legacyLoad
        val restored = loaded.snapshot?.takeIf {
            it.symbol == series.symbol && it.timeframeLabel == series.timeframe.label
        }
        val mismatch = loaded.snapshot != null && restored == null
        val ownBars = if (live != null && restored != null) paperBars.bars(paperBarKey(live)).filter { it.openTimeEpochMs >= (restored.firstBarTimeMs ?: 0) } else emptyList()
        var engine = newPaperEngine(if (ownBars.isEmpty()) series else series.copy(candles = ownBars), live, archiveStore, restored)
        val restoreWarning = engine.warnings.lastOrNull()
        var follow = ""
        if (live != null) {
            if (restored == null || engine.restoreRejected) {
                val start = series.copy(candles = series.candles.takeLast(PAPER_WARM_UP_BARS))
                engine = newPaperEngine(start, live, archiveStore)
                follow = if (saveLiveStart(engine, live, archiveStore, start.candles)) " It follows the live candles and trades from the next one on."
                else " It follows the live candles, but it could not be saved and will not survive a restart."
            } else {
                follow = feedPaper(engine, live, series.candles)?.let { " $it" }.orEmpty()
                engine = withoutOldBars(engine, live, archiveStore)
            }
        }
        val warning = loaded.warning
        val baseMessage = when {
            warning != null -> "Paper session load warning: $warning" + if (restored != null) " The session goes on at bar ${restored.nextBarIndex}." else " Started a fresh simulated session."
            restoreWarning != null -> "Paper session load warning: $restoreWarning"
            mismatch -> "Saved paper session was for ${loaded.snapshot!!.symbol} ${loaded.snapshot!!.timeframeLabel}, not ${series.symbol} ${series.timeframe.label}; it was preserved and a fresh simulated session was started."
            restored != null -> "Restored simulated paper session at bar ${restored.nextBarIndex} (${restored.symbol} ${series.timeframe.label})."
            else -> "No saved paper session for ${series.symbol} ${series.timeframe.label}; saved sessions are not overwritten. Started a fresh simulated paper session. No real orders are sent."
        } + follow
        usePaperEngine(engine, live, archiveStore, switchedFrom?.let { "Switched from $it. $baseMessage" } ?: baseMessage)
    }

    private fun saveLiveStart(engine: PaperTradingEngine, live: LiveSeriesId, store: PaperTradingStore, bars: List<Candle>): Boolean =
        store.save(engine.snapshot()) && paperBars.replace(paperBarKey(live), bars)

    /**
     * Gives a live session the finished bars it does not have yet and processes them in order.
     * [shown] are the bars of the feed; when they start too late, the bars between are requested.
     * Returns what the owner should know, or null.
     */
    private fun feedPaper(engine: PaperTradingEngine, live: LiveSeriesId, shown: List<Candle>): String? {
        val next = engine.lastBarTimeMs + live.timeframe.minutes * 60_000L
        var fresh = shown.filter { it.openTimeEpochMs >= next }
        if (fresh.isEmpty()) return null
        val room = PaperBarStore.MAX_BARS + PaperBarStore.MAX_WAITING - engine.barCount
        val full = "More than ${PaperBarStore.MAX_WAITING} candles wait for this session, and it takes no new ones. Reset it to start a new session."
        if (fresh.first().openTimeEpochMs != next) {
            fresh = when (val got = this.live.barsSince(live, next, maxOf(room, 0))) {
                is ProviderResult.Success -> got.value
                is ProviderResult.Failure -> return if (got.code == LiveSources.TOO_MANY_BARS) full else "Candles are missing since the session was saved: ${got.message}"
            }
        }
        if (fresh.size > room) return full
        val saved = paperBars.add(paperBarKey(live), engine.append(fresh))
        val processed = engine.runToEnd()
        return when {
            !saved -> "The new candles could not be saved, so the session cannot go on after a restart."
            engine.paused -> null
            else -> "Processed $processed new candle(s)."
        }
    }

    /** A session that holds many bars goes on without the oldest ones. Its account and its trades stay. */
    private fun withoutOldBars(engine: PaperTradingEngine, live: LiveSeriesId, store: PaperTradingStore): PaperTradingEngine {
        if (engine.barCount <= PaperBarStore.MAX_BARS) return engine
        val session = engine.snapshot()
        val own = paperBars.bars(paperBarKey(live)).filter { it.openTimeEpochMs >= (session.firstBarTimeMs ?: 0) }
        if (own.size != engine.barCount) return engine
        val rolled = PaperSessionRoll.roll(session, own)
        if (rolled.bars.size == own.size) return engine
        val series = MarketSeries(session.symbol, live.timeframe, rolled.bars, LiveSources.identity(live.instrument).feedId, session.feedLabel, isSynthetic = false)
        val next = newPaperEngine(series, live, store, rolled.snapshot)
        // The session is saved first. More bars than it needs do no harm after a crash, fewer would.
        if (next.restoreRejected || !store.save(next.snapshot())) return engine
        paperBars.replace(paperBarKey(live), rolled.bars)
        return next
    }

    private val chartResearch = ChartResearch({ symbol, timeframe -> MarketResearch.of(missionStore.all().orEmpty(), searchLists::all, qxTrials, symbol, timeframe) }, { worker.execute(it) }, ::publish)

    /** What the engines of the chart may know apart from its bars. Only what is there already; nothing is requested for it. */
    private fun readingContext(): ReadingContext {
        val market = terminal.liveOnChart() ?: return ReadingContext()
        val known = marketContext()
        val account = paperEngine?.let { engine ->
            val s = engine.summary()
            val policy = engine.riskPolicy
            AccountState(
                terminal.marketNowMs(), s.equity, s.openExposure, s.dailyPnlPct, s.weeklyPnlPct,
                if (s.highWaterMark > 0) 100 * (s.highWaterMark - s.equity) / s.highWaterMark else null,
                engine.riskPct, policy.maxExposurePct, policy.maxDailyLossPct, policy.maxDrawdownPct, policy.minRiskReward,
            )
        }
        return ReadingContext(flow = known.flow, positions = known.positions, crowd = known.crowd, news = known.news, account = account,
            research = if (persist) chartResearch.of(market.instrument.symbol, market.timeframe.label) else null)
    }

    /** The same without the account and the research of the owner. */
    private fun marketContext(): ReadingContext = terminal.liveOnChart()?.let { ReadingContext(flow = trades.flow, positions = if (positions.enabled) positions.stored(it.instrument.symbol) else null,
        crowd = crowd.known(it.instrument.symbol), news = news.list.near(it.instrument.symbol, terminal.marketNowMs()), others = terminal.otherMarkets()) } ?: ReadingContext(others = terminal.otherMarkets())

    /** New live candles: open forecasts get their answers, and the session on this series goes on, also one that was saved before a restart. */
    private fun followLive(states: List<LiveSeriesState>) {
        scenarios.received(states)
        for (state in states) {
            if (state.snapshot.candles.isEmpty()) continue
            when {
                paperFollows == state.id -> worker.execute { continuePaper(state) }
                paperSession == null && activeLiveSeries() == state.id && terminal.state.replayAsOfMs == null && paperContinued.add(state.id) -> worker.execute {
                    val saved = paperStoreFor(state.id.instrument.id.value, state.id.timeframe.label).load().snapshot
                    if (saved != null && !saved.dataIsSynthetic && !saved.paused && paperSession == null) startOrLoadPaperSession()
                }
            }
        }
    }

    private fun continuePaper(state: LiveSeriesState) = synchronized(paperLock) {
        val engine = paperSession ?: return
        if (paperFollows != state.id) return
        val before = engine.nextBarIndex
        val text = runCatching { feedPaper(engine, state.id, state.snapshot.candles) }
            .getOrElse { "Paper trading could not use the new candles: ${it.message ?: it.javaClass.simpleName}" }
        val processed = engine.nextBarIndex != before
        val store = activePaperStore
        val shorter = if (store == null) engine else runCatching { withoutOldBars(engine, state.id, store) }.noted("Shortening the paper history").getOrDefault(engine)
        if (shorter !== engine) {
            paperSession = shorter
            publish { if (paperEngine === engine) paperEngine = shorter }
        }
        if (processed) orchestrator.recordPaperSummary(engine.summary())
        val said = text == paperNote && !processed
        paperNote = text
        if (text != null && !said) publish { message = appendPaperSaveWarning("${state.id.instrument.symbol} paper session: $text", engine); revision++ }
    }

    fun paperStep() = synchronized(paperLock) {
        val engine = paperSession ?: return
        val step = engine.stepNext()
        orchestrator.recordPaperSummary(engine.summary())
        val base = step?.message ?: when {
            engine.paused -> "Paper trading is paused by user."
            paperFollows != null -> "Every finished candle is processed. The session waits for the next one."
            else -> "No more bars to process."
        }
        say(appendPaperSaveWarning(base, engine))
    }

    fun paperRunToEnd() = synchronized(paperLock) {
        val engine = paperSession ?: return
        val processed = engine.runToEnd(maxBars = 2_000)
        val summary = engine.summary()
        orchestrator.recordPaperSummary(summary)
        say(appendPaperSaveWarning("Processed $processed simulated bar(s). Equity=${"%.2f".format(Locale.ROOT, summary.equity)}. Simulated only.", engine))
    }

    fun paperPause() = synchronized(paperLock) {
        val engine = paperSession ?: return
        engine.pause()
        orchestrator.recordPaperSummary(engine.summary())
        say(appendPaperSaveWarning("Autonomous paper trading paused by user. No bars are processed while paused.", engine))
    }

    fun paperResume() = synchronized(paperLock) {
        val engine = paperSession ?: return
        engine.resume()
        // A live session goes on by itself, so it first processes what came in during the pause.
        val processed = if (paperFollows != null) engine.runToEnd() else 0
        orchestrator.recordPaperSummary(engine.summary())
        val caughtUp = if (processed > 0) " Processed $processed candle(s) that came in meanwhile." else ""
        say(appendPaperSaveWarning("Autonomous paper trading resumed by user.$caughtUp", engine))
    }

    fun paperCancelPending() { runCatching { paperCancel("Cancelled by user") }.onFailure { say(it.message.orEmpty()) } }

    fun paperClosePosition() { runCatching { paperClose("Closed by user") }.onFailure { say(it.message.orEmpty()) } }

    /** Throws the reason when there is no such entry. */
    private fun paperCancel(reason: String, orderId: String? = null): String = paperOrder { engine ->
        val order = engine.snapshot().pendingEntry
        if (order == null || orderId != null && order.id != orderId) error(if (orderId == null) "No pending simulated entry to cancel." else "No pending simulated entry has the ID '$orderId'.")
        engine.cancelPendingEntry(reason)
        "Cancelled pending simulated entry ${order.id}."
    }

    /** Throws the reason when there is no such position or no later bar. */
    private fun paperClose(reason: String, positionId: String? = null): String = paperOrder { engine ->
        val position = engine.snapshot().position
        if (position == null || positionId != null && position.id != positionId) error(if (positionId == null) "No open simulated position to close." else "No open simulated position has the ID '$positionId'.")
        engine.requestExit(reason) ?: error("The session has no later bar. The position stays open.")
        "Simulated position ${position.id} closes at the next open." + if (engine.snapshot().paused) " The session is paused, so this happens after you resume it." else ""
    }

    private fun paperOrder(act: (PaperTradingEngine) -> String): String = synchronized(paperLock) {
        val engine = paperSession ?: error("No simulated paper session is loaded.")
        val done = appendPaperSaveWarning(act(engine), engine)
        orchestrator.recordPaperSummary(engine.summary())
        say(done)
        done
    }

    /** The saved session on the active live chart that a session with another rule would end, or null. */
    fun paperSessionToEnd(): PaperEngineSnapshot? {
        val live = activeLiveSeries() ?: return null
        return paperStoreFor(activeSeries().symbol, live.timeframe.label).load().snapshot?.takeIf { it.closedTrades.isNotEmpty() || it.position != null }
    }

    /** Why [version] cannot be traded on paper on the active chart, or null. */
    fun paperProblem(version: StrategyVersionRecord): String? {
        val live = activeLiveSeries()
        return when {
            live == null -> "Paper trading of this rule needs its market as a live chart. Open it in Chart first."
            !com.fot.core.p23.qx.evolution.StrategyEvolution.fits(version, live.instrument.symbol, live.timeframe) -> "The chart shows ${live.instrument.symbol} ${live.timeframe.label}. This rule was made for another market or bar length."
            !com.fot.core.p23.qx.evolution.StrategyEvolution.testable(version) -> "This version is not in use and not a candidate."
            else -> paperObstacle(activeSeries(), live)
        }
    }

    /** Starts a new session on the active chart. The old one on this series ends. With [version] it trades that rule. */
    fun paperReset(version: StrategyVersionRecord? = null) = synchronized(paperLock) {
        val shown = activeSeries()
        val live = activeLiveSeries()
        (if (version != null) paperProblem(version) else paperObstacle(shown, live))?.let { say(it); return }
        val series = if (live == null) shown else shown.copy(candles = shown.candles.takeLast(PAPER_WARM_UP_BARS))
        val archiveStore = paperStoreFor(series.symbol, series.timeframe.label)
        val fresh = newPaperEngine(series, live, archiveStore, version = version)
        if (!archiveStore.save(fresh.snapshot())) {
            val warning = archiveStore.lastPersistWarning ?: "paper session snapshot could not be saved"
            say("Paper session reset failed: $warning Prior simulated session and persisted file were not overwritten.")
            return
        }
        val barsLost = live != null && !paperBars.replace(paperBarKey(live), series.candles)
        val warning = if (barsLost) " Its candles could not be saved, so it will not survive a restart." else ""
        usePaperEngine(fresh, live, archiveStore, if (version != null) "A new simulated paper session trades ${version.name} from the next candle on. No order leaves the phone.$warning" else "Reset simulated paper session. All prior simulated records were cleared for this session.$warning")
    }

    fun recordPaperToLearning() {
        val engine = paperEngine ?: return
        val summary = engine.summary()
        val closed = engine.closedTradesSnapshot()
        if (closed.isEmpty()) {
            publish { message = "No closed simulated paper trades to record yet."; revision++ }
            return
        }
        val session = engine.snapshot()
        val timeframeLabel = session.timeframeLabel
        val data = if (session.dataIsSynthetic) "Synthetic deterministic OHLC data only; no live market data or broker execution."
        else "Finished candles of ${session.feedLabel}; the fills are simulated and no order reached an exchange."
        val resultId = "paper-${summary.symbol}-$timeframeLabel-${closed.size}-${summary.nextBarIndex}"
        val result = learningStore.recordPaperResult(
            resultId = resultId,
            title = "Simulated paper-forward session ${summary.symbol} $timeframeLabel",
            whatWasLearned = "Simulated paper session processed ${session.nextBarIndex - session.startIndex} bars with ${closed.size} closed trade(s), netPnl=${"%.2f".format(Locale.ROOT, summary.realizedPnl)}, expectancyR=${summary.expectancyR?.let { "%.3f".format(Locale.ROOT, it) } ?: "n/a"}, winRate=${summary.winRatePct?.let { "%.1f%%".format(Locale.ROOT, it) } ?: "n/a"}. Simulation only.",
            paperTradeIds = closed.map { it.trade.id },
            paperJournalRefs = engine.journalSnapshot().map { it.id },
            whatRemainsUncertain = listOf(
                data,
                "Paper-forward results are not proof of future performance and never promote a strategy automatically.",
            ) + closed.count { it.trade.exitReason == PaperTradingEngine.OWNER_EXIT }.let { n -> if (n == 0) emptyList() else listOf("$n trade(s) were closed by the owner and not by the rule.") },
            nowMs = nowMs(),
        )
        val msg = when (result) {
            is com.fot.core.autonomous.evolution.LearningStoreResult.Ok -> "Recorded paper result in Learning Center (${result.record.id})."
            is com.fot.core.autonomous.evolution.LearningStoreResult.AlreadyExists -> "This paper result was already recorded (${result.record.id})."
            is com.fot.core.autonomous.evolution.LearningStoreResult.Error -> "Could not record paper result: ${result.message}"
            else -> "Paper result recorded."
        }
        publish { message = msg; revision++ }
    }

    // ------------------------------------------------------------------ P2.3 infrastructure (research & data)

    fun refreshP23GatewayHealth() {
        val result = p23Facade.refreshGatewayHealth()
        val msg = when (result) {
            is RemoteCallResult.Success -> "Gateway health OK: gateway=${result.value.gateway}, OpenRouter=${result.value.openRouterStatus}, modelsCached=${result.value.modelsCached}."
            is RemoteCallResult.Failure -> "Gateway health failed: ${result.code} — ${result.message}"
        }
        publish { message = msg; revision++ }
    }

    /** Saves the gateway URL; optional gateway token stays in memory only. Returns a validation problem or null. */
    fun configureP23Gateway(url: String, token: String?): String? {
        val problem = p23Facade.configureGateway(url, token)
        publish {
            message = problem ?: if (url.isBlank()) {
                "Gateway URL cleared: gateway NOT CONFIGURED. OpenRouter key remains server-side only."
            } else {
                "Gateway URL saved. Optional gateway token is held in memory only and is never persisted. OpenRouter key stays server-side."
            }
            revision++
        }
        return problem
    }

    fun refreshP23Models() {
        val result = p23Facade.refreshModels()
        val msg = when (result) {
            is RemoteCallResult.Success -> {
                val snapshot = result.value.snapshot
                if (snapshot != null) "Model discovery returned ${snapshot.models.size} model(s). ${snapshot.note.take(200)}"
                else "Model discovery returned ${result.value.status}: ${result.value.error?.message ?: "no model snapshot"}"
            }
            is RemoteCallResult.Failure -> "Model discovery failed: ${result.code} — ${result.message}"
        }
        publish { message = msg; revision++ }
    }

    fun runMasterCycle(): MasterTraderCycleReport? {
        val series = activeSeries()
        val report = masterTrader.runCycle(series)
        countShown(series, listOf(ResearchStrategyFactory.baseTrend()))
        publish {
            latestMasterReport = report
            message = withCount("Master Trader cycle ${report.cycleId}: ${report.status} · ${report.action}. ${report.actionReason.take(160)}")
            revision++
        }
        return report
    }

    // ------------------------------------------------------------------ V4 agent intelligence actions & filters

    var knowledgeText: String by mutableStateOf("")
    var knowledgeSubject: String by mutableStateOf("ALL")
    var knowledgeResult: KnowledgeSearchResult? by mutableStateOf(null)
        private set

    /** Searches the knowledge of the app, the imported packs and the own results for the visible instrument. */
    fun searchKnowledge() {
        val pane = terminal.state.activePane()
        val result = p23Facade.knowledge.search(KnowledgeQuery(
            text = knowledgeText, subjects = KnowledgeSubject.entries.filterTo(HashSet()) { it.name == knowledgeSubject },
            instrument = terminal.symbolOf(pane), assetClass = terminal.instrumentFor(pane).assetClass, timeframe = pane.timeframeLabel, limit = 20,
        ))
        publish { knowledgeResult = result; revision++ }
    }

    fun importKnowledgePack(open: () -> java.io.InputStream?) {
        // One byte more than allowed is enough to refuse a file that is too large.
        val text = runCatching {
            open()?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (out.size() <= KnowledgePackStore.MAX_BYTES) { val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
                out.toString("UTF-8")
            }
        }.getOrNull()
        val result = if (text == null) KnowledgePackStore.Result.Rejected("The file cannot be read.") else p23Facade.knowledgePacks.install(text)
        publish {
            message = when (result) {
                is KnowledgePackStore.Result.Installed -> "Installed '${result.pack.title}' version ${result.pack.version} with ${result.pack.items.size} entries" +
                    (result.replaced?.let { "; version $it is not searched any more." } ?: ".")
                is KnowledgePackStore.Result.Unchanged -> "'${result.pack.title}' version ${result.pack.version} is already installed."
                is KnowledgePackStore.Result.Rejected -> "Nothing was installed. ${result.message}"
            }
            revision++
        }
        if (knowledgeResult != null) searchKnowledge()
    }

    fun removeKnowledgePack(id: String) {
        val removed = p23Facade.knowledgePacks.remove(id)
        publish { message = if (removed) "The knowledge pack '$id' was removed." else "The knowledge pack '$id' is not installed."; revision++ }
        if (knowledgeResult != null) searchKnowledge()
    }

    private fun computeV4MemorySearch(): List<ResearchMemoryEntry> {
        val category = v4MemoryCategoryFilter.takeIf { it != "ALL" }?.let { runCatching { ResearchMemoryCategory.valueOf(it) }.getOrNull() }
        fun valueOrNull(filter: String): String? = filter.takeIf { it != "ALL" && it.isNotBlank() }
        return runCatching {
            p23Facade.queryMemory(
                MemoryQuery(
                    text = v4MemoryTextFilter.trim().ifBlank { null }, category = category,
                    symbol = valueOrNull(v4MemorySymbolFilter), timeframe = valueOrNull(v4MemoryTimeframeFilter),
                    regime = valueOrNull(v4MemoryRegimeFilter), strategyVersion = valueOrNull(v4MemoryStrategyFilter),
                    verificationState = valueOrNull(v4MemoryVerificationFilter), limit = 50,
                ),
            )
        }.getOrDefault(emptyList())
    }

    /** Runs one V4 institutional cycle over the active shared chart prefix. Never promotes or sends real orders. */
    fun runV4Cycle(): V4CycleReport? {
        val result = runCatching {
            val series = activeSeries()
            val report = masterTrader.runV4Cycle(
                series,
                V4CycleRequest(
                    researchQuestion = "V4 institutional cycle on ${series.symbol} ${series.timeframe.label} from shared chart prefix; synthetic=${series.isSynthetic}; research/paper only, no live execution.",
                ),
            )
            countShown(series, listOf(ResearchStrategyFactory.baseTrend()))
            publish {
                latestV4Report = report
                v4MemorySearchResult = computeV4MemorySearch()
                message = withCount("V4 cycle ${report.cycleId}: ${report.status} · ${report.decision.name} · risk=${report.riskAudit.finalState.name} · critic=${report.criticReport?.verdict?.name ?: "n/a"} · memory=${report.memoryOutcome}. No auto-promotion.")
                revision++
            }
            report
        }
        result.onFailure { error ->
            publish { message = "V4 cycle failed: ${error.message ?: error.javaClass.simpleName}"; revision++ }
        }
        return result.getOrNull()
    }

    /** Runs the bounded autonomous research loop over existing queued hypotheses. No promotion or live order. */
    fun runV4BoundedResearchLoop(
        budgets: ResearchLoopBudgets = ResearchLoopBudgets(maxCycles = 2, maxExperiments = 1, maxRuntimeMs = 20_000L),
    ): V4ResearchLoopReport? {
        val result = runCatching {
            val report = masterTrader.runV4BoundedResearchLoop(activeSeries(), budgets)
            publish {
                latestV4LoopReport = report
                v4MemorySearchResult = computeV4MemorySearch()
                message = "V4 bounded research loop ${report.loopId}: ${report.stopReason}; cycles=${report.cyclesExecuted}/${report.budgets.maxCycles}, experiments=${report.experimentsExecuted}/${report.budgets.maxExperiments}, duplicates=${report.duplicateSkipped}. No auto-promotion."
                revision++
            }
            report
        }
        result.onFailure { error ->
            publish { message = "V4 research loop failed: ${error.message ?: error.javaClass.simpleName}"; revision++ }
        }
        return result.getOrNull()
    }

    /** Bounded optimizer over approved valueAreaPct only, over active shared chart dataset; never mutates versions. */
    fun runV4BoundedOptimizer(): BoundedOptimizationReport? {
        val result = runCatching {
            val report = BoundedStrategyOptimizer.run(
                dataset = v3ResearchDataset(),
                approvedRanges = listOf(ApprovedParameterRange("valueAreaPct", 68.0, 72.0, 2.0)),
                costs = chartCosts(),
                budget = BoundedOptimizationBudget(maxEvaluations = 2, maxGridCandidates = 2, maxBars = 240, timeoutMs = 20_000L),
                nowMs = nowMs,
            )
            publish {
                latestV4OptimizerReport = report
                message = "V4 bounded optimizer: ${report.status}; evaluated=${report.evaluatedCandidates}/${report.totalGridCandidates}, sampled=${report.sampledGridCandidates}. Immutable draft candidate only; no auto-promotion. ${report.errors.firstOrNull().orEmpty()}".trim()
                revision++
            }
            report
        }
        result.onFailure { error ->
            publish { message = "V4 bounded optimizer failed: ${error.message ?: error.javaClass.simpleName}"; revision++ }
        }
        return result.getOrNull()
    }

    /** Creates a NEW immutable DRAFT version from the bounded optimizer best candidate. Never promotes. */
    fun createV4OptimizerDraft(newVersion: String = ""): VersionStoreResult? {
        val report = latestV4OptimizerReport
        if (report == null) {
            publish { message = "Run the bounded optimizer before creating a draft candidate."; revision++ }
            return null
        }
        val baseStrategyId = ResearchStrategyFactory.baseTrend().id
        val parent = versionStore.all().firstOrNull { it.strategyId == baseStrategyId && !it.archived }
        if (parent == null) {
            publish { message = "No existing base strategy version to parent a draft. Create a baseline version through Strategies/Strategy Lab first; no version was auto-created."; revision++ }
            return null
        }
        val existing = versionStore.all().map { it.versionId }.toSet()
        val version = if (newVersion.isNotBlank()) newVersion else {
            var n = 1
            var candidate = "v4draft-$n"
            while ("${parent.strategyId}@$candidate" in existing) { n++; candidate = "v4draft-$n" }
            candidate
        }
        val result = BoundedStrategyOptimizer.createDraftCandidate(versionStore, parent, report, version, nowMs())
        publish {
            message = when (result) {
                is VersionStoreResult.Ok -> "Created NEW immutable draft ${result.record.versionId} from ${parent.versionId}; state=${result.record.state}; NOT promoted. Human approval remains required."
                is VersionStoreResult.Error -> "V4 draft not created: ${result.code} — ${result.message}"
                else -> "V4 draft request completed."
            }
            revision++
        }
        return result
    }

    fun updateV4TimelineFilter(kind: String) {
        publish { v4TimelineFilter = kind; revision++ }
    }

    fun updateV4TraceFilter(state: String) {
        publish { v4TraceFilter = state; revision++ }
    }

    fun updateV4SpecialistFilter(status: String) {
        publish { v4SpecialistFilter = status; revision++ }
    }

    fun updateV4MemoryCategoryFilter(category: String) {
        publish { v4MemoryCategoryFilter = category; v4MemorySearchResult = computeV4MemorySearch(); revision++ }
    }

    fun updateV4MemorySymbolFilter(symbol: String) {
        publish { v4MemorySymbolFilter = symbol; v4MemorySearchResult = computeV4MemorySearch(); revision++ }
    }

    fun updateV4MemoryTimeframeFilter(timeframe: String) {
        publish { v4MemoryTimeframeFilter = timeframe; v4MemorySearchResult = computeV4MemorySearch(); revision++ }
    }

    fun updateV4MemoryRegimeFilter(regime: String) {
        publish { v4MemoryRegimeFilter = regime; v4MemorySearchResult = computeV4MemorySearch(); revision++ }
    }

    fun updateV4MemoryStrategyFilter(strategyVersion: String) {
        publish { v4MemoryStrategyFilter = strategyVersion; v4MemorySearchResult = computeV4MemorySearch(); revision++ }
    }

    fun updateV4MemoryVerificationFilter(verificationState: String) {
        publish { v4MemoryVerificationFilter = verificationState; v4MemorySearchResult = computeV4MemorySearch(); revision++ }
    }

    fun updateV4MemoryTextFilter(text: String) {
        publish { v4MemoryTextFilter = text; v4MemorySearchResult = computeV4MemorySearch(); revision++ }
    }

    fun setP23PaperTradingEnabled(enabled: Boolean): Boolean {
        val ok = p23Facade.setPaperTradingEnabled(enabled)
        val msg = if (ok) "Simulated paper request enablement: ${if (enabled) "ENABLED" else "DISABLED"}. Deterministic Risk Engine veto still applies; no real orders exist."
        else "Could not persist paper enablement setting. Warning: ${p23Facade.warnings().lastOrNull() ?: "persistence failed"}"
        publish { message = msg; revision++ }
        return ok
    }

    /** Explicit provider selection; only a successful routed fetch is persisted as preferred provider. */
    fun selectP23DataSource(symbol: String, timeframe: Timeframe, providerId: String): RoutedResult {
        val result = p23Facade.fetchHistorical(symbol, timeframe, 240, providerId = providerId, explicitUserSelection = true)
        when (result) {
            is RoutedResult.Success -> {
                p23Facade.setPreferredProvider(symbol, result.value.providerId)
                publish {
                    val synthetic = result.value.qualityReport.isSynthetic
                    message = "Data source selected: ${result.value.providerId} · quality=${result.value.qualityReport.quality.label} · candles=${result.value.candles.size} · synthetic=$synthetic.${if (result.value.switched) " Source switch recorded." else ""}"
                    revision++
                }
            }
            is RoutedResult.Failure -> publish {
                message = "Data source $providerId: ${result.code} — ${result.message}"
                revision++
            }
        }
        return result
    }

    fun compareP23Providers(symbol: String, timeframe: Timeframe, providerIds: List<String>): CrossProviderComparison {
        val cmp = p23Facade.compareProviders(symbol, timeframe, providerIds)
        publish {
            message = "Provider comparison: aligned=${cmp.alignedTimestamps}, compatible=${cmp.compatible}. ${cmp.note}"
            revision++
        }
        return cmp
    }

    // ------------------------------------------------------------------ V3 unified template studio / intelligence

    fun selectV3Template(templateId: String?) {
        publish {
            v3SelectedTemplateId = templateId
            v3Validation = templateId?.let { unifiedTemplates.validateId(it) }
            v3CompareText = null
            revision++
        }
    }

    fun updateV3FamilyFilter(family: TemplateFamily?) {
        publish { v3FamilyFilter = family; revision++ }
    }

    fun updateV3MarketFilter(market: QuantMarketType?) {
        publish { v3MarketFilter = market; revision++ }
    }

    fun validateV3Template(templateId: String? = null): TemplateValidationResult {
        val id = templateId ?: v3SelectedTemplateId ?: terminal.state.templateId
        val result = if (id == null) TemplateValidationResult(false, listOf("No template selected or active in shared chart state.")) else unifiedTemplates.validateId(id)
        publish {
            v3Validation = result
            message = when {
                id == null -> "V3 validation: no template selected."
                result.valid -> "V3 validation passed for '$id'."
                else -> "V3 validation failed for '$id': ${result.errors.joinToString("; ")}"
            }
            revision++
        }
        return result
    }

    /** Explainable resolver over the current shared chart context. Never auto-applies; explicit confirmation required. */
    fun resolveV3Templates(): TemplateResolutionReport {
        val pane = terminal.state.activePane()
        val instrument = terminal.instrumentFor(pane)
        val market = if (instrument.assetClass == com.fot.core.model.AssetClass.CRYPTO) QuantMarketType.CRYPTO else QuantMarketType.FOREX
        val series = activeSeries()
        val canonical = LegacyMarketDataBridge.fromMarketSeries(series, nowMs())
        val stream = StreamStateResolver.fromDataset(canonical)
        val trend = runCatching { RegimeClassifier.classifySeries(series.candles).lastOrNull() ?: RegimeClassifier.UNKNOWN }.getOrDefault(RegimeClassifier.UNKNOWN)
        val recent = series.candles.takeLast(20)
        val avgRangePct = if (recent.isEmpty()) 0.0 else recent.sumOf { c -> if (c.close > 0.0) (c.high - c.low) / c.close else 0.0 } / recent.size * 100.0
        val volRegime = when {
            avgRangePct <= 0.0 -> "UNKNOWN"
            avgRangePct >= 1.0 -> "HIGH"
            avgRangePct <= 0.25 -> "LOW"
            else -> "NORMAL"
        }
        val evidence = orchestrator.latestTemplateEvaluations.associate { e ->
            e.templateId to HistoricalValidationEvidence(
                templateId = e.templateId, oosTrades = e.walkForwardOosTrades, verdict = e.walkForwardVerdict,
                coverage = 1.0, note = "Existing orchestrator TemplateEvaluation (${e.name}) walk-forward OOS evidence.",
            )
        }
        val selected = v3SelectedTemplateId?.let { unifiedTemplates.find(it) }
        val context = ResolverContext(
            market = market,
            instrument = terminal.symbolOf(pane),
            timeframe = pane.timeframeLabel,
            session = if (market == QuantMarketType.CRYPTO) "24h UTC" else "London (Europe/London)",
            volatilityRegime = volRegime,
            trendRegime = trend,
            streamState = stream,
            dataQuality = canonical.quality,
            availableEngines = EngineVersions.implementedEngines,
            userSelectedProfile = selected?.strategyConfiguration?.get("profilePreset"),
            strategyConstraints = emptyMap(),
            historicalEvidence = evidence,
        )
        val report = templateResolver.resolve(unifiedTemplates.all(), context)
        publish {
            v3Resolution = report
            message = if (report.recommendedTemplateId != null) {
                "V3 resolver recommended '${report.recommendedTemplateId}' (fit score, not probability of profit). Explicit confirmation required; nothing was applied."
            } else {
                "V3 resolver: no recommendation (${report.unknownIds.size} UNKNOWN, ${report.incompatibleIds.size} INCOMPATIBLE). Evidence is insufficient or incompatible; nothing was applied."
            }
            revision++
        }
        return report
    }

    /** Explicitly activates a legacy/user ChartTemplate on the shared chart state. Never silently applies. */
    fun activateV3SelectedTemplate(confirmed: Boolean): Boolean {
        val id = v3SelectedTemplateId ?: return false
        val template = unifiedTemplates.find(id) ?: return false
        if (!confirmed) {
            publish { message = "Activation of '$id' requires explicit confirmation; no template was changed."; revision++ }
            return false
        }
        if (template.isAiDraft) {
            publish { message = "AI draft '$id' must be approved as a new user template first; drafts are never silently applied."; revision++ }
            return false
        }
        if (template.institutionalTemplate != null) {
            publish {
                message = "Institutional template '$id' is a read-only catalog preset. Open the Institutional Terminal to activate it explicitly; shared chart state was not modified."
                revision++
            }
            return false
        }
        if (template.chartTemplate != null) {
            var ok = false
            publish {
                ok = terminal.applyTemplateById(id)
                if (ok) {
                    selectedTemplateId = id
                    v3Validation = unifiedTemplates.validateId(id)
                    message = "Activated '$id' on the shared chart state. Existing templates and paper records were preserved."
                } else {
                    message = "Activation failed: '$id' is not in the native ChartTemplate repository."
                }
                revision++
            }
            return ok
        }
        publish { message = "Template '$id' has no activatable native adapter in this runtime."; revision++ }
        return false
    }

    fun duplicateV3SelectedTemplate(newName: String): Boolean {
        val id = v3SelectedTemplateId ?: return false
        val result = unifiedTemplates.duplicate(id, newName, nowMs())
        val ok = result is TemplateOutcome.Ok
        publish {
            if (result is TemplateOutcome.Ok) {
                terminal.notifyTemplatesChanged()
                v3SelectedTemplateId = result.value.id
                v3Validation = unifiedTemplates.validateId(result.value.id)
                message = "Duplicated '$id' as new user template '${result.value.name}' (${result.value.id}). Existing templates were not overwritten."
            } else if (result is TemplateOutcome.Error) {
                message = "Duplicate failed: ${result.code} — ${result.message}"
            }
            revision++
        }
        return ok
    }

    fun exportV3SelectedTemplate(): String? {
        val id = v3SelectedTemplateId ?: return null
        val result = unifiedTemplates.exportTemplate(id)
        publish {
            message = when (result) {
                is TemplateOutcome.Ok -> "Exported native ChartTemplate JSON for '$id' (existing export format preserved)."
                is TemplateOutcome.Error -> "Export failed: ${result.code} — ${result.message}"
            }
            revision++
        }
        return (result as? TemplateOutcome.Ok)?.value
    }

    fun importV3Template(json: String): Boolean {
        val result = unifiedTemplates.importTemplate(json, nowMs())
        publish {
            when (result) {
                is TemplateOutcome.Ok -> {
                    terminal.notifyTemplatesChanged()
                    v3SelectedTemplateId = result.value.id
                    v3Validation = unifiedTemplates.validateId(result.value.id)
                    message = "Imported template '${result.value.name}' (${result.value.id}) using native Template OS import/migration."
                }
                is TemplateOutcome.Error -> message = "Import failed: ${result.code} — ${result.message}"
            }
            revision++
        }
        return result is TemplateOutcome.Ok
    }

    fun archiveV3SelectedTemplate(): Boolean {
        val id = v3SelectedTemplateId ?: return false
        val ok = unifiedTemplates.archive(id)
        publish {
            message = if (ok) "Archived '$id' in V3 metadata only; native template and history preserved (restorable)." else "Archive failed: '$id' not found."
            revision++
        }
        return ok
    }

    fun restoreV3Template(templateId: String): Boolean {
        val ok = unifiedTemplates.restore(templateId)
        publish {
            message = if (ok) "Restored '$templateId' from V3 archive." else "Restore failed: '$templateId' was not archived."
            revision++
        }
        return ok
    }

    fun compareV3SelectedVersions(): TemplateVersionComparison? {
        val id = v3SelectedTemplateId ?: return null
        val versions = unifiedTemplates.versions(id)
        if (versions.size < 2) {
            publish { v3CompareText = null; message = "No earlier stored version to compare for '$id' (native version history has ${versions.size} snapshot(s))."; revision++ }
            return null
        }
        val cmp = unifiedTemplates.compareVersions(id, versions[1].versionId, versions[0].versionId)
        publish {
            v3CompareText = cmp?.let { c -> if (c.identical) "${c.fromVersionId} vs ${c.toVersionId}: identical" else "${c.fromVersionId} -> ${c.toVersionId}: ${c.differences.joinToString("; ")}" }
            message = "Compared ${versions[1].versionId} with ${versions[0].versionId} for '$id'."
            revision++
        }
        return cmp
    }

    fun approveV3Draft(templateIdOrDraftId: String, confirmed: Boolean): Boolean {
        val result = unifiedTemplates.approveAiDraft(templateIdOrDraftId, confirmed, nowMs())
        val ok = result is TemplateOutcome.Ok
        publish {
            when (result) {
                is TemplateOutcome.Ok -> {
                    terminal.notifyTemplatesChanged()
                    v3SelectedTemplateId = result.value.id
                    v3Validation = unifiedTemplates.validateId(result.value.id)
                    message = "AI draft approved with explicit confirmation as NEW user template '${result.value.name}' (${result.value.id}). Existing templates were not overwritten."
                }
                is TemplateOutcome.Error -> message = "AI draft approval failed: ${result.code} — ${result.message}"
            }
            revision++
        }
        return ok
    }

    fun discardV3Draft(templateIdOrDraftId: String): Boolean {
        val ok = unifiedTemplates.discardAiDraft(templateIdOrDraftId)
        publish {
            if (ok) message = if (v3SelectedTemplateId == templateIdOrDraftId) { v3SelectedTemplateId = null; "Discarded AI draft '$templateIdOrDraftId'." } else "Discarded AI draft '$templateIdOrDraftId'."
            revision++
        }
        return ok
    }

    fun rollbackV3SelectedTemplate(versionId: String): Boolean {
        val id = v3SelectedTemplateId ?: return false
        val result = unifiedTemplates.rollback(id, versionId, nowMs())
        val ok = result is TemplateOutcome.Ok
        publish {
            when (result) {
                is TemplateOutcome.Ok -> {
                    terminal.notifyTemplatesChanged()
                    v3Validation = unifiedTemplates.validateId(id)
                    message = "Rolled back '$id' to native version $versionId."
                }
                is TemplateOutcome.Error -> message = "Rollback failed: ${result.code} — ${result.message}"
            }
            revision++
        }
        return ok
    }

    private fun v3ResearchDataset(): InstitutionalReplayDataset {
        val pane = terminal.state.activePane()
        val series = activeSeries()
        val instrument = terminal.instrumentFor(pane)
        val market = if (instrument.assetClass == com.fot.core.model.AssetClass.CRYPTO) QuantMarketType.CRYPTO else QuantMarketType.FOREX
        val tick = BigDecimal.valueOf(instrument.tickSize).stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }
        val selected = v3SelectedTemplateId?.let { unifiedTemplates.find(it) }
        val inst = selected?.institutionalTemplate
        val profile = inst?.profileConfig ?: ProfileConfig()
        val adaptive = (inst?.adaptiveConfig ?: AdaptiveProfileConfig(profile = profile)).copy(profile = profile)
        val footprintSettings = FootprintSettingsLibrary.forMarket(market, tick).copy(allowOhlcvApproximation = true)
        return InstitutionalReplayDataset(
            series = series, symbol = terminal.symbolOf(pane), marketType = market,
            quantTimeframe = quantTimeframeFor(pane.timeframe(), QuantTimeframe.H1), tickSize = tick,
            sessionDefinition = if (market == QuantMarketType.CRYPTO) SessionCalendar.CRYPTO_UTC_24H else SessionCalendar.FOREX_LONDON,
            profileConfig = profile, adaptiveConfig = adaptive, footprintSettings = footprintSettings,
            trades = emptyList(), bookSnapshots = emptyList(),
            dataNotes = listOf(
                "Shared chart state ${terminal.symbolOf(pane)} ${pane.timeframeLabel}; synthetic=${series.isSynthetic}; no trade events or order book connected.",
                "V3 research uses existing InstitutionalBacktester/SharedExecutionEngine kernels; no second backtest engine.",
            ),
        )
    }

    /** Runs V3 research evolution over the active shared chart series and selected template. Never auto-promotes. */
    fun runV3Research(): ResearchEvolutionReport? {
        val result = runCatching {
            val ds = v3ResearchDataset()
            val templateId = v3SelectedTemplateId ?: terminal.state.templateId ?: "builtin.clean_price_action"
            val report = ResearchEvolution.run(
                dataset = ds, variant = BacktestVariant.G_ADAPTIVE_FULL, templateId = templateId,
                includeWalkForward = false, monteCarloTrials = 60, monteCarloSeed = 42L,
                sensitivityGrid = listOf(70.0), createdAtMs = nowMs(),
            )
            publish {
                v3ResearchReport = report
                message = "V3 research ${report.manifest.experimentId}: verdict=${report.verdict}. ${report.verdictReasons.firstOrNull()?.take(160).orEmpty()} No auto-promotion."
                revision++
            }
            report
        }
        result.onFailure { error ->
            publish { message = "V3 research failed: ${error.message ?: error.javaClass.simpleName}"; revision++ }
        }
        return result.getOrNull()
    }

    // ------------------------------------------------------------------ snapshots / warnings

    fun reportActionError(error: Throwable) {
        val msg = "Action failed: ${error.javaClass.simpleName}: ${error.message ?: "unknown error"}"
        publish { message = msg; revision++ }
    }

    fun commandCenter(): CommandCenterSnapshot = orchestrator.commandCenterSnapshot(activeSeries(), nowMs()).let { s ->
        val live = terminal.liveSettings
        s.copy(systemStatus = s.systemStatus + mapOf(
            "Live market data" to (listOfNotNull("Binance Spot".takeIf { live.active }, "Dukascopy".takeIf { live.bridgeActive }).joinToString(" and ").ifEmpty { null }
                ?.let { "Finished candles of $it, ${live.instruments.count(live::activeFor)} instruments" } ?: "Off"),
            "AI model of Master AI" to chat.settings.model.ifEmpty { "None chosen" }.let { if (chat.settings.local) "$it on this phone" else if (chat.settings.mayAnswerAtOnce) "$it, up to USD ${chat.settings.limitUsd}" else it },
        ))
    }

    fun loadWarnings(): List<String> = listOfNotNull(
        experimentStore.lastLoadWarning,
        learningStore.lastLoadWarning,
        versionStore.lastLoadWarning,
        templateOs.lastLoadWarning,
        unifiedTemplates.lastLoadWarning,
        paperStore.lastLoadWarning,
        activePaperStore?.lastLoadWarning,
        activePaperStore?.lastPersistWarning,
        paperEngine?.lastPersistWarning,
        paperEngine?.warnings?.lastOrNull(),
        terminal.sessionWarning,
    ).distinct() + p23Facade.warnings()

    companion object {
        /** Seeded synthetic demo offered by the dataset picker; reproducible regardless of chart state. */
        val SYNTHETIC_DEMO: DatasetSource.Synthetic = DatasetSource.Synthetic(seed = 42L, label = "Synthetic demo")

        /** Bars before the first traded one of a live paper session, for the indicators. */
        private const val PAPER_WARM_UP_BARS = 500
        /** Lines of formulas that one press puts under the chart. */
        private const val MAX_EVIDENCE_LINES = 3
        /** Bars that the chart shows of one finding. */
        private const val EVIDENCE_BARS = 240L
        /** At most this many pairs on the list of the data center at once. */
        private const val MAX_FOUND_PAIRS = 60
        /** The groups of the data center, in this order. */
        private val PAIR_GROUPS = listOf("Forex", "Metals", "Indices", "Crypto", "Other")
    }

}

/** V5 R07: a promotion or rollback waiting for a person. [consequence] is shown verbatim in the panel. */
data class PendingConfirmation(
    val purpose: ConfirmationPurpose,
    val strategyId: String,
    val targetVersionId: String,
    val consequence: String,
    val warnings: List<String> = emptyList(),
)
