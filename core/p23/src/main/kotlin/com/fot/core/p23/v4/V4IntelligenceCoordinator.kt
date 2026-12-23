package com.fot.core.p23.v4

import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.ai.AdversarialCriticEngine
import com.fot.core.autonomous.ai.CriticProposal
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabReport
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.RegimeClassifier
import com.fot.core.autonomous.execution.SharedExecutionResult
import com.fot.core.autonomous.execution.SharedStrategyEvaluator
import com.fot.core.autonomous.orchestration.AutonomousOrchestrator
import com.fot.core.autonomous.research.Hypothesis
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.P23Facade
import com.fot.core.p23.agent.AgentSkill
import com.fot.core.p23.agent.AgentSkills
import com.fot.core.p23.agent.AgentToolCall
import com.fot.core.p23.agent.InstitutionalStrategySummary
import com.fot.core.p23.agent.MemoryRecordResult
import com.fot.core.p23.agent.MemoryQuery
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.agent.ResearchRunCard
import com.fot.core.p23.agent.RunCardBuilder
import com.fot.core.p23.agent.RunCardInput
import com.fot.core.p23.agent.ToolCapabilityReport
import com.fot.core.p23.agent.ToolExecutionContext
import com.fot.core.p23.agent.ToolResult
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.marketdata.usableForSimulation
import com.fot.core.p23.quant.AdaptiveProfileConfig
import com.fot.core.p23.quant.BacktestVariant
import com.fot.core.p23.quant.FootprintSettingsLibrary
import com.fot.core.p23.quant.InstitutionalReplayDataset
import com.fot.core.p23.quant.InstitutionalReplayEngine
import com.fot.core.p23.quant.ProfileConfig
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.QuantTimeframe
import com.fot.core.p23.quant.ReplayStepReport
import com.fot.core.p23.quant.SessionCalendar
import com.fot.core.p23.quant.StrategyAction
import com.fot.core.p23.quant.StrategyDecision
import com.fot.core.p23.quant.quantTimeframeFor
import com.fot.core.p23.research.VectorBtAdapter
import com.fot.core.p23.risk.RiskContext
import com.fot.core.p23.risk.RiskContextEvaluator
import com.fot.core.p23.risk.RiskPolicyConfig
import com.fot.core.p23.risk.RiskRequest
import com.fot.core.p23.risk.SimulationRiskContextModel
import com.fot.core.p23.v3.IntelligenceCoordinator
import com.fot.core.p23.v3.IntelligenceLayer
import com.fot.core.p23.v3.IntelligenceTrace
import com.fot.core.p23.v3.ProfileABIntelligence
import com.fot.core.p23.v3.ProfileABSnapshot
import com.fot.core.p23.v3.CrossEngineOutcome
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.abs

data class V4CycleRequest(
    val researchQuestion: String? = null,
    val observationWindowLabel: String = "Last 240 closed bars point-in-time",
    val monteCarloTrials: Int = 200,
    val sensitivityGrid: List<Double> = listOf(68.0, 70.0, 72.0),
    val nextHypothesisLimit: Int = 3,
)

data class V4ToolInvocationSummary(
    val toolName: String,
    val agentId: String,
    val auditId: String,
    val traceId: String,
    val ok: Boolean,
    val outcome: String,
    val code: String? = null,
    val atMs: Long,
    val sideEffect: String,
    val simulationOnly: Boolean = true,
    val detail: String = "",
)

data class V4CycleReport(
    val cycleId: String,
    val traceId: String,
    val startedAtMs: Long,
    val completedAtMs: Long,
    val symbol: String,
    val timeframe: String,
    val market: String,
    val marketSession: String,
    val datasetFingerprint: String,
    val dataSource: String,
    val dataQuality: DataQualityState,
    val regime: RegimeAssessmentV4?,
    val marketContext: MarketIntelligenceContextV4?,
    val profileSnapshot: ProfileABSnapshot?,
    val orderFlowSnapshot: OrderFlowSnapshotV4?,
    val observations: List<String>,
    val evidence: List<EvidenceItem>,
    val reasoning: ReasoningRecord,
    val conflictResolution: ConflictResolutionReport,
    val hypotheses: List<V4HypothesisCandidate>,
    val activeHypothesis: V4Hypothesis?,
    val legacyHypothesisId: String?,
    val specialistReports: List<SpecialistReport>,
    val toolCapabilities: List<ToolCapabilityReport>,
    val toolInvocations: List<V4ToolInvocationSummary>,
    val experimentSpec: ExperimentSpecV4?,
    val experimentSpecValidation: ExperimentSpecValidation?,
    val experimentMetrics: V4ExperimentMetrics?,
    val experimentVerdict: String?,
    val experimentSummary: String,
    val experimentErrors: List<String>,
    val backtest: BacktestLabReport?,
    val criticReport: CriticReportV4?,
    val riskEvaluation: com.fot.core.autonomous.ai.RiskEvaluation,
    val riskAudit: RiskAuditTrail,
    val confidence: ConfidenceDimensionsV4,
    val decision: CycleDecision,
    val decisionReason: String,
    val institutionalStrategy: InstitutionalStrategySummary?,
    val simulatedPaperEntryRequested: Boolean,
    val paperEntryToolOutcome: String?,
    val uncertainty: List<String>,
    val warnings: List<String>,
    val provenance: List<String>,
    val limitations: List<String>,
    val runCardReference: String,
    val runCard: ResearchRunCard,
    val runCardStored: Boolean,
    val memoryReferences: List<String>,
    val memoryOutcome: String,
    val trace: IntelligenceTrace,
    val cycleStateHistory: List<CycleTransitionRecord>,
    val timeline: List<TimelineEventV4>,
    val hypothesesForNextCycle: List<String>,
    val autoPromotionApplied: Boolean = false,
    val realMoneyExecution: Boolean = false,
    val isSynthetic: Boolean,
    val status: String,
    val finalCycleState: CycleState,
    /** Truthful 12-gate readiness evaluation from this cycle's actual evidence; never promotes. */
    val promotionGateReport: PromotionGateReport? = null,
)

/**
 * V4 institutional cycle coordinator layered over the existing MasterTrader engines, stores,
 * tools and V3 trace. It never creates a second Master Trader, backtest kernel or risk engine.
 * Only research, replay, paper simulation and bounded research are supported; real orders do
 * not exist in FOT.
 */
