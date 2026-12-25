package com.fot.core.p23.agent

import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.autonomous.execution.DatasetProvenance
import com.fot.core.autonomous.ai.AdversarialCriticEngine
import com.fot.core.autonomous.ai.CriticProposal
import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.autonomous.ai.RiskInput
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.BarRules
import com.fot.core.autonomous.execution.RegimeClassifier
import com.fot.core.common.noted
import com.fot.core.model.AssetClass
import com.fot.core.p23.agent.knowledge.ContextSimilarity
import com.fot.core.p23.agent.knowledge.KnowledgeApplicabilityService
import com.fot.core.p23.agent.knowledge.MarketContextFingerprints
import com.fot.core.autonomous.execution.SharedExecutionResult
import com.fot.core.autonomous.execution.SharedStrategyEvaluator
import com.fot.core.autonomous.orchestration.AutonomousOrchestrator
import com.fot.core.autonomous.research.Hypothesis
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Direction
import com.fot.core.p23.P23Facade
import com.fot.core.p23.ai.AiTaskKind
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.marketdata.usableForSimulation
import com.fot.core.p23.quant.AdaptiveProfileConfig
import com.fot.core.p23.quant.FootprintSettingsLibrary
import com.fot.core.p23.quant.InstitutionalReplayDataset
import com.fot.core.p23.quant.InstitutionalReplayEngine
import com.fot.core.p23.quant.ProfileConfig
import com.fot.core.p23.quant.QuantMarketType
import com.fot.core.p23.quant.QuantTimeframe
import com.fot.core.p23.quant.SessionCalendar
import com.fot.core.p23.quant.StrategyAction
import com.fot.core.p23.quant.StrategyDecision
import com.fot.core.p23.quant.quantTimeframeFor
import com.fot.core.p23.research.VectorBtAdapter
import com.fot.core.p23.risk.RiskContextEvaluator
import com.fot.core.p23.risk.RiskPolicyConfig
import com.fot.core.p23.risk.RiskRequest
import com.fot.core.p23.v4.OptimizationCancellation
import com.fot.core.p23.v4.ResearchLoopBudgets
import com.fot.core.p23.v4.V4AutonomousResearchLoop
import com.fot.core.p23.v4.V4CycleReport
import com.fot.core.p23.v4.V4CycleRequest
import com.fot.core.p23.v4.V4IntelligenceCoordinator
import com.fot.core.p23.v4.V4ResearchLoopReport
import kotlinx.serialization.Serializable

/**
 * Separate confidence dimensions. They are intentionally never merged into one number: there is
 * no combined score, and estimatedProbability is null unless calibrated (never in this phase).
 */
@Serializable
data class ConfidenceBreakdown(
    val modelConfidence: Double? = null,
    val modelConfidenceNote: String = "External AI model NOT CONFIGURED; no model confidence produced.",
    val patternDetectionConfidence: Double?,
    val setupQuality: Double?,
    val estimatedProbability: Double? = null,
    val estimatedProbabilityNote: String = "Uncalibrated; no probability estimate is computed.",
    val dataQuality: Double?,
    val dataQualityState: DataQualityState,
    val riskStatus: RiskState,
    val missingDataWarnings: List<String> = emptyList(),
    val uncertaintyNotes: List<String> = emptyList(),
    val combinedScore: Double? = null,
)

@Serializable
enum class MasterTraderAction {
    REQUEST_SIMULATED_PAPER_ENTRY,
    WAIT,
    ABSTAIN,
    HOLD_POSITION,
    REQUEST_SIMULATED_EXIT,
    REQUEST_SIMULATED_CANCEL,
}

@Serializable
data class InstitutionalStrategySummary(
    val decisionId: String,
    val strategyId: String,
    val strategyVersion: String,
    val action: String,
    val dominantScenario: String,
    val riskStatus: String,
    val riskReasons: List<String>,
    val evidence: List<String>,
    val counterEvidence: List<String>,
    val scenarioTitles: List<String>,
    val invalidation: String,
    val bigTradeMode: String,
    val profileConfiguration: String,
    val dataQuality: String,
    val confidence: Double,
    val dataQualityNotes: List<String>,
)

