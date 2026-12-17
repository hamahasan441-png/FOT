package com.fot.feature.autonomous

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fot.core.autonomous.evolution.LearningCycleOutcome
import com.fot.core.autonomous.evolution.LearningStore
import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.evolution.StrategyVersionStore
import com.fot.core.autonomous.evolution.VersionStoreResult
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabExporter
import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.StrategyComparisonRow
import com.fot.core.autonomous.execution.WalkForwardOptimizationReport
import com.fot.core.autonomous.execution.WalkForwardOptimizationRequest
import com.fot.core.autonomous.execution.WalkForwardOptimizer
import com.fot.core.autonomous.execution.WalkForwardVariant
import com.fot.core.autonomous.observer.HigherTimeframeSeries
import com.fot.core.autonomous.orchestration.AutonomousOrchestrator
import com.fot.core.autonomous.orchestration.CommandCenterSnapshot
import com.fot.core.autonomous.paper.PaperRiskPolicy
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.core.autonomous.paper.PaperTradingStore
import com.fot.core.autonomous.research.HypothesisEngine
import com.fot.core.autonomous.research.ImmutableExperimentStore
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.template.TemplateOsService
import com.fot.core.charts.engine.ChartMode
import com.fot.core.charts.engine.ChartPaneState
import com.fot.core.charts.template.TemplateOutcome
import com.fot.core.fixtures.SyntheticFixtures
import com.fot.core.model.Timeframe
import com.fot.core.strategy.model.OwnerApproval
import com.fot.feature.workspace.terminal.TerminalController
import java.io.File

/** The nine main destinations of the Quant OS shell. */
enum class QuantDestination(val label: String, val tag: String) {
    LIVE_CHART("Live Chart", "live_chart"),
    AI_INTELLIGENCE("AI Intelligence", "ai_intelligence"),
    BACKTEST_LAB("Backtest Lab", "backtest_lab"),
    STRATEGY_LAB("Strategy Lab", "strategy_lab"),
    TEMPLATE_STUDIO("Template Studio", "template_studio"),
    LEARNING_CENTER("Learning Center", "learning_center"),
    PAPER_TRADING("Paper Trading", "paper_trading"),
    HISTORY_REPORTS("History & Reports", "history_reports"),
    SETTINGS("Settings", "settings"),
}