class V4IntelligenceCoordinator(
    private val facade: P23Facade,
    private val orchestrator: AutonomousOrchestrator,
    private val nowMs: () -> Long,
    private val paperTradingEnabled: () -> Boolean,
    private val templateId: String,
    private val templateVersion: String,
    private val criticGateEnabled: Boolean = true,
) {
    private val knownHypotheses = ArrayList<V4Hypothesis>()
    private var cycleSequence = 0L

    fun knownHypotheses(): List<V4Hypothesis> = knownHypotheses.toList()

    fun run(series: MarketSeries, request: V4CycleRequest = V4CycleRequest()): V4CycleReport {
        val started = nowMs()
        val seq = ++cycleSequence
        val dataset = facade.validateSeries(series, started)
        val quality = dataset.quality
        val qualityReport = dataset.qualityReport
        val baseStrategy = ResearchStrategyFactory.baseTrend()
        val datasetFingerprint = VectorBtAdapter.datasetFingerprint(series.candles, series.timeframe.minutes)
        val config = VectorBtAdapter.toConfiguration(baseStrategy)
        val configHash = VectorBtAdapter.configurationHash(config, datasetFingerprint)
        val hypothesesBefore = orchestrator.hypothesisQueue()
        val legacyHypothesis: Hypothesis? = hypothesesBefore.firstOrNull() ?: runCatching {
            orchestrator.seedHypothesisQueue(started).firstOrNull()
        }.getOrNull()
        val question = request.researchQuestion?.takeIf { it.isNotBlank() }
            ?: legacyHypothesis?.researchQuestion
            ?: "V4 autonomous assessment of ${series.symbol} ${series.timeframe.label}"
        val cycleId = "v4-cycle-${Hashing.sha256("${series.symbol}|${series.timeframe.label}|$datasetFingerprint|$started|$seq").take(12)}"
        val traceId = "v4-trace-${Hashing.sha256("$cycleId|$datasetFingerprint|$configHash").take(12)}"
        val stateMachine = CycleStateMachine(cycleId, nowMs, started)
        val warnings = ArrayList<String>()
        val limitations = ArrayList<String>()
        val toolInvocations = ArrayList<V4ToolInvocationSummary>()
        val toolAuditIdsByAgent = LinkedHashMap<String, MutableList<String>>()
        val upperSymbol = series.symbol.uppercase()
        val marketType = if (upperSymbol.startsWith("BTC") || upperSymbol.startsWith("ETH")) QuantMarketType.CRYPTO else QuantMarketType.FOREX
        val marketSession = if (marketType == QuantMarketType.CRYPTO) "24h UTC (crypto)" else "London (Europe/London) session reference"
        val feedSource = if (series.isSynthetic) "synthetic-demo" else "historical"
        val dataQualityScore = when (quality) {
            DataQualityState.VALID -> 1.0
            DataQualityState.SYNTHETIC -> 0.7
            DataQualityState.DELAYED -> 0.5
            DataQualityState.STALE -> 0.25
            else -> 0.0
        }

        fun skillFor(agentId: String): AgentSkill = AgentSkills.byId(agentId)
            ?: error("Unknown V4 specialist $agentId")

        fun knowledgeLine(result: ToolResult): String = (result as? ToolResult.Success)?.output
            ?.let { "${it["matches"]} match(es), read ${it["refs"].orEmpty().ifBlank { "none" }}" } ?: "not available"

        fun callTool(agentId: String, toolName: String, input: Map<String, String> = emptyMap(), dataSources: Set<String> = emptySet()): ToolResult {
            val skill = skillFor(agentId)
            val at = nowMs()
            val result = facade.invokeTool(
                AgentToolCall(toolName = toolName, agentId = agentId, input = input, requestedAtMs = at),
                ToolExecutionContext(
                    permissions = skill.permissions,
                    nowMs = at,
                    dataSources = dataSources,
                    enforceAgentAllowlist = true,
                ),
            )
            val audit = facade.toolRegistry.auditLog().lastOrNull { it.auditId == result.auditId }
            val ok = result is ToolResult.Success
            val code = (result as? ToolResult.Failure)?.code
            val output = (result as? ToolResult.Success)?.output.orEmpty()
            val outcome = if (ok) {
                output["decision"] ?: output["status"] ?: "OK"
            } else code ?: "FAILED"
            toolInvocations.add(
                V4ToolInvocationSummary(
                    toolName = toolName, agentId = agentId, auditId = result.auditId, traceId = result.traceId,
                    ok = ok, outcome = outcome, code = code, atMs = at,
                    sideEffect = audit?.let { if (toolName == "RequestPaperEntry") "SIMULATED_PAPER_REQUEST" else "NONE" } ?: "NONE",
                    detail = ((result as? ToolResult.Failure)?.message ?: output.entries.joinToString(", ") { "${it.key}=${it.value}" }).take(240),
                ),
            )
            toolAuditIdsByAgent.getOrPut(agentId) { ArrayList() }.add(result.auditId)
            return result
        }

        fun makeSpecialist(
            id: String, status: SpecialistStatus, summary: String, verdict: String? = null,
            metrics: Map<String, String> = emptyMap(), specialistWarnings: List<String> = emptyList(),
            evidenceRefs: List<String> = emptyList(), errorState: String? = null,
            notes: List<String> = emptyList(), currentTask: String? = null,
        ): SpecialistReport {
            val skill = skillFor(id)
            val end = nowMs()
            val hasOutput = status == SpecialistStatus.COMPLETED || status == SpecialistStatus.FAILED || status == SpecialistStatus.TIMEOUT
            return SpecialistReport(
                specialistId = id, title = skill.title, mission = skill.responsibility, status = status,
                currentTask = currentTask,
                output = if (hasOutput) SpecialistOutput(summary, verdict, metrics, specialistWarnings) else null,
                toolPermissions = skill.permissions.map { it.name }.toSet(),
                toolNames = skill.toolNames, evidenceRefs = evidenceRefs.distinct(),
                inputReferences = listOf("cycle:$cycleId", "symbol:${series.symbol}", "timeframe:${series.timeframe.label}", "dataset:${datasetFingerprint.take(16)}"),
                outputReferences = if (hasOutput) listOf("report:$id:$cycleId") else emptyList(),
                errorState = errorState, startedAtMs = started, completedAtMs = if (hasOutput) end else null,
                durationMs = if (hasOutput) (end - started).coerceAtLeast(0L) else null,
                timeoutMs = skill.timeoutMs, resourceLimits = skill.resourceLimits,
                toolAuditIds = toolAuditIdsByAgent[id].orEmpty().distinct(),
                notes = (notes + listOf(skill.notes, "timeoutMs=${skill.timeoutMs}", "audit: ${skill.auditRequirements}", "failure: ${skill.failureBehavior}")).distinct(),
            )
        }

        fun evidence(
            id: String, engine: String, version: String, eventMs: Long, confirmMs: Long, window: String,
            srcQuality: DataQualityState, provenance: String, value: String, invalidation: String,
            type: EvidenceType, evidenceLimitations: List<String> = emptyList(),
        ) = EvidenceItem(
            evidenceId = id, sourceEngine = engine, sourceVersion = version,
            eventTimestampMs = eventMs, confirmationTimestampMs = confirmMs,
            dataWindow = window, timeframe = series.timeframe.label, symbol = series.symbol,
            qualityState = srcQuality, provenance = provenance,
            supportingValue = value, invalidationCondition = invalidation,
            evidenceType = type, limitations = evidenceLimitations,
        )

        // ---------------------------------------------------------------- OBSERVING
        check(stateMachine.transition(CycleState.OBSERVING, "Observe market and exercise bounded tools"))
        val observation = runCatching { orchestrator.observeSeries(series, nowMs = started) }.getOrNull()
        if (observation == null) warnings.add("Market observation failed or unavailable; regime may be unknown.")
        val snapshotTool = callTool("data_quality_analyst", "GetMarketSnapshot", mapOf("symbol" to series.symbol, "timeframe" to series.timeframe.label), setOf(feedSource))
        val historyTool = callTool("quant_researcher", "GetHistoricalCandles", mapOf("symbol" to series.symbol, "timeframe" to series.timeframe.label, "limit" to minOf(maxOf(series.candles.size, 1), 240).toString()), setOf(feedSource))
        val market = mapOf("symbol" to series.symbol, "timeframe" to series.timeframe.label)
        fun observe(tool: String, input: Map<String, String> = market) = callTool("market_structure_researcher", tool, input, setOf(feedSource))
        val structureTool = observe("GetMarketStructure")
        val liquidityTool = observe("InspectLiquidity")
        val volatilityTool = observe("InspectVolatility")
        val levelTool = callTool("quant_researcher", "StudyPriceLevels", market + ("slippagePct" to "0.02"), setOf(feedSource))
        val higherFrames = Timeframe.entries.filter { it.minutes > series.timeframe.minutes && it.minutes % series.timeframe.minutes == 0 }.take(2)
        val higherTool = if (higherFrames.isEmpty()) null
            else observe("CompareTimeframes", mapOf("symbol" to series.symbol, "timeframes" to higherFrames.joinToString(",") { it.label }))
        val higherContext = (higherTool as? ToolResult.Success)?.output?.let { out -> higherFrames.joinToString(" | ") { "${it.label}: ${out[it.label]}" } }
            ?: "No higher-timeframe context; MTF alignment not claimed."
        val regime = RegimeIntelligenceV4.assess(
            series = series,
            dataQuality = quality,
            secondaryTimeframeContext = higherContext,
        )
        val observationsList = buildList {
            add("Regime: primary=${regime.primary.name}; secondary=${regime.secondary.joinToString { it.name }.ifBlank { "none" }}; trend=${regime.trend}; volatility=${regime.volatility}; transitions=${regime.transitionFlags.joinToString().ifBlank { "none" }}.")
            if (observation != null) {
                add("MarketObserver: ${observation.observations.size} observation(s), objective=${observation.objectiveCount}, subjective=${observation.subjectiveCount}, feed=${observation.feedStatus.name}, dataQuality=${observation.dataQuality.status}.")
                add("Observation missing data: ${observation.missingDataWarnings.distinct().joinToString("; ").ifBlank { "none stated" }}.")
            } else add("MarketObserver unavailable.")
            for (tool in listOf(structureTool, liquidityTool, volatilityTool)) add("Tool ${tool.toolName}: " + when (tool) {
                is ToolResult.Success -> tool.output.filterKeys { it !in market && it != "note" }.entries.joinToString("; ") { "${it.key}=${it.value}" }.take(400)
                is ToolResult.Failure -> tool.code + " " + tool.message.take(160)
            })
            add("Higher timeframes: $higherContext")
            add("Tool GetMarketSnapshot: ${(snapshotTool as? ToolResult.Success)?.output?.get("quality") ?: "FAILED"}; GetHistoricalCandles: ${if (historyTool is ToolResult.Success) "OK" else (historyTool as? ToolResult.Failure)?.code}.")
        }

        // ---------------------------------------------------------------- VALIDATING
        check(stateMachine.transition(CycleState.VALIDATING, "Validate canonical data quality and provenance"))
        val usable = quality.usableForSimulation() && !qualityReport.stale && qualityReport.invalidValueCount == 0 && series.candles.isNotEmpty()
        val lastClosedMs = series.candles.lastOrNull()?.let { it.openTimeEpochMs + series.timeframe.minutes * 60_000L } ?: started
        val qualityEvidence = evidence(
            id = "dq-1", engine = "CanonicalDataQuality", version = "FOT-P2.3-data-quality/1",
            eventMs = lastClosedMs, confirmMs = started, window = "candles=${series.candles.size}; flags=${qualityReport.flags.joinToString { it.name }.ifBlank { "none" }}",
            srcQuality = quality, provenance = "${dataset.providerId}/${dataset.feedId}/${dataset.provenance.sourceRef}",
            value = "quality=${quality.name}; stale=${qualityReport.stale}; invalidValues=${qualityReport.invalidValueCount}; synthetic=${dataset.isSynthetic}; issues=${qualityReport.issues.joinToString("; ").ifBlank { "none" }}",
            invalidation = "Re-evaluated every cycle; stale/invalid/unknown data never treated as valid and blocks decisions.",
            type = if (usable) (if (quality == DataQualityState.SYNTHETIC) EvidenceType.CONTEXTUAL else EvidenceType.SUPPORTING) else if (qualityReport.stale) EvidenceType.STALE else EvidenceType.MISSING,
            evidenceLimitations = qualityReport.issues + if (dataset.isSynthetic) listOf("Synthetic fixture data: research/replay mechanics only, not live market data.") else emptyList(),
        )

        if (!usable) {
            val specialistFactory: (String, SpecialistStatus, String, String?, Map<String, String>, List<String>, List<String>, String?, List<String>, String?) -> SpecialistReport =
                { id, status, summary, verdict, metrics, specialistWarnings, evidenceRefs, errorState, notes, currentTask ->
                    makeSpecialist(id, status, summary, verdict, metrics, specialistWarnings, evidenceRefs, errorState, notes, currentTask)
                }
            return finishDataQualityAbstain(
                series, request, started, seq, cycleId, traceId, stateMachine, dataset, quality, datasetFingerprint, configHash,
                question, legacyHypothesis, baseStrategy, regime, observationsList, qualityEvidence, warnings, limitations,
                toolInvocations, toolAuditIdsByAgent, specialistFactory, ::callTool, ::skillFor,
            )
        }

        // ---------------------------------------------------------------- ANALYZING
        check(stateMachine.transition(CycleState.ANALYZING, "Run point-in-time institutional analysis"))
        val analysisStarted = nowMs()
        val tickBd = (SimulationRiskContextModel.specFor(upperSymbol)?.tickSize ?: 0.00001).let {
            BigDecimal.valueOf(it).stripTrailingZeros().let { b -> if (b.scale() < 0) b.setScale(0) else b }
        }
        val sessionDefinition = if (marketType == QuantMarketType.CRYPTO) SessionCalendar.CRYPTO_UTC_24H else SessionCalendar.FOREX_LONDON
        val profileConfig = ProfileConfig()
        val replayDataset = InstitutionalReplayDataset(
            series = series, symbol = series.symbol, marketType = marketType,
            quantTimeframe = quantTimeframeFor(series.timeframe, QuantTimeframe.H1), tickSize = tickBd,
            sessionDefinition = sessionDefinition, profileConfig = profileConfig,
            adaptiveConfig = AdaptiveProfileConfig(profile = profileConfig),
            footprintSettings = FootprintSettingsLibrary.forMarket(marketType, tickBd),
            trades = emptyList(), bookSnapshots = emptyList(),
            dataNotes = listOf("V4 replay inputs are OHLCV bars only; no trade events or order-book snapshots supplied."),
        )
        val replayStep: ReplayStepReport? = runCatching {
            InstitutionalReplayEngine.replayStep(replayDataset, series.candles.lastIndex.coerceAtLeast(0))
        }.getOrNull()
        if (replayStep == null) {
            warnings.add("Institutional replay step failed; analysis withheld (fail-closed).")
        }
        val profileSnapshot: ProfileABSnapshot? = if (replayStep != null) runCatching {
            ProfileABIntelligence.evaluate(replayDataset, replayStep)
        }.getOrNull() else null
        val marketContext: MarketIntelligenceContextV4? = if (replayStep != null && profileSnapshot != null) runCatching {
            V4MarketIntelligence.evaluate(replayDataset, replayStep, profileSnapshot, regime, quality)
        }.getOrNull() else null
        if (marketContext == null) warnings.add("Market intelligence context unavailable; profile/order-flow provenance cannot be established.")
        val orderFlow = marketContext?.orderFlow
        val institutionalDecision: StrategyDecision? = replayStep?.decision
        val institutionalSummary: InstitutionalStrategySummary? = institutionalDecision?.let { d ->
            InstitutionalStrategySummary(
                decisionId = d.decisionId, strategyId = d.strategyId, strategyVersion = d.strategyVersion,
                action = d.action.name, dominantScenario = d.dominantScenario.name, riskStatus = d.riskStatus.name,
                riskReasons = d.riskReasons, evidence = d.evidence, counterEvidence = d.counterEvidence,
                scenarioTitles = d.scenarios.map { "${it.outlook.name}: ${it.title}" }, invalidation = d.invalidation,
                bigTradeMode = d.bigTradeMode.name, profileConfiguration = d.profileConfiguration,
                dataQuality = d.dataQuality.name, confidence = d.confidence, dataQualityNotes = d.dataQualityNotes,
            )
        }

        // Reports used by chart/data specialists: bounded tools only.
        val spreadTool = callTool("data_quality_analyst", "InspectSpread", mapOf("symbol" to series.symbol), setOf(feedSource))
        val orderBookTool: ToolResult? = if (series.isSynthetic) {
            callTool("data_quality_analyst", "GetOrderBook", mapOf("symbol" to series.symbol, "depth" to "10"), setOf("synthetic-demo"))
        } else null
        if (orderBookTool == null) warnings.add("GetOrderBook not invoked for non-synthetic source: no configured complete order-book provider for this feed.")
        val indicatorsTool = callTool("chart_intelligence_analyst", "GetAvailableIndicators", emptyMap(), setOf(feedSource))

        // Early analysis context used only for tick alignment / cost assumptions. The final risk
        // boundary below resolves its own fresh immutable snapshot.
        val analysisRiskContext: RiskContext? = facade.v4RiskContextFor(series.symbol, series, started)
        val baseSignals = runCatching { SharedStrategyEvaluator.evaluateSeries(baseStrategy, series.candles) }.getOrNull().orEmpty()
        val lastSignal = baseSignals.lastOrNull()
        val atr = runCatching {
            IndicatorRegistry.compute("atr", IndicatorInput(series.candles, mapOf("period" to 14.0)))?.output("atr")?.lastOrNull()
        }.getOrNull()
        val tickStep = analysisRiskContext?.instrument?.tickSize?.takeIf { it.isFinite() && it > 0.0 }
        fun align(price: Double): Double = if (tickStep != null) RiskContextEvaluator.alignToStep(price, tickStep) else price
        val entryPrice = series.candles.lastOrNull()?.close?.let(::align)
        val direction = when {
            lastSignal?.longEntry == true -> Direction.LONG
            lastSignal?.shortEntry == true -> Direction.SHORT
            else -> null
        }
        val riskMultiplier = when (val sr = baseStrategy.stopRule) {
            is com.fot.core.strategy.model.StopRule.AtrMultiple -> sr.multiplier
            else -> 1.8
        }
        val targetMultiple = when (val tr = baseStrategy.targetRule) {
            is com.fot.core.strategy.model.TargetRule.RiskReward -> tr.multiple
            else -> 2.0
        }
        val stop = if (direction != null && entryPrice != null && atr != null && atr.isFinite() && atr > 0.0) {
            align(if (direction == Direction.LONG) entryPrice - riskMultiplier * atr else entryPrice + riskMultiplier * atr)
        } else null
        val riskPerUnit = if (entryPrice != null && stop != null) abs(entryPrice - stop) else null
        val target = if (direction != null && entryPrice != null && riskPerUnit != null) {
            align(if (direction == Direction.LONG) entryPrice + targetMultiple * riskPerUnit else entryPrice - targetMultiple * riskPerUnit)
        } else null
        val policy = RiskPolicyConfig().let { base ->
            base.copy(maxRiskPerTradePct = minOf(baseStrategy.riskRequirements.maxRiskPerTradePercent, base.maxRiskPerTradePct))
        }
        val requestForRisk = RiskRequest(series.symbol, direction ?: Direction.NEUTRAL, entryPrice, stop, target)
        val preliminaryRiskEval = facade.evaluateV4PaperRisk(
            symbol = series.symbol, direction = direction ?: Direction.NEUTRAL,
            entry = entryPrice, stopLoss = stop, takeProfit = target,
            series = series, atMs = started, policy = policy,
        )

        val evidenceList = ArrayList<EvidenceItem>()
        evidenceList.add(qualityEvidence)
        val provenanceRef = "${dataset.providerId}/${dataset.feedId}/${dataset.provenance.sourceRef}"
        evidenceList.add(
            evidence(
                "regime-1", "RegimeIntelligenceV4 + RegimeClassifier", RegimeIntelligenceV4.ENGINE_VERSION,
                lastClosedMs, started, "closed bars up to index ${series.candles.lastIndex} (${series.candles.size} bars)",
                quality, provenanceRef,
                "primary=${regime.primary.name}; secondary=${regime.secondary.joinToString { it.name }.ifBlank { "none" }}; trend=${regime.trend}; volatility=${regime.volatility}; transitions=${regime.transitionFlags.joinToString().ifBlank { "none" }}",
                "Regime is re-assessed on each closed bar; invalidation when trend/volatility/structure state changes or data becomes stale.",
                EvidenceType.CONTEXTUAL, listOf("Regime labels are deterministic heuristics, not forecasts; confidence is uncalibrated."),
            ),
        )
        evidenceList.add(
            evidence(
                "structure-1", "SmcDetector via MarketStructureAdapter", "FOT-P2.3-market-structure/1",
                lastClosedMs, started, "closed bars up to index ${series.candles.lastIndex}",
                quality, provenanceRef,
                marketContext?.structureSummary ?: "Structure unavailable because replay step failed.",
                "Invalidated when new closed-bar BOS/CHoCH or swing confirms a different bias; no intrabar repainting.",
                if (marketContext == null) EvidenceType.UNAVAILABLE else EvidenceType.CONTEXTUAL,
                (replayStep?.structure?.note?.let { listOf(it) } ?: emptyList()) + if (dataset.isSynthetic) listOf("Synthetic fixture series: structure mechanics only; not evidence of market edge.") else emptyList(),
            ),
        )
        evidenceList.add(
            evidence(
                "profile-ab-1", "ProfileABIntelligence + DualHvnEngine", "FOT-V3-profile/1",
                lastClosedMs, started, "candles=${series.candles.size}; developing A + adaptive B point-in-time",
                quality, provenanceRef,
                buildString {
                    append(marketContext?.profileASummary ?: "Profile A unavailable.")
                    append(" | "); append(marketContext?.profileBSummary ?: "Profile B unavailable.")
                    append(" | comparison=${marketContext?.profileComparisonStatus ?: ProfileComparisonStatusV4.INSUFFICIENT_DATA}; confluenceStatus=${profileSnapshot?.comparison?.status ?: "UNKNOWN"}; score=${profileSnapshot?.comparison?.confluenceScore?.let { "%.3f".format(Locale.ROOT, it) } ?: "n/a"}.")
                },
                "Profiles recalculated point-in-time on each closed bar; superseded when profile window rolls or data changes.",
                if (marketContext == null) EvidenceType.UNAVAILABLE else if (marketContext.profileComparisonStatus == ProfileComparisonStatusV4.INSUFFICIENT_DATA) EvidenceType.INCONCLUSIVE else EvidenceType.CONTEXTUAL,
                (profileSnapshot?.warnings.orEmpty()) + listOf("Volume profiles use OHLCV approximation when no trade events exist; not trade-by-trade volume."),
            ),
        )
        if (orderFlow != null) {
            evidenceList.add(
                evidence(
                    "footprint-1", "FootprintEngine / OrderFlowAnalytics", "FOT-P2.3-footprint/1",
                    lastClosedMs, started, "closed bars up to index ${replayStep?.index ?: -1}",
                    quality, provenanceRef, orderFlow.footprintSummary,
                    "Footprint evidence is bar-local; invalidated when provenance/proxy status or accepted events change.",
                    if (orderFlow.footprintProvenance == OrderFlowProvenance.UNAVAILABLE) EvidenceType.UNAVAILABLE else EvidenceType.CONTEXTUAL,
                    listOf("Footprint provenance=${orderFlow.footprintProvenance.name}; delta/CVD/aggressor only genuine with provider trade data."),
                ),
            )
            evidenceList.add(
                evidence(
                    "bigtrade-1", "BigTradeEngine", "FOT-P2.3-big-trade/1",
                    lastClosedMs, started, "closed bars up to index ${replayStep?.index ?: -1}",
                    quality, provenanceRef, orderFlow.bigTradeSummary,
                    "Big Trade evidence invalidated when provider trade data/provenance or session definition changes.",
                    if (orderFlow.bigTradeProvenance == OrderFlowProvenance.UNAVAILABLE) EvidenceType.UNAVAILABLE else EvidenceType.CONTEXTUAL,
                    listOf("Big Trade provenance=${orderFlow.bigTradeProvenance.name}; proxy is never labelled genuine order flow."),
                ),
            )
            evidenceList.add(
                evidence(
                    "orderbook-1", "DomAnalyticsEngine / LiquidityHeatmapEngine", "FOT-P2.3-liquidity/1",
                    lastClosedMs, started, "captured snapshots <= ${replayStep?.asOfMs ?: lastClosedMs}",
                    if (orderFlow.orderBookProvenance == OrderFlowProvenance.UNAVAILABLE) DataQualityState.NOT_CONFIGURED else quality,
                    provenanceRef,
                    "Order-book/DOM provenance=${orderFlow.orderBookProvenance.name}; available=${orderFlow.orderBookProvenance != OrderFlowProvenance.UNAVAILABLE}; heatmapHistory=${replayStep?.heatmap?.historyAvailable == true}.",
                    "Invalidated on stale/out-of-sequence book snapshots; never reconstructed from OHLCV bars.",
                    if (orderFlow.orderBookProvenance == OrderFlowProvenance.UNAVAILABLE) EvidenceType.UNAVAILABLE else EvidenceType.CONTEXTUAL,
                    listOf("No captured synchronized order-book snapshots means DOM/heatmap are UNAVAILABLE."),
                ),
            )
            evidenceList.add(
                evidence(
                    "orderflow-1", "OrderFlowAnalytics", "FOT-P2.3-order-flow/1",
                    lastClosedMs, started, "closed bars up to index ${replayStep?.index ?: -1}",
                    quality, provenanceRef, orderFlow.orderFlowSummary,
                    "Order-flow hypotheses require independent confirmation; invalidated when provenance changes or absorption is disproved.",
                    if (orderFlow.orderFlowProvenance == OrderFlowProvenance.UNAVAILABLE) EvidenceType.UNAVAILABLE else EvidenceType.CONTEXTUAL,
                    orderFlow.warnings + listOf("Order-flow interpretation provenance=${orderFlow.orderFlowProvenance.name}; absorption hypotheses are unconfirmed unless independent evidence exists."),
                ),
            )
        }

        // ---------------------------------------------------------------- RESEARCHING
        check(stateMachine.transition(CycleState.RESEARCHING, "Generate validated hypotheses and run one bounded experiment"))
        val generationContext = "$datasetFingerprint"
        val generatedCandidates = if (marketContext != null) {
            V4HypothesisEngine.generateCandidates(
                symbol = series.symbol, timeframe = series.timeframe.label, regime = regime.primary.name,
                profileAName = profileSnapshot?.profileA?.windowLabel ?: "unavailable",
                profileBName = profileSnapshot?.profileB?.windowLabel ?: "unavailable",
                profileAPoc = profileSnapshot?.profileA?.poc?.toPlainString() ?: "UNAVAILABLE",
                profileBPoc = profileSnapshot?.profileB?.poc?.toPlainString() ?: "UNAVAILABLE",
                confluenceStatus = marketContext.profileComparisonStatus.name,
                structureBias = marketContext.structureBias, volatility = regime.volatility,
                session = marketSession, qualityLabel = quality.name, datasetFingerprint = generationContext,
                createdAtMs = started, baselineStrategyId = baseStrategy.id, baselineStrategyVersion = baseStrategy.version,
                existing = knownHypotheses, observationWindow = request.observationWindowLabel,
            )
        } else emptyList()
        val freshValid = generatedCandidates.filter { !it.hypothesis.isDuplicate && V4HypothesisEngine.validate(it.hypothesis).valid }
        freshValid.take(request.nextHypothesisLimit.coerceIn(0, 3)).forEach { knownHypotheses.add(it.hypothesis) }
        val activeHypothesis = freshValid.firstOrNull()?.hypothesis
        if (activeHypothesis == null) warnings.add("No new valid V4 hypothesis candidate; research question remains open.")
        if (generatedCandidates.any { it.hypothesis.isDuplicate }) {
            warnings.add("Near-duplicate hypothesis candidate(s) linked and not re-queued: ${generatedCandidates.filter { it.hypothesis.isDuplicate }.joinToString { "${it.hypothesis.hypothesisId}->${it.hypothesis.duplicateOf}" }}.")
        }

        var experimentVerdict: String? = null
        var experimentSummary = "No existing hypothesis experiment executed."
        var recordMetrics: Map<String, Double> = emptyMap()
        var reproducibleRef: String = "none"
        val experimentErrors = ArrayList<String>()
        var experimentRecordId: String? = null
        if (legacyHypothesis != null) {
            val outcome = runCatching { orchestrator.runHypothesis(legacyHypothesis, series, nowMs = started) }.getOrNull()
            if (outcome != null) {
                experimentVerdict = outcome.record.verdict
                experimentSummary = outcome.record.summary
                recordMetrics = outcome.record.metrics
                reproducibleRef = outcome.record.reproducibleRef
                experimentRecordId = outcome.record.experimentId
                if (outcome.record.verdict == "INCONCLUSIVE") warnings.add("Hypothesis ${legacyHypothesis.id} experiment was INCONCLUSIVE.")
                limitations.addAll(outcome.record.limitations.take(4))
            } else {
                experimentErrors.add("Existing Hypothesis Engine failed to execute ${legacyHypothesis.id}.")
                warnings.add(experimentErrors.first())
            }
        } else {
            experimentErrors.add("No frozen existing hypothesis available for experiment execution.")
        }

        val learningTool = callTool("learning_researcher", "InspectLearningHistory", mapOf("limit" to "20"), setOf(feedSource))
        val criticLearningTool = callTool("independent_critic", "InspectLearningHistory", mapOf("limit" to "20"), setOf(feedSource))
        // What is known about the strategy and the state of the market, and what failed before.
        val topic = "${baseStrategy.name} ${regime.primary.name.replace('_', ' ')} ${regime.volatility} volatility".take(200)
        val knowledgeTool = callTool("learning_researcher", "SearchKnowledge", mapOf("query" to topic, "limit" to "5"), setOf(feedSource))
        val failedBeforeTool = callTool("independent_critic", "SearchKnowledge", mapOf("query" to topic, "subject" to "NEGATIVE", "limit" to "3"), setOf(feedSource))
        for (result in listOf(knowledgeTool, failedBeforeTool)) if (result is ToolResult.Failure) warnings.add("Knowledge search failed: ${result.code}.")
        if (learningTool is ToolResult.Failure) warnings.add("Learning history tool failed: ${learningTool.code}.")
        if (criticLearningTool is ToolResult.Failure) warnings.add("Critic learning-history tool failed: ${criticLearningTool.code}.")

        val backtest: BacktestLabReport? = runCatching {
            BacktestLabEngine.run(BacktestLabRequest(strategy = baseStrategy, series = series, generatedAtEpochMs = started))
        }.getOrNull()
        if (backtest == null || backtest.status != "OK") warnings.add("Backtest Lab audit run did not complete; run card metrics rely on hypothesis experiment only.")

        val firstMs = series.candles.firstOrNull()?.openTimeEpochMs ?: started
        val lastMs = series.candles.lastOrNull()?.openTimeEpochMs ?: started
        val riskCosts = analysisRiskContext?.costModel?.costs
        val baseParams = mapOf(
            "strategy" to baseStrategy.id, "version" to baseStrategy.version,
            "stopRule" to baseStrategy.stopRule.toString(), "targetRule" to baseStrategy.targetRule.toString(),
            "riskRequirements" to baseStrategy.riskRequirements.toString(),
        )
        val specId = "v4-exp-${Hashing.sha256("$datasetFingerprint|${baseStrategy.id}@${baseStrategy.version}|$configHash|$started").take(10)}"
        val experimentSpec = ExperimentSpecV4(
            experimentId = specId,
            datasetFingerprint = datasetFingerprint,
            dateRange = "${firstMs}..${lastMs} (${series.candles.size} closed bars)",
            symbols = listOf(series.symbol),
            timeframe = series.timeframe.label,
            strategyVersion = "${baseStrategy.id}@${baseStrategy.version}",
            parameterSet = baseParams,
            validationWindow = "Point-in-time prefixes; existing orchestrator WFO/frozen hypothesis criteria applied; observationWindow=${request.observationWindowLabel}",
            executionModel = "SharedExecutionEngine: next-bar open fill, explicit costs, stop-first intrabar ambiguity policy",
            costModel = CostModelV4(
                spreadTicks = riskCosts?.spreadTicks, tickSize = riskCosts?.tickSize,
                commissionPerUnit = riskCosts?.commissionPerUnit, commissionPerTrade = riskCosts?.commissionPerTrade,
                slippagePct = riskCosts?.slippagePct, swapPerBar = riskCosts?.swapPerBar,
                latencyBars = riskCosts?.latencyBars, source = analysisRiskContext?.costModel?.source.orEmpty(),
                commissionPct = riskCosts?.commissionPct ?: 0.0,
            ),
            riskLimits = mapOf(
                "maxRiskPerTradePct" to policy.maxRiskPerTradePct, "maxDailyLossPct" to policy.maxDailyLossPct,
                "maxDrawdownPct" to policy.maxDrawdownPct, "maxExposurePct" to policy.maxExposurePct,
            ),
            benchmark = "Base trend ${baseStrategy.id}@${baseStrategy.version} (same series/costs/seed)",
            warmUpBars = 0, trainBars = 60, validationBars = 20, testBars = 20,
            randomSeed = 42L, monteCarloTrials = request.monteCarloTrials.coerceIn(10, 20_000),
            sensitivityGrid = request.sensitivityGrid.filter { it > 0.0 && it < 100.0 }.ifEmpty { listOf(70.0) },
            objectiveMetric = "expectancyR with maxDrawdownPct constraint; missing metrics are null, never fabricated",
            acceptanceCriteria = listOf(
                "Experiment verdict ACCEPTED requires >=10 trades and preserved pre-registered hypothesis criteria.",
                "Risk Engine exact PASS required before any simulated paper entry.",
                "Independent critic must not have blocking failures for simulated entry; acceptance is never production approval.",
            ),
            rejectionCriteria = listOf(
                "REJECTED/INCONCLUSIVE verdict, synthetic-data-only result, stale/invalid data, risk state != PASS, or critic blocking failure.",
                "Any promotion requires 12 separate V4 gates and explicit human approval; cycles never promote.",
            ),
            reproducibilityHash = configHash,
        )
        val experimentSpecValidation = V4ExperimentIntelligence.validate(replayDataset, experimentSpec)
        if (!experimentSpecValidation.valid) {
            warnings.add("V4 experiment spec validation failed: missing=${experimentSpecValidation.missing.joinToString(",")}; errors=${experimentSpecValidation.errors.joinToString("; ")}")
        }
        val experimentMetrics = V4ExperimentMetrics.fromSnapshot(backtest?.metrics, backtest?.trades.orEmpty(), 100_000.0)
        evidenceList.add(
            evidence(
                "experiment-1", "HypothesisEngine + SharedExecutionEngine", "${SharedExecutionResult.ENGINE_VERSION} / FOT-V4-experiment-intelligence/1",
                lastClosedMs, nowMs(), "series window ${series.candles.size} bars; replay point index ${replayStep?.index ?: -1}",
                quality, "experiment:${experimentRecordId ?: "none"}; config:$configHash",
                "legacyHypothesis=${legacyHypothesis?.id ?: "none"}; verdict=${experimentVerdict ?: "NOT_RUN"}; specValid=${experimentSpecValidation.valid}; summary=${experimentSummary.take(240)}",
                "Invalidated when dataset fingerprint, strategy version, config hash or cost model changes; absence of experiment is not support.",
                when (experimentVerdict) {
                    "ACCEPTED" -> if (series.isSynthetic) EvidenceType.INCONCLUSIVE else EvidenceType.SUPPORTING
                    "REJECTED" -> EvidenceType.CONTRADICTING
                    null -> EvidenceType.MISSING
                    else -> EvidenceType.INCONCLUSIVE
                },
                experimentErrors + if (dataset.isSynthetic) listOf("Synthetic fixture data: any profitable mechanics result is INCONCLUSIVE for market edge.") else emptyList(),
            ),
        )
        val backtestEvidenceValue = backtest?.let { b ->
            "status=${b.status}; trades=${b.metrics?.tradeCount}; netReturnPct=${b.metrics?.netReturnPct}; maxDrawdownPct=${b.metrics?.maxDrawdownPct}; expectancyR=${b.metrics?.expectancyR}; profitFactor=${b.metrics?.profitFactor}; costs=${b.metrics?.costAttribution?.total}; lookAheadGuard=${b.lookAheadGuard}; dataSynthetic=${b.dataIsSynthetic}"
        } ?: "Backtest audit unavailable."
        evidenceList.add(
            evidence(
                "backtest-1", "BacktestLabEngine", SharedExecutionResult.ENGINE_VERSION,
                lastClosedMs, nowMs(), "closed bars=${series.candles.size}",
                quality, "run:${backtest?.runId ?: "none"}; dataset:$datasetFingerprint",
                backtestEvidenceValue,
                "Invalidated when dataset/config/costs change; synthetic/limited sample results cannot establish market edge.",
                if (backtest?.status == "OK") EvidenceType.CONTEXTUAL else EvidenceType.UNAVAILABLE,
                listOf("Backtest Lab audit through shared execution kernel; OHLC bars cannot reveal intrabar path; explicit model costs only."),
            ),
        )

        // ---------------------------------------------------------------- CRITIC_REVIEW
        check(stateMachine.transition(CycleState.CRITIC_REVIEW, "Run independent deterministic critic"))
        val criticStarted = nowMs()
        val criticTool = callTool("independent_critic", "InspectRiskPolicy", emptyMap())
        if (criticTool is ToolResult.Failure) warnings.add("Critic risk-policy read failed: ${criticTool.code}.")
        val oosWindows = (recordMetrics["candidate.oos.testWindows"] ?: 0.0).toInt()
        val oosTrades = (recordMetrics["candidate.oos.trades"] ?: 0.0).toInt()
        val oosExpectancyR = recordMetrics["candidate.oos.expectancyR"]
        val oosProfitFactor = recordMetrics["candidate.oos.profitFactor"]
        val oosMaxDrawdownPct = recordMetrics["candidate.oos.maxDrawdownPct"]
        val fullExpectancyR = recordMetrics["candidate.expectancyR"] ?: backtest?.metrics?.expectancyR
        val overfitWarning = series.isSynthetic || oosWindows < 1 || oosTrades < 10
        val costsModelled = experimentSpec.costModel.isComplete() && analysisRiskContext?.costModel != null
        val criticProposal = CriticProposal(
            proposalId = legacyHypothesis?.id ?: activeHypothesis?.hypothesisId ?: "no-hypothesis",
            subject = "${baseStrategy.id}@${baseStrategy.version} on ${series.symbol} ${series.timeframe.label}",
            candidateDescription = activeHypothesis?.hypothesisStatement?.take(300) ?: question.take(300),
            hypothesisVerdict = experimentVerdict ?: "INCONCLUSIVE",
            fullPeriodExpectancyR = fullExpectancyR,
            oosTestWindows = oosWindows, oosTestTrades = oosTrades,
            oosExpectancyR = oosExpectancyR, oosProfitFactor = oosProfitFactor, oosMaxDrawdownPct = oosMaxDrawdownPct,
            maxDrawdownConstraintPct = policy.maxDrawdownPct,
            overfitWarning = overfitWarning, lookAheadGuard = true, costsModelled = costsModelled,
            alternativeExplanations = listOf(
                "Synthetic or single-window data may produce noise; regime or sampling effects may explain results.",
                "Profile/structure alignment may be temporary imbalance rather than persistent edge; order-book evidence is unavailable.",
                activeHypothesis?.alternativeExplanation ?: "Missing data-quality or costs may change conclusions.",
            ),
            evidenceRefs = listOfNotNull(
                legacyHypothesis?.id, experimentRecordId, backtest?.runId, reproducibleRef.takeIf { it != "none" },
                "dataset:$datasetFingerprint", "structure:${Hashing.sha256(marketContext?.structureSummary ?: "none").take(8)}",
            ).distinct(),
            riskReviewState = preliminaryRiskEval.risk.state.name,
        )
        val criticReview = AdversarialCriticEngine.review(criticProposal)
        val failedChallenges = criticReview.challenges.filter { !it.passed }
        val missingEvidence = ArrayList<String>()
        failedChallenges.forEach { ch ->
            when (ch.id) {
                "C1_SAMPLE_SIZE" -> missingEvidence.add("OOS sample insufficient: ${ch.evidence}")
                "C7_EVIDENCE_REFS" -> missingEvidence.add("Reproducible evidence references insufficient: ${ch.evidence}")
                "C5_COST_REALISM" -> missingEvidence.add("Explicit realistic costs not verified: ${ch.evidence}")
                "C8_RISK_REVIEW" -> missingEvidence.add("Risk review not PASS yet: ${ch.evidence}")
                "C4_LOOK_AHEAD" -> missingEvidence.add("Look-ahead control missing: ${ch.evidence}")
                "C6_ALTERNATIVE_EXPLANATIONS" -> missingEvidence.add("Alternative explanations missing: ${ch.evidence}")
            }
        }
        if (series.isSynthetic) missingEvidence.add("Non-synthetic historical data required for market-edge evidence; current dataset is synthetic.")
        if (!experimentSpecValidation.valid) missingEvidence.add("Experiment spec validation issues: ${(experimentSpecValidation.missing + experimentSpecValidation.errors).joinToString("; ")}")
        val criticVerdictV4 = when {
            failedChallenges.isEmpty() && missingEvidence.isEmpty() -> CriticVerdictV4.ACCEPT_FOR_FURTHER_TESTING
            missingEvidence.isNotEmpty() || series.isSynthetic -> CriticVerdictV4.REQUEST_MORE_EVIDENCE
            else -> CriticVerdictV4.REJECT
        }
        val criticReport = CriticReportV4(
            criticId = criticReview.reviewId,
            proposalId = criticProposal.proposalId,
            verdict = criticVerdictV4,
            supportingEvidence = criticReview.challenges.filter { it.passed }.map { "${it.id}: ${it.evidence}" },
            counterEvidence = failedChallenges.map { "${it.id}: ${it.evidence}" },
            detectedBiases = buildList {
                addAll(failedChallenges.map { "FAILED_CHALLENGE:${it.id}" })
                if (series.isSynthetic) add("SYNTHETIC_DATA_NOT_MARKET_EVIDENCE")
                if ((backtest?.metrics?.sampleSize ?: 0) < 30) add("SMALL_SAMPLE")
                if (overfitWarning) add("OVERFIT_OR_INSUFFICIENT_OOS_RISK")
                if (marketContext?.profileComparisonStatus != ProfileComparisonStatusV4.CONFLUENT) add("PROFILE_CONFLUENCE_LIMITED")
                add("CONFIRMATION_BIAS_CHECKED_BY_COUNTER_HYPOTHESIS")
            }.distinct(),
            missingEvidence = missingEvidence.distinct(),
            failureScenarios = listOf(
                "Regime transition invalidates profile/structure alignment on the next closed bars.",
                "OHLC stop-first ambiguity and slippage make realized costs worse than the explicit model.",
                "Limited or synthetic sample produces a spurious path; OOS edge does not persist.",
                "Order-book/liquidity evidence is unavailable, so execution-quality assumptions cannot be verified.",
            ),
            robustnessConcerns = (criticReview.conditions + failedChallenges.map { "Blocking challenge ${it.id}: ${it.evidence}" }).distinct(),
            recommendation = when (criticVerdictV4) {
                CriticVerdictV4.ACCEPT_FOR_FURTHER_TESTING -> "Proceed only to further bounded research/paper testing; never production approval."
                CriticVerdictV4.REQUEST_MORE_EVIDENCE -> "Do not enter. Collect non-synthetic, out-of-sample and cost/risk evidence first."
                CriticVerdictV4.REJECT -> "Reject current setup/claim; revise hypothesis and rerun pre-registered experiment."
                CriticVerdictV4.INCONCLUSIVE -> "Inconclusive; gather additional evidence before any decision."
            },
            unresolvedQuestions = listOf(
                "Does the setup keep positive OOS expectancy on non-synthetic provider data after explicit costs?",
                "Does the result survive another regime/window without changing pre-registered criteria?",
                "Are execution costs and liquidity consistent with the explicit model assumptions?",
            ) + missingEvidence.take(3),
            evidenceRefs = criticProposal.evidenceRefs,
            independentDeterministic = criticReview.independentDeterministicReview,
            usedExternalModel = criticReview.usedExternalModel,
            productionApprovalGranted = false,
            timestampMs = criticStarted,
        )
        evidenceList.add(
            evidence(
                "critic-1", "AdversarialCriticEngine (independent deterministic)", "FOT-P2.2-critic/1",
                lastClosedMs, criticStarted, "experiment + backtest evidence window",
                quality, "review:${criticReview.reviewId}",
                "verdict=${criticVerdictV4.name} (engine=${criticReview.verdict}); blocking=${criticReview.blockingFailures.joinToString().ifBlank { "none" }}; missing=${missingEvidence.joinToString("; ").ifBlank { "none" }}",
                "Invalidated when evidence changes or new OOS/cost/risk evidence is supplied; critic acceptance is never production approval.",
                when (criticVerdictV4) {
                    CriticVerdictV4.ACCEPT_FOR_FURTHER_TESTING -> EvidenceType.SUPPORTING
                    CriticVerdictV4.REJECT -> EvidenceType.CONTRADICTING
                    else -> EvidenceType.INCONCLUSIVE
                },
                listOf("Independent deterministic reviewer; external AI model NOT CONFIGURED or not used. productionApprovalGranted=false."),
            ),
        )

        // Conflict analysis: only directional opinions on the same topic/timeframe/window can conflict.
        val opinions = ArrayList<SpecialistOpinion>()
        if (marketContext != null) {
            val stance = V4MarketIntelligence.structureStance(marketContext.structureBias)
            opinions.add(
                SpecialistOpinion(
                    specialistId = "market_structure_researcher", topic = "DIRECTIONAL_BIAS_${series.symbol}",
                    stance = stance, claim = "Structure bias=${marketContext.structureBias}: ${marketContext.structureSummary.take(180)}",
                    evidenceIds = listOf("structure-1"), timeframe = series.timeframe.label,
                    window = "closed bars up to ${series.candles.lastIndex}", sourceReliability = 0.80, timestampMs = lastClosedMs,
                ),
            )
            val crossOutcome = runCatching { com.fot.core.p23.v3.CrossEngineAggregator.evaluate(replayStep!!, institutionalDecision).outcome }.getOrNull()
            if (crossOutcome != null) {
                val crossStance = when (crossOutcome) {
                    CrossEngineOutcome.ENTER_PAPER -> 1
                    CrossEngineOutcome.REJECT, CrossEngineOutcome.BLOCKED -> -1
                    else -> 0
                }
                if (crossStance != 0) {
                    evidenceList.add(
                        evidence(
                            "cross-engine-1", "CrossEngineAggregator", "FOT-V3-coordinator/1", lastClosedMs, nowMs(),
                            "point-in-time layer outputs", quality, "cross:${crossOutcome.name}",
                            "outcome=${crossOutcome.name}; riskVetoApplied=${institutionalDecision?.riskStatus != RiskState.PASS}; explanation not averaged.",
                            "Invalidated when layer evidence or risk state changes.", if (crossStance > 0) EvidenceType.SUPPORTING else EvidenceType.CONTRADICTING,
                        ),
                    )
                    opinions.add(
                        SpecialistOpinion(
                            specialistId = "strategy_researcher", topic = "DIRECTIONAL_BIAS_${series.symbol}", stance = crossStance,
                            claim = "Cross-engine outcome=${crossOutcome.name} for institutional strategy.", evidenceIds = listOf("cross-engine-1"),
                            timeframe = series.timeframe.label, window = "closed bars up to ${series.candles.lastIndex}",
                            sourceReliability = 0.70, timestampMs = lastClosedMs,
                        ),
                    )
                }
            }
            if (orderFlow?.orderFlowProvenance == OrderFlowProvenance.REAL_TRADE_DATA && replayStep?.orderFlow != null) {
                val delta = replayStep.orderFlow!!.cvd.sessionDelta
                val flowStance = when { delta > BigDecimal.ZERO -> 1; delta < BigDecimal.ZERO -> -1; else -> 0 }
                if (flowStance != 0) {
                    opinions.add(
                        SpecialistOpinion(
                            specialistId = "quant_researcher", topic = "DIRECTIONAL_BIAS_${series.symbol}", stance = flowStance,
                            claim = "Provider-verified CVD sessionDelta=${delta.toPlainString()}.", evidenceIds = listOf("orderflow-1"),
                            timeframe = series.timeframe.label, window = "closed bars up to ${series.candles.lastIndex}",
                            sourceReliability = 0.90, timestampMs = lastClosedMs,
                        ),
                    )
                }
            }
        }
        val conflictResolution = ConflictResolver.resolve(opinions, evidenceList.associateBy { it.evidenceId }, nowMs())
        if (conflictResolution.materialConflict) warnings.add("Material unresolved expert conflict detected; decision must ABSTAIN. ${conflictResolution.rationale}")

        // ---------------------------------------------------------------- RISK_REVIEW
        check(stateMachine.transition(CycleState.RISK_REVIEW, "Deterministic Risk Engine evaluation (final authority)"))
        val riskTool = callTool("risk_analyst", "InspectRiskPolicy", emptyMap())
        val paperReadTool = callTool("risk_analyst", "InspectPaperPosition", mapOf("symbol" to series.symbol))
        if (riskTool is ToolResult.Failure) warnings.add("Risk policy tool failed: ${riskTool.code}.")
        if (paperReadTool is ToolResult.Failure) warnings.add("Paper position tool failed: ${paperReadTool.code}.")
        // One immutable point-in-time snapshot resolved at the final risk boundary: evaluation and
        // Risk Audit consume exactly this context, request, policy and timestamp.
        val finalRiskDecision = facade.evaluateV4PaperRiskSnapshot(
            symbol = series.symbol, direction = direction ?: Direction.NEUTRAL,
            entry = entryPrice, stopLoss = stop, takeProfit = target,
            series = series, atMs = nowMs(), policy = policy,
        )
        val finalRiskEval = finalRiskDecision.evaluation
        val riskAudit = finalRiskDecision.audit
        val finalRiskContext = finalRiskDecision.snapshot.context
        val riskBindingVerified = finalRiskDecision.verifiedBinding && riskAudit.verifyPrecedence()
        if (!riskBindingVerified) warnings.add("Risk audit snapshot binding/precedence verification failed; treated as unsafe UNKNOWN.")
        val riskEvaluation = if (riskBindingVerified) finalRiskEval.risk else finalRiskEval.risk.copy(
            state = RiskState.UNKNOWN,
            reasons = finalRiskEval.risk.reasons + "RISK_AUDIT_BINDING: risk audit snapshot binding verification failed; fail-closed UNKNOWN.",
        )
        if (finalRiskContext?.account == null) warnings.add("V4 dynamic risk context has no active simulated paper session account for ${series.symbol}; risk state=${riskEvaluation.state.name} (fail-closed). Risk Run Card context never defaulted to PASS.")
        limitations.add("Risk context is paper-simulation only; missing/mismatched paper session leaves risk UNKNOWN.")
        limitations.add("No live-money or broker execution exists; only simulated paper requests are possible on exact Risk PASS.")
        evidenceList.add(
            evidence(
                "risk-1", "Deterministic RiskEngine + V4RiskContextResolver", "${riskEvaluation.policyVersion} / ${V4RiskContextResolver.SOURCE}",
                lastClosedMs, riskAudit.evaluatedAtMs, "point-in-time risk inputs; paper session summary",
                if (finalRiskContext?.feedStatus == "SYNTHETIC") DataQualityState.SYNTHETIC else quality,
                riskAudit.contextSource,
                "finalState=${riskEvaluation.state.name}; missing=${finalRiskEval.missingEvidence.joinToString(",").ifBlank { "none" }}; blockers=${finalRiskEval.blockers.joinToString("; ").ifBlank { "none" }}; contextComplete=${finalRiskEval.contextComplete}; reasons=${riskEvaluation.reasons.joinToString("; ").take(240)}",
                "Invalidated on every cycle or any account/context/feed/cost change; precedence BLOCKED > UNKNOWN > WARNING > PASS; AI cannot override.",
                when (riskEvaluation.state) {
                    RiskState.PASS -> EvidenceType.SUPPORTING
                    RiskState.BLOCKED -> EvidenceType.CONTRADICTING
                    RiskState.UNKNOWN -> EvidenceType.MISSING
                    RiskState.WARNING -> EvidenceType.CONTEXTUAL
                },
                listOf("Risk context dynamicPaperAccount=${finalRiskContext?.account != null}; simulationOnly=true; costs are explicit model assumptions."),
            ),
        )

        // ---------------------------------------------------------------- DECIDED
        check(stateMachine.transition(CycleState.DECIDED, "Choose explicit decision under conflict and Risk veto"))
        var decision: CycleDecision
        var decisionReason: String
        when {
            conflictResolution.materialConflict -> {
                decision = CycleDecision.ABSTAIN
                decisionReason = "Material unresolved conflict: ${conflictResolution.rationale.take(260)}"
            }
            riskEvaluation.state == RiskState.BLOCKED -> {
                decision = CycleDecision.ABSTAIN
                decisionReason = "Deterministic Risk Engine veto: state=BLOCKED. ${riskEvaluation.reasons.joinToString("; ").take(260)}"
            }
            riskEvaluation.state != RiskState.PASS -> {
                decision = CycleDecision.WAIT
                decisionReason = "Deterministic Risk Engine veto: state=${riskEvaluation.state.name}. Only exact PASS permits a simulated entry. ${riskEvaluation.reasons.joinToString("; ").take(240)}"
            }
            !paperTradingEnabled() -> {
                decision = CycleDecision.WAIT
                decisionReason = "Simulated paper trading is disabled by user; no paper request issued."
            }
            criticReport.verdict != CriticVerdictV4.ACCEPT_FOR_FURTHER_TESTING -> {
                decision = when (criticReport.verdict) {
                    CriticVerdictV4.REJECT -> CycleDecision.WAIT
                    else -> CycleDecision.RESEARCH_REQUIRED
                }
                decisionReason = "Independent critic verdict=${criticReport.verdict.name}: ${criticReport.recommendation} Missing evidence: ${criticReport.missingEvidence.take(2).joinToString("; ").take(220)}"
            }
            !experimentSpecValidation.valid || experimentVerdict != "ACCEPTED" -> {
                decision = CycleDecision.RESEARCH_REQUIRED
                decisionReason = "Experiment evidence/spec not sufficient for simulated entry: specValid=${experimentSpecValidation.valid}, verdict=${experimentVerdict ?: "NOT_RUN"}. More bounded research is required."
            }
            institutionalDecision == null || institutionalDecision.action != StrategyAction.ENTER_PAPER -> {
                decision = CycleDecision.WAIT
                decisionReason = "Institutional strategy gate: ${institutionalDecision?.action?.name ?: "NO_DECISION"}; risk=${institutionalDecision?.riskStatus?.name ?: "UNKNOWN"}. No simulated entry without ENTER_PAPER."
            }
            direction == null || entryPrice == null || stop == null || target == null -> {
                decision = CycleDecision.WAIT
                decisionReason = "No current entry signal with valid ATR stop/target on the closed bar."
            }
            activeHypothesis == null -> {
                decision = CycleDecision.RESEARCH_REQUIRED
                decisionReason = "No valid novel V4 hypothesis candidate; further hypothesis research required before simulated entry."
            }
            else -> {
                decision = CycleDecision.ENTER_PAPER
                decisionReason = "All gates align: Risk exact PASS, no material conflict, critic ACCEPT_FOR_FURTHER_TESTING, experiment accepted, institutional ENTER_PAPER. Simulated paper entry only; never a real order."
            }
        }
        var paperEntryOutcome: String? = null
        var paperEntryRequested = false
        if (decision == CycleDecision.ENTER_PAPER && direction != null && entryPrice != null && stop != null && target != null) {
            val qty = riskEvaluation.recommendedQuantity
            val entryTool = callTool(
                "paper_trading_operator", "RequestPaperEntry",
                buildMap {
                    put("symbol", series.symbol); put("direction", direction.name)
                    put("entry", entryPrice.toString()); put("stopLoss", stop.toString()); put("takeProfit", target.toString())
                    if (qty != null && qty > 0.0) put("quantity", qty.toString())
                },
                setOf(feedSource),
            )
            val output = (entryTool as? ToolResult.Success)?.output
            paperEntryOutcome = when (entryTool) {
                is ToolResult.Success -> output?.entries?.joinToString(", ") { "${it.key}=${it.value}" }?.take(260)
                is ToolResult.Failure -> "${entryTool.code}: ${entryTool.message}"
            }
            if (entryTool is ToolResult.Success && output?.get("decision") == "SIMULATED_PAPER_REQUEST_ACCEPTED") {
                paperEntryRequested = true
            } else {
                decision = CycleDecision.WAIT
                decisionReason = "Simulated paper request tool denied/failed: ${paperEntryOutcome?.take(240)}. No real order exists; simulated entry withheld."
            }
        }

        // ---------------------------------------------------------------- Specialist reports (truthful statuses)
        val snapshotOutput = (snapshotTool as? ToolResult.Success)?.output.orEmpty()
        val spreadOutput = (spreadTool as? ToolResult.Success)?.output.orEmpty()
        val orderBookOutput = (orderBookTool as? ToolResult.Success)?.output.orEmpty()
        val policyOutput = (riskTool as? ToolResult.Success)?.output.orEmpty()
        val paperOutput = (paperReadTool as? ToolResult.Success)?.output.orEmpty()
        val priorMemoryCount = facade.researchMemory().size
        val specialistReports = listOf(
            makeSpecialist(
                "market_structure_researcher",
                if (marketContext != null) SpecialistStatus.COMPLETED else SpecialistStatus.FAILED,
                summary = marketContext?.let { "Regime=${regime.primary.name} (${regime.trend}/${regime.volatility}); structure=${it.structureBias}; ${it.structureSummary.take(220)}" } ?: "Replay market structure unavailable.",
                verdict = marketContext?.structureBias, metrics = mapOf("regime" to regime.primary.name, "volatility" to regime.volatility, "transitions" to regime.transitionFlags.size.toString()) +
                    listOf(structureTool to "bias", structureTool to "lastEvent", liquidityTool to "highAbove", liquidityTool to "lowBelow", volatilityTool to "atrPctOfPrice")
                        .mapNotNull { (tool, key) -> (tool as? ToolResult.Success)?.output?.get(key)?.let { key to it } } +
                    ("higherTimeframes" to higherContext),
                specialistWarnings = buildList { if (observation == null) add("MarketObserver unavailable."); addAll(regime.transitionFlags.map { "TRANSITION:$it" }) },
                evidenceRefs = listOf("regime-1", "structure-1"), errorState = if (marketContext == null) "MARKET_CONTEXT_UNAVAILABLE" else null,
            ),
            makeSpecialist(
                "quant_researcher",
                if (experimentVerdict != null) SpecialistStatus.COMPLETED else SpecialistStatus.FAILED,
                summary = "Hypothesis ${legacyHypothesis?.id ?: "none"}: verdict=${experimentVerdict ?: "NOT_RUN"}. $experimentSummary Price levels: ${(levelTool as? ToolResult.Success)?.output?.get("answer") ?: "not studied"}",
                verdict = experimentVerdict,
                metrics = mapOf("specValid" to experimentSpecValidation.valid.toString(), "trades" to (backtest?.metrics?.tradeCount ?: 0).toString(), "reproducibleRef" to reproducibleRef),
                specialistWarnings = experimentErrors + if (dataset.isSynthetic) listOf("Synthetic data: research mechanics only.") else emptyList(),
                evidenceRefs = listOf("experiment-1", "backtest-1"), errorState = if (experimentVerdict == null) "EXPERIMENT_NOT_EXECUTED" else null,
                notes = listOf("Reuses existing Hypothesis Engine and shared execution kernel; no second kernel."),
            ),
            makeSpecialist(
                "strategy_researcher",
                SpecialistStatus.COMPLETED,
                summary = "Baseline ${baseStrategy.id}@${baseStrategy.version}; parent preserved. V4 cycle does not modify or promote strategy versions. Institutional action=${institutionalDecision?.action?.name ?: "NO_DECISION"}.",
                verdict = institutionalDecision?.action?.name,
                metrics = mapOf("candidateCount" to generatedCandidates.size.toString(), "validNovel" to freshValid.size.toString()),
                specialistWarnings = emptyList(),
                evidenceRefs = listOf("structure-1", "profile-ab-1", "backtest-1"),
                notes = listOf("No version created or promoted by the autonomous cycle; use Strategy Evolution Studio with explicit actions."),
            ),
            makeSpecialist(
                "chart_intelligence_analyst",
                SpecialistStatus.COMPLETED,
                summary = "Deterministic chart metadata only: available indicators=${(indicatorsTool as? ToolResult.Success)?.output?.get("indicators") ?: "unavailable"}; Profile A/B levels metadata from existing ProfileABIntelligence. No image/chart-vision pipeline is configured or claimed.",
                verdict = "METADATA_ONLY",
                metrics = mapOf("profileLevelsA" to (profileSnapshot?.levelsA?.size ?: 0).toString(), "profileLevelsB" to (profileSnapshot?.levelsB?.size ?: 0).toString()),
                specialistWarnings = listOf("External AI provider NOT CONFIGURED; no chart vision interpretation claimed."),
                evidenceRefs = listOf("profile-ab-1"), notes = listOf("Proposals are isolated; no chart/template applied by this cycle."),
            ),
            makeSpecialist(
                "data_quality_analyst",
                if (usable) SpecialistStatus.COMPLETED else SpecialistStatus.FAILED,
                summary = "Canonical quality=${quality.name}, stale=${qualityReport.stale}, invalid=${qualityReport.invalidValueCount}, synthetic=${dataset.isSynthetic}. Issues=${qualityReport.issues.joinToString("; ").ifBlank { "none" }}. Spread tool=${spreadOutput["status"] ?: "n/a"}; order book tool=${orderBookOutput["status"] ?: if (orderBookTool == null) "NOT_INVOKED_UNSUPPORTED_SOURCE" else "n/a"}.",
                verdict = quality.name,
                metrics = mapOf("quality" to quality.name, "candles" to series.candles.size.toString(), "synthetic" to dataset.isSynthetic.toString(), "spreadStatus" to (spreadOutput["status"] ?: "n/a"), "orderBookStatus" to (orderBookOutput["status"] ?: "n/a")),
                specialistWarnings = qualityReport.issues + if (dataset.isSynthetic) listOf("Synthetic fixture data; never live evidence.") else emptyList(),
                evidenceRefs = listOf("dq-1", "orderbook-1"), errorState = if (!usable) "DATA_QUALITY_GATE_FAILED" else null,
            ),
            makeSpecialist(
                "risk_analyst",
                SpecialistStatus.COMPLETED,
                summary = "Policy ${policyOutput["policyVersion"] ?: riskEvaluation.policyVersion}; V4 dynamic risk state=${riskEvaluation.state.name}; missing=${finalRiskEval.missingEvidence.joinToString(",").ifBlank { "none" }}; contextComplete=${finalRiskEval.contextComplete}. Risk Engine has final veto; analyst has no override authority.",
                verdict = riskEvaluation.state.name,
                metrics = mapOf("riskState" to riskEvaluation.state.name, "policyVersion" to riskEvaluation.policyVersion, "contextComplete" to finalRiskEval.contextComplete.toString(), "paperSummary" to paperOutput["summary"].orEmpty().take(120)),
                specialistWarnings = riskEvaluation.warnings + if (finalRiskContext?.account == null) listOf("No active matching simulated paper session; account context missing -> UNKNOWN.") else emptyList(),
                evidenceRefs = listOf("risk-1"), notes = listOf("Risk evaluation is deterministic and authoritative; AI cannot modify or bypass it."),
            ),
            makeSpecialist(
                "independent_critic",
                SpecialistStatus.COMPLETED,
                summary = "Independent deterministic critic verdict=${criticReport.verdict.name}; engine=${criticReview.verdict}; missing evidence=${criticReport.missingEvidence.joinToString("; ").ifBlank { "none" }}. productionApprovalGranted=false; usedExternalModel=false. Known negative results: ${knowledgeLine(failedBeforeTool)}.",
                verdict = criticReport.verdict.name,
                metrics = mapOf("challengesPassed" to criticReview.challenges.count { it.passed }.toString(), "challengesTotal" to criticReview.challenges.size.toString(), "blocking" to criticReview.blockingFailures.size.toString(), "usedExternalModel" to "false"),
                specialistWarnings = criticReport.robustnessConcerns.take(4),
                evidenceRefs = listOf("critic-1", "experiment-1", "backtest-1"),
                notes = listOf("Critic defaults to rejecting when evidence is missing; acceptance is never production approval."),
            ),
            makeSpecialist(
                "learning_researcher",
                SpecialistStatus.COMPLETED,
                summary = "Prior persisted memory records=$priorMemoryCount; query returned ${facade.queryMemory(MemoryQuery(symbol = series.symbol, limit = 5)).size} record(s) for ${series.symbol}. " +
                    "Knowledge search: ${knowledgeLine(knowledgeTool)}. New memory recorded after decision. No fabricated counts.",
                verdict = null,
                metrics = mapOf("priorMemoryCount" to priorMemoryCount.toString()),
                specialistWarnings = emptyList(),
                evidenceRefs = listOf("dataset:$datasetFingerprint"),
                notes = listOf("Counts computed from persisted ResearchMemoryStore only."),
            ),
            makeSpecialist(
                "paper_trading_operator",
                if (decision == CycleDecision.ENTER_PAPER) SpecialistStatus.COMPLETED else SpecialistStatus.SKIPPED,
                summary = if (decision == CycleDecision.ENTER_PAPER) "Simulated paper entry request accepted: ${paperEntryOutcome.orEmpty().take(220)}" else "No simulated paper request issued: decision=${decision.name}; risk=${riskEvaluation.state.name}. No real order capability exists.",
                verdict = if (decision == CycleDecision.ENTER_PAPER) "SIMULATED_PAPER_REQUEST_ACCEPTED" else decision.name,
                metrics = mapOf("simulatedOnly" to "true", "riskState" to riskEvaluation.state.name),
                specialistWarnings = emptyList(),
                evidenceRefs = listOf("risk-1"),
                errorState = if (decision == CycleDecision.ENTER_PAPER) null else null,
                notes = listOf("Paper operator only acts on exact Risk PASS and simulated-paper enablement."),
            ),
        )

        // ---------------------------------------------------------------- Confidence / uncertainty
        val patternConfidence = observation?.observations
            ?.filter { it.category == com.fot.core.autonomous.observer.ObservationCategory.REGIME || it.category == com.fot.core.autonomous.observer.ObservationCategory.STRUCTURE }
            ?.maxOfOrNull { it.confidence }?.coerceIn(0.0, 1.0)
        val setupQuality: Double? = if (direction != null && entryPrice != null && stop != null && target != null) {
            (if (lastSignal?.regimePass == true) 0.6 else 0.3) +
                (if (criticReport.verdict == CriticVerdictV4.ACCEPT_FOR_FURTHER_TESTING) 0.2 else 0.0) +
                (if (marketContext?.profileComparisonStatus == ProfileComparisonStatusV4.CONFLUENT) 0.1 else 0.0)
        } else null
        val calibrationDecision = CalibrationGate.probability(null, null)
        val researchEvidenceStrength = when {
            !experimentSpecValidation.valid || experimentVerdict == null -> "INSUFFICIENT"
            series.isSynthetic -> "SYNTHETIC_ONLY_INCONCLUSIVE"
            experimentVerdict == "ACCEPTED" && criticReport.verdict == CriticVerdictV4.ACCEPT_FOR_FURTHER_TESTING -> "RESEARCH_SUPPORTED_NOT_PRODUCTION"
            experimentVerdict == "REJECTED" -> "REJECTED"
            else -> "INCONCLUSIVE"
        }
        val uncertainty = buildList {
            add("OHLCV bars only; tick-level order-book execution evidence unavailable.")
            add("External AI model NOT CONFIGURED or not used; model confidence and probability are null.")
            add("Risk context source: ${finalRiskEval.contextSource}; missing=${finalRiskEval.missingEvidence.joinToString(",").ifBlank { "none" }}.")
            if (dataset.isSynthetic) add("Synthetic demo fixture data; never live evidence, never a calibrated probability.")
            add("No combined confidence score exists; dimensions are kept separate from Risk state.")
            add("Calibration gate: ${calibrationDecision.reason}")
            if (criticReport.missingEvidence.isNotEmpty()) add("Critic missing evidence: ${criticReport.missingEvidence.take(3).joinToString("; ")}")
            if (conflictResolution.materialConflict) add("Material conflict: ${conflictResolution.rationale}")
        }
        val confidence = ConfidenceDimensionsV4(
            dataQuality = dataQualityScore,
            patternDetection = patternConfidence,
            regime = regime.confidence,
            setupQuality = setupQuality,
            modelConfidence = null,
            researchEvidenceStrength = researchEvidenceStrength,
            estimatedProbability = calibrationDecision.probability,
            estimatedProbabilityNote = calibrationDecision.reason,
            riskStatus = riskEvaluation.state,
            dataQualityState = quality,
            combinedScore = null,
            uncertaintyNotes = uncertainty,
        )

        // ---------------------------------------------------------------- PERSISTING
        val finished = nowMs()
        val configLimitations = buildList {
            addAll(limitations)
            addAll(qualityReport.issues)
            if (dataset.isSynthetic) add("Synthetic fixture series: research/replay mechanics only; not market data or proof of edge.")
            add("Volume profiles use OHLCV approximation when no trade events exist; not trade-by-trade volume.")
            add("Order book/DOM/heatmap unavailable without captured synchronized book snapshots; never reconstructed from candles.")
            add("Big Trade/footprint provenance depends on provider trade events; OHLCV-only inputs stay approximated/proxy/unavailable.")
            add("No automatic promotion; strategy versions remain immutable and require separate 12 gates + explicit human approval.")
        }.distinct()
        val aiBoundaryNote = "AI cognitive layer: ${V4AiAssistService.aiLayerState(facade)}; deterministic engines authoritative; optional external assist would be non-authoritative and tool-free."
        val metricsForCard = LinkedHashMap<String, String>()
        recordMetrics.forEach { (k, v) -> metricsForCard[k] = v.toString() }
        backtest?.metrics?.let { m ->
            metricsForCard["fot.tradeCount"] = m.tradeCount.toString()
            metricsForCard["fot.expectancyR"] = m.expectancyR?.toString() ?: "null"
            metricsForCard["fot.maxDrawdownPct"] = m.maxDrawdownPct.toString()
            metricsForCard["fot.netReturnPct"] = m.netReturnPct.toString()
            metricsForCard["fot.costContribution"] = m.costAttribution.total.toString()
        }
        metricsForCard["risk.state"] = riskEvaluation.state.name
        metricsForCard["risk.auditId"] = riskAudit.evaluationId
        metricsForCard["v4.cycleId"] = cycleId
        metricsForCard["v4.traceId"] = traceId
        metricsForCard["v4.decision"] = decision.name
        metricsForCard["v4.finalState"] = if (decision == CycleDecision.ABSTAIN) CycleState.ABSTAINED.name else CycleState.COMPLETED.name
        metricsForCard["v4.experiment.verdict"] = experimentVerdict ?: "NOT_RUN"
        metricsForCard["v4.experiment.specValid"] = experimentSpecValidation.valid.toString()
        metricsForCard["v4.critic.verdict"] = criticReport.verdict.name
        metricsForCard["v4.conflict.resolution"] = conflictResolution.resolution
        metricsForCard["v4.conflict.material"] = conflictResolution.materialConflict.toString()
        metricsForCard["v4.estimatedProbability"] = "null"
        metricsForCard["v4.combinedScore"] = "null"
        metricsForCard["v4.autoPromotionApplied"] = "false"
        metricsForCard["v4.realMoneyExecution"] = "false"
        metricsForCard["v4.simulatedPaperEntryRequested"] = paperEntryRequested.toString()
        metricsForCard["institutional.action"] = institutionalDecision?.action?.name ?: "ABSTAIN"
        metricsForCard["institutional.risk"] = institutionalDecision?.riskStatus?.name ?: "UNKNOWN"
        metricsForCard["institutional.version"] = institutionalDecision?.strategyVersion ?: "none"
        metricsForCard["v4.memory.priorCount"] = priorMemoryCount.toString()
        metricsForCard["v4.evidence.count"] = evidenceList.size.toString()
        val card = RunCardBuilder.build(
            RunCardInput(
                runId = "v4-${Hashing.sha256("$cycleId|$datasetFingerprint|$configHash|$started").take(12)}",
                researchQuestion = question,
                datasetFingerprint = datasetFingerprint,
                instrument = series.symbol,
                timeframe = series.timeframe.label,
                dataSourceIdentity = "${dataset.providerId} · ${dataset.feedId} · ${series.feedLabel} | ${dataset.isSynthetic.let { if (it) "SYNTHETIC_DEMO" else "NOT_LIVE_HISTORICAL" }}",
                strategyVersion = "${baseStrategy.id}@${baseStrategy.version}",
                templateVersion = "$templateId@$templateVersion",
                engineVersion = "${SharedExecutionResult.ENGINE_VERSION} / FOT-V4-cycle/1",
                modelIdentity = "NOT_CONFIGURED (deterministic FOT engines used; external model not authoritative)",
                configurationHash = configHash,
                costsAndAssumptions = (finalRiskContext?.costModel?.let { "${it.source}: ${it.costs}" } ?: "Risk cost model missing; no cost assumption applied.") + " | " + finalRiskEval.assumptions.joinToString(" | "),
                startedAtMs = started,
                finishedAtMs = finished,
                resultMetrics = metricsForCard,
                errors = experimentErrors + qualityReport.issues + experimentSpecValidation.errors + experimentSpecValidation.missing.map { "MISSING_SPEC:$it" },
                warnings = (warnings + criticReport.missingEvidence.map { "CRITIC_MISSING:$it" }).distinct(),
                reproducibilityInfo = "dataset=${datasetFingerprint.take(16)}; config=${configHash.take(16)}; engine=${SharedExecutionResult.ENGINE_VERSION}; experiment=$reproducibleRef; trace=$traceId; riskAudit=${riskAudit.evaluationId}",
                status = if (backtest != null && backtest.status == "OK" && experimentVerdict != null) "COMPLETED" else "INCOMPLETE",
                syntheticResearchOnly = series.isSynthetic,
                datasetId = DatasetProvenance.fromSeries(series, datasetFingerprint).datasetId,
                fingerprintVersion = if (datasetFingerprint.startsWith(DatasetFingerprint.V2_PREFIX)) 2 else 1,
                licence = DatasetProvenance.fromSeries(series, datasetFingerprint).licence,
            ),
        )
        val cardStored = facade.recordRunCard(card)
        if (!cardStored) warnings.add("Run card failed integrity/storage verification; associated verified claims are blocked.")

        val memoryCategory = when {
            !cardStored || card.status != "COMPLETED" -> if (experimentErrors.isNotEmpty() || experimentVerdict == null) ResearchMemoryCategory.FAILED_EXPERIMENT else ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT
            series.isSynthetic -> ResearchMemoryCategory.KNOWN_DATA_LIMITATION
            experimentVerdict == "ACCEPTED" && criticReport.verdict == CriticVerdictV4.ACCEPT_FOR_FURTHER_TESTING && experimentSpecValidation.valid -> ResearchMemoryCategory.VERIFIED_FINDING
            experimentVerdict == "ACCEPTED" -> ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT
            experimentVerdict == "REJECTED" -> ResearchMemoryCategory.REJECTED_HYPOTHESIS
            experimentVerdict == null -> ResearchMemoryCategory.FAILED_EXPERIMENT
            regime.primary != RegimeCategoryV4.UNKNOWN -> ResearchMemoryCategory.REGIME_SPECIFIC_FINDING
            else -> ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT
        }
        val memoryStatement = buildString {
            append("V4 cycle $cycleId on ${series.symbol} ${series.timeframe.label}: decision=${decision.name}; risk=${riskEvaluation.state.name}; critic=${criticReport.verdict.name}; experiment=${experimentVerdict ?: "NOT_RUN"}; regime=${regime.primary.name}; conflict=${conflictResolution.resolution}. ")
            append(when (memoryCategory) {
                ResearchMemoryCategory.VERIFIED_FINDING -> "Non-synthetic pre-registered experiment accepted with complete evidence; still research-only, never production approval."
                ResearchMemoryCategory.REJECTED_HYPOTHESIS -> "Pre-registered hypothesis rejected; baseline strategy not replaced."
                ResearchMemoryCategory.KNOWN_DATA_LIMITATION -> "Known data limitation: ${if (series.isSynthetic) "synthetic fixture data" else "incomplete evidence"}; result cannot be promoted as market edge."
                ResearchMemoryCategory.FAILED_EXPERIMENT -> "Experiment execution/spec failed or incomplete: ${experimentErrors.joinToString("; ").ifBlank { "no completed experiment result" }}."
                ResearchMemoryCategory.REGIME_SPECIFIC_FINDING -> "Regime-specific finding for ${regime.primary.name}; scope limited to this regime/window and not a general market claim."
                ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT -> "Experiment inconclusive; no edge or probability claim."
                ResearchMemoryCategory.UNTESTED_ASSUMPTION -> "Untested assumption."
                ResearchMemoryCategory.STRATEGY_VERSION_HISTORY -> "Strategy version history reference."
            })
            append(" Summary: ${experimentSummary.take(220)}")
        }
        val memoryEvidenceRefs = listOfNotNull(
            "runcard:${card.cardHash}", reproducibleRef.takeIf { it != "none" }, "trace:$traceId",
            "riskaudit:${riskAudit.evaluationId}", "dataset:$datasetFingerprint",
        ).filter { it.isNotBlank() }.distinct()
        val memoryLimitations = configLimitations.take(8)
        val memoryResult = facade.recordMemory(
            runId = card.runId, category = memoryCategory, statement = memoryStatement,
            evidenceRefs = memoryEvidenceRefs, limitations = memoryLimitations,
            uncertaintyNote = "Uncertainty is separately stated; no combined confidence score and no calibrated probability. Risk state=${riskEvaluation.state.name}.",
            recordedAtMs = finished,
            runCardReferences = listOf("runcard:${card.cardHash}"),
            datasetFingerprint = datasetFingerprint, strategyVersion = "${baseStrategy.id}@${baseStrategy.version}",
            regime = regime.primary.name, symbol = series.symbol, timeframe = series.timeframe.label,
            qualityState = quality.name, invalidationConditions = listOf(
                "Invalidate when dataset fingerprint, strategy version, config hash or costs change.",
                "Invalidate when new non-synthetic OOS evidence contradicts this finding.",
                "Regime-specific finding invalid if regime assessment changes on the measured window.",
            ),
            verificationState = when (memoryCategory) {
                ResearchMemoryCategory.VERIFIED_FINDING -> "VERIFIED_BY_RUN_CARD"
                ResearchMemoryCategory.REJECTED_HYPOTHESIS -> "REJECTED"
                ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT -> "INCONCLUSIVE"
                ResearchMemoryCategory.FAILED_EXPERIMENT -> "OBSERVED_FAILURE"
                ResearchMemoryCategory.KNOWN_DATA_LIMITATION -> "KNOWN_LIMITATION"
                ResearchMemoryCategory.REGIME_SPECIFIC_FINDING -> "REGIME_SCOPED"
                ResearchMemoryCategory.UNTESTED_ASSUMPTION -> "UNTESTED"
                ResearchMemoryCategory.STRATEGY_VERSION_HISTORY -> "HISTORY_REFERENCE"
            },
        )
        val memoryOutcome = when (memoryResult) {
            is MemoryRecordResult.Recorded -> "${memoryResult.entry.category.name}:${memoryResult.entry.id}"
            is MemoryRecordResult.Rejected -> "NOT_RECORDED:${memoryResult.code}"
        }
        val memoryReferences = when (memoryResult) {
            is MemoryRecordResult.Recorded -> listOf("memory:${memoryResult.entry.id}", "runcard:${card.cardHash}")
            is MemoryRecordResult.Rejected -> listOf("runcard:${card.cardHash}")
        }
        val nextQuestions = buildList {
            add("Does the ${regime.primary.name} ${series.symbol} setup retain positive OOS expectancyR with explicit costs on non-synthetic provider data?")
            add("Does the hypothesis survive an independent regime/window without changing pre-registered criteria?")
            add("Can real order-book/liquidity data replace unavailable DOM/heatmap evidence?")
        }

        val reasoning = ReasoningCore.buildRecord(
            question = question,
            hypothesisStatement = activeHypothesis?.hypothesisStatement,
            evidence = evidenceList,
            specialistReports = specialistReports,
            experimentSummary = "$experimentVerdict — $experimentSummary (specValid=${experimentSpecValidation.valid})",
            criticReport = criticReport,
            riskState = riskEvaluation.state,
            riskReasons = riskEvaluation.reasons,
            decision = decision,
            decisionReason = decisionReason,
            conflict = conflictResolution,
            memoryOutcome = memoryOutcome,
            alternativeExplanation = activeHypothesis?.alternativeExplanation
                ?: criticReport.failureScenarios.joinToString("; "),
            nextQuestions = nextQuestions,
            startedAtMs = started,
            finishedAtMs = finished,
            nowMs = nowMs,
        )

        write(stateMachine, CycleState.PERSISTING, "Persist Run Card, memory, trace and audit links")
        val afterPersist = nowMs()
        val targetTerminal = if (decision == CycleDecision.ABSTAIN) CycleState.ABSTAINED else CycleState.COMPLETED
        check(stateMachine.transition(targetTerminal, "Cycle finished with decision=${decision.name}"))
        val timeline = buildList {
            stateMachine.history().forEach { t ->
                add(TimelineEventV4(t.atMs, "STATE", "${t.from.name} -> ${t.to.name}", t.reason, t.to.name))
            }
            toolInvocations.forEach { t ->
                add(TimelineEventV4(t.atMs, "TOOL", "${t.toolName} by ${t.agentId}", "${if (t.ok) "OK" else "FAILED"}: ${t.outcome}. ${t.detail}".take(220), if (t.ok) "COMPLETED" else "FAILED"))
            }
            add(TimelineEventV4(analysisStarted, "SPECIALIST", "Specialist reports recorded", "completed=${specialistReports.count { it.status == SpecialistStatus.COMPLETED }}, skipped=${specialistReports.count { it.status == SpecialistStatus.SKIPPED }}, failed=${specialistReports.count { it.status == SpecialistStatus.FAILED }}, total=${specialistReports.size}", "SPECIALISTS"))
            activeHypothesis?.let { h ->
                add(TimelineEventV4(criticStarted, "HYPOTHESIS", "Hypothesis ${h.hypothesisId} selected", "${h.hypothesisStatement.take(200)} · invalidate: ${h.invalidationLogic.take(100)}", if (h.isDuplicate) "DUPLICATE_LINKED" else "SELECTED"))
            }
            add(TimelineEventV4(criticStarted, "EXPERIMENT", "Experiment ${experimentVerdict ?: "NOT_RUN"}", experimentSummary.take(200), experimentVerdict ?: "NOT_RUN"))
            backtest?.let { b ->
                add(TimelineEventV4(criticStarted, "BACKTEST", "Backtest audit ${b.status}", "trades=${b.metrics?.tradeCount ?: "n/a"} · netReturn%=${b.metrics?.netReturnPct ?: "n/a"} · maxDD%=${b.metrics?.maxDrawdownPct ?: "n/a"} · lookAheadGuard=${b.lookAheadGuard}", b.status))
            }
            add(TimelineEventV4(criticStarted, "WFO", "WFO/OOS evidence windows=$oosWindows trades=$oosTrades", if (series.isSynthetic) "Synthetic data cannot support OOS market-edge claims; promotion gate requires full WFO/OOS evidence." else "Existing engine WFO/OOS metrics; promotion gate requires full evidence.", if (oosWindows > 0) "OBSERVED" else "NOT_AVAILABLE"))
            add(TimelineEventV4(criticStarted, "CRITIC", "Independent critic ${criticReport.verdict.name}", criticReport.recommendation, criticReport.verdict.name))
            add(TimelineEventV4(finished, "RISK", "Risk Engine final state ${riskEvaluation.state.name}", riskEvaluation.reasons.joinToString("; ").ifBlank { "No blockers; see audit." }.take(220), riskEvaluation.state.name))
            add(TimelineEventV4(finished, "DECISION", "Decision ${decision.name}", decisionReason.take(220), decision.name))
            add(TimelineEventV4(finished, "MEMORY", "Memory ${memoryCategory.name}", memoryOutcome, memoryCategory.name))
        }.sortedBy { it.atMs }

        val layerDurations = buildMap {
            val dataMs = (analysisStarted - started).coerceAtLeast(0L)
            put(IntelligenceLayer.MARKET_DATA_ENGINE, dataMs)
            put(IntelligenceLayer.DATA_QUALITY_PROVENANCE, dataMs)
            put(IntelligenceLayer.MARKET_INTELLIGENCE, (nowMs() - analysisStarted).coerceAtLeast(0L))
            put(IntelligenceLayer.RISK_ENGINE, (finished - criticStarted).coerceAtLeast(0L))
            put(IntelligenceLayer.REPORTING_AND_AUDIT, (afterPersist - finished).coerceAtLeast(0L))
        }
        val layerWarnings = buildMap {
            put(IntelligenceLayer.AI_COGNITIVE_SYSTEM, listOf(aiBoundaryNote))
            put(IntelligenceLayer.FOOTPRINT_INTELLIGENCE, orderFlow?.let { listOf("Footprint provenance=${it.footprintProvenance.name}") }.orEmpty())
            put(IntelligenceLayer.BIG_TRADE_INTELLIGENCE, orderFlow?.let { listOf("Big Trade provenance=${it.bigTradeProvenance.name}") }.orEmpty())
            put(IntelligenceLayer.ORDER_FLOW_INTELLIGENCE, orderFlow?.let { listOf("Order-flow provenance=${it.orderFlowProvenance.name}") }.orEmpty())
            put(IntelligenceLayer.LIQUIDITY_INTELLIGENCE, orderFlow?.let { listOf("Order-book provenance=${it.orderBookProvenance.name}") }.orEmpty())
            put(IntelligenceLayer.QUANT_RESEARCH, listOf("V4 hypothesis=${activeHypothesis?.hypothesisId ?: "none"}; legacy=${legacyHypothesis?.id ?: "none"}; specValid=${experimentSpecValidation.valid}"))
            put(IntelligenceLayer.MEMORY_AND_LEARNING, listOf("V4 memory category=$memoryCategory; query count before cycle=$priorMemoryCount"))
        }
        val trace = if (replayStep != null) {
            IntelligenceCoordinator.buildTrace(
                dataset = replayDataset, step = replayStep, decision = institutionalDecision,
                registry = null, memoryCount = facade.researchMemory().size,
                externalAiConfigured = facade.gatewayConfigured, researchVerdict = experimentVerdict,
                researchEvidence = "specValid=${experimentSpecValidation.valid}; $experimentSummary".take(240),
                traceIdOverride = traceId, startedAtMs = started, finishedAtMs = finished,
                datasetFingerprint = datasetFingerprint, strategyVersion = "${baseStrategy.id}@${baseStrategy.version}",
                configurationHash = configHash, runCardReference = "runcard:${card.cardHash}",
                toolAuditRefs = toolInvocations.map { it.auditId }.distinct(), memoryReferences = memoryReferences,
                riskEvaluationRef = riskAudit.evaluationId, riskAuditState = riskAudit.finalState,
                inputReferences = listOf("evidence:${evidenceList.size}", "specialists:${specialistReports.size}", "cycle:$cycleId"),
                outputReferences = listOf("decision:${decision.name}", "verdict:${experimentVerdict ?: "NOT_RUN"}", "runCard:${card.runId}"),
                extraWarnings = warnings,
                layerDurationsMs = layerDurations, layerWarnings = layerWarnings,
                skippedLayers = buildMap {
                    if (criticReport.verdict != CriticVerdictV4.ACCEPT_FOR_FURTHER_TESTING) put(IntelligenceLayer.PAPER_TRADING, "No simulated paper entry: critic=${criticReport.verdict.name}; decision=${decision.name}")
                },
            )
        } else {
            // No replay step should not happen on usable data, but fail closed with an explicit trace.
            val fallbackStep = ReplayStepReport(
                index = series.candles.lastIndex.coerceAtLeast(0), asOfMs = lastClosedMs,
                quantTimeframe = replayDataset.quantTimeframe, profileA = null, adaptiveProfile = null, profileB = null,
                confluence = null, footprint = null, orderFlow = null, bigTrade = null,
                structure = com.fot.core.p23.quant.MarketStructureAdapter.snapshot(emptyList(), series.symbol, series.timeframe.label),
                dom = null, heatmap = null, decision = null, timeSales = null,
                dataModeNotes = listOf("Replay unavailable; explicit empty step for fail-closed trace."), lookAheadGuard = true,
            )
            IntelligenceCoordinator.buildTrace(
                dataset = replayDataset, step = fallbackStep, decision = null, memoryCount = facade.researchMemory().size,
                externalAiConfigured = facade.gatewayConfigured, researchVerdict = experimentVerdict,
                researchEvidence = experimentSummary.take(200), traceIdOverride = traceId,
                startedAtMs = started, finishedAtMs = finished, datasetFingerprint = datasetFingerprint,
                strategyVersion = "${baseStrategy.id}@${baseStrategy.version}", configurationHash = configHash,
                runCardReference = "runcard:${card.cardHash}", toolAuditRefs = toolInvocations.map { it.auditId }.distinct(),
                memoryReferences = memoryReferences, riskEvaluationRef = riskAudit.evaluationId,
                riskAuditState = riskAudit.finalState, extraWarnings = warnings + "Replay unavailable; fail-closed.",
                skippedLayers = mapOf(IntelligenceLayer.MARKET_STRUCTURE_INTELLIGENCE to "Replay unavailable"),
            )
        }

        val promotionGateReport = V4PromotionGateEvaluator.evaluate(
            PromotionEvidence(
                dataFingerprint = datasetFingerprint, dataQualityState = quality, isSynthetic = dataset.isSynthetic,
                dataProvenance = dataset.provenance.sourceRef, dataIssues = qualityReport.issues,
                backtestStatus = backtest?.status,
                lookAheadGuard = backtest?.lookAheadGuard ?: replayStep?.lookAheadGuard ?: true,
                pointInTimeData = replayStep?.lookAheadGuard == true,
                sampleSize = backtest?.metrics?.sampleSize ?: experimentMetrics.tradeCount,
                costsExplicit = experimentSpecValidation.valid && experimentSpec.costModel.isComplete(),
                costs = riskCosts,
                walkForwardVerdict = null, pointInTimeOos = false, oosTradeCount = null, oosEvidencePassed = null,
                maxDrawdownPct = experimentMetrics.maxDrawdownPct ?: backtest?.metrics?.maxDrawdownPct,
                sensitivity = emptyList(), monteCarlo = null, critic = criticReport, riskAudit = riskAudit,
                humanApproval = null, strategyId = baseStrategy.id, strategyVersion = baseStrategy.version,
                parentVersionId = null, parameterHash = "", logicHash = "",
            ),
            evaluatedAtMs = nowMs(),
        )

        val report = V4CycleReport(
            cycleId = cycleId, traceId = trace.traceId, startedAtMs = started, completedAtMs = nowMs(),
            symbol = series.symbol, timeframe = series.timeframe.label, market = marketType.name, marketSession = marketSession,
            datasetFingerprint = datasetFingerprint,
            dataSource = "${dataset.providerId} · ${dataset.feedId} · ${dataset.provenance.sourceRef} · ${if (dataset.isSynthetic) "SYNTHETIC_DEMO" else "HISTORICAL_NOT_LIVE"}",
            dataQuality = quality, regime = regime, marketContext = marketContext, profileSnapshot = profileSnapshot,
            orderFlowSnapshot = orderFlow, observations = observationsList, evidence = evidenceList,
            reasoning = reasoning, conflictResolution = conflictResolution, hypotheses = generatedCandidates,
            activeHypothesis = activeHypothesis, legacyHypothesisId = legacyHypothesis?.id,
            specialistReports = specialistReports, toolCapabilities = facade.toolCapabilities(), toolInvocations = toolInvocations,
            experimentSpec = experimentSpec, experimentSpecValidation = experimentSpecValidation,
            experimentMetrics = experimentMetrics, experimentVerdict = experimentVerdict, experimentSummary = experimentSummary,
            experimentErrors = experimentErrors, backtest = backtest, criticReport = criticReport,
            riskEvaluation = riskEvaluation, riskAudit = riskAudit, confidence = confidence,
            decision = decision, decisionReason = decisionReason, institutionalStrategy = institutionalSummary,
            simulatedPaperEntryRequested = paperEntryRequested, paperEntryToolOutcome = paperEntryOutcome,
            uncertainty = uncertainty, warnings = warnings.distinct(), provenance = listOf(
                provenanceRef, "engine=${SharedExecutionResult.ENGINE_VERSION}", "traceEngine=${com.fot.core.p23.v3.EngineVersions.COORDINATOR}",
                "model=NOT_CONFIGURED; deterministic engines used", "simulationOnly=true", "realMoneyExecution=false",
            ),
            limitations = configLimitations, runCardReference = "runcard:${card.cardHash}", runCard = card,
            runCardStored = cardStored, memoryReferences = memoryReferences, memoryOutcome = memoryOutcome,
            trace = trace, cycleStateHistory = stateMachine.history(), timeline = timeline,
            hypothesesForNextCycle = nextQuestions, autoPromotionApplied = false, realMoneyExecution = false,
            promotionGateReport = promotionGateReport,
            isSynthetic = series.isSynthetic, status = when {
                targetTerminal == CycleState.ABSTAINED -> "ABSTAINED"
                card.status == "COMPLETED" -> "COMPLETED"
                else -> "PARTIAL"
            }, finalCycleState = stateMachine.state,
        )
        facade.recordAgentActivity("V4 cycle $cycleId on ${series.symbol} ${series.timeframe.label}: ${decision.name} (risk=${riskEvaluation.state.name}, critic=${criticReport.verdict.name}, memory=$memoryOutcome)")
        return report
    }

    private fun write(sm: CycleStateMachine, next: CycleState, reason: String) {
        check(sm.transition(next, reason)) { "Invalid V4 cycle transition ${sm.state} -> $next: $reason" }
    }

    /**
     * Fail-closed path for unusable market data. It still records a Run Card, memory limitation,
     * 9 specialist statuses, provenance evidence and a full 20-layer V3 trace.
     */
    private fun finishDataQualityAbstain(
        series: MarketSeries, request: V4CycleRequest, started: Long, seq: Long, cycleId: String, traceId: String,
        stateMachine: CycleStateMachine, dataset: com.fot.core.p23.marketdata.CanonicalDataset,
        quality: DataQualityState, datasetFingerprint: String, configHash: String, question: String,
        legacyHypothesis: Hypothesis?, baseStrategy: com.fot.core.strategy.model.StrategyDefinition,
        regime: RegimeAssessmentV4, observationsList: List<String>, qualityEvidence: EvidenceItem,
        warnings: MutableList<String>, limitations: MutableList<String>, toolInvocations: MutableList<V4ToolInvocationSummary>,
        toolAuditIdsByAgent: Map<String, MutableList<String>>, makeSpecialist: (String, SpecialistStatus, String, String?, Map<String, String>, List<String>, List<String>, String?, List<String>, String?) -> SpecialistReport,
        callTool: (String, String, Map<String, String>, Set<String>) -> ToolResult, skillFor: (String) -> AgentSkill,
    ): V4CycleReport {
        check(stateMachine.transition(CycleState.ANALYZING, "Data quality failed; analysis replaced by fail-closed abstain"))
        val qualityReport = dataset.qualityReport
        val riskDecision = facade.evaluateV4PaperRiskSnapshot(series.symbol, Direction.NEUTRAL, null, null, null, series = series, atMs = started)
        val baseRiskEval = riskDecision.evaluation
        val riskContext: RiskContext? = riskDecision.snapshot.context
        val policy = RiskPolicyConfig()
        val riskAudit = riskDecision.audit
        val riskEvaluation = baseRiskEval.risk
        // Ensure state machine still visits critic/risk/decision states in order before persistence.
        check(stateMachine.transition(CycleState.CRITIC_REVIEW, "Critic not run: data quality gate failed; abstain"))
        val criticReport = CriticReportV4(
            criticId = "critic-not-run-$cycleId", proposalId = legacyHypothesis?.id ?: "no-hypothesis",
            verdict = CriticVerdictV4.INCONCLUSIVE,
            supportingEvidence = emptyList(),
            counterEvidence = listOf("Data quality gate failed: quality=${quality.name}, stale=${qualityReport.stale}, invalidValues=${qualityReport.invalidValueCount}."),
            detectedBiases = listOf("DATA_QUALITY_BLOCKED"),
            missingEvidence = qualityReport.issues.ifEmpty { listOf("Usable, fresh, valid data required.") },
            failureScenarios = listOf("Any conclusion on stale/invalid/synthetic-unusable data would be unsupported."),
            robustnessConcerns = listOf("No analysis or experiment was run on unusable data."),
            recommendation = "Do not enter. Resolve data-quality issues and rerun the V4 cycle.",
            unresolvedQuestions = listOf("Are data gaps/duplicates/staleness resolved for ${series.symbol} ${series.timeframe.label}?"),
            evidenceRefs = listOf("evidence:${qualityEvidence.evidenceId}"),
            independentDeterministic = true, usedExternalModel = false, productionApprovalGranted = false, timestampMs = nowMs(),
        )
        val conflictResolution = ConflictResolutionReport(
            conflictingOpinions = emptyList(), underlyingEvidenceIds = listOf(qualityEvidence.evidenceId),
            dataQualityComparison = "quality=${quality.name}; stale=${qualityReport.stale}; invalid=${qualityReport.invalidValueCount}",
            timestampComparison = "No directional opinions generated on unusable data.",
            sourceReliabilityComparison = "Not evaluated.", timeframeCompatibility = "Not evaluated.",
            conflictCause = "NO_CONFLICT", materialConflict = false, resolution = "ABSTAIN",
            rationale = "Data quality gate failed before specialist opinions; abstain without analysis.", resolvedAtMs = nowMs(),
        )
        check(stateMachine.transition(CycleState.RISK_REVIEW, "Risk context evaluated for audit only; no entry possible"))
        val decision = CycleDecision.ABSTAIN
        val decisionReason = "Data quality state $quality is not usable for decisions (stale=${qualityReport.stale}, invalidValues=${qualityReport.invalidValueCount}). Unknown/invalid data is never treated as valid."
        check(stateMachine.transition(CycleState.DECIDED, "Choose ABSTAIN under failed data quality"))
        val evidenceList = listOf(
            qualityEvidence,
            EvidenceItem(
                evidenceId = "risk-1", sourceEngine = "Deterministic RiskEngine + V4RiskContextResolver",
                sourceVersion = "${riskEvaluation.policyVersion} / ${V4RiskContextResolver.SOURCE}",
                eventTimestampMs = dataset.candles.lastOrNull()?.let { it.openTimeEpochMs + series.timeframe.minutes * 60_000L } ?: started,
                confirmationTimestampMs = nowMs(), dataWindow = "point-in-time risk inputs; paper session summary",
                timeframe = series.timeframe.label, symbol = series.symbol,
                qualityState = if (riskContext?.feedStatus == "SYNTHETIC") DataQualityState.SYNTHETIC else quality,
                provenance = riskAudit.contextSource,
                supportingValue = "finalState=${riskEvaluation.state.name}; missing=${baseRiskEval.missingEvidence.joinToString(",").ifBlank { "none" }}",
                invalidationCondition = "Re-evaluated every cycle.",
                evidenceType = if (riskEvaluation.state == RiskState.PASS) EvidenceType.CONTEXTUAL else EvidenceType.MISSING,
            ),
        )
        val specialistReports = AgentSkills.all.map { skill ->
            when (skill.id) {
                "data_quality_analyst" -> makeSpecialist(
                    skill.id, SpecialistStatus.FAILED,
                    "Data quality gate failed: quality=${quality.name}, stale=${qualityReport.stale}, invalidValues=${qualityReport.invalidValueCount}, issues=${qualityReport.issues.joinToString("; ").ifBlank { "none" }}.",
                    quality.name,
                    mapOf("quality" to quality.name, "stale" to qualityReport.stale.toString(), "invalidValues" to qualityReport.invalidValueCount.toString()),
                    qualityReport.issues, listOf("dq-1"), "DATA_QUALITY_GATE_FAILED",
                    listOf("Fail-closed: no analysis or experiment on unusable data."), null,
                )
                "risk_analyst" -> makeSpecialist(
                    skill.id, SpecialistStatus.COMPLETED,
                    "Risk evaluated for audit only: state=${riskEvaluation.state.name}; no paper entry possible because decision=ABSTAIN.",
                    riskEvaluation.state.name, mapOf("riskState" to riskEvaluation.state.name),
                    riskEvaluation.warnings, listOf("risk-1"), null,
                    listOf("Risk Engine remains final authority."), null,
                )
                else -> makeSpecialist(
                    skill.id, SpecialistStatus.SKIPPED,
                    "", null, emptyMap(), emptyList(), listOf("dq-1"), "SKIPPED_DATA_QUALITY_GATE",
                    listOf("Not executed: data quality gate failed; no idle 'thinking' claimed."), null,
                )
            }
        }
        val calibrationDecision = CalibrationGate.probability(null, null)
        val uncertainty = listOf(
            "Data quality state $quality is unusable; no market conclusion possible.",
            "No experiment was executed; absence of experiment is not support.",
            "Risk state=${riskEvaluation.state.name}; missing=${baseRiskEval.missingEvidence.joinToString(",").ifBlank { "none" }}.",
            "External AI provider NOT CONFIGURED or not used; model confidence and probability are null.",
        )
        val confidence = ConfidenceDimensionsV4(
            dataQuality = when (quality) { DataQualityState.VALID -> 1.0; DataQualityState.SYNTHETIC -> 0.7; DataQualityState.DELAYED -> 0.5; DataQualityState.STALE -> 0.25; else -> 0.0 },
            patternDetection = null, regime = regime.confidence, setupQuality = null, modelConfidence = null,
            researchEvidenceStrength = "INSUFFICIENT", estimatedProbability = calibrationDecision.probability,
            estimatedProbabilityNote = calibrationDecision.reason, riskStatus = riskEvaluation.state,
            dataQualityState = quality, combinedScore = null, uncertaintyNotes = uncertainty,
        )
        val finished = nowMs()
        val limitationsList = (limitations + qualityReport.issues + listOf(
            "Data-quality abstain: no experiment, no market-edge claim, no promotion.",
            "Synthetic or invalid/stale data is never live evidence.",
        )).distinct()
        val metricsForCard = mapOf(
            "risk.state" to riskEvaluation.state.name, "risk.auditId" to riskAudit.evaluationId,
            "v4.cycleId" to cycleId, "v4.traceId" to traceId, "v4.decision" to decision.name,
            "v4.finalState" to CycleState.ABSTAINED.name, "v4.autoPromotionApplied" to "false",
            "v4.realMoneyExecution" to "false", "v4.estimatedProbability" to "null", "v4.combinedScore" to "null",
            "action" to "ABSTAIN", "v4.specialists.executed" to "2", "v4.specialists.skipped" to "7",
        )
        val card = RunCardBuilder.build(
            RunCardInput(
                runId = "v4-${Hashing.sha256("abstain|$cycleId|$datasetFingerprint|$configHash|$started").take(12)}",
                researchQuestion = question, datasetFingerprint = datasetFingerprint,
                instrument = series.symbol, timeframe = series.timeframe.label,
                dataSourceIdentity = "${dataset.providerId} · ${dataset.feedId} · ${series.feedLabel} | ${if (dataset.isSynthetic) "SYNTHETIC_DEMO" else "QUALITY_FAILED"}",
                strategyVersion = "${baseStrategy.id}@${baseStrategy.version}", templateVersion = "$templateId@$templateVersion",
                engineVersion = "${SharedExecutionResult.ENGINE_VERSION} / FOT-V4-cycle/1",
                modelIdentity = "NOT_CONFIGURED (deterministic FOT engines used)",
                configurationHash = configHash,
                costsAndAssumptions = "Not evaluated for entry: data-quality gate failed. Risk context source=${riskAudit.contextSource}.",
                startedAtMs = started, finishedAtMs = finished, resultMetrics = metricsForCard,
                errors = qualityReport.issues, warnings = warnings.toList(),
                reproducibilityInfo = "dataset=${datasetFingerprint.take(16)}; config=${configHash.take(16)}; status=ABSTAINED_DATA_QUALITY; trace=$traceId",
                status = "INCOMPLETE", syntheticResearchOnly = series.isSynthetic,
                datasetId = DatasetProvenance.fromSeries(series, datasetFingerprint).datasetId,
                fingerprintVersion = if (datasetFingerprint.startsWith(DatasetFingerprint.V2_PREFIX)) 2 else 1,
                licence = DatasetProvenance.fromSeries(series, datasetFingerprint).licence,
            ),
        )
        val cardStored = facade.recordRunCard(card)
        val memoryResult = facade.recordMemory(
            runId = card.runId, category = ResearchMemoryCategory.KNOWN_DATA_LIMITATION,
            statement = "V4 cycle $cycleId abstained at data quality: $decisionReason No experiment or edge claim was produced.",
            evidenceRefs = listOf("runcard:${card.cardHash}", "trace:$traceId", "riskAudit:${riskAudit.evaluationId}").filter { it.isNotBlank() },
            limitations = qualityReport.issues.ifEmpty { listOf("Data quality gate failed.") },
            uncertaintyNote = "No decision possible on low-quality/unknown data; risk=${riskEvaluation.state.name}.",
            recordedAtMs = finished, runCardReferences = listOf("runcard:${card.cardHash}"),
            datasetFingerprint = datasetFingerprint, strategyVersion = "${baseStrategy.id}@${baseStrategy.version}",
            regime = regime.primary.name, symbol = series.symbol, timeframe = series.timeframe.label,
            qualityState = quality.name,
            invalidationConditions = listOf("Invalidate when data quality becomes valid/fresh and cycle reruns."),
            verificationState = "KNOWN_LIMITATION",
        )
        val memoryOutcome = when (memoryResult) {
            is MemoryRecordResult.Recorded -> "${memoryResult.entry.category.name}:${memoryResult.entry.id}"
            is MemoryRecordResult.Rejected -> "NOT_RECORDED:${memoryResult.code}"
        }
        val memoryRefs = when (memoryResult) {
            is MemoryRecordResult.Recorded -> listOf("memory:${memoryResult.entry.id}", "runcard:${card.cardHash}")
            is MemoryRecordResult.Rejected -> listOf("runcard:${card.cardHash}")
        }
        val reasoning = ReasoningCore.buildRecord(
            question = question, hypothesisStatement = null, evidence = evidenceList, specialistReports = specialistReports,
            experimentSummary = "No experiment executed: data quality gate failed.", criticReport = criticReport,
            riskState = riskEvaluation.state, riskReasons = riskEvaluation.reasons, decision = decision,
            decisionReason = decisionReason, conflict = conflictResolution, memoryOutcome = memoryOutcome,
            alternativeExplanation = "Any conclusion would be unsupported because data quality is unusable.",
            nextQuestions = listOf("Resolve data quality issues for ${series.symbol} ${series.timeframe.label} before research."),
            startedAtMs = started, finishedAtMs = finished, nowMs = nowMs,
        )
        write(stateMachine, CycleState.PERSISTING, "Persist abstain Run Card, memory limitation and trace")
        val afterPersist = nowMs()
        check(stateMachine.transition(CycleState.ABSTAINED, "Cycle finished: data-quality abstain"))
        val timeline = buildList {
            stateMachine.history().forEach { t -> add(TimelineEventV4(t.atMs, "STATE", "${t.from.name} -> ${t.to.name}", t.reason, t.to.name)) }
            toolInvocations.forEach { t -> add(TimelineEventV4(t.atMs, "TOOL", "${t.toolName} by ${t.agentId}", "${if (t.ok) "OK" else "FAILED"}: ${t.outcome}", if (t.ok) "COMPLETED" else "FAILED")) }
            add(TimelineEventV4(finished, "RISK", "Risk state ${riskEvaluation.state.name}", riskEvaluation.reasons.joinToString("; ").ifBlank { "Audit only; no entry." }.take(200), riskEvaluation.state.name))
            add(TimelineEventV4(finished, "DECISION", "Decision ABSTAIN", decisionReason.take(220), decision.name))
            add(TimelineEventV4(finished, "MEMORY", "Memory KNOWN_DATA_LIMITATION", memoryOutcome, ResearchMemoryCategory.KNOWN_DATA_LIMITATION.name))
        }.sortedBy { it.atMs }
        val emptyReplayDataset = InstitutionalReplayDataset(
            series = series, symbol = series.symbol,
            marketType = if (series.symbol.uppercase().startsWith("BTC") || series.symbol.uppercase().startsWith("ETH")) QuantMarketType.CRYPTO else QuantMarketType.FOREX,
            quantTimeframe = quantTimeframeFor(series.timeframe, QuantTimeframe.H1),
            tickSize = BigDecimal.valueOf(SimulationRiskContextModel.specFor(series.symbol.uppercase())?.tickSize ?: 0.00001),
            sessionDefinition = SessionCalendar.CRYPTO_UTC_24H,
            dataNotes = listOf("Data quality failed; replay not executed."),
        )
        val fallbackStep = ReplayStepReport(
            index = series.candles.lastIndex.coerceAtLeast(0),
            asOfMs = series.candles.lastOrNull()?.let { it.openTimeEpochMs + series.timeframe.minutes * 60_000L } ?: started,
            quantTimeframe = emptyReplayDataset.quantTimeframe, profileA = null, adaptiveProfile = null, profileB = null,
            confluence = null, footprint = null, orderFlow = null, bigTrade = null,
            structure = com.fot.core.p23.quant.MarketStructureAdapter.snapshot(emptyList(), series.symbol, series.timeframe.label),
            dom = null, heatmap = null, decision = null, timeSales = null,
            dataModeNotes = listOf("Data quality gate failed; no replay or analysis executed."), lookAheadGuard = true,
        )
        val trace = IntelligenceCoordinator.buildTrace(
            dataset = emptyReplayDataset, step = fallbackStep, decision = null, memoryCount = facade.researchMemory().size,
            externalAiConfigured = facade.gatewayConfigured, researchVerdict = null,
            researchEvidence = "ABSTAINED_DATA_QUALITY", traceIdOverride = traceId,
            startedAtMs = started, finishedAtMs = nowMs(), datasetFingerprint = datasetFingerprint,
            strategyVersion = "${baseStrategy.id}@${baseStrategy.version}", configurationHash = configHash,
            runCardReference = "runcard:${card.cardHash}", toolAuditRefs = toolInvocations.map { it.auditId }.distinct(),
            memoryReferences = memoryRefs, riskEvaluationRef = riskAudit.evaluationId, riskAuditState = riskAudit.finalState,
            inputReferences = listOf("evidence:${evidenceList.size}", "dataset:$datasetFingerprint"),
            outputReferences = listOf("decision:ABSTAIN", "runCard:${card.runId}"),
            extraWarnings = (warnings + qualityReport.issues).distinct(),
            skippedLayers = mapOf(
                IntelligenceLayer.MARKET_INTELLIGENCE to "Data quality gate failed",
                IntelligenceLayer.MARKET_STRUCTURE_INTELLIGENCE to "Data quality gate failed",
                IntelligenceLayer.VOLUME_PROFILE_INTELLIGENCE to "Data quality gate failed",
                IntelligenceLayer.FOOTPRINT_INTELLIGENCE to "Data quality gate failed",
                IntelligenceLayer.BIG_TRADE_INTELLIGENCE to "Data quality gate failed",
                IntelligenceLayer.ORDER_FLOW_INTELLIGENCE to "Data quality gate failed",
                IntelligenceLayer.LIQUIDITY_INTELLIGENCE to "Data quality gate failed",
                IntelligenceLayer.STRATEGY_INTELLIGENCE to "Data quality gate failed",
                IntelligenceLayer.SIGNAL_PROVIDER to "Data quality gate failed",
                IntelligenceLayer.PAPER_TRADING to "No paper request on data-quality abstain",
            ),
        )
        return V4CycleReport(
            cycleId = cycleId, traceId = trace.traceId, startedAtMs = started, completedAtMs = nowMs(),
            symbol = series.symbol, timeframe = series.timeframe.label,
            market = if (series.symbol.uppercase().startsWith("BTC") || series.symbol.uppercase().startsWith("ETH")) "CRYPTO" else "FOREX",
            marketSession = "Not evaluated: data quality gate failed", datasetFingerprint = datasetFingerprint,
            dataSource = "${dataset.providerId} · ${dataset.feedId} · ${dataset.provenance.sourceRef} · QUALITY_FAILED",
            dataQuality = quality, regime = regime, marketContext = null, profileSnapshot = null, orderFlowSnapshot = null,
            observations = observationsList, evidence = evidenceList, reasoning = reasoning,
            conflictResolution = conflictResolution, hypotheses = emptyList(), activeHypothesis = null,
            legacyHypothesisId = legacyHypothesis?.id, specialistReports = specialistReports,
            toolCapabilities = facade.toolCapabilities(), toolInvocations = toolInvocations,
            experimentSpec = null, experimentSpecValidation = null, experimentMetrics = null,
            experimentVerdict = null, experimentSummary = "No experiment executed: data quality gate failed.",
            experimentErrors = listOf("DATA_QUALITY_GATE_FAILED"), backtest = null, criticReport = criticReport,
            riskEvaluation = riskEvaluation, riskAudit = riskAudit, confidence = confidence,
            decision = decision, decisionReason = decisionReason, institutionalStrategy = null,
            simulatedPaperEntryRequested = false, paperEntryToolOutcome = null,
            uncertainty = uncertainty, warnings = (warnings + "Run card stored=$cardStored").distinct(),
            provenance = listOf("${dataset.providerId}/${dataset.feedId}/${dataset.provenance.sourceRef}", "quality=${quality.name}", "simulationOnly=true", "realMoneyExecution=false"),
            limitations = limitationsList, runCardReference = "runcard:${card.cardHash}", runCard = card,
            runCardStored = cardStored, memoryReferences = memoryRefs, memoryOutcome = memoryOutcome,
            trace = trace, cycleStateHistory = stateMachine.history(), timeline = timeline,
            hypothesesForNextCycle = listOf("Resolve data-quality issues for ${series.symbol} ${series.timeframe.label} before research."),
            autoPromotionApplied = false, realMoneyExecution = false, isSynthetic = series.isSynthetic,
            status = "ABSTAINED", finalCycleState = stateMachine.state,
            promotionGateReport = V4PromotionGateEvaluator.evaluate(
                PromotionEvidence(
                    dataFingerprint = datasetFingerprint, dataQualityState = quality, isSynthetic = dataset.isSynthetic,
                    dataProvenance = dataset.provenance.sourceRef, dataIssues = qualityReport.issues,
                    critic = criticReport, riskAudit = riskAudit, humanApproval = null,
                    strategyId = baseStrategy.id, strategyVersion = baseStrategy.version,
                ),
                evaluatedAtMs = nowMs(),
            ),
        )
    }
}