@Serializable
data class MasterTraderCycleReport(
    val cycleId: String,
    val startedAtMs: Long,
    val finishedAtMs: Long,
    val symbol: String,
    val timeframe: String,
    val dataQuality: DataQualityState,
    val dataQualityIssues: List<String>,
    val regime: String,
    val observationCount: Int,
    val toolsInvoked: List<String>,
    val hypothesisId: String?,
    val researchQuestion: String,
    val experimentVerdict: String?,
    val criticVerdict: String?,
    val criticSummary: String,
    val confidence: ConfidenceBreakdown,
    val risk: com.fot.core.autonomous.ai.RiskEvaluation,
    val action: MasterTraderAction,
    val actionReason: String,
    val simulatedOnly: Boolean = true,
    val runCard: ResearchRunCard,
    val memoryOutcome: String,
    val newHypothesisSuggestions: List<String>,
    val warnings: List<String>,
    val status: String,
    val institutionalStrategy: InstitutionalStrategySummary? = null,
    /**
     * V5 R06: applicable historical knowledge cited as evidence, ranked by context similarity (not
     * a probability). Queried after the Risk Engine verdict and action are fixed; it changes neither.
     */
    val knowledgeCitations: List<String> = emptyList(),
    /** NOT_CONNECTED, NONE_APPLICABLE, CITED or UNAVAILABLE (service failure). */
    val knowledgeStatus: String = "NOT_CONNECTED",
)

/**
 * Autonomous Master Trader cycle wired to existing FOT engines:
 * observe -> validate data -> structure/regime -> tools -> hypotheses -> experiment -> critic ->
 * separate confidences -> deterministic Risk Engine -> simulated decision -> Run Card -> research
 * memory -> next hypotheses. The Risk Engine has final veto and no real order capability exists.
 */