/** The four coordinated modes. All modes share the same chart state through [TerminalController]. */
enum class QuantMode(val label: String, val tag: String) {
    FOCUS("Focus", "focus"),
    WORKSPACE("Workspace", "workspace"),
    RESEARCH("Research", "research"),
    AI_COMMAND_CENTER("AI Command Center", "ai_command_center"),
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
    private val nowMs: () -> Long = { SyntheticFixtures.AS_OF_EPOCH_MS },
    private val persist: Boolean = true,
) {
    private val dir: File = File(filesDir, "p2.2").apply { if (persist) mkdirs() }

    val experimentStore: ImmutableExperimentStore = ImmutableExperimentStore(if (persist) File(dir, "experiments.json") else null, nowMs)
    val learningStore: LearningStore = LearningStore(if (persist) File(dir, "learning.json") else null, nowMs)
    val versionStore: StrategyVersionStore = StrategyVersionStore(if (persist) File(dir, "strategy_versions.json") else null, nowMs)
    val templateOs: TemplateOsService = TemplateOsService(terminal.templateRepo, if (persist) File(dir, "template_os.json") else null, nowMs)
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

    var revision: Int by mutableStateOf(0)
        private set
    var message: String? by mutableStateOf(null)
        private set
    var destination: QuantDestination by mutableStateOf(QuantDestination.LIVE_CHART)
        private set
    var mode: QuantMode by mutableStateOf(QuantMode.WORKSPACE)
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

    // ------------------------------------------------------------------ navigation / modes

    /** Forces a recomposition after a background research action completes. */
    fun touch() {
        revision++
    }

    fun selectDestination(next: QuantDestination) {
        destination = next
        if (next == QuantDestination.TEMPLATE_STUDIO) selectedTemplateId = terminal.state.templateId
        revision++
    }

    fun selectMode(next: QuantMode) {
        mode = next
        when (next) {
            QuantMode.FOCUS -> {
                terminal.setMode(ChartMode.FOCUS)
                destination = QuantDestination.LIVE_CHART
            }
            QuantMode.WORKSPACE -> {
                terminal.setMode(ChartMode.WORKSPACE)
                destination = QuantDestination.LIVE_CHART
            }
            QuantMode.RESEARCH -> {
                terminal.setMode(ChartMode.WORKSPACE)
                destination = QuantDestination.BACKTEST_LAB
            }
            QuantMode.AI_COMMAND_CENTER -> {
                terminal.setMode(ChartMode.WORKSPACE)
                destination = QuantDestination.AI_INTELLIGENCE
            }
        }
        revision++
    }

    // ------------------------------------------------------------------ shared market series

    /** Builds the research series from the shared chart state, respecting the replay prefix. */
    fun activeSeries(): MarketSeries {
        val pane = terminal.state.activePane()
        val snapshot = terminal.snapshotFor(pane)
        val base = orchestrator.buildMarketSeries(snapshot)
        val visible = terminal.candlesFor(terminal.state.activePaneIndex, pane)
        return if (visible.size == snapshot.candles.size) base else base.copy(candles = visible)
    }

    private fun higherTimeframes(pane: ChartPaneState): List<HigherTimeframeSeries> {
        val current = pane.timeframe()
        val higher = Timeframe.entries.firstOrNull { it.minutes > current.minutes } ?: return emptyList()
        val snapshot = terminal.marketData.loadDemoSeries(terminal.instrumentFor(pane), higher, count = 240)
        return listOf(HigherTimeframeSeries(higher.label, higher, snapshot.candles))
    }

    // ------------------------------------------------------------------ observer / hypotheses

    fun observe() {
        val series = activeSeries()
        val pane = terminal.state.activePane()
        val report = orchestrator.observeSeries(series, higherTimeframes = higherTimeframes(pane), nowMs = nowMs())
        message = "Observation complete: ${report.observations.size} observations (${report.objectiveCount} objective, ${report.subjectiveCount} subjective). Feed=${report.feedStatus.name}. Data quality=${report.dataQuality.status}."
        revision++
    }

    fun seedHypotheses() {
        val queue = orchestrator.seedHypothesisQueue(nowMs())
        message = "Seeded ${queue.size} pre-registered hypotheses. Criteria are fixed before results are viewed."
        revision++
    }

    fun runHypothesis(hypothesisId: String) {
        val hypothesis = orchestrator.hypothesisQueue().firstOrNull { it.id == hypothesisId } ?: return
        val outcome = orchestrator.runHypothesis(hypothesis, activeSeries(), nowMs = nowMs())
        message = "Experiment ${outcome.record.experimentId}: ${outcome.record.verdict}. ${outcome.record.summary.take(180)}"
        revision++
    }

    fun runResearchCycle(): LearningCycleOutcome {
        val outcome = orchestrator.runResearchCycle(activeSeries(), nowMs = nowMs())
        message = "Cycle ${outcome.cycleId}: ${outcome.outcome}. ${outcome.outcomeReason.take(200)}"
        revision++
        return outcome
    }

    // ------------------------------------------------------------------ backtest lab / WFO

    fun runBacktest() {
        val series = activeSeries()
        val now = nowMs()
        val base = ResearchStrategyFactory.baseTrend()
        val alt = ResearchStrategyFactory.structureMomentumCandidate()
        val ict = ResearchStrategyFactory.ictTemplateCandidate()
        latestBacktest = BacktestLabEngine.run(BacktestLabRequest(strategy = base, series = series, generatedAtEpochMs = now))
        latestComparison = BacktestLabEngine.compare(
            listOf(
                "Base trend" to BacktestLabRequest(strategy = base, series = series, generatedAtEpochMs = now),
                "Structure + momentum" to BacktestLabRequest(strategy = alt, series = series, generatedAtEpochMs = now),
                "ICT liquidity sweep FVG" to BacktestLabRequest(strategy = ict, series = series, generatedAtEpochMs = now),
            ),
        )
        message = "Backtest Lab run ${latestBacktest?.runId}: status=${latestBacktest?.status}, trades=${latestBacktest?.metrics?.tradeCount ?: 0}."
        revision++
    }

    fun runWalkForward() {
        val series = activeSeries()
        latestWalkForward = WalkForwardOptimizer.run(
            WalkForwardOptimizationRequest(
                variants = listOf(
                    WalkForwardVariant("Base trend", ResearchStrategyFactory.baseTrend()),
                    WalkForwardVariant("Structure + momentum", ResearchStrategyFactory.structureMomentumCandidate()),
                    WalkForwardVariant("ICT liquidity sweep FVG", ResearchStrategyFactory.ictTemplateCandidate()),
                ),
                series = series,
                config = AutonomousOrchestrator.defaultWfoConfig(),
                generatedAtEpochMs = nowMs(),
            ),
        )
        message = "Walk-forward verdict: ${latestWalkForward?.overallVerdict}. ${latestWalkForward?.verdictReasons?.firstOrNull().orEmpty()}"
        revision++
    }

    fun exportLatestReport() {
        val report = latestBacktest
        if (report == null) {
            message = "Run a Backtest Lab report before exporting."
            return
        }
        latestExport = BacktestLabExporter.toMarkdown(report)
        message = "Exported markdown report for run ${report.runId}."
        revision++
    }

    // ------------------------------------------------------------------ AI roles

    fun runAiRoles() {
        val outputs = orchestrator.runAllAiRoles(activeSeries(), nowMs = nowMs())
        val completed = outputs.count { it.status == "COMPLETED" }
        val notConfigured = outputs.count { it.status == "NOT_CONFIGURED" }
        val errors = outputs.count { it.status == "ERROR" }
        message = "Executed ${outputs.size} bounded deterministic roles: $completed completed, $notConfigured not configured, $errors error. External AI provider NOT CONFIGURED."
        revision++
    }

    // ------------------------------------------------------------------ templates

    fun evaluateTemplates() {
        val report = orchestrator.evaluateTemplates(activeSeries(), nowMs = nowMs())
        message = "Evaluated ${orchestrator.latestTemplateEvaluations.size} templates. Recommended: ${report.recommendedTemplateIds.joinToString().ifBlank { "none" }}."
        revision++
    }

    fun generateDrafts() {
        val drafts = orchestrator.generateAiDrafts(activeSeries(), nowMs = nowMs())
        message = "Generated ${drafts.size} isolated AI draft(s). Personal templates were not changed."
        revision++
    }

    fun applyDraft(draftId: String) {
        when (val result = templateOs.applyAiDraft(draftId, confirmed = true, nowMs = nowMs())) {
            is TemplateOutcome.Ok -> {
                terminal.notifyTemplatesChanged()
                message = "Applied draft as NEW user template '${result.value.name}' (${result.value.id}). Existing templates were not overwritten."
            }
            is TemplateOutcome.Error -> message = "Apply failed: ${result.code} — ${result.message}"
        }
        revision++
    }

    fun discardDraft(draftId: String) {
        if (templateOs.discardAiDraft(draftId)) message = "Discarded AI draft $draftId."
        revision++
    }

    fun selectTemplateForHistory(templateId: String) {
        selectedTemplateId = templateId
        revision++
    }

    fun applyTemplate(templateId: String) {
        if (terminal.applyTemplateById(templateId)) {
            selectedTemplateId = templateId
            message = "Applied template '$templateId' to the shared chart state."
        }
        revision++
    }

    fun undoTemplate(templateId: String) {
        when (val result = templateOs.undoLastChange(templateId, nowMs())) {
            is TemplateOutcome.Ok -> {
                terminal.notifyTemplatesChanged()
                message = "Undid last change to '${result.value.name}' (${result.value.id})."
            }
            is TemplateOutcome.Error -> message = "Undo failed: ${result.code} — ${result.message}"
        }
        revision++
    }

    fun rollbackTemplate(templateId: String, versionId: String) {
        when (val result = templateOs.rollbackToVersion(templateId, versionId, nowMs())) {
            is TemplateOutcome.Ok -> {
                terminal.notifyTemplatesChanged()
                message = "Rolled back '${result.value.name}' to $versionId."
            }
            is TemplateOutcome.Error -> message = "Rollback failed: ${result.code} — ${result.message}"
        }
        revision++
    }

    fun restoreBuiltInDefaults() {
        val count = templateOs.restoreDefaults(nowMs())
        terminal.notifyTemplatesChanged()
        message = "Restored $count built-in template(s) to factory defaults. User templates were preserved."
        revision++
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
        message = when (result) {
            is VersionStoreResult.Ok -> "Created immutable DRAFT version ${result.record.versionId}. Submit it as a candidate to run validation evidence."
            is VersionStoreResult.Error -> "Draft creation failed: ${result.code} — ${result.message}"
        }
        revision++
    }

    fun submitCandidate(versionId: String) {
        when (val result = versionStore.submitCandidate(versionId, nowMs())) {
            is VersionStoreResult.Ok -> message = "Submitted $versionId as CANDIDATE. It still needs backtest, walk-forward, out-of-sample, paper-forward, risk and critic evidence before human approval."
            is VersionStoreResult.Error -> message = "Submit failed: ${result.code} — ${result.message}"
        }
        revision++
    }

    fun approveOrPromote(versionId: String) {
        val version = versionStore.find(versionId)
        if (version == null) {
            message = "Version $versionId not found."
            revision++
            return
        }
        when (version.state) {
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
                message = when (result) {
                    is VersionStoreResult.Ok -> "Human approval recorded for $versionId. State=${result.record.state}. Promotion still requires the separate confirmation action."
                    is VersionStoreResult.Error -> "Approval failed: ${result.code} — ${result.message}"
                }
            }
            PromotionState.HUMAN_APPROVAL -> {
                val result = versionStore.promoteApprovedVersion(versionId, StrategyVersionStore.PROMOTE_CONFIRMATION, nowMs())
                message = when (result) {
                    is VersionStoreResult.Ok -> "Promoted $versionId to ${result.record.state} after explicit human confirmation. Previous active version is preserved for rollback."
                    is VersionStoreResult.Error -> "Promotion failed: ${result.code} — ${result.message}"
                }
            }
            else -> message = "Version $versionId is ${version.state}. Human approval is only available after PAPER_FORWARD_TESTED; the autonomous pipeline never promotes."
        }
        revision++
    }

    fun rejectVersion(versionId: String) {
        when (val result = versionStore.rejectVersion(versionId, "Rejected by user in Strategy Lab after reviewing evidence", nowMs())) {
            is VersionStoreResult.Ok -> message = "Rejected $versionId. Active strategy pointer was not changed."
            is VersionStoreResult.Error -> message = "Reject failed: ${result.code} — ${result.message}"
        }
        revision++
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

    private fun activeTemplateIdentity(): Pair<String, String> {
        val id = terminal.state.templateId
        val version = terminal.templateById(id)?.let { "v${it.schemaVersion}" } ?: "v1"
        return id to version
    }

    fun startOrLoadPaperSession() {
        if (paperEngine == null) {
            val series = activeSeries()
            val archiveStore = paperStoreFor(series.symbol, series.timeframe.label)
            activePaperStore = archiveStore
            val archiveLoad = archiveStore.load()
            val legacyLoad = if (archiveLoad.snapshot == null) paperStore.load() else com.fot.core.autonomous.paper.PaperEngineLoadResult(null, null)
            val loaded = if (archiveLoad.snapshot != null || archiveLoad.warning != null) archiveLoad else legacyLoad
            val restored = loaded.snapshot?.takeIf {
                it.symbol == series.symbol && it.timeframeLabel == series.timeframe.label
            }
            val mismatch = loaded.snapshot != null && restored == null
            val activeTemplate = activeTemplateIdentity()
            val engineTemplateId = restored?.templateId ?: activeTemplate.first
            val engineTemplateVersion = restored?.templateVersion ?: activeTemplate.second
            val migratedPolicy = PaperRiskPolicy.migrate(restored?.riskPolicy, PaperRiskPolicy()).policy
            val engine = orchestrator.createPaperEngine(
                strategy = ResearchStrategyFactory.baseTrend(),
                series = series,
                templateId = engineTemplateId,
                templateVersion = engineTemplateVersion,
                riskPolicy = migratedPolicy,
                restored = restored,
                onSnapshot = { snapshot -> archiveStore.save(snapshot) },
            )
            paperEngine = engine
            val warning = loaded.warning
            val restoreWarning = engine.warnings.lastOrNull()
            message = when {
                warning != null -> "Paper session load warning: $warning. Started a fresh simulated session."
                restoreWarning != null -> "Paper session load warning: $restoreWarning"
                mismatch -> "Saved paper session was for ${loaded.snapshot!!.symbol} ${loaded.snapshot!!.timeframeLabel}, not ${series.symbol} ${series.timeframe.label}; it was preserved and a fresh simulated session was started."
                restored != null -> "Restored simulated paper session at bar ${restored.nextBarIndex} (${restored.symbol} ${series.timeframe.label})."
                else -> "No saved paper session for ${series.symbol} ${series.timeframe.label}; saved sessions are not overwritten. Started a fresh simulated paper session. No real orders are sent."
            }
        }
        orchestrator.recordPaperSummary(paperEngine?.summary())
        revision++
    }

    fun paperStep() {
        val engine = paperEngine ?: return
        val step = engine.stepNext()
        orchestrator.recordPaperSummary(engine.summary())
        message = step?.message ?: if (engine.paused) "Paper trading is paused by user." else "No more bars to process."
        revision++
    }

    fun paperRunToEnd() {
        val engine = paperEngine ?: return
        val processed = engine.runToEnd(maxBars = 2_000)
        orchestrator.recordPaperSummary(engine.summary())
        message = "Processed $processed simulated bar(s). Equity=${"%.2f".format(engine.summary().equity)}. Simulated only."
        revision++
    }

    fun paperPause() {
        val engine = paperEngine ?: return
        engine.pause()
        orchestrator.recordPaperSummary(engine.summary())
        message = "Autonomous paper trading paused by user. No bars are processed while paused."
        revision++
    }

    fun paperResume() {
        val engine = paperEngine ?: return
        engine.resume()
        orchestrator.recordPaperSummary(engine.summary())
        message = "Autonomous paper trading resumed by user."
        revision++
    }

    fun paperCancelPending() {
        val engine = paperEngine ?: return
        val cancelled = engine.cancelPendingEntry()
        orchestrator.recordPaperSummary(engine.summary())
        message = if (cancelled != null) "Cancelled pending simulated entry ${cancelled.id}." else "No pending simulated entry to cancel."
        revision++
    }

    fun paperReset() {
        val series = activeSeries()
        val archiveStore = paperStoreFor(series.symbol, series.timeframe.label)
        activePaperStore = archiveStore
        val activeTemplate = activeTemplateIdentity()
        val fresh = orchestrator.createPaperEngine(
            strategy = ResearchStrategyFactory.baseTrend(),
            series = series,
            templateId = activeTemplate.first,
            templateVersion = activeTemplate.second,
            riskPolicy = PaperRiskPolicy(),
            onSnapshot = { snapshot -> archiveStore.save(snapshot) },
        )
        archiveStore.save(fresh.snapshot())
        paperEngine = fresh
        orchestrator.recordPaperSummary(fresh.summary())
        message = "Reset simulated paper session. All prior simulated records were cleared for this session."
        revision++
    }

    fun recordPaperToLearning() {
        val engine = paperEngine ?: return
        val summary = engine.summary()
        val closed = engine.closedTradesSnapshot()
        if (closed.isEmpty()) {
            message = "No closed simulated paper trades to record yet."
            revision++
            return
        }
        val timeframeLabel = engine.snapshot().timeframeLabel
        val resultId = "paper-${summary.symbol}-$timeframeLabel-${closed.size}-${summary.nextBarIndex}"
        val result = learningStore.recordPaperResult(
            resultId = resultId,
            title = "Simulated paper-forward session ${summary.symbol} $timeframeLabel",
            whatWasLearned = "Simulated paper session processed ${summary.nextBarIndex - 1} bars with ${closed.size} closed trade(s), netPnl=${"%.2f".format(summary.realizedPnl)}, expectancyR=${summary.expectancyR?.let { "%.3f".format(it) } ?: "n/a"}, winRate=${summary.winRatePct?.let { "%.1f%%".format(it) } ?: "n/a"}. Synthetic simulation only.",
            paperTradeIds = closed.map { it.trade.id },
            paperJournalRefs = engine.journalSnapshot().map { it.id },
            whatRemainsUncertain = listOf(
                "Synthetic deterministic OHLC data only; no live market data or broker execution.",
                "Paper-forward results are not proof of future performance and never promote a strategy automatically.",
            ),
            nowMs = nowMs(),
        )
        message = when (result) {
            is com.fot.core.autonomous.evolution.LearningStoreResult.Ok -> "Recorded paper result in Learning Center (${result.record.id})."
            is com.fot.core.autonomous.evolution.LearningStoreResult.AlreadyExists -> "This paper result was already recorded (${result.record.id})."
            is com.fot.core.autonomous.evolution.LearningStoreResult.Error -> "Could not record paper result: ${result.message}"
            else -> "Paper result recorded."
        }
        revision++
    }

    // ------------------------------------------------------------------ snapshots / warnings

    fun reportActionError(error: Throwable) {
        message = "Action failed: ${error.javaClass.simpleName}: ${error.message ?: "unknown error"}"
        revision++
    }

    fun commandCenter(): CommandCenterSnapshot = orchestrator.commandCenterSnapshot(activeSeries(), nowMs())

    fun loadWarnings(): List<String> = listOfNotNull(
        experimentStore.lastLoadWarning,
        learningStore.lastLoadWarning,
        versionStore.lastLoadWarning,
        templateOs.lastLoadWarning,
        paperStore.lastLoadWarning,
        activePaperStore?.lastLoadWarning,
        paperEngine?.warnings?.lastOrNull(),
        terminal.sessionWarning,
    ).distinct()
}
