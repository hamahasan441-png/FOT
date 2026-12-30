package com.fot.core.p23

import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.autonomous.ai.RiskInput
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.research.CriterionCheck
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.template.TemplateEvaluation
import com.fot.core.common.Secret
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.InstrumentClassifier
import com.fot.core.model.Timeframe
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.MarketReadTools
import com.fot.core.p23.agent.AgentToolRegistry
import com.fot.core.p23.agent.MemoryRecordResult
import com.fot.core.p23.agent.MemoryQuery
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchMemoryEntry
import com.fot.core.p23.agent.ResearchMemoryStore
import com.fot.core.p23.agent.ResearchRunCard
import com.fot.core.p23.agent.ToolDescriptor
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolExecutionScope
import com.fot.core.p23.agent.ToolExecutor
import com.fot.core.p23.agent.ToolResult
import com.fot.core.p23.agent.knowledge.KnowledgePackStore
import com.fot.core.p23.agent.knowledge.KnowledgeQuery
import com.fot.core.p23.agent.knowledge.KnowledgeSubject
import com.fot.core.p23.agent.knowledge.KnowledgeVault
import com.fot.core.p23.ai.AiAuditBuilder
import com.fot.core.p23.ai.AiExecutionError
import com.fot.core.p23.ai.AiExecutionRequest
import com.fot.core.p23.ai.AiExecutionResult
import com.fot.core.p23.ai.AiExecutionStatus
import com.fot.core.p23.ai.AiGatewayClient
import com.fot.core.p23.ai.AiUsage
import com.fot.core.p23.ai.GatewayHealthPayload
import com.fot.core.p23.ai.InMemoryAiAuditSink
import com.fot.core.p23.ai.ModelCapability
import com.fot.core.p23.ai.ModelCapabilityRegistry
import com.fot.core.p23.ai.ModelExecutionPolicy
import com.fot.core.p23.ai.ModelRouter
import com.fot.core.p23.ai.NotConfiguredGatewayClient
import com.fot.core.p23.ai.P23GatewayHttpClient
import com.fot.core.p23.ai.PrivacyApplied
import com.fot.core.p23.ai.ProviderHealthMonitor
import com.fot.core.p23.ai.RemoteCallResult
import com.fot.core.p23.ai.RequestBudget
import com.fot.core.p23.ai.StructuredOutputValidator
import com.fot.core.p23.ai.StructuredValidation
import com.fot.core.p23.ai.TokenCostMonitor
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.common.IntegrationStatus
import com.fot.core.p23.common.StatusEvidence
import com.fot.core.p23.common.StatusRegistry
import com.fot.core.p23.integrity.IntegrityGuardian
import com.fot.core.p23.marketdata.CanonicalDataset
import com.fot.core.p23.marketdata.CrossProviderComparison
import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.marketdata.InstrumentMappingRegistry
import com.fot.core.p23.marketdata.LegacyMarketDataBridge
import com.fot.core.p23.marketdata.MarketDataProvider
import com.fot.core.p23.marketdata.MarketDataRouter
import com.fot.core.p23.marketdata.ProviderDescriptor
import com.fot.core.p23.marketdata.ProviderHealth
import com.fot.core.p23.marketdata.RoutedResult
import com.fot.core.p23.marketdata.SyntheticLegacyProvider
import com.fot.core.p23.marketdata.UnconfiguredProvider
import com.fot.core.p23.research.VectorBtAdapter
import com.fot.core.p23.research.VectorBtParityComparator
import com.fot.core.p23.research.VectorBtParityComparator.compare
import com.fot.core.p23.research.ResearchDataset
import com.fot.core.p23.research.ResearchExecutionRequest
import com.fot.core.p23.research.ResearchExecutionResult
import com.fot.core.p23.research.ParityReport
import com.fot.core.p23.research.ResearchStatus
import com.fot.core.p23.research.VectorBtWorkerProvider
import com.fot.core.p23.risk.RiskContext
import com.fot.core.p23.risk.RiskContextEvaluation
import com.fot.core.p23.risk.RiskContextEvaluator
import com.fot.core.p23.risk.RiskPolicyConfig
import com.fot.core.p23.risk.RiskRequest
import com.fot.core.p23.risk.SimulationRiskContextModel
import com.fot.core.p23.storage.P23JsonStore
import com.fot.core.p23.storage.StoreLoadResult
import com.fot.core.p23.v4.BoundRiskDecision
import com.fot.core.p23.v4.RiskAuditTrail
import com.fot.core.p23.v4.RiskDecisionBoundary
import com.fot.core.p23.v4.RiskEvaluationSnapshot
import kotlinx.serialization.Serializable
import java.io.File

private const val NO_BOOK = "No order book is connected. Only live crypto markets have one here; currencies have no central order book."

@Serializable
data class P23PersistedConfig(
    val schemaVersion: Int = 1,
    val gatewayBaseUrl: String = "",
    val paperTradingEnabled: Boolean = true,
    val preferredProviders: Map<String, String> = emptyMap(),
)

class P23ToolBackend {
    /** The found engines that the owner gave a voice, for a market. */
    @Volatile var found: (com.fot.core.p23.omega.chart.ReadMarket) -> com.fot.core.p23.omega.engine.FoundVoice? = { null }
    var currentSeries: () -> MarketSeries? = { null }
    var paperPositionSummary: () -> String = { "No simulated paper session loaded." }
    var learningSummary: () -> String = { "No persisted learning records yet." }
    var paperTradingEnabled: () -> Boolean = { true }
    /** First time that research on a catalog dataset must not read; null when that cannot be checked. */
    var developmentLimit: (String) -> Long? = { Long.MAX_VALUE }
    /** Counts what research tools try, together with the panels and missions. Null when the session stores nothing. */
    var trials: () -> com.fot.core.autonomous.stats.TrialRegistry? = { null }
    /** What the level model in use says about a chart. */
    var levelForecast: (MarketSeries) -> com.fot.core.p23.qx.evolution.LevelAnswer = { com.fot.core.p23.qx.evolution.LevelAnswer.None("No level model is connected.") }
    /** The real time. The clock of the app follows the demo prices while those are on the chart, and no forecast may be dated by it. */
    var realClock: (() -> Long)? = null
    /** Closed bars of the same market up to the end of a series, at least so many when there are more than the chart holds. */
    var history: (MarketSeries, Int) -> List<Candle> = { series, _ -> series.candles }
    /** Positions of large traders that were public at a time, or now when the time is null. */
    var positions: (String, Long?) -> com.fot.core.p23.marketdata.positions.PositionAnswer = { _, _ -> com.fot.core.p23.marketdata.positions.PositionAnswer.None("No positions report is connected.") }
    /** What the open paper positions risk together, or the live markets of the owner when fewer than two are open. */
    var portfolio: () -> com.fot.core.p23.risk.PortfolioAnswer = { com.fot.core.p23.risk.PortfolioAnswer.None("No live markets are connected.") }
    /** Fills trades at the bid and ask that were saved with an import. */
    var quotes: com.fot.core.p23.quant.replay.QuoteFills? = null
    /** The single trades of the live market on the chart. Null when no exchange is connected. */
    var tradeFlow: (() -> com.fot.core.marketdata.ProviderResult<com.fot.core.p23.marketdata.live.TradeFlow>)? = null
    /** The order book of the live market on the chart now. Null when no exchange is connected. */
    var orderBook: (() -> com.fot.core.marketdata.ProviderResult<com.fot.core.p23.quant.DomAnalytics>)? = null
    /** The stored hypotheses. Null when no hypothesis store is connected. */
    var hypotheses: com.fot.core.p23.agent.StoredHypotheses? = null
    /** Template evaluations that were run earlier. Reading them runs nothing. */
    var templateEvaluations: () -> List<TemplateEvaluation> = { emptyList() }
    /** Active simulated paper session summary, when one is loaded. V4 dynamic risk context uses it instead of default flat account fields. */
    var activePaperSummary: () -> com.fot.core.autonomous.paper.PaperSessionSummary? = { null }
    /** The contract and the assumed costs of the market of a series. Null leaves the risk unknown. */
    var contract: (String, MarketSeries?) -> com.fot.core.p23.risk.MarketContract? = { symbol, _ -> SimulationRiskContextModel.contractFor(symbol) }
    /** Explicit risk-context provider. Default is the canonical SIMULATION_MODEL; tests/services may inject another provider. */
    var riskContextProvider: (String, MarketSeries?, Long) -> RiskContext? = { symbol, series, atMs ->
        SimulationRiskContextModel.contextFor(symbol, series, atMs, contract(symbol, series))
    }
    /** V4 strict risk-context provider; defaults to dynamic paper-session context with fail-closed missing inputs. */
    var v4RiskContextProvider: ((String, MarketSeries?, com.fot.core.autonomous.paper.PaperSessionSummary?, Long) -> RiskContext?)? = null
    /** The drawings of the visible chart. Null when no chart takes drawings. */
    var drawings: com.fot.core.p23.agent.ChartDrawings? = null
    /** Opens markets on the visible chart and changes what is in view. Null when no chart can be changed. */
    var chart: com.fot.core.p23.agent.ChartControl? = null
    /** Where drafts of chart templates wait for the owner. Null when none are kept. */
    var templateDrafts: com.fot.core.p23.agent.TemplateDrafts? = null
    /** The stored data and missions. Null when nothing is stored. */
    var research: com.fot.core.p23.agent.ResearchDesk? = null
    /** What is known about the market on the chart besides its bars. The account of the owner is never in it. */
    var reading: () -> com.fot.core.p23.omega.chart.ReadingContext = { com.fot.core.p23.omega.chart.ReadingContext() }
    /** The bars of the market on the chart in every size that SNRZ reads, at the time that the chart shows. Null when only the bars of the chart are known. */
    var snrz: () -> com.fot.core.p23.omega.snrz.SnrzRequest? = { null }
    /** The simulated orders of the owner. Null when no session can be reached. */
    var paperOrders: com.fot.core.p23.agent.PaperOrders? = null
}

