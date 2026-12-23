package com.fot.core.autonomous.orchestration

import com.fot.core.autonomous.ai.AdversarialCriticEngine
import com.fot.core.autonomous.ai.AiIntelligenceEngine
import com.fot.core.autonomous.ai.AiRole
import com.fot.core.autonomous.ai.AiRoleOutput
import com.fot.core.autonomous.ai.CriticProposal
import com.fot.core.autonomous.ai.RiskEngine
import com.fot.core.autonomous.ai.RiskInput
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.evolution.ContinuousLearningPipeline
import com.fot.core.autonomous.evolution.LearningCycleOutcome
import com.fot.core.autonomous.evolution.LearningCycleRequest
import com.fot.core.autonomous.evolution.LearningSection
import com.fot.core.autonomous.evolution.LearningStore
import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.evolution.StrategyVersionRecord
import com.fot.core.autonomous.evolution.StrategyVersionStore
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.WalkForwardConfig
import com.fot.core.autonomous.observer.CrossAssetSeries
import com.fot.core.autonomous.observer.FeedCapabilities
import com.fot.core.autonomous.observer.FeedStatus
import com.fot.core.autonomous.observer.HigherTimeframeSeries
import com.fot.core.autonomous.observer.MarketObservation
import com.fot.core.autonomous.observer.MarketObserver
import com.fot.core.autonomous.observer.MarketObserverReport
import com.fot.core.autonomous.observer.ObservationCategory
import com.fot.core.autonomous.observer.ObservationPolarity
import com.fot.core.autonomous.observer.ObserverRequest
import com.fot.core.autonomous.observer.OrderFlowCapabilities
import com.fot.core.autonomous.paper.PaperEngineSnapshot
import com.fot.core.autonomous.paper.PaperRiskPolicy
import com.fot.core.autonomous.paper.PaperSessionSummary
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.core.autonomous.research.ExperimentRecord
import com.fot.core.autonomous.research.ExperimentRunOutcome
import com.fot.core.autonomous.research.FailureIntelligence
import com.fot.core.autonomous.research.FailureTradeContext
import com.fot.core.autonomous.research.Hypothesis
import com.fot.core.autonomous.research.HypothesisEngine
import com.fot.core.autonomous.research.HypothesisResearchContext
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.template.AiTemplateDraft
import com.fot.core.autonomous.template.TemplateEvaluation
import com.fot.core.autonomous.template.TemplateIntelligenceEngine
import com.fot.core.autonomous.template.TemplateOsService
import com.fot.core.autonomous.template.TemplateRecommendationReport
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.marketdata.SeriesSnapshot
import com.fot.core.marketdata.VolumeSemantics
import com.fot.core.model.Timeframe
import com.fot.core.strategy.model.StrategyDefinition
import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
data class CommandCenterSnapshot(
    val symbol: String,
    val timeframeLabel: String,
    val generatedAtEpochMs: Long,
    val feedStatus: FeedStatus,
    val feedLabel: String,
    val dataIsSynthetic: Boolean,
    val observationSummary: List<String>,
    val missingDataWarnings: List<String>,
    val objectiveObservationCount: Int,
    val subjectiveObservationCount: Int,
    val learningCounts: Map<LearningSection, Int>,
    val pendingHypotheses: List<Hypothesis>,
    val experimentCount: Int,
    val latestExperiments: List<String>,
    val strategyVersions: List<String>,
    val awaitingHumanApprovalVersions: List<String>,
    val rejectedOrQuarantinedVersions: List<String>,
    val promotedVersions: List<String>,
    val builtInTemplateCount: Int,
    val userTemplateCount: Int,
    val aiDraftCount: Int,
    val defaultTemplateId: String,
    val aiRoleOutputs: List<String>,
    val systemStatus: Map<String, String>,
    val latestCycleOutcome: String? = null,
    val limitations: List<String>,
)

/**
 * P2.2 orchestrator: wires the deterministic observer, hypothesis engine, immutable experiment
 * store, learning store, version store, template OS/intelligence, paper engine factory and the
 * bounded 23-role AI engine. All capabilities are synthetic-research/simulated only; nothing in
 * this class can submit a real order or promote a strategy without a human approval flow.
 */
