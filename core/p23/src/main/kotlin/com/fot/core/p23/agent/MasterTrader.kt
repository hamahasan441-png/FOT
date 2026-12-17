package com.fot.core.p23.agent

import com.fot.core.autonomous.ai.AdversarialCriticEngine
import com.fot.core.autonomous.ai.CriticProposal
import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.autonomous.ai.RiskInput
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionCosts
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
import com.fot.core.p23.P23Facade
import com.fot.core.p23.ai.AiTaskKind
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.marketdata.usableForSimulation
import com.fot.core.p23.research.VectorBtAdapter
import kotlinx.serialization.Serializable
import kotlin.math.abs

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
) {
    var latestReport: MasterTraderCycleReport? = null
        private set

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
        }.getOrNull()
        val question = researchQuestion?.takeIf { it.isNotBlank() } ?: hypothesis?.researchQuestion ?: "Autonomous assessment of ${series.symbol} ${series.timeframe.label}"

        val dataQualityScore = when (quality) {
            DataQualityState.VALID -> 1.0
            DataQualityState.SYNTHETIC -> 0.7
            DataQualityState.DELAYED -> 0.5
            DataQualityState.STALE -> 0.25
            else -> 0.0
        }

        // Tool call: typed, permission-checked market snapshot (Data Quality Analyst).
        val snapshotTool = facade.toolRegistry.invoke(
            AgentToolCall(
                toolName = "GetMarketSnapshot",
                agentId = "data_quality_analyst",
                input = mapOf("symbol" to series.symbol, "timeframe" to series.timeframe.label),
                requestedAtMs = started,
            ),
            ToolExecutionContext(permissions = setOf(ToolPermission.MARKET_DATA_READ), nowMs = started, dataSources = setOf(if (series.isSynthetic) "synthetic-demo" else "historical")),
            facade.toolExecutor,
        )
        toolsInvoked.add("GetMarketSnapshot:${if (snapshotTool is ToolResult.Success) "OK" else "DENIED"}")

        val observation = runCatching { orchestrator.observeSeries(series, nowMs = started) }.getOrNull()
        if (observation == null) warnings.add("Market observation failed; regime unknown.")
        val regimes = runCatching { RegimeClassifier.classifySeries(series.candles) }.getOrNull().orEmpty()
        val regime = regimes.lastOrNull() ?: RegimeClassifier.UNKNOWN
        val patternConfidence = observation?.observations
            ?.filter { it.category == com.fot.core.autonomous.observer.ObservationCategory.REGIME || it.category == com.fot.core.autonomous.observer.ObservationCategory.STRUCTURE }
            ?.maxOfOrNull { it.confidence }?.coerceIn(0.0, 1.0)

        val usable = quality.usableForSimulation() && !qualityReport.stale && qualityReport.invalidValueCount == 0
        if (!usable) {
            return finishAbstain(series, started, question, dataset, hypothesis, null, null, "Data quality state $quality is not usable for decisions. Unknown or invalid data is never treated as valid.", patternConfidence, dataQualityScore, warnings, toolsInvoked, regimes)
        }
        val riskInputPlaceholder = RiskInput(
            symbol = series.symbol,
            feedStatus = if (series.isSynthetic) "SYNTHETIC" else "HISTORICAL",
            dataFresh = true,
        )
        val baseRisk = RiskEngine.evaluate(riskInputPlaceholder)

        // Run one bounded experiment through the existing Hypothesis Engine.
        var experimentVerdict: String? = null
        var experimentSummary: String = "No hypothesis available."
        var recordMetrics: Map<String, Double> = emptyMap()
        var reproducibleRef: String = "none"
        var experimentErrors: List<String> = emptyList()
        if (hypothesis != null) {
            val outcome = runCatching { orchestrator.runHypothesis(hypothesis, series, nowMs = started) }.getOrNull()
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

        // Candidate setup from the shared causal strategy evaluator on the last closed bar.
        val signals = runCatching { SharedStrategyEvaluator.evaluateSeries(baseStrategy, series.candles) }.getOrNull().orEmpty()
        val lastSignal = signals.lastOrNull()
        val atr = runCatching {
            IndicatorRegistry.compute("atr", IndicatorInput(series.candles, mapOf("period" to 14.0)))?.output("atr")?.lastOrNull()
        }.getOrNull()
        val entryPrice = series.candles.lastOrNull()?.close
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
            if (direction == Direction.LONG) entryPrice - riskMultiplier * atr else entryPrice + riskMultiplier * atr
        } else null
        val riskPerUnit = if (entryPrice != null && stop != null) abs(entryPrice - stop) else null
        val target = if (direction != null && entryPrice != null && riskPerUnit != null) {
            if (direction == Direction.LONG) entryPrice + targetMultiple * riskPerUnit else entryPrice - targetMultiple * riskPerUnit
        } else null

        val riskEvaluation: com.fot.core.autonomous.ai.RiskEvaluation
        val setupQuality: Double?
        if (direction != null && entryPrice != null && stop != null && target != null) {
            setupQuality = (if (lastSignal?.regimePass == true) 0.6 else 0.3) + (if (critic.verdict == "PASS" || critic.verdict == "ACCEPTED") 0.2 else 0.0)
            val costs = ExecutionCosts(spreadTicks = 1.0, tickSize = 0.0001, slippagePct = 0.01)
            riskEvaluation = RiskEngine.evaluate(
                RiskInput(
                    symbol = series.symbol,
                    direction = direction,
                    entry = entryPrice,
                    stopLoss = stop,
                    takeProfit = target,
                    accountEquity = 100_000.0,
                    maxRiskPerTradePct = minOf(baseStrategy.riskRequirements.maxRiskPerTradePercent, 1.0),
                    maxDailyLossPct = 2.0,
                    maxDrawdownPct = 10.0,
                    maxExposurePct = 100.0,
                    minRiskReward = 1.5,
                    spreadCostEstimate = costs.halfSpread * (100_000.0 * 0.01 / (riskPerUnit ?: 1.0)),
                    commissionCostEstimate = costs.commissionPerTrade,
                    slippageCostEstimate = entryPrice * costs.slippagePct / 100.0 * (100_000.0 * 0.01 / (riskPerUnit ?: 1.0)),
                    feedStatus = if (series.isSynthetic) "SYNTHETIC" else "HISTORICAL",
                    dataFresh = true,
                ),
            )
        } else {
            setupQuality = null
            riskEvaluation = RiskEngine.evaluate(
                RiskInput(
                    symbol = series.symbol,
                    direction = Direction.NEUTRAL,
                    feedStatus = if (series.isSynthetic) "SYNTHETIC" else "HISTORICAL",
                    dataFresh = true,
                ),
            )
        }

        val uncertaintyNotes = buildList {
            add("OHLCV bars only; no tick-level or order-book execution evidence.")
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
            direction == null || entryPrice == null || stop == null || target == null -> {
                action = MasterTraderAction.WAIT
                actionReason = "No current entry signal with valid ATR stop/target on the last closed bar."
            }
            else -> {
                action = MasterTraderAction.REQUEST_SIMULATED_PAPER_ENTRY
                actionReason = "Risk PASS and no blocking critic failure; simulated paper entry request issued (never a real order)."
            }
        }

        // Permission-checked tool calls: risk policy read and (if entering) simulated paper request.
        val riskTool = facade.toolRegistry.invoke(
            AgentToolCall("InspectRiskPolicy", "risk_analyst", emptyMap(), requestedAtMs = started),
            ToolExecutionContext(permissions = setOf(ToolPermission.RISK_READ), nowMs = started),
            facade.toolExecutor,
        )
        toolsInvoked.add("InspectRiskPolicy:${if (riskTool is ToolResult.Success) "OK" else "DENIED"}")
        if (action == MasterTraderAction.REQUEST_SIMULATED_PAPER_ENTRY && direction != null && entryPrice != null && stop != null && target != null) {
            val qty = riskEvaluation.recommendedQuantity
            val entryTool = facade.toolRegistry.invoke(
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
                ),
                facade.toolExecutor,
            )
            toolsInvoked.add("RequestPaperEntry:${if (entryTool is ToolResult.Success) "OK" else "DENIED"}")
        }

        // Backtest audit metrics for the run card (canonical FOT execution kernel).
        val backtest = runCatching {
            BacktestLabEngine.run(BacktestLabRequest(strategy = baseStrategy, series = series, generatedAtEpochMs = started))
        }.getOrNull()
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
                costsAndAssumptions = "ExecutionCosts(spreadTicks=1.0, tickSize=0.0001, slippagePct=0.01). ${ExecutionCosts().assumptionNote}",
                startedAtMs = started,
                finishedAtMs = finished,
                resultMetrics = metricsForCard,
                errors = experimentErrors + qualityReport.issues,
                warnings = warnings,
                reproducibilityInfo = "dataset=${datasetFingerprint.take(16)}; config=${configHash.take(16)}; engine=${SharedExecutionResult.ENGINE_VERSION}; experiment=$reproducibleRef",
                status = if (experimentVerdict != null) "COMPLETED" else "INCOMPLETE",
                syntheticResearchOnly = series.isSynthetic,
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
        )
        latestReport = report
        facade.recordAgentActivity("Master cycle ${report.cycleId}: ${report.action.name} (${report.actionReason.take(120)})")
        return report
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
        val risk = RiskEngine.evaluate(RiskInput(symbol = series.symbol, feedStatus = if (series.isSynthetic) "SYNTHETIC" else "HISTORICAL", dataFresh = false))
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