class MasterTraderOrchestrator(
    private val facade: P23Facade,
    private val orchestrator: AutonomousOrchestrator,
    private val nowMs: () -> Long = { 0L },
    private val paperTradingEnabled: () -> Boolean = { true },
    private val templateId: String = "builtin.quant_flow",
    private val templateVersion: String = "v1",
    private val criticGateEnabled: Boolean = true,
    /** V5 R06: optional knowledge applicability service; null = not connected. */
    private val knowledge: KnowledgeApplicabilityService? = null,
) {
    var latestReport: MasterTraderCycleReport? = null
        private set

    /** V4 coordinator layered over this same Master Trader; no duplicate Master Trader is created. */
    private val v4Coordinator = V4IntelligenceCoordinator(
        facade = facade,
        orchestrator = orchestrator,
        nowMs = nowMs,
        paperTradingEnabled = paperTradingEnabled,
        templateId = templateId,
        templateVersion = templateVersion,
        criticGateEnabled = criticGateEnabled,
    )
    var latestV4Report: V4CycleReport? = null
        private set
    var latestV4LoopReport: V4ResearchLoopReport? = null
        private set

    /** Runs one V4 institutional intelligence cycle. Real-money execution is prohibited. */
    fun runV4Cycle(series: MarketSeries, request: V4CycleRequest = V4CycleRequest()): V4CycleReport {
        val report = v4Coordinator.run(series, request)
        latestV4Report = report
        return report
    }

    /** Runs a bounded autonomous research loop over existing queued hypotheses. No promotion or live order. */
    fun runV4BoundedResearchLoop(
        series: MarketSeries,
        budgets: ResearchLoopBudgets = ResearchLoopBudgets(),
        cancellation: OptimizationCancellation = OptimizationCancellation(),
    ): V4ResearchLoopReport {
        val report = V4AutonomousResearchLoop.run(series, orchestrator, facade, budgets, cancellation, nowMs)
        latestV4LoopReport = report
        return report
    }

    fun runCycle(series: MarketSeries, researchQuestion: String? = null): MasterTraderCycleReport {
        val started = nowMs()
        val warnings = ArrayList<String>()
        val toolsInvoked = ArrayList<String>()
        val dataset = facade.validateSeries(series, started)
        val quality = dataset.quality
        val qualityReport = dataset.qualityReport
        val baseStrategy = ResearchStrategyFactory.baseTrend()
        val hypothesesBefore = orchestrator.hypothesisQueue()
        val hypothesis: Hypothesis? = hypothesesBefore.firstOrNull() ?: runCatching {
            orchestrator.seedHypothesisQueue(started).firstOrNull()
        }.noted("First hypotheses of the assessment").getOrNull()
        val question = researchQuestion?.takeIf { it.isNotBlank() } ?: hypothesis?.researchQuestion ?: "Autonomous assessment of ${series.symbol} ${series.timeframe.label}"

        val dataQualityScore = when (quality) {
            DataQualityState.VALID -> 1.0
            DataQualityState.SYNTHETIC -> 0.7
            DataQualityState.DELAYED -> 0.5
            DataQualityState.STALE -> 0.25
            else -> 0.0
        }

        // Tool call: typed, permission-checked market snapshot (Data Quality Analyst).
        val snapshotTool = facade.invokeTool(
            AgentToolCall(
                toolName = "GetMarketSnapshot",
                agentId = "data_quality_analyst",
                input = mapOf("symbol" to series.symbol, "timeframe" to series.timeframe.label),
                requestedAtMs = started,
            ),
            ToolExecutionContext(
                permissions = setOf(ToolPermission.MARKET_DATA_READ),
                nowMs = started,
                dataSources = setOf(if (series.isSynthetic) "synthetic-demo" else "historical"),
                enforceAgentAllowlist = true,
            ),
        )
        toolsInvoked.add("GetMarketSnapshot:${if (snapshotTool is ToolResult.Success) "OK" else "DENIED"}")

        val observation = runCatching { orchestrator.observeSeries(series, nowMs = started) }.noted("Observation of the market").getOrNull()
        if (observation == null) warnings.add("Market observation failed; regime unknown.")
        val regimes = runCatching { RegimeClassifier.classifySeries(series.candles) }.noted("State of the market").getOrNull().orEmpty()
        val regime = regimes.lastOrNull() ?: RegimeClassifier.UNKNOWN
        val patternConfidence = observation?.observations
            ?.filter { it.category == com.fot.core.autonomous.observer.ObservationCategory.REGIME || it.category == com.fot.core.autonomous.observer.ObservationCategory.STRUCTURE }
            ?.maxOfOrNull { it.confidence }?.coerceIn(0.0, 1.0)

        val usable = quality.usableForSimulation() && !qualityReport.stale && qualityReport.invalidValueCount == 0
        if (!usable) {
            return finishAbstain(series, started, question, dataset, hypothesis, null, null, "Data quality state $quality is not usable for decisions. Unknown or invalid data is never treated as valid.", patternConfidence, dataQualityScore, warnings, toolsInvoked, regimes)
        }
        val riskContext = facade.riskContextFor(series.symbol, series, started)
        val baseRisk = facade.evaluatePaperRisk(
            symbol = series.symbol,
            direction = Direction.NEUTRAL,
            entry = null,
            stopLoss = null,
            takeProfit = null,
            series = series,
            atMs = started,
        ).risk

        // Run one bounded experiment through the existing Hypothesis Engine.
        var experimentVerdict: String? = null
        var experimentSummary: String = "No hypothesis available."
        var recordMetrics: Map<String, Double> = emptyMap()
        var reproducibleRef: String = "none"
        var experimentErrors: List<String> = emptyList()
        if (hypothesis != null) {
            val outcome = runCatching { orchestrator.runHypothesis(hypothesis, series, nowMs = started) }.noted("Experiment of a hypothesis").getOrNull()
            if (outcome != null) {
                experimentVerdict = outcome.record.verdict
                experimentSummary = outcome.record.summary
                recordMetrics = outcome.record.metrics
                reproducibleRef = outcome.record.reproducibleRef
                if (outcome.record.verdict == "INCONCLUSIVE") warnings.add("Hypothesis ${hypothesis.id} experiment was INCONCLUSIVE.")
            } else {
                experimentErrors = listOf("Hypothesis engine failed to execute ${hypothesis.id}.")
                warnings.add(experimentErrors.first())
            }
        }

        // Independent deterministic critic on the experiment evidence.
        val criticProposal = CriticProposal(
            proposalId = hypothesis?.id ?: "no-hypothesis",
            subject = "${baseStrategy.id}@${baseStrategy.version} on ${series.symbol} ${series.timeframe.label}",
            hypothesisVerdict = experimentVerdict ?: "INCONCLUSIVE",
            fullPeriodExpectancyR = recordMetrics["candidate.expectancyR"],
            oosTestWindows = (recordMetrics["candidate.oos.testWindows"] ?: 0.0).toInt(),
            oosTestTrades = (recordMetrics["candidate.oos.trades"] ?: 0.0).toInt(),
            oosExpectancyR = recordMetrics["candidate.oos.expectancyR"],
            oosProfitFactor = recordMetrics["candidate.oos.profitFactor"],
            oosMaxDrawdownPct = recordMetrics["candidate.oos.maxDrawdownPct"],
            maxDrawdownConstraintPct = 30.0,
            overfitWarning = true,
            lookAheadGuard = true,
            costsModelled = true,
            alternativeExplanations = listOf("Synthetic single-seed data may produce noise; regime or sampling effects may explain results."),
            evidenceRefs = listOfNotNull(hypothesis?.id, reproducibleRef).ifEmpty { listOf("none") },
            riskReviewState = baseRisk.state.name,
        )
        val critic = AdversarialCriticEngine.review(criticProposal)

        // P2.3.1 institutional adaptive strategy: Dual-HVN + Footprint/Order Flow + Big Trade +
        // structure + deterministic Risk Engine. Point-in-time at the last closed bar; no trades or
        // order-book snapshots exist for OHLCV series, so modes stay honestly unavailable/proxy.
        val institutionalDecision: StrategyDecision? = runCatching {
            val upperSymbol = series.symbol.uppercase()
            val marketType = if (upperSymbol.startsWith("BTC") || upperSymbol.startsWith("ETH")) QuantMarketType.CRYPTO else QuantMarketType.FOREX
            val tick = riskContext?.instrument?.tickSize?.takeIf { it.isFinite() && it > 0.0 }
            val tickBd = java.math.BigDecimal.valueOf(tick ?: 0.00001).stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }
            val profile = ProfileConfig()
            val ds = InstitutionalReplayDataset(
                series = series, symbol = series.symbol, marketType = marketType,
                quantTimeframe = quantTimeframeFor(series.timeframe, QuantTimeframe.H1), tickSize = tickBd,
                sessionDefinition = if (marketType == QuantMarketType.CRYPTO) SessionCalendar.CRYPTO_UTC_24H else SessionCalendar.FOREX_LONDON,
                profileConfig = profile, adaptiveConfig = AdaptiveProfileConfig(profile = profile),
                footprintSettings = FootprintSettingsLibrary.forMarket(marketType, tickBd),
                trades = emptyList(), bookSnapshots = emptyList(),
                dataNotes = listOf("MasterTrader inputs are OHLCV bars only; no trade events or order-book snapshots supplied."),
            )
            InstitutionalReplayEngine.replayStep(ds, series.candles.lastIndex.coerceAtLeast(0)).decision
        }.noted("Replay step of the assessment").getOrNull()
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
        if (institutionalDecision == null) warnings.add("Institutional adaptive strategy returned no decision; paper entry is withheld (fail-closed).")
        else if (institutionalDecision.action != StrategyAction.ENTER_PAPER) warnings.add("Institutional adaptive strategy action is ${institutionalDecision.action.name}; paper entry is withheld.")

        // Candidate setup from the shared causal strategy evaluator on the last closed bar.
        val signals = runCatching { SharedStrategyEvaluator.evaluateSeries(baseStrategy, series.candles) }.noted("Signals of the assessed strategy").getOrNull().orEmpty()
        val lastSignal = signals.lastOrNull()
        val rawEntryPrice = series.candles.lastOrNull()?.close
        val tickStep = riskContext?.instrument?.tickSize?.takeIf { it.isFinite() && it > 0.0 }
        fun align(price: Double): Double = if (tickStep != null) RiskContextEvaluator.alignToStep(price, tickStep) else price
        val entryPrice = rawEntryPrice?.let(::align)
        val direction = when {
            lastSignal?.longEntry == true -> Direction.LONG
            lastSignal?.shortEntry == true -> Direction.SHORT
            else -> null
        }
        // The same rules as in every test, so that the levels here are the ones that were tested.
        val levels = BarRules(baseStrategy, ExecutionCosts(), PositionManagement(), { series.candles }) { period ->
            runCatching { IndicatorRegistry.compute("atr", IndicatorInput(series.candles, mapOf("period" to period.toDouble())))?.output("atr") }.noted("ATR for stop and target").getOrNull().orEmpty()
        }
        val stop = if (direction != null && entryPrice != null) levels.stop(direction, entryPrice, series.candles.lastIndex)?.let(::align) else null
        val target = if (direction != null && entryPrice != null && stop != null) levels.target(direction, entryPrice, stop, series.candles.lastIndex)?.let(::align) else null

        val policy = RiskPolicyConfig().let { base ->
            base.copy(maxRiskPerTradePct = minOf(baseStrategy.riskRequirements.maxRiskPerTradePercent, base.maxRiskPerTradePct))
        }
        val riskEval = facade.evaluatePaperRisk(
            symbol = series.symbol,
            direction = direction ?: Direction.NEUTRAL,
            entry = entryPrice,
            stopLoss = stop,
            takeProfit = target,
            series = series,
            atMs = started,
            policy = policy,
        )
        val riskEvaluation: com.fot.core.autonomous.ai.RiskEvaluation = riskEval.risk
        val setupQuality: Double? = if (direction != null && entryPrice != null && stop != null && target != null) {
            (if (lastSignal?.regimePass == true) 0.6 else 0.3) + (if (critic.verdict == "PASS" || critic.verdict == "ACCEPTED") 0.2 else 0.0)
        } else null

        val uncertaintyNotes = buildList {
            add("OHLCV bars only; no tick-level or order-book execution evidence.")
            if (!riskEval.contextComplete) add("Risk context incomplete/blocked: missing=${riskEval.missingEvidence.joinToString(",")}; blockers=${riskEval.blockers.joinToString(";")}")
            add("Risk context source: ${riskEval.contextSource}")
            if (series.isSynthetic) add("Synthetic demo fixture data; never live evidence.")
            if (observation == null) add("Market observation unavailable; pattern confidence missing.")
            add("External AI model NOT CONFIGURED; model confidence is not available.")
            if (critic.blockingFailures.isNotEmpty()) add("Critic blocking failures: ${critic.blockingFailures.joinToString("; ")}")
        }
        val confidence = ConfidenceBreakdown(
            patternDetectionConfidence = patternConfidence,
            setupQuality = setupQuality,
            dataQuality = dataQualityScore,
            dataQualityState = quality,
            riskStatus = riskEvaluation.state,
            missingDataWarnings = (qualityReport.issues + observation?.missingDataWarnings.orEmpty()).distinct(),
            uncertaintyNotes = uncertaintyNotes,
            combinedScore = null,
        )

        // Deterministic Risk Engine veto always evaluated last before any simulated request.
        val action: MasterTraderAction
        val actionReason: String
        when {
            riskEvaluation.state != RiskState.PASS -> {
                action = if (riskEvaluation.state == RiskState.BLOCKED) MasterTraderAction.ABSTAIN else MasterTraderAction.WAIT
                actionReason = "Deterministic Risk Engine veto: state=${riskEvaluation.state.name}. ${riskEvaluation.reasons.joinToString("; ").take(300)}"
            }
            !paperTradingEnabled() -> {
                action = MasterTraderAction.WAIT
                actionReason = "Paper trading is disabled by user. Setup held without request."
            }
            criticGateEnabled && critic.blockingFailures.isNotEmpty() -> {
                action = MasterTraderAction.WAIT
                actionReason = "Independent critic has blocking failures; simulated entry withheld. ${critic.blockingFailures.joinToString("; ").take(300)}"
            }
            institutionalDecision == null || institutionalDecision.action != StrategyAction.ENTER_PAPER -> {
                action = MasterTraderAction.WAIT
                actionReason = "Institutional adaptive strategy gate: ${institutionalDecision?.action?.name ?: "NO_DECISION"}; risk ${institutionalDecision?.riskStatus?.name ?: "UNKNOWN"}. No paper entry without an institutional ENTER_PAPER decision. ${institutionalDecision?.riskReasons?.joinToString("; ")?.take(180).orEmpty()}"
            }
            direction == null || entryPrice == null || stop == null || target == null -> {
                action = MasterTraderAction.WAIT
                actionReason = "No current entry signal with valid ATR stop/target on the last closed bar."
            }
            else -> {
                action = MasterTraderAction.REQUEST_SIMULATED_PAPER_ENTRY
                actionReason = "Risk PASS and no blocking critic failure; simulated paper entry request issued (never a real order)."
            }
        }

        // V5 R06: cite applicable knowledge. Runs after the verdict and action are fixed, so it
        // cannot influence them; a service failure leaves the cycle running with "knowledge unavailable".
        val (knowledgeStatus, knowledgeCitations) = citeKnowledge(series, quality, riskContext?.instrument?.assetClass?.let { a -> AssetClass.entries.firstOrNull { it.name.equals(a, true) || it.label.equals(a, true) } }, warnings)

        // Permission-checked tool calls: risk policy read and (if entering) simulated paper request.
        val riskTool = facade.invokeTool(
            AgentToolCall("InspectRiskPolicy", "risk_analyst", emptyMap(), requestedAtMs = started),
            ToolExecutionContext(permissions = setOf(ToolPermission.RISK_READ), nowMs = started, enforceAgentAllowlist = true),
        )
        toolsInvoked.add("InspectRiskPolicy:${if (riskTool is ToolResult.Success) "OK" else "DENIED"}")
        if (action == MasterTraderAction.REQUEST_SIMULATED_PAPER_ENTRY && direction != null && entryPrice != null && stop != null && target != null) {
            val qty = com.fot.core.p23.risk.RiskContextEvaluator.orderQuantity(riskEvaluation.recommendedQuantity, riskContext?.instrument)
            val entryTool = facade.invokeTool(
                AgentToolCall(
                    toolName = "RequestPaperEntry",
                    agentId = "paper_trading_operator",
                    input = buildMap {
                        put("symbol", series.symbol)
                        put("direction", direction.name)
                        put("entry", entryPrice.toString())
                        put("stopLoss", stop.toString())
                        put("takeProfit", target.toString())
                        if (qty != null && qty > 0.0) put("quantity", qty.toString())
                    },
                    requestedAtMs = started,
                ),
                ToolExecutionContext(
                    permissions = setOf(ToolPermission.PAPER_REQUEST, ToolPermission.RISK_READ, ToolPermission.MARKET_DATA_READ),
                    nowMs = started,
                    dataSources = setOf(if (series.isSynthetic) "synthetic-demo" else "historical"),
                    enforceAgentAllowlist = true,
                ),
            )
            toolsInvoked.add("RequestPaperEntry:${if (entryTool is ToolResult.Success) "OK" else "DENIED"}")
        }

        // Backtest audit metrics for the run card (canonical FOT execution kernel).
        val backtest = runCatching {
            BacktestLabEngine.run(BacktestLabRequest(strategy = baseStrategy, series = series, generatedAtEpochMs = started))
        }.noted("Test run of the assessment").getOrNull()
        if (backtest == null || backtest.status != "OK") warnings.add("Backtest Lab audit run did not complete; run card metrics rely on hypothesis experiment only.")

        val finished = nowMs()
        val datasetFingerprint = dataset.qualityReport.provenance?.let { VectorBtAdapter.datasetFingerprint(series.candles, series.timeframe.minutes) } ?: VectorBtAdapter.datasetFingerprint(series.candles, series.timeframe.minutes)
        val config = VectorBtAdapter.toConfiguration(baseStrategy)
        val configHash = VectorBtAdapter.configurationHash(config, datasetFingerprint)
        val metricsForCard = LinkedHashMap<String, String>()
        recordMetrics.forEach { (k, v) -> metricsForCard[k] = v.toString() }
        backtest?.metrics?.let { m ->
            metricsForCard["fot.tradeCount"] = m.tradeCount.toString()
            metricsForCard["fot.expectancyR"] = m.expectancyR?.toString() ?: "null"
            metricsForCard["fot.maxDrawdownPct"] = m.maxDrawdownPct.toString()
            metricsForCard["fot.netReturnPct"] = m.netReturnPct.toString()
        }
        metricsForCard["risk.state"] = riskEvaluation.state.name
        metricsForCard["action"] = action.name
        metricsForCard["institutional.action"] = institutionalDecision?.action?.name ?: "ABSTAIN"
        metricsForCard["institutional.risk"] = institutionalDecision?.riskStatus?.name ?: "UNKNOWN"
        metricsForCard["institutional.bigTradeMode"] = institutionalDecision?.bigTradeMode?.name ?: "UNAVAILABLE_MODE"
        metricsForCard["institutional.version"] = institutionalDecision?.strategyVersion ?: "none"
        val card = RunCardBuilder.build(
            RunCardInput(
                runId = "mt-${Hashing.sha256("${series.symbol}|${series.timeframe.label}|$datasetFingerprint|$configHash|$started").take(12)}",
                researchQuestion = question,
                datasetFingerprint = datasetFingerprint,
                instrument = series.symbol,
                timeframe = series.timeframe.label,
                dataSourceIdentity = "${dataset.providerId} · ${dataset.feedId} · ${series.feedLabel}",
                strategyVersion = "${baseStrategy.id}@${baseStrategy.version}",
                templateVersion = "$templateId@$templateVersion",
                engineVersion = SharedExecutionResult.ENGINE_VERSION,
                modelIdentity = "NOT_CONFIGURED (deterministic FOT engines used)",
                configurationHash = configHash,
                costsAndAssumptions = (riskContext?.costModel?.let { "${it.source}: ${it.costs}" } ?: "Risk context cost model missing; no cost assumption applied.") + " | " + riskEval.assumptions.joinToString(" | "),
                startedAtMs = started,
                finishedAtMs = finished,
                resultMetrics = metricsForCard,
                errors = experimentErrors + qualityReport.issues,
                warnings = warnings,
                reproducibilityInfo = "dataset=${datasetFingerprint.take(16)}; config=${configHash.take(16)}; engine=${SharedExecutionResult.ENGINE_VERSION}; experiment=$reproducibleRef",
                status = if (experimentVerdict != null) "COMPLETED" else "INCOMPLETE",
                syntheticResearchOnly = series.isSynthetic,
                datasetId = DatasetProvenance.fromSeries(series, datasetFingerprint).datasetId,
                fingerprintVersion = if (datasetFingerprint.startsWith(DatasetFingerprint.V2_PREFIX)) 2 else 1,
                licence = DatasetProvenance.fromSeries(series, datasetFingerprint).licence,
            ),
        )
        val cardStored = facade.recordRunCard(card)
        val memoryCategory = when {
            !cardStored -> ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT
            experimentVerdict == "ACCEPTED" && !series.isSynthetic -> ResearchMemoryCategory.VERIFIED_FINDING
            experimentVerdict == "ACCEPTED" -> ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT
            experimentVerdict == "REJECTED" -> ResearchMemoryCategory.REJECTED_HYPOTHESIS
            experimentVerdict != null -> ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT
            else -> ResearchMemoryCategory.UNTESTED_ASSUMPTION
        }
        val memoryStatement = when (memoryCategory) {
            ResearchMemoryCategory.VERIFIED_FINDING -> "Experiment ${hypothesis?.id ?: "n/a"} met pre-registered criteria on non-synthetic data: $experimentSummary"
            ResearchMemoryCategory.REJECTED_HYPOTHESIS -> "Hypothesis ${hypothesis?.id ?: "n/a"} rejected: $experimentSummary"
            ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT -> "Experiment ${hypothesis?.id ?: "n/a"} is inconclusive (${if (series.isSynthetic) "synthetic data" else "evidence incomplete"}; verdict=$experimentVerdict). $experimentSummary"
            ResearchMemoryCategory.UNTESTED_ASSUMPTION -> "No experiment executed for: $question"
            ResearchMemoryCategory.FAILED_EXPERIMENT -> "Experiment failed or incomplete for: $question"
            ResearchMemoryCategory.KNOWN_DATA_LIMITATION -> "Known data limitation for ${series.symbol} ${series.timeframe.label}: ${dataset.qualityReport.issues.joinToString("; ").ifBlank { series.volumeSemantics }}"
            ResearchMemoryCategory.REGIME_SPECIFIC_FINDING -> "Regime-specific finding (${regimes.lastOrNull() ?: RegimeClassifier.UNKNOWN}) for: $question"
            ResearchMemoryCategory.STRATEGY_VERSION_HISTORY -> "Strategy version history reference for: $question"
        }
        val memoryResult = facade.recordMemory(
            runId = card.runId,
            category = memoryCategory,
            statement = memoryStatement,
            evidenceRefs = if (experimentVerdict != null) listOfNotNull(reproducibleRef, "runcard:${card.cardHash}") else emptyList(),
            limitations = listOf("OHLCV bar execution only; no tick/order-book evidence.", "Synthetic/limited data; no statistical significance claimed.").filter { !series.isSynthetic || it.contains("OHLCV") || it.contains("limited") },
            uncertaintyNote = "Uncertainty is stated separately; no combined confidence score.",
            recordedAtMs = finished,
        )
        val memoryOutcome = when (memoryResult) {
            is MemoryRecordResult.Recorded -> "${memoryResult.entry.category.name}:${memoryResult.entry.id}"
            is MemoryRecordResult.Rejected -> "NOT_RECORDED:${memoryResult.code}"
        }
        val suggestions = listOf(
            "Does the base setup keep positive out-of-sample expectancy across a different ${series.symbol} ${series.timeframe.label} window?",
            "Does an independent data provider confirm the same structure/regime for ${series.symbol}?",
        )
        val report = MasterTraderCycleReport(
            cycleId = "cycle-${Hashing.sha256("${card.runId}|$finished").take(10)}",
            startedAtMs = started,
            finishedAtMs = finished,
            symbol = series.symbol,
            timeframe = series.timeframe.label,
            dataQuality = quality,
            dataQualityIssues = qualityReport.issues,
            regime = regime,
            observationCount = observation?.observations?.size ?: 0,
            toolsInvoked = toolsInvoked,
            hypothesisId = hypothesis?.id,
            researchQuestion = question,
            experimentVerdict = experimentVerdict,
            criticVerdict = critic.verdict,
            criticSummary = critic.summary,
            confidence = confidence,
            risk = riskEvaluation,
            action = action,
            actionReason = actionReason,
            runCard = card,
            memoryOutcome = memoryOutcome,
            newHypothesisSuggestions = suggestions,
            warnings = warnings.distinct(),
            status = if (experimentVerdict != null && !qualityReport.stale) "COMPLETED" else "PARTIAL",
            institutionalStrategy = institutionalSummary,
            knowledgeCitations = knowledgeCitations,
            knowledgeStatus = knowledgeStatus,
        )
        latestReport = report
        facade.recordAgentActivity("Master cycle ${report.cycleId}: ${report.action.name} (${report.actionReason.take(120)})")
        return report
    }

    private fun citeKnowledge(series: MarketSeries, quality: DataQualityState, assetClass: AssetClass?, warnings: MutableList<String>): Pair<String, List<String>> {
        val service = knowledge ?: return "NOT_CONNECTED" to emptyList()
        val found = runCatching {
            val context = MarketContextFingerprints.forBar(series, series.candles.lastIndex, quality, assetClass ?: AssetClass.UNKNOWN)
            service.applicable(context, limit = 3)
        }.noted("Knowledge that fits the market").getOrElse {
            warnings.add("Knowledge applicability unavailable: ${it.message ?: it::class.simpleName}.")
            return "UNAVAILABLE" to emptyList()
        }
        if (found.isEmpty()) return "NONE_APPLICABLE" to emptyList()
        return "CITED" to found.map { k ->
            val flags = listOfNotNull(
                if (k.outOfDistribution) "OUT OF DISTRIBUTION" else null,
                if (k.syntheticContext) "synthetic context" else null,
                if (k.dataQualityFlagged) "data quality flagged" else null,
                if (k.revalidationSuggested) "revalidation suggested" else null,
            )
            "${k.claimId} (${k.tier.name}) ${ContextSimilarity.LABEL} ${"%.2f".format(java.util.Locale.ROOT, k.similarity)}" +
                (if (flags.isEmpty()) "" else " [${flags.joinToString()}]") + ": ${k.statement.take(160)}"
        }
    }

    private fun finishAbstain(
        series: MarketSeries,
        started: Long,
        question: String,
        dataset: com.fot.core.p23.marketdata.CanonicalDataset,
        hypothesis: Hypothesis?,
        experimentVerdict: String?,
        experimentSummary: String?,
        reason: String,
        patternConfidence: Double?,
        dataQualityScore: Double,
        warnings: MutableList<String>,
        toolsInvoked: MutableList<String>,
        regimes: List<String>,
    ): MasterTraderCycleReport {
        val finished = nowMs()
        val risk = RiskContextEvaluator.evaluate(null, RiskRequest(series.symbol, Direction.NEUTRAL)).risk
        val datasetFingerprint = VectorBtAdapter.datasetFingerprint(series.candles, series.timeframe.minutes)
        val config = VectorBtAdapter.toConfiguration(ResearchStrategyFactory.baseTrend())
        val configHash = VectorBtAdapter.configurationHash(config, datasetFingerprint)
        val card = RunCardBuilder.build(
            RunCardInput(
                runId = "mt-${Hashing.sha256("abstain|${series.symbol}|$datasetFingerprint|$started").take(12)}",
                researchQuestion = question,
                datasetFingerprint = datasetFingerprint,
                instrument = series.symbol,
                timeframe = series.timeframe.label,
                dataSourceIdentity = "${dataset.providerId} · ${dataset.feedId} · ${series.feedLabel}",
                strategyVersion = "${ResearchStrategyFactory.baseTrend().id}@${ResearchStrategyFactory.baseTrend().version}",
                templateVersion = "$templateId@$templateVersion",
                engineVersion = SharedExecutionResult.ENGINE_VERSION,
                modelIdentity = "NOT_CONFIGURED (deterministic FOT engines used)",
                configurationHash = configHash,
                costsAndAssumptions = "Not evaluated: data quality gate failed.",
                startedAtMs = started,
                finishedAtMs = finished,
                resultMetrics = mapOf("risk.state" to risk.state.name, "action" to MasterTraderAction.ABSTAIN.name),
                errors = dataset.qualityReport.issues,
                warnings = warnings.toList(),
                reproducibilityInfo = "dataset=${datasetFingerprint.take(16)}; config=${configHash.take(16)}; status=ABSTAINED_DATA_QUALITY",
                status = "INCOMPLETE",
                syntheticResearchOnly = series.isSynthetic,
                datasetId = DatasetProvenance.fromSeries(series, datasetFingerprint).datasetId,
                fingerprintVersion = if (datasetFingerprint.startsWith(DatasetFingerprint.V2_PREFIX)) 2 else 1,
                licence = DatasetProvenance.fromSeries(series, datasetFingerprint).licence,
            ),
        )
        val cardStored = facade.recordRunCard(card)
        val memResult = facade.recordMemory(
            runId = card.runId,
            category = ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT,
            statement = "Cycle abstained: $reason",
            evidenceRefs = listOf("runcard:${card.cardHash}"),
            limitations = dataset.qualityReport.issues,
            uncertaintyNote = "No decision possible on low-quality/unknown data.",
            recordedAtMs = finished,
        )
        val memoryOutcome = when (memResult) {
            is MemoryRecordResult.Recorded -> "${memResult.entry.category.name}:${memResult.entry.id}"
            is MemoryRecordResult.Rejected -> "NOT_RECORDED:${memResult.code}"
        }
        val report = MasterTraderCycleReport(
            cycleId = "cycle-${Hashing.sha256("${card.runId}|$finished").take(10)}",
            startedAtMs = started,
            finishedAtMs = finished,
            symbol = series.symbol,
            timeframe = series.timeframe.label,
            dataQuality = dataset.quality,
            dataQualityIssues = dataset.qualityReport.issues,
            regime = regimes.lastOrNull() ?: RegimeClassifier.UNKNOWN,
            observationCount = 0,
            toolsInvoked = toolsInvoked,
            hypothesisId = hypothesis?.id,
            researchQuestion = question,
            experimentVerdict = experimentVerdict,
            criticVerdict = null,
            criticSummary = "Not evaluated: data quality gate failed.",
            confidence = ConfidenceBreakdown(
                patternDetectionConfidence = patternConfidence,
                setupQuality = null,
                dataQuality = dataQualityScore,
                dataQualityState = dataset.quality,
                riskStatus = risk.state,
                missingDataWarnings = dataset.qualityReport.issues,
                uncertaintyNotes = listOf(reason, "Unknown or invalid data is never treated as valid."),
                combinedScore = null,
            ),
            risk = risk,
            action = MasterTraderAction.ABSTAIN,
            actionReason = reason,
            runCard = card,
            memoryOutcome = memoryOutcome,
            newHypothesisSuggestions = listOf("Resolve data-quality issues for ${series.symbol} ${series.timeframe.label} before research."),
            warnings = warnings.distinct() + listOf("Run card stored=$cardStored"),
            status = "ABSTAINED",
        )
        latestReport = report
        facade.recordAgentActivity("Master cycle ${report.cycleId}: ABSTAIN (${reason.take(120)})")
        return report
    }
}