class AutonomousOrchestrator(
    private val clock: () -> Long = { 0L },
    val observer: MarketObserver = MarketObserver(),
    val hypothesisEngine: HypothesisEngine = HypothesisEngine(),
    val learningStore: LearningStore = LearningStore(),
    val versionStore: StrategyVersionStore = StrategyVersionStore(),
    val templateOs: TemplateOsService = TemplateOsService(),
    val aiEngine: AiIntelligenceEngine = AiIntelligenceEngine(),
    val pipeline: ContinuousLearningPipeline = ContinuousLearningPipeline(hypothesisEngine, learningStore, versionStore, clock),
) {
    var latestObservation: MarketObserverReport? = null
        private set
    var latestRoleOutputs: List<AiRoleOutput> = emptyList()
        private set
    var latestTemplateEvaluations: List<TemplateEvaluation> = emptyList()
        private set
    var latestRecommendations: TemplateRecommendationReport? = null
        private set
    var latestCycleOutcome: LearningCycleOutcome? = null
        private set
    var latestPaperSummary: PaperSessionSummary? = null
        private set
    var warnings: List<String> = emptyList()
        private set

    /** Counts what was tried before its result is shown. It must work from any thread. */
    @Volatile var onTried: (series: MarketSeries, strategies: List<StrategyDefinition>, hypotheses: List<Hypothesis>) -> Unit = { _, _, _ -> }

    fun buildMarketSeries(snapshot: SeriesSnapshot): MarketSeries = MarketSeries(
        symbol = snapshot.instrumentId.value,
        timeframe = snapshot.timeframe,
        candles = snapshot.candles,
        feedId = snapshot.feedIdentity.feedId,
        feedLabel = "${snapshot.feedIdentity.displayName} (${snapshot.sourceLabel})",
        isSynthetic = snapshot.isSynthetic,
        volumeSemantics = snapshot.volumeSemantics.label + if (snapshot.volumeSemantics == VolumeSemantics.CENTRALIZED_EXCHANGE) "" else " - not exchange volume",
        dataWarnings = buildList {
            if (snapshot.isSynthetic) add("Synthetic demo fixture data. Never labelled LIVE; no live market-data provider is configured.")
            snapshot.quality?.issues?.let { addAll(it.take(6)) }
        },
    )

    fun observeSeries(
        series: MarketSeries,
        higherTimeframes: List<HigherTimeframeSeries> = emptyList(),
        crossAssets: List<CrossAssetSeries> = emptyList(),
        spreadTicks: Double? = null,
        nowMs: Long = 0L,
    ): MarketObserverReport {
        val report = observer.observe(
            ObserverRequest(
                symbol = series.symbol,
                timeframe = series.timeframe,
                candles = series.candles,
                feedCapabilities = FeedCapabilities(
                    feedId = series.feedId,
                    feedLabel = series.feedLabel,
                    genuineVolume = !series.isSynthetic && series.volumeAvailable && series.volumeSemantics == VolumeSemantics.CENTRALIZED_EXCHANGE.label,
                    bidAsk = false,
                    tickData = false,
                    orderBook = false,
                    providerNote = if (series.isSynthetic) "Synthetic OHLCV fixture. No live, broker, tick or order-book provider is configured." else "Finished OHLCV bars from ${series.feedLabel}. No tick, quote or order-book data.",
                ),
                feedStatus = if (series.isSynthetic) FeedStatus.SYNTHETIC else FeedStatus.HISTORICAL,
                higherTimeframes = higherTimeframes,
                crossAssets = crossAssets,
                orderFlowCapabilities = OrderFlowCapabilities(),
                spreadTicks = spreadTicks,
                nowEpochMs = if (nowMs > 0L) nowMs else null,
                lookbackBars = 120,
            ),
        )
        latestObservation = report
        return report
    }

    fun seedHypothesisQueue(nowMs: Long = 0L): List<Hypothesis> {
        val queue = hypothesisEngine.generateQueue(nowMs)
        queue.forEach { h -> learningStore.enqueueHypothesis(h) }
        return queue
    }

    fun hypothesisQueue(): List<Hypothesis> = learningStore.allHypotheses()

    /** Counts what a run of [hypothesis] shows: the strategies it compares, or the hypothesis when it changes something else. */
    fun <T> tried(hypothesis: Hypothesis, count: (List<StrategyDefinition>, List<Hypothesis>) -> T): T {
        val strategies = hypothesisEngine.strategiesOf(hypothesis)
        return count(strategies, if (strategies.size > 1) emptyList() else listOf(hypothesis))
    }

    fun runHypothesis(
        hypothesis: Hypothesis,
        series: MarketSeries,
        initialEquity: Double = 100_000.0,
        costs: ExecutionCosts = DEMO_COSTS,
        wfoConfig: WalkForwardConfig = defaultWfoConfig(),
        seriesByTimeframe: Map<Timeframe, MarketSeries> = emptyMap(),
        nowMs: Long = 0L,
    ): ExperimentRunOutcome {
        // A stored hypothesis is frozen: never run an altered definition under the same id.
        val frozen = learningStore.hypothesis(hypothesis.id) ?: hypothesis
        learningStore.enqueueHypothesis(frozen)
        val context = HypothesisResearchContext(
            primarySeries = series,
            seriesByTimeframe = seriesByTimeframe,
            initialEquity = initialEquity,
            costs = costs,
            wfoConfig = wfoConfig,
            generatedAtEpochMs = nowMs,
        )
        val outcome = hypothesisEngine.runExperiment(frozen, context)
        tried(frozen) { strategies, hypotheses -> onTried(series, strategies, hypotheses) }
        learningStore.recordExperimentOutcome(outcome, nowMs)
        val ctx = FailureTradeContext(
            symbol = series.symbol,
            timeframeLabel = series.timeframe.label,
            candles = series.candles,
            experimentId = outcome.record.experimentId,
            hypothesisId = frozen.id,
            generatedAtEpochMs = nowMs,
            syntheticResearchOnly = series.isSynthetic,
        )
        val failureReport = FailureIntelligence.analyzeExperiment(outcome.record, emptyList(), ctx)
        learningStore.recordFailureAnalysis(hypothesis.id, failureReport, nowMs)
        val bt = BacktestLabEngine.run(
            BacktestLabRequest(
                strategy = ResearchStrategyFactory.baseTrend(),
                series = series,
                initialEquity = initialEquity,
                costs = costs,
                generatedAtEpochMs = nowMs,
            ),
        )
        if (bt.trades.isNotEmpty()) {
            val seriesReport = FailureIntelligence.analyzeBacktestReport(bt, series.candles, experimentId = outcome.record.experimentId, hypothesisId = frozen.id, generatedAtEpochMs = nowMs)
            learningStore.recordFailureAnalysis(hypothesis.id, seriesReport, nowMs)
            learningStore.recordSuccessAnalysis(
                com.fot.core.autonomous.research.SuccessIntelligence.analyzeTrades(
                    bt.trades,
                    com.fot.core.autonomous.research.SuccessContext(
                        symbol = series.symbol,
                        timeframeLabel = series.timeframe.label,
                        candles = series.candles,
                        experimentId = outcome.record.experimentId,
                        hypothesisId = frozen.id,
                        walkForwardVerdict = outcome.record.verdict,
                        oosTestWindows = outcome.record.metrics["candidate.oos.testWindows"]?.toInt(),
                        generatedAtEpochMs = nowMs,
                        syntheticResearchOnly = series.isSynthetic,
                    ),
                ),
                nowMs,
            )
        }
        return outcome
    }

    /** Runs a bounded full learning cycle from a real base-strategy Backtest Lab trade list. */
    fun runResearchCycle(
        series: MarketSeries,
        baseStrategy: StrategyDefinition = ResearchStrategyFactory.baseTrend(),
        templateId: String = "builtin.quant_flow",
        templateVersion: String = "v1",
        maxExperiments: Int = 1,
        initialEquity: Double = 100_000.0,
        costs: ExecutionCosts = DEMO_COSTS,
        wfoConfig: WalkForwardConfig = defaultWfoConfig(),
        nowMs: Long = 0L,
    ): LearningCycleOutcome {
        val bt = BacktestLabEngine.run(
            BacktestLabRequest(
                strategy = baseStrategy,
                series = series,
                initialEquity = initialEquity,
                costs = costs,
                warmUpBars = wfoConfig.warmUpBars,
                generatedAtEpochMs = nowMs,
            ),
        )
        val context = HypothesisResearchContext(
            primarySeries = series,
            initialEquity = initialEquity,
            costs = costs,
            wfoConfig = wfoConfig,
            generatedAtEpochMs = nowMs,
        )
        val outcome = pipeline.runCycle(
            LearningCycleRequest(
                trades = bt.trades,
                series = series,
                researchContext = context,
                baseStrategy = baseStrategy,
                templateId = templateId,
                templateVersion = templateVersion,
                dataQualityFlags = series.dataWarnings.take(4),
                maxExperiments = maxExperiments,
                nowMs = nowMs,
            ),
        )
        onTried(series, listOf(baseStrategy), outcome.experiments.mapNotNull { learningStore.hypothesis(it.hypothesisId) })
        latestCycleOutcome = outcome
        return outcome
    }

    fun evaluateTemplates(
        series: MarketSeries,
        strategy: StrategyDefinition = ResearchStrategyFactory.baseTrend(),
        wfoConfig: WalkForwardConfig = TemplateIntelligenceEngine.defaultWfoConfig(),
        nowMs: Long = 0L,
    ): TemplateRecommendationReport {
        val templates = templateOs.allTemplates()
        onTried(series, listOf(strategy), emptyList())
        val evaluations = templates.map { TemplateIntelligenceEngine.evaluateTemplate(it, series, strategy, wfoConfig, nowMs) }
        latestTemplateEvaluations = evaluations
        val report = TemplateIntelligenceEngine.recommendTemplates(templates, series, strategy, wfoConfig, maxRecommendations = 3, nowMs = nowMs)
        latestRecommendations = report
        return report
    }

    fun generateAiDrafts(
        series: MarketSeries,
        strategy: StrategyDefinition = ResearchStrategyFactory.baseTrend(),
        wfoConfig: WalkForwardConfig = TemplateIntelligenceEngine.defaultWfoConfig(),
        maxDrafts: Int = 3,
        nowMs: Long = 0L,
    ): List<AiTemplateDraft> {
        val drafts = TemplateIntelligenceEngine.generateDraftTemplates(nowMs, maxDrafts)
        onTried(series, listOf(strategy), emptyList())
        val stored = ArrayList<AiTemplateDraft>()
        for (draft in drafts) {
            val eval = TemplateIntelligenceEngine.evaluateTemplate(draft.template, series, strategy, wfoConfig, nowMs)
            val enriched = draft.copy(
                evaluationSummary = "score=${fmt(eval.rankScore, 3)}, recommendation=${eval.recommendation}, readability=${fmt(eval.readabilityScore, 2)}, resources=${fmt(eval.resourceUnits, 0)}, wf=${eval.walkForwardVerdict}, OOS expectancyR=${fmt(eval.walkForwardOosExpectancyR)}. ${eval.recommendationReasons.firstOrNull().orEmpty()}",
                evaluationScore = eval.rankScore,
            )
            when (val storedResult = templateOs.storeAiDraft(enriched)) {
                is com.fot.core.charts.template.TemplateOutcome.Ok -> {
                    stored.add(storedResult.value)
                    latestTemplateEvaluations = latestTemplateEvaluations + eval
                }
                is com.fot.core.charts.template.TemplateOutcome.Error -> warnings = (warnings + "AI draft ${draft.id} rejected: ${storedResult.message}").distinct()
            }
        }
        return stored
    }

    /**
     * Executes all 23 bounded AI roles with evidence derived from the supplied synthetic/historical
     * data and stores. Missing evidence yields ERROR; external-data roles yield NOT_CONFIGURED.
     * The adversary and final decision engine operate on the latest real experiment evidence.
     */
    fun runAllAiRoles(
        series: MarketSeries,
        observation: MarketObserverReport? = latestObservation,
        nowMs: Long = 0L,
    ): List<AiRoleOutput> {
        val obsText = observation?.observations?.take(24)?.joinToString("; ") {
            "${it.category.name}/${it.ruleId}/${it.polarity.name}/conf=${fmt(it.confidence, 2)}/${it.objectivity.name}"
        } ?: "No market observation available. Run observation first."
        val byCategory = observation?.observations?.groupBy { it.category } ?: emptyMap()
        fun catText(vararg cats: ObservationCategory): String {
            val lines = cats.flatMap { byCategory[it].orEmpty() }.map { "${it.ruleId}: ${it.evidence.joinToString(",")}" }
            return lines.joinToString("; ").ifBlank { "No observations in ${cats.joinToString()}; NOT AVAILABLE." }
        }
        val candles = series.candles
        val ema20 = runCatching { IndicatorRegistry.compute("ema", IndicatorInput(candles, mapOf("period" to 20.0)))?.output("ema")?.lastOrNull() }.getOrNull()
        val rsi14 = runCatching { IndicatorRegistry.compute("rsi", IndicatorInput(candles, mapOf("period" to 14.0)))?.output("rsi")?.lastOrNull() }.getOrNull()
        val atr14 = runCatching { IndicatorRegistry.compute("atr", IndicatorInput(candles, mapOf("period" to 14.0)))?.output("atr")?.lastOrNull() }.getOrNull()
        val indicatorText = "EMA20=${fmt(ema20, 5)}, RSI14=${fmt(rsi14, 2)}, ATR14=${fmt(atr14, 5)} on ${candles.size} bars (synthetic=${series.isSynthetic})."
        val latestExp: ExperimentRecord? = hypothesisEngine.experimentStore.all().lastOrNull()
        val latestHyp: Hypothesis? = learningStore.allHypotheses().lastOrNull()
        val counts = learningStore.counts().entries.joinToString(", ") { "${it.key.name}=${it.value}" }
        val learningText = "Persisted learning records: $counts. Hypotheses stored=${learningStore.allHypotheses().size}, experiment results=${learningStore.allResults().size}."
        val failureText = learningStore.bySection(LearningSection.ROOT_CAUSE_REPORTS).lastOrNull()?.whatWasLearned ?: "No failure root-cause report recorded yet."
        val successText = learningStore.bySection(LearningSection.SUCCESSFUL_PATTERNS).lastOrNull()?.whatWasLearned ?: "No success-pattern report recorded yet."
        val templateText = latestTemplateEvaluations.lastOrNull()?.let { e ->
            "${e.templateId}: score=${fmt(e.rankScore, 3)}, recommendation=${e.recommendation}, readability=${fmt(e.readabilityScore, 2)}, wf=${e.walkForwardVerdict}, OOS expectancyR=${fmt(e.walkForwardOosExpectancyR)}"
        } ?: "No template evaluation has been run yet; open Template Studio and evaluate templates."
        val riskEval = RiskEngine.evaluate(RiskInput(symbol = series.symbol, feedStatus = if (series.isSynthetic) "SYNTHETIC" else "HISTORICAL", dataFresh = true))
        val riskEvaluationText = "state=${riskEval.state.name}; ${riskEval.checks.joinToString("; ") { "${it.name}=${it.status.name}" }}"
        val latestMetrics = latestExp?.metrics ?: emptyMap()
        val criticProposal = CriticProposal(
            proposalId = latestExp?.experimentId ?: "no-experiment",
            subject = latestExp?.let { "${it.strategyConfigurations.firstOrNull().orEmpty()} (${it.experimentId})" } ?: "No experiment recorded yet",
            hypothesisVerdict = latestExp?.verdict ?: "INCONCLUSIVE",
            fullPeriodExpectancyR = latestMetrics["candidate.expectancyR"],
            oosTestWindows = (latestMetrics["candidate.oos.testWindows"] ?: 0.0).toInt(),
            oosTestTrades = (latestMetrics["candidate.oos.trades"] ?: 0.0).toInt(),
            oosExpectancyR = latestMetrics["candidate.oos.expectancyR"],
            oosProfitFactor = latestMetrics["candidate.oos.profitFactor"],
            oosMaxDrawdownPct = latestMetrics["candidate.oos.maxDrawdownPct"],
            maxDrawdownConstraintPct = 30.0,
            overfitWarning = true,
            lookAheadGuard = latestExp?.lookAheadGuard ?: false,
            costsModelled = latestExp != null,
            alternativeExplanations = listOf("Synthetic single-seed data may produce noise; unmeasured market conditions may explain results."),
            evidenceRefs = listOfNotNull(latestExp?.experimentId, latestExp?.reproducibleRef).ifEmpty { listOf("none") },
            riskReviewState = riskEval.state.name,
        )
        val criticReview = AdversarialCriticEngine.review(criticProposal)

        val basePayload = mapOf(
            "market_observation" to obsText,
            "structure_evidence" to catText(ObservationCategory.STRUCTURE, ObservationCategory.BOS_CHOCH_MSS),
            "smc_evidence" to catText(ObservationCategory.FVG, ObservationCategory.ORDER_BLOCK, ObservationCategory.LIQUIDITY, ObservationCategory.DISPLACEMENT, ObservationCategory.INDUCEMENT, ObservationCategory.PREMIUM_DISCOUNT),
            "indicator_values" to indicatorText,
            "regime_label" to catText(ObservationCategory.REGIME),
            "pattern_evidence" to catText(ObservationCategory.FVG, ObservationCategory.ORDER_BLOCK, ObservationCategory.LIQUIDITY, ObservationCategory.STRUCTURE),
            "order_flow_data" to "NOT CONFIGURED: no genuine order-flow, tick or order-book provider exists in this build.",
            "macro_data" to "NOT CONFIGURED: no macro or external event data provider exists in this build.",
            "cross_asset_data" to catText(ObservationCategory.CROSS_ASSET) + " | No valid cross-asset price feed is configured.",
            "strategy_definition" to "Research baseline ${ResearchStrategyFactory.baseTrend().id} v${ResearchStrategyFactory.baseTrend().version}; candidate versions are stored in StrategyVersionStore.",
            "experiment_record" to (latestExp?.let { "${it.experimentId}: verdict=${it.verdict}; ${it.summary.take(300)}" } ?: "No experiment record stored yet."),
            "hypothesis" to (latestHyp?.let { "${it.id}: ${it.researchQuestion} (frozen=${it.frozenBeforeValidation})" } ?: "No hypothesis stored yet."),
            "backtest_report" to (latestExp?.baselineDetail?.take(300) ?: "No backtest report yet; open Backtest Lab."),
            "walk_forward_report" to (latestExp?.oosDetail?.take(300) ?: "No walk-forward report yet; run a hypothesis experiment."),
            "failure_report" to failureText,
            "success_report" to successText,
            "learning_records" to learningText,
            "learning_context" to learningText,
            "template_evaluation" to templateText,
            "risk_input" to "No active simulated setup; symbol=${series.symbol}, feed=${if (series.isSynthetic) "SYNTHETIC" else "HISTORICAL"}.",
            "risk_evaluation" to riskEvaluationText,
            "risk_state" to riskEval.state.name,
            "scenario_input" to "Observed regimes=${catText(ObservationCategory.REGIME)}; volatility=${catText(ObservationCategory.VOLATILITY)}; no calibrated scenario probabilities are computed.",
            "critic_proposal" to "Independent critic proposal for ${criticProposal.proposalId}",
            "hypothesis_verdict" to criticProposal.hypothesisVerdict,
            "full_period_expectancy_r" to (criticProposal.fullPeriodExpectancyR?.toString() ?: ""),
            "oos_test_windows" to criticProposal.oosTestWindows.toString(),
            "oos_test_trades" to criticProposal.oosTestTrades.toString(),
            "oos_expectancy_r" to (criticProposal.oosExpectancyR?.toString() ?: ""),
            "oos_profit_factor" to (criticProposal.oosProfitFactor?.toString() ?: ""),
            "oos_max_drawdown_pct" to (criticProposal.oosMaxDrawdownPct?.toString() ?: ""),
            "max_drawdown_constraint_pct" to "30.0",
            "overfit_warning" to "true",
            "look_ahead_guard" to (if (criticProposal.lookAheadGuard) "true" else "false"),
            "costs_modelled" to (if (criticProposal.costsModelled) "true" else "false"),
            "alternative_explanations" to criticProposal.alternativeExplanations.joinToString(" | "),
            "evidence_refs" to criticProposal.evidenceRefs.joinToString(" | "),
            "risk_review_state" to criticProposal.riskReviewState.orEmpty(),
            "critic_verdict" to criticReview.verdict,
            "critic_review" to criticReview.summary,
            "action" to "PAPER_DECISION",
            "confidence" to "0.6",
            "synthetic" to series.isSynthetic.toString(),
        )
        val evidence = listOf(
            "Observation count=${observation?.observations?.size ?: 0}",
            "Experiment=${latestExp?.experimentId ?: "none"}",
            "Critic=${criticReview.verdict}:${criticReview.blockingFailures.joinToString()}",
        )
        val outputs = ArrayList<AiRoleOutput>()
        for (role in AiRole.entries) {
            val input = aiEngine.buildInput(
                role = role,
                symbol = series.symbol,
                timeframeLabel = series.timeframe.label,
                request = "P2.2 command center review for ${role.title}",
                payload = basePayload,
                evidence = evidence,
                requestedAtMs = nowMs,
            )
            outputs.add(aiEngine.execute(input))
        }
        latestRoleOutputs = outputs
        return outputs
    }

    fun createPaperEngine(
        strategy: StrategyDefinition,
        series: MarketSeries,
        templateId: String = "builtin.quant_flow",
        templateVersion: String = "v1",
        initialEquity: Double = 100_000.0,
        costs: ExecutionCosts = DEMO_COSTS,
        positionManagement: PositionManagement = PositionManagement(),
        riskPolicy: PaperRiskPolicy = PaperRiskPolicy(),
        startIndex: Int = 0,
        restored: PaperEngineSnapshot? = null,
        onSnapshot: ((PaperEngineSnapshot) -> Boolean)? = null,
        openEnded: Boolean = false,
    ): PaperTradingEngine = PaperTradingEngine(
        strategy = strategy,
        candles = series.candles,
        symbol = series.symbol,
        timeframeLabel = series.timeframe.label,
        timeframe = series.timeframe,
        templateId = templateId,
        templateVersion = templateVersion,
        initialEquity = initialEquity,
        costs = costs,
        positionManagement = positionManagement,
        riskPolicy = riskPolicy,
        startIndex = startIndex,
        feedLabel = series.feedLabel,
        dataIsSynthetic = series.isSynthetic,
        restored = restored,
        onSnapshot = onSnapshot,
        openEnded = openEnded,
    )

    fun recordPaperSummary(summary: PaperSessionSummary?) {
        latestPaperSummary = summary
    }

    fun commandCenterSnapshot(
        series: MarketSeries,
        nowMs: Long = 0L,
    ): CommandCenterSnapshot {
        val observation = latestObservation?.takeIf { it.symbol == series.symbol && it.timeframeLabel == series.timeframe.label }
        val counts = learningStore.counts()
        val versions = versionStore.all()
        val learningPreview = observation?.observations?.take(12)?.map {
            "${it.category.name}/${it.ruleId}: ${it.polarity.name} conf=${fmt(it.confidence, 2)} [${it.objectivity.name}] ${it.evidence.take(2).joinToString(", ")}"
        } ?: listOf("No observation has been run for ${series.symbol} ${series.timeframe.label} yet.")
        val awaiting = versions.filter { it.state == PromotionState.PAPER_FORWARD_TESTED || it.state == PromotionState.HUMAN_APPROVAL }.map { "${it.versionId} (${it.state.name})" }
        val rejected = versions.filter { it.state == PromotionState.REJECTED || it.state == PromotionState.QUARANTINED }.map { "${it.versionId} (${it.state.name})" }
        val promoted = versionStore.promotedVersions().map { it.versionId }
        return CommandCenterSnapshot(
            symbol = series.symbol,
            timeframeLabel = series.timeframe.label,
            generatedAtEpochMs = nowMs,
            feedStatus = if (series.isSynthetic) FeedStatus.SYNTHETIC else FeedStatus.HISTORICAL,
            feedLabel = series.feedLabel,
            dataIsSynthetic = series.isSynthetic,
            observationSummary = learningPreview,
            missingDataWarnings = (observation?.missingDataWarnings ?: series.dataWarnings).take(8),
            objectiveObservationCount = observation?.objectiveCount ?: 0,
            subjectiveObservationCount = observation?.subjectiveCount ?: 0,
            learningCounts = counts,
            pendingHypotheses = learningStore.allHypotheses().filter { r -> learningStore.result(r.id) == null }.take(12),
            experimentCount = hypothesisEngine.experimentStore.all().size,
            latestExperiments = hypothesisEngine.experimentStore.all().takeLast(5).map { "${it.experimentId}: ${it.verdict}" },
            strategyVersions = versions.map { "${it.versionId}: ${it.state.name}" },
            awaitingHumanApprovalVersions = awaiting,
            rejectedOrQuarantinedVersions = rejected,
            promotedVersions = promoted,
            builtInTemplateCount = templateOs.builtIns().size,
            userTemplateCount = templateOs.userTemplates().size,
            aiDraftCount = templateOs.aiDrafts().size,
            defaultTemplateId = templateOs.repository.defaultTemplateId,
            aiRoleOutputs = latestRoleOutputs.map { "${it.role.title}: ${it.status}${it.errorCode?.let { c -> " ($c)" } ?: ""} - ${it.summary.take(120)}" },
            systemStatus = mapOf(
                "AI model in the deterministic roles" to aiEngine.externalProviderStatus,
                "Deterministic AI roles" to "${AiRole.entries.size} bounded roles (${aiEngine.engineStatus})",
                "Live market data" to "NOT CONFIGURED for the research cycle, which works on the bars it is given",
                "Order flow / macro data" to "NOT CONFIGURED",
                "Brokerage / real-money execution" to "DISABLED BY DESIGN - simulated paper only",
                "D13 decisions" to "All 20 decisions remain UNDECIDED",
                "Data used" to if (series.isSynthetic) "SYNTHETIC DEMO FIXTURE (never LIVE)" else "Caller-supplied historical (not live)",
                "Risk policy" to RiskEngine.POLICY_VERSION,
                "Paper risk policy" to PaperRiskPolicy.CURRENT_VERSION,
                "Strategy promotion" to "Requires explicit HUMAN_APPROVAL and promotion confirmation; autonomous pipelines stop at PAPER_FORWARD_TESTED",
            ),
            latestCycleOutcome = latestCycleOutcome?.let { "${it.cycleId}: ${it.outcome} - ${it.outcomeReason.take(200)}" },
            limitations = (warnings + listOf(
                "Research and simulated trading only. No brokerage order routing or real-money trading exists.",
                "A strategy is never promoted automatically; awaiting-human-approval versions stay PAPER_FORWARD_TESTED until a human records approval and promotion confirmation.",
                "ICT/SMC observations are rule-based subjective interpretations, not market facts.",
            )).distinct(),
        )
    }

    companion object {
        /** Cost assumption of the built-in demo instruments. */
        val DEMO_COSTS = ExecutionCosts(spreadTicks = 1.0, tickSize = 0.0001, slippagePct = 0.01)

        fun defaultWfoConfig(): WalkForwardConfig = WalkForwardConfig(
            inSampleBars = 120,
            testBars = 40,
            trainValidationRatios = listOf(0.7),
            warmUpBars = 50,
            minTrades = 1,
            minEvaluatedWindows = 1,
            maxDrawdownConstraintPct = 30.0,
            monteCarloRuns = 40,
            monteCarloSeed = 20261216L,
        )

        private fun fmt(v: Double?, decimals: Int = 4): String =
            v?.let { if (it.isNaN() || it.isInfinite()) "n/a" else "%.${decimals}f".format(Locale.ROOT, it) } ?: "n/a"
    }
}