/**
 * P2.3 facade: one coherent integration surface for canonical market data routing, AI gateway
 * client/budget/audit, VectorBT research adapter, agent tool registry, Run Cards, research
 * memory, integrity controls and honest integration statuses. All external providers remain
 * NOT_CONFIGURED/BLOCKED until real configuration and connection evidence exist; nothing in
 * this class can send a real order.
 */
class P23Facade(
    filesDir: File?,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val persist: Boolean = filesDir != null,
    syntheticSeries: (String, Timeframe, Int) -> List<Candle> = { _, _, _ -> emptyList() },
    private val gatewayClientFactory: (String, Secret<String>?) -> AiGatewayClient = { url, token -> P23GatewayHttpClient(url, token, clock = nowMs) },
    val toolBackend: P23ToolBackend = P23ToolBackend(),
) {
    private val dir: File = File(filesDir ?: File(System.getProperty("java.io.tmpdir"), "fot-p23-inmemory"), "p2.3").apply { if (persist) mkdirs() }
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val configStore: P23JsonStore<P23PersistedConfig>? = if (persist && filesDir != null) {
        P23JsonStore(File(dir, "p23_config.json"), P23PersistedConfig.serializer(), 1, nowMs = nowMs)
    } else null
    var config: P23PersistedConfig = P23PersistedConfig()
        private set
    val loadWarnings: MutableList<String> = ArrayList()

    val memoryStore: ResearchMemoryStore = ResearchMemoryStore(
        file = if (persist && filesDir != null) File(dir, "research_memory.json") else null,
        nowMs = nowMs,
    )
    /** Formulas and lists of steps that Master AI or the owner stored. */
    val artifacts: com.fot.core.p23.agent.factory.ArtifactFactory by lazy { com.fot.core.p23.agent.factory.ArtifactFactory(if (persist && filesDir != null) File(dir, "artifacts.json") else null, { toolRegistry.tools() }, nowMs) }

    /** Forecasts that wait for their bars, and those that got an answer. */
    val scenarios = com.fot.core.p23.quant.scenario.ScenarioDesk(com.fot.core.p23.quant.scenario.ForecastLedger(if (persist && filesDir != null) File(dir, "forecasts.json") else null, ::realNowMs), ::realNowMs)

    /** What the past says about the engines of the chart, market by market. */
    val exams = com.fot.core.p23.omega.exam.ExamDesk(if (persist && filesDir != null) File(dir, "engine_exams.json") else null)
    private fun realNowMs(): Long = toolBackend.realClock?.invoke() ?: nowMs()

    /** Knowledge packs of the owner, next to the one of the app. */
    val knowledgePacks = KnowledgePackStore(if (persist && filesDir != null) File(dir, "knowledge_packs") else null)
    /** One search over the research memory and the packs. */
    val knowledge = KnowledgeVault(memoryStore, knowledgePacks, nowMs)
    val integrityGuardian: IntegrityGuardian = IntegrityGuardian(quarantineDir = if (persist && filesDir != null) File(dir, "quarantine") else null, nowMs = nowMs)

    /** The brokers that the app knows, connected or not. */
    val brokers: List<com.fot.core.p23.marketdata.BrokerAdapter> = listOf(com.fot.core.p23.marketdata.JForexAdapter, com.fot.core.p23.marketdata.DukascopyBinaryAdapter, com.fot.core.p23.marketdata.RithmicAdapter)

    val statusRegistry: StatusRegistry = StatusRegistry()
    val providerHealthMonitor = ProviderHealthMonitor()
    val modelCapabilities = ModelCapabilityRegistry()
    val budget = RequestBudget(clock = nowMs)
    val tokenCostMonitor = TokenCostMonitor(nowMs)
    val aiAuditSink = InMemoryAiAuditSink()

    private val dukascopyProvider: MarketDataProvider = UnconfiguredProvider(
        providerId = "dukascopy",
        descriptor = ProviderDescriptor(
            providerId = "dukascopy",
            displayName = "Dukascopy Forex historical/live",
            assetClasses = setOf(AssetClass.FX, AssetClass.METAL),
            supportsHistoricalCandles = true,
            supportsStreaming = true,
            supportsTicks = true,
            supportsBidAsk = true,
            supportsOrderBook = false,
            volumeSemantics = "Broker tick volume (not centralized exchange volume)",
            licenseNote = "Dukascopy EULA/licensing requires confirmation; JForex live requires authorized credentials. No scraping.",
            priority = 20,
        ),
        detail = "BLOCKED: a download from Dukascopy needs its written permission, and JForex live needs an authorized account. BI5 files that the owner has are imported under Research > Data.",
        blocked = true,
    )
    private val bitfinexProvider: MarketDataProvider = UnconfiguredProvider(
        providerId = "bitfinex",
        descriptor = ProviderDescriptor(
            providerId = "bitfinex",
            displayName = "Bitfinex Crypto public market data",
            assetClasses = setOf(AssetClass.CRYPTO),
            supportsHistoricalCandles = true,
            supportsStreaming = true,
            supportsTicks = true,
            supportsBidAsk = true,
            supportsOrderBook = true,
            volumeSemantics = "Centralized exchange volume (Bitfinex)",
            licenseNote = "Public market data only; no API credentials required for public endpoints. Adapter code MIT (bitfinex-api-go).",
            priority = 10,
        ),
        detail = "NOT CONFIGURED: Go public market-data adapter is implemented in services/bitfinex_adapter; no live connection has been configured or verified in this runtime.",
    )
    val syntheticProvider: MarketDataProvider = SyntheticLegacyProvider(syntheticSeries, nowMs)

    val marketDataRouter: MarketDataRouter = MarketDataRouter(
        providers = listOf(syntheticProvider, dukascopyProvider, bitfinexProvider),
        clock = nowMs,
        allowAutomaticFallback = false,
    )

    val toolRegistry = AgentToolRegistry()

    private var gatewayClient: AiGatewayClient = NotConfiguredGatewayClient
    private var gatewayToken: Secret<String>? = null
    var latestGatewayHealth: GatewayHealthPayload? = null
        private set
    var gatewayLastError: String? = null
        private set
    private val agentActivityLog = ArrayList<String>()

    /** The chart of the running tool call: the one that its caller pinned, or the visible one. */
    private fun chartSeries(): MarketSeries? = ToolExecutionScope.current()?.series ?: toolBackend.currentSeries()

    private val toolExecutor: ToolExecutor = ToolExecutor { call: AgentToolCall, _: ToolDescriptor ->
        when (call.toolName) {
            "GetMarketSnapshot" -> {
                val series = chartSeries() ?: error("No active chart series is available.")
                val dataset = validateSeries(series, nowMs())
                mapOf(
                    "symbol" to series.symbol,
                    "timeframe" to series.timeframe.label,
                    "providerId" to dataset.providerId,
                    "feedId" to dataset.feedId,
                    "quality" to dataset.quality.label,
                    "candles" to dataset.candles.size.toString(),
                    "synthetic" to dataset.isSynthetic.toString(),
                    "provenance" to dataset.provenance.sourceRef,
                    "issues" to dataset.qualityReport.issues.joinToString("; ").ifBlank { "none" },
                )
            }
            "GetHistoricalCandles" -> {
                val series = chartSeries() ?: error("No active chart series is available.")
                val dataset = validateSeries(series, nowMs())
                mapOf(
                    "symbol" to dataset.symbol,
                    "timeframe" to dataset.timeframe.label,
                    "providerId" to dataset.providerId,
                    "quality" to dataset.quality.label,
                    "candles" to dataset.candles.size.toString(),
                    "dataFingerprint" to VectorBtAdapter.datasetFingerprint(dataset.candles, dataset.timeframe.minutes),
                )
            }
            "InspectSpread" -> orderBook(call.input.getValue("symbol"), levels = 0)
            "GetOrderBook" -> orderBook(call.input.getValue("symbol"), levels = call.input["depth"]?.toDoubleOrNull()?.toInt() ?: 10)
            "InspectOrderFlow" -> orderFlow(call.input.getValue("symbol"))
            "InspectRiskPolicy" -> RiskPolicyConfig().let { limits -> mapOf(
                "policyVersion" to RiskEngine.POLICY_VERSION,
                "maxRiskPerTradePct" to "${limits.maxRiskPerTradePct} (paper policy default)",
                "maxDailyLossPct" to limits.maxDailyLossPct.toString(),
                "maxWeeklyLossPct" to "${limits.maxWeeklyLossPct} (since Monday, UTC)",
                "maxDrawdownPct" to limits.maxDrawdownPct.toString(),
                "minRiskReward" to limits.minRiskReward.toString(),
                "veto" to "Deterministic Risk Engine has final veto; AI cannot modify or bypass it.",
            ) }
            "InspectPaperPosition" -> mapOf("summary" to toolBackend.paperPositionSummary(), "simulatedOnly" to "true")
            "InspectPortfolio" -> portfolio()
            "InspectLearningHistory" -> mapOf("summary" to toolBackend.learningSummary())
            in MarketReadTools.names -> readTools().run(call)
            "EvaluateHypothesis" -> evaluateHypothesis(call.input["hypothesisId"])
            "CompareTemplates" -> compareTemplates(call.input.getValue("symbol"), call.input.getValue("timeframe"))
            "FindFactors" -> MarketReadTools.findFactors(call.input, artifacts.all())
            "SearchKnowledge" -> searchKnowledge(call.input)
            "RequestPaperEntry" -> {
                val symbol = call.input["symbol"] ?: error("symbol is required")
                val direction = when (call.input["direction"]) {
                    "LONG" -> Direction.LONG
                    "SHORT" -> Direction.SHORT
                    else -> error("direction must be LONG or SHORT")
                }
                val entry = call.input["entry"]?.toDoubleOrNull() ?: error("entry is invalid")
                val stop = call.input["stopLoss"]?.toDoubleOrNull() ?: error("stopLoss is invalid")
                val target = call.input["takeProfit"]?.toDoubleOrNull() ?: error("takeProfit is invalid")
                val qty = call.input["quantity"]?.toDoubleOrNull()
                // Authoritative final gate: fresh immutable V4 snapshot resolved at the execution
                // boundary, immediately before any simulated entry decision is returned.
                val scope = ToolExecutionScope.current() ?: error("Paper entry requires an active bounded tool execution scope.")
                scope.requireActive()
                val decision = finalPaperEntryDecision(symbol, direction, entry, stop, target, qty, nowMs())
                val riskEval = decision.evaluation
                val risk = riskEval.risk
                val audit = decision.audit
                val effectiveState = if (decision.verifiedBinding) risk.state else RiskState.UNKNOWN
                val contextFields = mapOf(
                    "contextComplete" to riskEval.contextComplete.toString(),
                    "contextSource" to riskEval.contextSource,
                    "missingEvidence" to riskEval.missingEvidence.joinToString(",").ifBlank { "none" },
                    "assumptions" to riskEval.assumptions.joinToString(" "),
                    "riskAuditId" to audit.evaluationId,
                    "riskAuditFingerprint" to audit.contextFingerprint,
                    "riskAuditPolicyVersion" to audit.policyVersion,
                    "riskAuditEvaluatedAtMs" to audit.evaluatedAtMs.toString(),
                    "riskAuditSnapshotBound" to decision.verifiedBinding.toString(),
                )
                scope.requireActive()
                if (effectiveState != RiskState.PASS || !decision.allowsSimulatedEntry) {
                    val reasons = risk.reasons + if (!decision.verifiedBinding) listOf("RISK_AUDIT_BINDING: risk audit snapshot binding verification failed.") else emptyList()
                    mapOf(
                        "decision" to "DENIED_RISK_ENGINE",
                        "riskState" to effectiveState.name,
                        "reasons" to reasons.joinToString("; "),
                        "simulatedOnly" to "true",
                    ) + contextFields
                } else if (!toolBackend.paperTradingEnabled()) {
                    mapOf("decision" to "DENIED_PAPER_TRADING_DISABLED", "riskState" to effectiveState.name, "simulatedOnly" to "true") + contextFields
                } else {
                    scope.mutate { recordAcceptedPaperEntry(audit) }
                    mapOf(
                        "decision" to "SIMULATED_PAPER_REQUEST_ACCEPTED",
                        "riskState" to effectiveState.name,
                        "riskRewardRatio" to (risk.riskRewardRatio?.toString() ?: "null"),
                        "recommendedQuantity" to (risk.recommendedQuantity?.toString() ?: "null"),
                        "simulatedOnly" to "true",
                        "note" to "Simulated paper intent only. No real-money or broker order exists in FOT.",
                    ) + contextFields
                }
            }
            "RequestPaperExit" -> paperOrder { it.exit(call.input.getValue("positionId"), call.input["reason"] ?: "Requested by ${call.agentId}") }
            "RequestPaperCancellation" -> paperOrder { it.cancel(call.input.getValue("orderId"), "Requested by ${call.agentId}") }
            "DrawOnChart" -> {
                val series = chartSeries() ?: error("No active chart series is available.")
                call.input["symbol"]?.let { if (!it.equals(series.symbol, true)) error("The visible chart shows ${series.symbol}, not $it.") }
                val costs = toolBackend.contract(series.symbol, series)?.costs
                com.fot.core.p23.agent.ChartDrawingTools(series, toolBackend.drawings ?: error("No chart takes drawings here."), nowMs(),
                    costs?.let { c -> { price -> com.fot.core.p23.quant.level.LevelStudy.cost(c, price) } }).draw(call.input)
            }
            "OpenChart", "ShowOnChart" -> com.fot.core.p23.agent.ChartControlTools(toolBackend.chart ?: error("No chart can be changed here."), artifacts::drawing).run { if (call.toolName == "OpenChart") open(call.input) else show(call.input) }
            "ScanMarkets" -> com.fot.core.p23.agent.ChartControlTools(toolBackend.chart ?: error("No other market can be read here.")).scan(call.input, artifacts.names, nowMs())
            "UndoChart" -> com.fot.core.p23.agent.ChartControlTools(toolBackend.chart ?: error("No chart can be changed here.")).undo()
            com.fot.core.p23.agent.EngineReadTool.NAME -> com.fot.core.p23.agent.EngineReadTool.read(chartSeries() ?: error("No active chart series is available."), nowMs(),
                call.input[com.fot.core.p23.agent.ChartControlTools.AS_OF]?.toLong() ?: 0L, toolBackend.reading(), exams::judge, toolBackend.found)
            com.fot.core.p23.agent.SnrzReadTool.NAME -> {
                val series = chartSeries() ?: error("No active chart series is available.")
                val asOf = call.input[com.fot.core.p23.agent.ChartControlTools.AS_OF]?.toLong()?.takeIf { it > 0 }
                val end = series.candles.lastOrNull()?.let { it.openTimeEpochMs + series.timeframe.minutes * 60_000L + series.publicationLagMs } ?: error("The visible series has no bar.")
                val request = toolBackend.snrz()?.takeIf { it.symbol == series.symbol && it.feedId == series.feedId && (asOf == null || it.asOfMs <= asOf) }
                com.fot.core.p23.agent.SnrzReadTool.read(request ?: com.fot.core.p23.omega.snrz.SnrzRequest(series.symbol, series.feedId, series.isSynthetic, listOf(series), asOf ?: if (series.isSynthetic) end else maxOf(end, nowMs()), live = false))
            }
            in com.fot.core.p23.agent.ResearchTools.names -> com.fot.core.p23.agent.ResearchTools(toolBackend.research ?: error("No data and no missions are stored here."), nowMs(), chartSeries()?.datasetId).run(call)
            "RemoveDrawing" -> com.fot.core.p23.agent.ChartDrawingTools.remove(toolBackend.drawings ?: error("No chart takes drawings here."), call.input.getValue("id"))
            "SaveFormula" -> when (val r = (ToolExecutionScope.current() ?: error("Storing needs an active tool execution scope.")).mutate { artifacts.saveFormula(call.input.getValue("name"), call.input.getValue("formula"), call.input.getValue("purpose"), call.requestedBy.ifEmpty { "owner" }) }) {
                is com.fot.core.p23.agent.factory.ArtifactResult.Refused -> error(r.reason)
                is com.fot.core.p23.agent.factory.ArtifactResult.Stored -> mapOf("status" to if (r.known) "KNOWN" else "STORED", "id" to r.artifact.id, "formula" to r.artifact.formula, "needs" to r.artifact.needs.joinToString(),
                    "checks" to r.artifact.checks.joinToString("; "), "note" to "Use it as ${r.artifact.id}, also in ShowOnChart to draw it. " + (if (r.artifact.kind == com.fot.core.p23.agent.factory.ArtifactKind.INDICATOR) "One line has a name like ${r.artifact.name}.${com.fot.core.indicators.factor.FormulaIndicator.lines(r.artifact.formula).first().name}. " else "") + "Being stored says nothing about its value; StudyFormula measures that.")
            }
            "ProposeTemplateDraft" -> (ToolExecutionScope.current() ?: error("Storing needs an active tool execution scope.")).mutate {
                com.fot.core.p23.agent.TemplateDraftTool.draft(call.input, toolBackend.templateDrafts ?: error("No template drafts are kept here."), artifacts::drawing, nowMs())
            }
            "GetAvailableIndicators" -> mapOf("indicators" to IndicatorRegistry.ids().joinToString(","))
            else -> error("Tool ${call.toolName} has no configured executor in this runtime (external service or research worker not configured).")
        }
    }

    private fun paperOrder(act: (com.fot.core.p23.agent.PaperOrders) -> String): Map<String, String> {
        val orders = toolBackend.paperOrders ?: error("No simulated paper session can be reached.")
        val done = (ToolExecutionScope.current() ?: error("A paper order needs an active tool execution scope.")).mutate { act(orders) }
        return mapOf("status" to "SIMULATED", "detail" to done, "simulatedOnly" to "true")
    }

    private fun readTools() = MarketReadTools(chartSeries() ?: error("No active chart series is available."), nowMs(),
        toolBackend.developmentLimit, toolBackend.levelForecast, toolBackend.positions, toolBackend.trials(), artifacts::formula,
        { report, series -> com.fot.core.p23.qx.EvolutionMemory.remember(report, series, com.fot.core.p23.agent.knowledge.KnowledgeLedger(memoryStore, nowMs), memoryStore) }, scenarios, toolBackend.history, toolBackend.quotes)

    /** Without an ID it lists the stored hypotheses. A run that cannot be counted as a trial does not start. */
    private fun evaluateHypothesis(id: String?): Map<String, String> {
        val store = toolBackend.hypotheses ?: error("No hypothesis store is connected.")
        val scope = ToolExecutionScope.current() ?: error("A hypothesis run needs an active tool execution scope.")
        val known = scope.mutate { store.all() }
        if (id == null) return mapOf("status" to "LIST", "hypotheses" to known.joinToString("\n") { "${it.id}: ${it.researchQuestion}" }, "note" to "Call again with one hypothesisId to test it on the visible market.")
        val hypothesis = known.firstOrNull { it.id == id } ?: error("No stored hypothesis has the ID '$id'. A call without an ID lists them.")
        val data = readTools().researchSeries(5_000)
        val outcome = scope.mutate {
            store.count(toolBackend.trials(), hypothesis, data)?.let { error("The hypothesis was not run. $it") }
            store.run(hypothesis, data)
        }
        val r = outcome.result
        fun checks(list: List<CriterionCheck>) = list.joinToString("\n") { "${if (it.passed) "met" else "not met"}: ${it.criterion}: ${it.evidence}".take(300) }.ifBlank { "none" }
        return mapOf("hypothesisId" to r.hypothesisId, "experimentId" to r.experimentId, "verdict" to r.verdict, "summary" to r.summary.take(600),
            "acceptance" to checks(r.acceptanceChecks), "rejection" to checks(r.rejectionChecks),
            "alreadyRecorded" to outcome.wasAlreadyRecorded.toString(), "synthetic" to r.syntheticResearchOnly.toString(),
            "limitations" to r.limitations.joinToString("; ").take(600), "reproducibleRef" to r.reproducibleExperimentRef)
    }

    private fun compareTemplates(symbol: String, timeframe: String): Map<String, String> {
        val rows = toolBackend.templateEvaluations().filter { it.symbol.equals(symbol, true) && it.timeframeLabel == timeframe }
            .associateBy { it.templateId }.values.sortedByDescending { it.rankScore }
        if (rows.isEmpty()) return mapOf("status" to "NO_EVALUATION", "detail" to "No template was evaluated on $symbol $timeframe yet.")
        return mapOf("status" to "OK", "templates" to rows.size.toString(), "evaluatedAtMs" to rows.maxOf { it.generatedAtEpochMs }.toString(),
            "rows" to rows.take(20).joinToString("\n") { "${it.templateId}: score=${it.rankScore}; ${it.recommendation}; walk-forward ${it.walkForwardVerdict}; readability=${it.readabilityScore}" },
            "note" to TemplateEvaluation.EVALUATION_LIMITATIONS.first())
    }

    /** Only public tool entry point: every call passes registry validation, permissions, allowlist, limits, timeout and audit. */
    fun invokeTool(call: AgentToolCall, context: ToolExecutionContext): ToolResult =
        toolRegistry.invoke(call, context, toolExecutor)

    private val acceptedPaperEntryAudits = ArrayList<RiskAuditTrail>()

    /** Audits of accepted simulated paper-entry intents; recorded only after the final bound risk gate allowed them. */
    @Synchronized
    fun acceptedPaperEntryAudits(): List<RiskAuditTrail> = acceptedPaperEntryAudits.toList()

    @Synchronized
    private fun recordAcceptedPaperEntry(audit: RiskAuditTrail) {
        acceptedPaperEntryAudits.add(audit)
        while (acceptedPaperEntryAudits.size > 500) acceptedPaperEntryAudits.removeAt(0)
    }

    /**
     * Authoritative final paper-entry risk gate. Resolves one fresh immutable V4 risk snapshot at the
     * exact execution boundary, proves the request symbol matches the active market series, then
     * evaluates and audits that same snapshot. Missing or mismatched series/context fails closed.
     */
    private fun finalPaperEntryDecision(
        symbol: String,
        direction: Direction,
        entry: Double,
        stopLoss: Double,
        takeProfit: Double,
        quantity: Double?,
        atMs: Long,
    ): BoundRiskDecision {
        val series = toolBackend.currentSeries()
        val seriesIdentityMatches = series != null && series.symbol.equals(symbol, ignoreCase = true)
        val context = if (seriesIdentityMatches) v4RiskContextFor(symbol, series, atMs) else null
        val snapshot = RiskEvaluationSnapshot(
            context = context,
            request = RiskRequest(symbol, direction, entry, stopLoss, takeProfit, quantity),
            policy = RiskPolicyConfig(),
            evaluatedAtMs = atMs,
        )
        return RiskDecisionBoundary.evaluate(snapshot)
    }

    init {
        loadConfig()
        seedStatuses()
        toolBackend.paperTradingEnabled = { config.paperTradingEnabled }
    }

    private fun loadConfig() {
        val store = configStore
        if (store == null) {
            config = P23PersistedConfig()
            return
        }
        when (val loaded = store.load()) {
            is StoreLoadResult.Loaded -> config = loaded.value
            is StoreLoadResult.Empty -> config = P23PersistedConfig()
            is StoreLoadResult.Corrupt -> {
                loadWarnings.add("P2.3 config load warning: ${loaded.message}. Quarantine: ${loaded.quarantineFile ?: "none"}. Using safe defaults; original file preserved.")
                config = P23PersistedConfig()
            }
        }
    }

    private fun persistConfig(): Boolean {
        val store = configStore ?: return true
        val ok = store.save(config)
        store.lastSaveWarning?.let { if (!ok) loadWarnings.add(it) }
        return ok
    }

    private fun seedStatuses() {
        statusRegistry.report(StatusEvidence("core.p23", IntegrationStatus.IMPLEMENTED, "Canonical market-data contracts, router, AI gateway contracts, research adapter, tool registry, Run Cards, research memory and integrity controls are implemented and unit tested with mocks/fixtures.", "core/p23", nowMs()))
        statusRegistry.report(StatusEvidence("market.data.router", IntegrationStatus.IMPLEMENTED, "Provider priority, explicit selection, recorded switches, cross-provider alignment and quality validation implemented.", "core/p23/MarketDataRouter", nowMs()))
        statusRegistry.report(StatusEvidence("market.data.synthetic", IntegrationStatus.IMPLEMENTED, "Built-in synthetic demo fixture only. Never labelled live. Volume is synthetic fixture volume.", "synthetic-demo-fixture", nowMs()))
        statusRegistry.report(StatusEvidence("market.data.dukascopy", IntegrationStatus.BLOCKED, "The direct download of the history files of the bank is refused (HTTP 429), and the bank names its own export; FOT does not go around it. BI5 files that the owner has are imported in the app. Live and past bars with the owner's account come through JForex (jforex.live).", "fot-p2.3/06_DUKASCOPY_INTEGRATION.md", nowMs()))
        statusRegistry.report(StatusEvidence("market.data.bitfinex", IntegrationStatus.NOT_CONFIGURED, "Public REST/WS Go adapter implemented in services/bitfinex_adapter with tests; no live connection configured or verified.", "services/bitfinex_adapter", nowMs()))
        statusRegistry.report(StatusEvidence("market.data.binance", IntegrationStatus.IMPLEMENTED, "Public spot candles, single trades and the order book, requested by the phone without a key. Off until the owner accepts the terms and switches it on. Finished candles only.", "fot-qx/integration/PHASE04_LIVE_DATA.md", nowMs()))
        // A login that is built but was never tried with an account is NOT TESTED, never CONNECTED.
        for (b in brokers) statusRegistry.report(StatusEvidence("${b.id}.live", when (b.state(com.fot.core.p23.marketdata.BrokerFunction.LOGIN).state) {
                com.fot.core.p23.marketdata.FunctionState.BLOCKED -> IntegrationStatus.BLOCKED
                com.fot.core.p23.marketdata.FunctionState.AVAILABLE -> IntegrationStatus.NOT_TESTED
                else -> IntegrationStatus.UNAVAILABLE
            },
            b.state(com.fot.core.p23.marketdata.BrokerFunction.LOGIN).reason, "fot-qx/integration/PHASE08_BROKER_COMPATIBILITY.md", nowMs()))
        statusRegistry.report(StatusEvidence("ai.openrouter", IntegrationStatus.NOT_CONFIGURED, "OpenRouter API key is server-side only. Gateway not configured in this runtime; no model call was made.", "fot-p2.3/05_OPENROUTER_GATEWAY.md", nowMs()))
        statusRegistry.report(StatusEvidence("ai.gateway", IntegrationStatus.NOT_CONFIGURED, "FOT AI gateway service implemented in services/gateway; no gateway URL is configured in the app.", "services/gateway", nowMs()))
        statusRegistry.report(StatusEvidence("research.vectorbt.worker", IntegrationStatus.IMPLEMENTED, "Isolated Python worker implemented in services/vectorbt_worker; community VectorBT 1.2.2 optional runtime, mock mode deterministic.", "services/vectorbt_worker", nowMs()))
        statusRegistry.report(StatusEvidence("research.vectorbt.adapter", IntegrationStatus.NOT_CONFIGURED, "Kotlin VectorBT adapter contracts/translator/parity comparator implemented; no worker process transport configured in this Android runtime.", "core/p23/VectorBtAdapter", nowMs()))
        statusRegistry.report(StatusEvidence("agent.tool.registry", IntegrationStatus.IMPLEMENTED, "${toolRegistry.tools().size} typed tools, 9 specialists, permissions, validation, bounds and audit implemented.", "core/p23/AgentToolRegistry", nowMs()))
        statusRegistry.report(StatusEvidence("integrity.guardian", IntegrationStatus.IMPLEMENTED, "Embedded integrity controls with atomic persistence, quarantine, backups, hash verification and human-authorized rollback. Separate Guardian service not justified.", "core/p23/IntegrityGuardian", nowMs()))
    }

    // ------------------------------------------------------------------ status / config

    fun statuses(): List<StatusEvidence> = statusRegistry.all()
    fun status(component: String): StatusEvidence? = statusRegistry.get(component)
    fun statusLabel(component: String): String = statusRegistry.get(component)?.status?.label ?: "NOT CONFIGURED"

    fun setPaperTradingEnabled(enabled: Boolean): Boolean {
        config = config.copy(paperTradingEnabled = enabled)
        return persistConfig()
    }

    // ------------------------------------------------------------------ explicit risk context

    fun riskContextFor(symbol: String, series: MarketSeries?, atMs: Long = nowMs()): RiskContext? =
        toolBackend.riskContextProvider(symbol, series, atMs)

    /** V4 dynamic risk context: uses the active paper session summary if present; missing critical inputs stay null -> UNKNOWN. */
    fun v4RiskContextFor(symbol: String, series: MarketSeries?, atMs: Long = nowMs()): RiskContext? {
        val provider = toolBackend.v4RiskContextProvider
        val summary = toolBackend.activePaperSummary()
        return if (provider != null) provider(symbol, series, summary, atMs) else com.fot.core.p23.v4.V4RiskContextResolver.fromPaperSummary(symbol, series, summary, atMs, toolBackend.contract(symbol, series))
    }

    /**
     * Resolves one fresh V4 risk context and returns the immutable snapshot with its bound evaluation
     * and Risk Audit. The context provider is called exactly once per snapshot.
     */
    fun evaluateV4PaperRiskSnapshot(
        symbol: String,
        direction: Direction,
        entry: Double?,
        stopLoss: Double?,
        takeProfit: Double?,
        requestedQuantity: Double? = null,
        series: MarketSeries? = null,
        atMs: Long = nowMs(),
        policy: RiskPolicyConfig = RiskPolicyConfig(),
    ): BoundRiskDecision {
        val snapshot = RiskEvaluationSnapshot(
            context = v4RiskContextFor(symbol, series, atMs),
            request = RiskRequest(symbol, direction, entry, stopLoss, takeProfit, requestedQuantity),
            policy = policy,
            evaluatedAtMs = atMs,
        )
        return RiskDecisionBoundary.evaluate(snapshot)
    }

    /** Evaluates paper risk using the V4 dynamic risk context, never defaulting missing account context to PASS. */
    fun evaluateV4PaperRisk(
        symbol: String,
        direction: Direction,
        entry: Double?,
        stopLoss: Double?,
        takeProfit: Double?,
        requestedQuantity: Double? = null,
        series: MarketSeries? = null,
        atMs: Long = nowMs(),
        policy: RiskPolicyConfig = RiskPolicyConfig(),
    ): RiskContextEvaluation = evaluateV4PaperRiskSnapshot(
        symbol = symbol, direction = direction, entry = entry, stopLoss = stopLoss, takeProfit = takeProfit,
        requestedQuantity = requestedQuantity, series = series, atMs = atMs, policy = policy,
    ).evaluation

    /** The time of the last visible bar is the present for the search, so a replay does not read later knowledge. */
    private fun searchKnowledge(input: Map<String, String>): Map<String, String> {
        val series = chartSeries()
        val asOf = series?.takeIf { !it.isSynthetic }?.candles?.lastOrNull()?.let { minOf(nowMs(), it.openTimeEpochMs + series.timeframe.minutes * 60_000L) } ?: nowMs()
        val found = knowledge.search(KnowledgeQuery(
            text = input.getValue("query"), subjects = setOfNotNull(input["subject"]?.let { KnowledgeSubject.valueOf(it) }), instrument = series?.symbol.orEmpty(),
            assetClass = series?.let { InstrumentClassifier.classify(it.symbol) } ?: AssetClass.UNKNOWN, timeframe = series?.timeframe?.label.orEmpty(),
            asOfMs = asOf, limit = input["limit"]?.toInt() ?: 5,
        ))
        return mapOf(
            "matches" to found.matching.toString(), "asOfMs" to asOf.toString(), "refs" to found.hits.joinToString(",") { it.ref },
            "hidden" to found.hidden.entries.joinToString("; ") { "${it.key}: ${it.value}" }.ifBlank { "none" },
            "results" to found.hits.joinToString("\n") { h ->
                "[${h.ref}] ${h.title}: ${h.text} Evidence: ${h.evidence}." +
                    (if (h.limits.isBlank()) "" else " Limits: ${h.limits}") + h.warnings.joinToString("") { " Warning: $it" } +
                    (if (h.ownResults.isEmpty()) "" else " Own results: ${h.ownResults.joinToString("; ")}.")
            }.ifBlank { "none" },
            "shareable" to found.hits.mapNotNull { h -> knowledge.shareable(h)?.let { "[${h.ref}] $it" } }.joinToString("\n"),
            "note" to "The order is a ranking, not a probability. General knowledge is not evidence for this instrument.",
        )
    }

    private fun portfolio(): Map<String, String> = when (val a = toolBackend.portfolio()) {
        is com.fot.core.p23.risk.PortfolioAnswer.None -> mapOf("status" to "NO_PORTFOLIO", "reason" to a.reason)
        is com.fot.core.p23.risk.PortfolioAnswer.Known -> a.reading.run {
            mapOf("status" to "OK", "basis" to if (held) "open simulated positions" else "the same amount in every live market", "days" to days.toString(), "lastDayMs" to lastDayMs.toString(),
                "dailyVolatility" to volatility.toString(), "dailyVolatilityIfUnrelated" to unrelated.toString(), "independentBets" to bets.toString(), "worstDay" to worstDay.toString(),
                "closestPair" to "${closest.first} ${closest.second} ${closest.third}",
                "holdings" to holdings.joinToString("; ") { "${it.symbol}: amount ${it.weight}, share of risk ${it.riskShare}, amount for even risk ${it.evenWeight}" },
                "note" to "Measured on past days. It describes risk and promises no return.")
        }
    }

    private fun orderBook(symbol: String, levels: Int): Map<String, String> {
        fun none(why: String) = mapOf("status" to "NOT_CONFIGURED", "detail" to why)
        val read = toolBackend.orderBook ?: return none(NO_BOOK)
        val dom = when (val got = read()) {
            is com.fot.core.marketdata.ProviderResult.Failure -> return none(got.message)
            is com.fot.core.marketdata.ProviderResult.Success -> got.value
        }
        if (dom.symbol != symbol) return none("The order book is read only for the market on the chart, ${dom.symbol}.")
        if (!dom.available) return none(dom.reason ?: NO_BOOK)
        fun side(all: List<com.fot.core.p23.quant.DomLevel>) = all.take(levels).joinToString("; ") { "${it.price.toPlainString()}: ${it.size.toPlainString()}" }
        return mapOf("status" to "OK", "symbol" to symbol, "venue" to dom.venue, "timeMs" to dom.timestampMs.toString(),
            "bid" to dom.bestBid!!.toPlainString(), "ask" to dom.bestAsk!!.toPlainString(), "spread" to dom.spread!!.toPlainString(), "spreadBps" to dom.spreadBps.toString()) +
            if (levels == 0) emptyMap() else mapOf("bids" to side(dom.bids), "asks" to side(dom.asks), "note" to "Orders can be cancelled at any time.")
    }

    private fun orderFlow(symbol: String): Map<String, String> {
        fun none(why: String) = mapOf("status" to "NO_TRADES", "reason" to why)
        val flow = when (val got = toolBackend.tradeFlow?.invoke() ?: return none("No exchange with single trades is connected.")) {
            is com.fot.core.marketdata.ProviderResult.Failure -> return none(got.message)
            is com.fot.core.marketdata.ProviderResult.Success -> got.value
        }
        if (flow.instrument.symbol != symbol) return none("Trades are read only for the market on the chart, ${flow.instrument.symbol}.")
        val a = flow.orderFlow.aggression
        val last = flow.footprint.bars.takeLast(5)
        return mapOf("status" to "OK", "symbol" to symbol, "sinceMs" to flow.sinceMs.toString(), "untilMs" to flow.asOfMs.toString(), "trades" to flow.trades.toString(), "barLength" to flow.timeframe.label,
            "bought" to a.buyVolume.toPlainString(), "sold" to a.sellVolume.toPlainString(), "delta" to a.netDelta.toPlainString(),
            "lastBars" to last.joinToString("; ") { b -> "${b.startMs}: delta ${b.delta.toPlainString()} of ${b.totalVolume.toPlainString()}, stacked ${b.stackedImbalances.joinToString(" ") { s -> "${s.side} ${s.startPrice.toPlainString()}-${s.endPrice.toPlainString()}" }.ifEmpty { "none" }}" },
            "bigTrades" to flow.bigTrade.run { "${metrics.bigBuyCount} bought ${metrics.bigBuyVolume.toPlainString()}, ${metrics.bigSellCount} sold ${metrics.bigSellVolume.toPlainString()}, each at least ${threshold?.threshold?.toPlainString() ?: "unknown"}" },
            "absorption" to flow.orderFlow.absorptionEvents.takeLast(5).joinToString("; ") { "${it.kind} at ${it.barStartMs}" }.ifEmpty { "none" },
            "mostTradedPrice" to (flow.profile.poc?.toPlainString() ?: "unknown"), "valueArea" to "${flow.profile.valLevel?.toPlainString()} to ${flow.profile.vah?.toPlainString()}",
            "spread" to (flow.dom.spread?.toPlainString() ?: "unknown"),
            "note" to "A description. ${com.fot.core.p23.marketdata.live.TradeFlow.PREDICTION_TEST}")
    }

    /** Handled tool names in the in-process executor. Everything else is honestly NOT_CONFIGURED. */
    val executorConnectedTools: Set<String> = setOf(
        "GetMarketSnapshot", "GetHistoricalCandles", "InspectSpread", "GetOrderBook", "InspectRiskPolicy",
        "InspectPaperPosition", "InspectLearningHistory", "EvaluateHypothesis", "GetAvailableIndicators", "FindFactors", "SearchKnowledge", "InspectPortfolio", "InspectOrderFlow",
        "RequestPaperEntry", "RequestPaperExit", "RequestPaperCancellation", "DrawOnChart", "RemoveDrawing", "OpenChart", "ShowOnChart", "UndoChart", "ScanMarkets", "SaveFormula", "ProposeTemplateDraft", "CompareTemplates",
        com.fot.core.p23.agent.EngineReadTool.NAME, com.fot.core.p23.agent.SnrzReadTool.NAME,
    ) + MarketReadTools.names + com.fot.core.p23.agent.ResearchTools.names

    /** Truthful V4 tool capability report. Tools whose data source is unconfigured are not labelled AVAILABLE. */
    fun toolCapabilities(): List<com.fot.core.p23.agent.ToolCapabilityReport> = toolRegistry.capabilityReport(
        executorConnected = executorConnectedTools,
        overrides = (if (toolBackend.orderBook == null) listOf("InspectSpread", "GetOrderBook") else emptyList())
            .plus(if (toolBackend.tradeFlow == null) listOf("InspectOrderFlow") else emptyList())
            .plus(if (toolBackend.drawings == null) listOf("DrawOnChart", "RemoveDrawing") else emptyList())
            .plus(if (toolBackend.chart == null) listOf("OpenChart", "ShowOnChart", "UndoChart", "ScanMarkets") else emptyList())
            .plus(if (toolBackend.research == null) com.fot.core.p23.agent.ResearchTools.names else emptyList())
            .plus(if (toolBackend.hypotheses == null) listOf("EvaluateHypothesis") else emptyList())
            .plus(if (toolBackend.templateDrafts == null) listOf("ProposeTemplateDraft") else emptyList())
            .plus(if (toolBackend.paperOrders == null) listOf("RequestPaperExit", "RequestPaperCancellation") else emptyList())
            .associateWith { com.fot.core.p23.agent.ToolCapabilityState.NOT_CONFIGURED },
        overrideDetails = mapOf("InspectSpread" to NO_BOOK, "GetOrderBook" to NO_BOOK),
    )

    fun evaluatePaperRisk(
        symbol: String,
        direction: Direction,
        entry: Double?,
        stopLoss: Double?,
        takeProfit: Double?,
        requestedQuantity: Double? = null,
        series: MarketSeries? = null,
        atMs: Long = nowMs(),
        policy: RiskPolicyConfig = RiskPolicyConfig(),
    ): RiskContextEvaluation = RiskContextEvaluator.evaluate(
        context = riskContextFor(symbol, series, atMs),
        request = RiskRequest(symbol, direction, entry, stopLoss, takeProfit, requestedQuantity),
        policy = policy,
    )

    fun setPreferredProvider(instrumentId: String, providerId: String, explicit: Boolean = true): Boolean {
        val selected = marketDataRouter.selectProvider(instrumentId, providerId, explicit, "User selected provider in Research & Data")
        if (!selected) return false
        config = config.copy(preferredProviders = config.preferredProviders + (instrumentId to providerId))
        persistConfig()
        return true
    }

    // ------------------------------------------------------------------ market data

    fun validateSeries(series: MarketSeries, nowMs: Long = nowMs()): CanonicalDataset =
        LegacyMarketDataBridge.fromMarketSeries(series, nowMs)

    fun providerHealthSnapshot(): List<ProviderHealth> = marketDataRouter.statusSnapshot(nowMs())

    fun fetchHistorical(instrumentId: String, timeframe: Timeframe, limit: Int = 240, providerId: String? = null, explicitUserSelection: Boolean = false): RoutedResult =
        marketDataRouter.fetchHistorical(instrumentId, timeframe, limit, providerId, explicitUserSelection)

    fun compareProviders(instrumentId: String, timeframe: Timeframe, providerIds: List<String>): CrossProviderComparison =
        marketDataRouter.compareProviders(instrumentId, timeframe, providerIds)

    // ------------------------------------------------------------------ AI gateway

    val gatewayConfigured: Boolean get() = gatewayClient.configured
    val gatewayBaseUrl: String get() = gatewayClient.baseUrl
    val gatewayTokenHeldInMemory: Boolean get() = gatewayToken != null

    fun configureGateway(baseUrl: String, token: String?): String? {
        val trimmed = baseUrl.trim()
        if (trimmed.isEmpty()) {
            gatewayClient = NotConfiguredGatewayClient
            gatewayToken = null
            config = config.copy(gatewayBaseUrl = "")
            persistConfig()
            statusRegistry.report(StatusEvidence("ai.gateway", IntegrationStatus.NOT_CONFIGURED, "Gateway URL cleared; no gateway configured.", null, nowMs()))
            statusRegistry.report(StatusEvidence("ai.openrouter", IntegrationStatus.NOT_CONFIGURED, "OpenRouter is reached only through the gateway; no gateway configured.", null, nowMs()))
            return null
        }
        val problem = P23GatewayHttpClient.validateBaseUrl(trimmed)
        if (problem != null) return problem
        val secret = token?.takeIf { it.isNotBlank() }?.let { Secret(it) }
        gatewayClient = gatewayClientFactory(trimmed, secret)
        gatewayToken = secret
        config = config.copy(gatewayBaseUrl = trimmed)
        persistConfig()
        statusRegistry.report(StatusEvidence("ai.gateway", IntegrationStatus.NOT_TESTED, "Gateway URL configured (${if (trimmed.startsWith("https://")) "HTTPS" else "loopback HTTP"}). Health not verified yet. Gateway token is held in memory only; OpenRouter key stays server-side.", trimmed, nowMs()))
        return null
    }

    fun refreshGatewayHealth(): RemoteCallResult<GatewayHealthPayload> {
        gatewayLastError = null
        val result = gatewayClient.health()
        return when (result) {
            is RemoteCallResult.Success -> {
                val payload = result.value
                latestGatewayHealth = payload
                statusRegistry.report(
                    StatusEvidence(
                        component = "ai.gateway",
                        status = IntegrationStatus.CONNECTED,
                        detail = "Gateway health endpoint answered over HTTP. ${payload.detail.take(160)}",
                        evidenceRef = "gateway-health:${payload.serverTimeMs}",
                        observedAtEpochMs = nowMs(),
                        liveEvidence = true,
                    ),
                )
                val mapped = mapGatewayReportedStatus(payload.openRouterStatus)
                statusRegistry.report(
                    StatusEvidence(
                        component = "ai.openrouter",
                        status = mapped,
                        detail = "Gateway reports OpenRouter status=${payload.openRouterStatus}; modelsCached=${payload.modelsCached}. This is server configuration status, not a successful model call.",
                        evidenceRef = "gateway-health:${payload.serverTimeMs}",
                        observedAtEpochMs = nowMs(),
                        liveEvidence = false,
                    ),
                )
                result
            }
            is RemoteCallResult.Failure -> {
                gatewayLastError = result.message
                val status = if (result.code == "GATEWAY_NOT_CONFIGURED") IntegrationStatus.NOT_CONFIGURED else IntegrationStatus.UNAVAILABLE
                statusRegistry.report(StatusEvidence("ai.gateway", status, "Gateway health failed: ${result.code} — ${result.message}", null, nowMs()))
                if (status == IntegrationStatus.NOT_CONFIGURED) {
                    statusRegistry.report(StatusEvidence("ai.openrouter", IntegrationStatus.NOT_CONFIGURED, "No gateway configured.", null, nowMs()))
                }
                result
            }
        }
    }

    fun refreshModels(): RemoteCallResult<com.fot.core.p23.ai.GatewayModelsPayload> {
        gatewayLastError = null
        val result = gatewayClient.listModels()
        when (result) {
            is RemoteCallResult.Success -> {
                val payload = result.value
                val snapshot = payload.snapshot
                if (snapshot != null) {
                    modelCapabilities.update(snapshot)
                }
                val mapped = mapGatewayReportedStatus(payload.status)
                statusRegistry.report(
                    StatusEvidence(
                        component = "ai.openrouter",
                        status = mapped,
                        detail = if (snapshot != null) "Dynamic model discovery returned ${snapshot.models.size} model(s); capability registry updated." else "Gateway returned no model snapshot (${payload.error?.message ?: payload.status}).",
                        evidenceRef = "gateway-models:${nowMs()}",
                        observedAtEpochMs = nowMs(),
                        liveEvidence = false,
                    ),
                )
            }
            is RemoteCallResult.Failure -> {
                gatewayLastError = result.message
                statusRegistry.report(StatusEvidence("ai.openrouter", IntegrationStatus.UNAVAILABLE, "Model discovery failed: ${result.code} — ${result.message}", null, nowMs()))
            }
        }
        return result
    }

    fun modelCapabilitiesSnapshot(): List<ModelCapability> = modelCapabilities.all()

    fun executeGateway(request: AiExecutionRequest): AiExecutionResult {
        val now = nowMs()
        val auditId = "ai-${Hashing.sha256("${request.requestId}|$now").take(12)}"
        val notApplied = PrivacyApplied(request.privacy.dataCollectionDeny, false, request.privacy.zeroDataRetention, false, false, "No request sent.")
        if (!gatewayClient.configured) {
            val result = AiExecutionResult(
                requestId = request.requestId,
                taskKind = request.taskKind,
                modelId = null,
                status = AiExecutionStatus.NOT_CONFIGURED,
                auditId = auditId,
                privacyApplied = notApplied,
                error = AiExecutionError("GATEWAY_NOT_CONFIGURED", "No FOT AI gateway URL is configured. OpenRouter key stays server-side; no call was made."),
            )
            aiAuditSink.record(AiAuditBuilder.build(request, null, null, AiExecutionStatus.NOT_CONFIGURED, AiUsage(), auditId, notApplied, errorCode = "GATEWAY_NOT_CONFIGURED", nowMs = now))
            return result
        }
        val router = ModelRouter(modelCapabilities, providerHealthMonitor, ModelExecutionPolicy(), clock = nowMs)
        val promptTokensEstimate = (request.messages.sumOf { it.content.length } / 4).coerceAtLeast(16)
        val route = router.route(request, estimatedPromptTokens = promptTokensEstimate, nowMs = now)
        val estimatedCost = route.primary?.estimatedPromptCostUsd
        val budgetDecision = budget.check(estimatedCost, now)
        if (!budgetDecision.allowed) {
            val result = AiExecutionResult(
                requestId = request.requestId,
                taskKind = request.taskKind,
                modelId = route.primary?.modelId,
                status = AiExecutionStatus.BUDGET_EXCEEDED,
                auditId = auditId,
                privacyApplied = notApplied,
                error = AiExecutionError("BUDGET_EXHAUSTED", budgetDecision.reason),
            )
            aiAuditSink.record(AiAuditBuilder.build(request, route.primary?.modelId, null, AiExecutionStatus.BUDGET_EXCEEDED, AiUsage(), auditId, notApplied, errorCode = "BUDGET_EXHAUSTED", nowMs = now))
            return result
        }
        if (!route.routed) {
            val message = route.reasons.joinToString(" ")
            val result = AiExecutionResult(
                requestId = request.requestId,
                taskKind = request.taskKind,
                modelId = null,
                status = AiExecutionStatus.NOT_CONFIGURED,
                auditId = auditId,
                privacyApplied = notApplied,
                warnings = route.excluded.entries.take(5).map { "${it.key}: ${it.value}" },
                error = AiExecutionError("MODEL_NOT_AVAILABLE", message),
            )
            aiAuditSink.record(AiAuditBuilder.build(request, null, null, AiExecutionStatus.NOT_CONFIGURED, AiUsage(), auditId, notApplied, errorCode = "MODEL_NOT_AVAILABLE", nowMs = now))
            return result
        }
        val call = gatewayClient.execute(request)
        return when (call) {
            is RemoteCallResult.Failure -> {
                val status = when (call.code) {
                    "TIMEOUT" -> AiExecutionStatus.TIMEOUT
                    "RATE_LIMITED" -> AiExecutionStatus.RATE_LIMITED
                    "AUTH_FAILED", "UNAUTHORIZED", "HTTP_401", "HTTP_403" -> AiExecutionStatus.AUTH_FAILED
                    "VALIDATION_FAILED" -> AiExecutionStatus.VALIDATION_FAILED
                    "BUDGET_EXCEEDED" -> AiExecutionStatus.BUDGET_EXCEEDED
                    "CANCELLED" -> AiExecutionStatus.CANCELLED
                    "PROVIDER_NOT_CONFIGURED", "GATEWAY_NOT_CONFIGURED" -> AiExecutionStatus.NOT_CONFIGURED
                    else -> AiExecutionStatus.ERROR
                }
                providerHealthMonitor.recordFailure(route.primary?.modelId ?: "unknown", now, call.code)
                statusRegistry.report(StatusEvidence("ai.gateway", IntegrationStatus.CONNECTED, "Gateway reachable; last execution failed with ${call.code}.", "audit:$auditId", now, liveEvidence = true))
                statusRegistry.report(StatusEvidence("ai.openrouter", if (status == AiExecutionStatus.NOT_CONFIGURED) IntegrationStatus.NOT_CONFIGURED else IntegrationStatus.UNAVAILABLE, "Model execution failed: ${call.code} — ${call.message}", "audit:$auditId", now, liveEvidence = false))
                val result = AiExecutionResult(
                    requestId = request.requestId,
                    taskKind = request.taskKind,
                    modelId = route.primary?.modelId,
                    status = status,
                    auditId = auditId,
                    privacyApplied = notApplied,
                    error = AiExecutionError(call.code, call.message, call.errorType, call.httpStatus, call.retryable, call.retryAfterMs),
                )
                aiAuditSink.record(AiAuditBuilder.build(request, route.primary?.modelId, null, status, AiUsage(), auditId, notApplied, errorCode = call.code, httpStatus = call.httpStatus, nowMs = now))
                result
            }
            is RemoteCallResult.Success -> {
                val payload = call.value
                val raw = payload.result
                if (raw == null) {
                    val code = payload.error?.code ?: "GATEWAY_ERROR"
                    val result = AiExecutionResult(request.requestId, request.taskKind, route.primary?.modelId, status = AiExecutionStatus.ERROR, auditId = auditId, privacyApplied = notApplied, error = AiExecutionError(code, payload.error?.message ?: "Gateway returned no result."))
                    aiAuditSink.record(AiAuditBuilder.build(request, route.primary?.modelId, null, AiExecutionStatus.ERROR, AiUsage(), auditId, notApplied, errorCode = code, nowMs = now))
                    return result
                }
                var finalResult = raw.copy(requestId = request.requestId, auditId = auditId)
                // Structured-output validation is mandatory before any authorized action.
                if (request.structuredOutput != null && (finalResult.status == AiExecutionStatus.OK || finalResult.status == AiExecutionStatus.FALLBACK_USED)) {
                    val candidate = finalResult.structuredJson ?: finalResult.content
                    when (val validation = StructuredOutputValidator.validate(candidate, request.structuredOutput)) {
                        is StructuredValidation.Valid -> finalResult = finalResult.copy(structuredJson = validation.json)
                        is StructuredValidation.Invalid -> finalResult = finalResult.copy(
                            status = AiExecutionStatus.VALIDATION_FAILED,
                            error = AiExecutionError("MALFORMED_MODEL_OUTPUT", validation.reasons.joinToString("; ")),
                        )
                    }
                }
                // Privacy is fail-closed: requested deny/zdr must have been applied and verified.
                val pa = finalResult.privacyApplied
                if ((request.privacy.dataCollectionDeny && (!pa.dataCollectionDenyApplied || !pa.verifiedEndpointSupport)) ||
                    (request.privacy.zeroDataRetention && !pa.zdrApplied)
                ) {
                    finalResult = finalResult.copy(
                        status = AiExecutionStatus.ERROR,
                        error = AiExecutionError("PRIVACY_NOT_VERIFIED", "Requested privacy settings were not verified on the selected endpoint; result rejected."),
                    )
                }
                val modelCap = finalResult.modelId?.let { modelCapabilities.get(it) }
                val usage = finalResult.usage
                val effectiveCost = tokenCostMonitor.computeCost(modelCap, usage) ?: 0.0
                tokenCostMonitor.record(request.requestId, finalResult.modelId, modelCap, usage, now)
                budget.record(effectiveCost, now)
                val ok = finalResult.status == AiExecutionStatus.OK || finalResult.status == AiExecutionStatus.FALLBACK_USED
                if (ok) providerHealthMonitor.recordSuccess(finalResult.modelId ?: route.primary?.modelId ?: "unknown", now, finalResult.latencyMs)
                else providerHealthMonitor.recordFailure(finalResult.modelId ?: route.primary?.modelId ?: "unknown", now, finalResult.error?.code ?: finalResult.status.name)
                aiAuditSink.record(
                    AiAuditBuilder.build(
                        request,
                        finalResult.modelId,
                        finalResult.endpointProvider,
                        finalResult.status,
                        usage,
                        auditId,
                        pa,
                        errorCode = finalResult.error?.code,
                        latencyMs = finalResult.latencyMs,
                        nowMs = now,
                    ),
                )
                val loopback = isLoopback(gatewayClient.baseUrl)
                if (ok) {
                    if (loopback) {
                        statusRegistry.report(StatusEvidence("ai.openrouter", IntegrationStatus.NOT_TESTED, "Execution succeeded against a loopback/local gateway (${gatewayClient.baseUrl}). This is not live provider evidence; OpenRouter connection is NOT claimed.", "audit:$auditId", now, liveEvidence = false))
                    } else {
                        statusRegistry.report(StatusEvidence("ai.openrouter", IntegrationStatus.CONNECTED, "Actual model execution succeeded through the HTTPS gateway with model ${finalResult.modelId}. Live connection evidence recorded.", "audit:$auditId", now, liveEvidence = true))
                    }
                    statusRegistry.report(StatusEvidence("ai.gateway", IntegrationStatus.CONNECTED, "Gateway execution succeeded.", "audit:$auditId", now, liveEvidence = true))
                } else {
                    statusRegistry.report(StatusEvidence("ai.openrouter", IntegrationStatus.UNAVAILABLE, "Execution status ${finalResult.status.name}: ${finalResult.error?.message ?: "no detail"}", "audit:$auditId", now, liveEvidence = false))
                }
                finalResult
            }
        }
    }

    private fun mapGatewayReportedStatus(raw: String): IntegrationStatus = when (raw.uppercase().replace(' ', '_')) {
        "CONFIGURED" -> IntegrationStatus.CONFIGURED
        "NOT_CONFIGURED" -> IntegrationStatus.NOT_CONFIGURED
        "NOT_TESTED" -> IntegrationStatus.NOT_TESTED
        "UNAVAILABLE" -> IntegrationStatus.UNAVAILABLE
        "IMPLEMENTED" -> IntegrationStatus.IMPLEMENTED
        "OK" -> IntegrationStatus.CONFIGURED
        else -> IntegrationStatus.NOT_TESTED
    }

    private fun isLoopback(url: String): Boolean = runCatching {
        val h = url.toHttpUrlOrNull() ?: return@runCatching false
        !h.isHttps && (h.host == "localhost" || h.host == "127.0.0.1" || h.host == "::1" || h.host == "[::1]")
    }.getOrDefault(false)

    fun budgetUsage(): com.fot.core.p23.ai.BudgetUsage = budget.usage(nowMs())

    // ------------------------------------------------------------------ research adapter / parity

    fun vectorBtProvider(signalsProvider: (ResearchExecutionRequest) -> List<com.fot.core.autonomous.execution.StrategySignal>): VectorBtWorkerProvider =
        VectorBtWorkerProvider(transport = null, providerId = VectorBtAdapter.PROVIDER_ID, providerVersion = "not-configured-runtime", signalsProvider = signalsProvider, clock = nowMs, configured = false)

    fun localBacktestForResearch(series: MarketSeries, nowMs: Long = nowMs()): BacktestLabReport =
        BacktestLabEngine.run(BacktestLabRequest(strategy = ResearchStrategyFactory.baseTrend(), series = series, generatedAtEpochMs = nowMs))

    fun researchDatasetFor(series: MarketSeries, nowMs: Long = nowMs()): ResearchDataset {
        val ds = validateSeries(series, nowMs)
        return VectorBtAdapter.toDataset(series.symbol, series.timeframe, series.candles, ds.providerId, ds.feedId, ds.isSynthetic, ds.quality, "LegacyMarketDataBridge:" + ds.provenance.sourceRef)
    }

    fun parityReport(fotReport: BacktestLabReport, research: ResearchExecutionResult, unsupportedFeatures: List<String> = VectorBtTranslatorUnsupported.of(research)): ParityReport =
        VectorBtParityComparator.compare(fotReport, research, unsupportedFeatures = unsupportedFeatures)

    // ------------------------------------------------------------------ run cards / memory / activity

    fun recordRunCard(card: ResearchRunCard): Boolean {
        if (!integrityGuardian.verifyRunCard(card).passed) return false
        return memoryStore.recordRunCard(card)
    }

    fun recordMemory(
        runId: String,
        category: ResearchMemoryCategory,
        statement: String,
        evidenceRefs: List<String>,
        limitations: List<String>,
        uncertaintyNote: String,
        recordedAtMs: Long = nowMs(),
        runCardReferences: List<String> = emptyList(),
        datasetFingerprint: String = "",
        strategyVersion: String = "",
        regime: String = "",
        symbol: String = "",
        timeframe: String = "",
        qualityState: String = "UNKNOWN",
        invalidationConditions: List<String> = emptyList(),
        verificationState: String = "",
    ): MemoryRecordResult = memoryStore.record(
        runId, category, statement, evidenceRefs, limitations, uncertaintyNote, recordedAtMs,
        runCardReferences = runCardReferences, datasetFingerprint = datasetFingerprint,
        strategyVersion = strategyVersion, regime = regime, symbol = symbol, timeframe = timeframe,
        qualityState = qualityState, invalidationConditions = invalidationConditions, verificationState = verificationState,
    )

    fun runCards(): List<ResearchRunCard> = memoryStore.cards()
    fun researchMemory(): List<ResearchMemoryEntry> = memoryStore.all()
    fun queryMemory(query: MemoryQuery): List<ResearchMemoryEntry> = memoryStore.query(query)
    fun verifyMemoryIntegrity(): List<String> = memoryStore.verifyIntegrity()
    fun memoryCounts(): Map<ResearchMemoryCategory, Int> = memoryStore.counts()

    @Synchronized
    fun recordAgentActivity(line: String) {
        agentActivityLog.add(line)
        while (agentActivityLog.size > 200) agentActivityLog.removeAt(0)
    }

    @Synchronized
    fun agentActivity(): List<String> = agentActivityLog.toList()

    fun warnings(): List<String> = buildList {
        addAll(loadWarnings)
        memoryStore.lastLoadWarning?.let { add(it) }
        memoryStore.persistWarning?.let { add(it) }
        gatewayLastError?.let { add("Gateway: $it") }
    }.distinct()
}

/** Small helper to extract unsupported features carried in a research result warning text. */
object VectorBtTranslatorUnsupported {
    private val known = listOf(
        "LATENCY_BARS_NOT_REPRESENTED", "SWAP_FINANCING_NOT_REPRESENTED", "PARTIAL_FILLS_NOT_REPRESENTED",
        "PARTIAL_EXITS_NOT_REPRESENTED", "BREAKEVEN_STOP_MOVE_NOT_REPRESENTED", "TRAILING_STOP_NOT_REPRESENTED",
        "TIME_EXIT_NOT_REPRESENTED", "SPREAD_AS_HALF_TICK_COST_REQUIRES_EXPLICIT_MAPPING",
    )
    fun of(result: ResearchExecutionResult): List<String> {
        val text = (result.warnings + result.errors + result.manifest.warnings + result.manifest.errors).joinToString(" ")
        return known.filter { text.contains(it) }
    }
}
