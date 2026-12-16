package com.fot.core.autonomous.evolution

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
import com.fot.core.autonomous.execution.SharedExecutionResult
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.paper.PaperForwardEvaluator
import com.fot.core.autonomous.paper.PaperForwardResult
import com.fot.core.autonomous.research.ExperimentRunOutcome
import com.fot.core.autonomous.research.FailureAnalysisReport
import com.fot.core.autonomous.research.FailureIntelligence
import com.fot.core.autonomous.research.FailureTradeContext
import com.fot.core.autonomous.research.Hypothesis
import com.fot.core.autonomous.research.HypothesisEngine
import com.fot.core.autonomous.research.HypothesisResearchContext
import com.fot.core.autonomous.research.HypothesisTemplate
import com.fot.core.autonomous.research.HypothesisTemplates
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.research.SuccessContext
import com.fot.core.autonomous.research.SuccessIntelligence
import com.fot.core.model.Timeframe
import com.fot.core.strategy.model.StrategyDefinition
import kotlinx.serialization.Serializable
import java.security.MessageDigest

/** Bounded input for one continuous-learning cycle. All evidence comes from supplied simulated trades. */
data class LearningCycleRequest(
    val trades: List<SimulatedTrade>,
    val series: MarketSeries,
    val researchContext: HypothesisResearchContext? = null,
    val baseStrategy: StrategyDefinition = ResearchStrategyFactory.baseTrend(),
    val templateId: String = "builtin.quant_flow",
    val templateVersion: String = "v1",
    val dataQualityFlags: List<String> = emptyList(),
    val maxExperiments: Int = 1,
    val nowMs: Long = 0L,
)

@Serializable
data class CycleExperimentSummary(
    val experimentId: String,
    val hypothesisId: String,
    val templateId: String,
    val verdict: String,
    val summary: String,
    val metrics: Map<String, Double>,
)

@Serializable
data class LearningCycleOutcome(
    val cycleId: String,
    val strategyId: String,
    val baseStrategyVersion: String,
    val symbol: String,
    val timeframeLabel: String,
    val startedAtEpochMs: Long,
    val failureAnalysisId: String,
    val failureByType: Map<String, Int>,
    val failureSummary: String,
    val successAnalysisId: String,
    val successSummary: String,
    val derivedHypothesis: Hypothesis,
    val experiments: List<CycleExperimentSummary>,
    val experimentsRun: Int,
    val maxExperiments: Int,
    val candidateVersionId: String? = null,
    val candidateState: String? = null,
    val outcome: String,
    val outcomeReason: String,
    val awaitingHumanApproval: Boolean = false,
    val autoPromoted: Boolean = false,
    val activeStrategyVersionIdBefore: String? = null,
    val activeStrategyVersionIdAfter: String? = null,
    val paperForward: PaperForwardResult? = null,
    val learningRecordIds: List<String> = emptyList(),
    val evidenceRefs: List<String> = emptyList(),
    val limitations: List<String> = DEFAULT_LIMITATIONS,
    val syntheticResearchOnly: Boolean = true,
) {
    companion object {
        val DEFAULT_LIMITATIONS = listOf(
            "Synthetic deterministic OHLC data only; no live market data, broker or external AI provider is configured.",
            "Learning cycles are bounded (maxExperiments 1..5) and never promote a strategy.",
            "Paper-forward results come from a simulated forward slice of the available series, not unseen live prices or real fills.",
            "Failure and success findings are rule-based associations, not proof of causation.",
            "Explicit HUMAN_APPROVAL plus a separate promotion confirmation is required before any strategy becomes active.",
        )
    }
}

/**
 * Controlled continuous-learning pipeline:
 * TRADE RESULT -> FAILURE/SUCCESS ANALYSIS -> NEW FROZEN HYPOTHESIS -> EXPERIMENT (BACKTEST + WALK-FORWARD + OOS)
 * -> PAPER FORWARD SIMULATION -> RISK REVIEW -> ADVERSARIAL CRITIC REVIEW -> ACCEPT (await human approval) / REJECT.
 *
 * Invariants:
 * - The original hypothesis template is never changed; the derived hypothesis gets a new id and stays frozen.
 * - Experiments are persisted through [HypothesisEngine] and its append-only store.
 * - Every candidate version is immutable and moves only through the [StrategyVersionStore] state gates.
 * - This pipeline NEVER calls submitForHumanApproval or promoteApprovedVersion.
 * - A failed candidate is quarantined or rejected and never replaces an active strategy.
 */
class ContinuousLearningPipeline(
    private val hypothesisEngine: HypothesisEngine = HypothesisEngine(),
    val learningStore: LearningStore = LearningStore(),
    val versionStore: StrategyVersionStore = StrategyVersionStore(),
    private val clock: () -> Long = { 0L },
) {
    fun runCycle(request: LearningCycleRequest): LearningCycleOutcome {
        val now = if (request.nowMs > 0L) request.nowMs else clock()
        val series = request.series
        val trades = request.trades
        val base = request.baseStrategy
        val context = request.researchContext?.takeIf { it.primarySeries.symbol == series.symbol } ?: HypothesisResearchContext(
            primarySeries = series,
            costs = ExecutionCosts(spreadTicks = 1.0, tickSize = 0.0001, slippagePct = 0.01),
            generatedAtEpochMs = now,
        )
        val maxExperiments = request.maxExperiments.coerceIn(1, 5)
        val cycleHash = sha256(
            series.symbol + "|" + series.timeframe.label + "|" + base.id + "@" + base.version + "|" +
                trades.joinToString(",") { it.id + ":" + it.entryIndex + ":" + it.exitIndex + ":" + it.netPnl },
        )
        val cycleId = "cycle-${cycleHash.take(12)}"
        val activeBefore = versionStore.activeVersionId(base.id)

        // 1. Failure and success analysis over the supplied simulated trades.
        val failureCtx = FailureTradeContext(
            symbol = series.symbol,
            timeframeLabel = series.timeframe.label,
            candles = series.candles,
            dataQualityFlags = request.dataQualityFlags,
            generatedAtEpochMs = now,
            syntheticResearchOnly = series.isSynthetic,
        )
        val perTradeReports = trades.map { FailureIntelligence.analyzeTrade(it, failureCtx) }
        val failureFindings = perTradeReports.flatMap { it.findings }
        val failureByType = failureFindings.groupingBy { it.type.name }.eachCount()
        val rootConclusion = if (failureFindings.isEmpty()) {
            FailureIntelligence.ROOT_CAUSE_UNKNOWN + " No rule-based failure finding was triggered for the supplied trades."
        } else {
            perTradeReports.groupingBy { it.rootCauseConclusion }.eachCount().maxByOrNull { it.value }?.key
                ?: FailureIntelligence.ROOT_CAUSE_UNKNOWN
        }
        val failureReport = FailureAnalysisReport(
            analysisId = "fail-$cycleId",
            scope = "TRADE_SET",
            tradeId = null,
            experimentId = null,
            symbol = series.symbol,
            timeframeLabel = series.timeframe.label,
            strategyId = base.id,
            strategyVersion = base.version,
            findings = failureFindings,
            findingsByType = failureByType,
            rootCauseConclusion = rootConclusion,
            summary = "Analysed ${trades.size} simulated trade(s) for ${base.id} v${base.version}; ${failureFindings.size} finding(s) across ${failureByType.size} failure type(s). $rootConclusion",
            dataQualityWarnings = request.dataQualityFlags,
            reproducibleTest = "Inspect the supplied simulated trades in ReplayStrategySession and re-run cycle $cycleId with identical inputs.",
            generatedAtEpochMs = now,
            syntheticResearchOnly = series.isSynthetic,
        )
        val successCtx = SuccessContext(
            symbol = series.symbol,
            timeframeLabel = series.timeframe.label,
            candles = series.candles,
            templateId = request.templateId,
            generatedAtEpochMs = now,
            syntheticResearchOnly = series.isSynthetic,
        )
        val successReport = SuccessIntelligence.analyzeTrades(trades, successCtx)

        // 2. Derive a new frozen hypothesis from the evidence. Templates stay untouched.
        val order = selectTemplateOrder(failureByType.keys, successReport.findings.map { it.category }, cycleHash)
        val primaryTemplateId = order.first()
        val primaryTemplate = HypothesisTemplates.byId(primaryTemplateId)
            ?: error("Hypothesis template '$primaryTemplateId' is missing")
        fun frozen(candidate: Hypothesis): Hypothesis = learningStore.hypothesis(candidate.id) ?: candidate
        val derivedHypothesis = frozen(deriveHypothesis(primaryTemplate, cycleId, cycleHash, now, trades.size, failureByType, successReport.findings.map { it.category }))

        val learningIds = ArrayList<String>()
        collectLearning(learningIds, learningStore.enqueueHypothesis(derivedHypothesis))
        collectLearning(learningIds, learningStore.recordActiveResearch(
            hypothesisId = derivedHypothesis.id,
            title = "Learning cycle $cycleId derived ${primaryTemplateId}",
            note = "Derived from ${trades.size} simulated trade(s); failure types=${failureByType.entries.joinToString { "${it.key}=${it.value}" }.ifEmpty { "none" }}; success patterns=${successReport.findings.joinToString { it.category }.ifEmpty { "none" }}. Criteria were copied from the frozen template before results were viewed.",
            nowMs = now,
        ))
        learningStore.recordFailureAnalysis(derivedHypothesis.id, failureReport, now).forEach { collectLearning(learningIds, it) }
        learningStore.recordSuccessAnalysis(successReport, now)?.let { collectLearning(learningIds, it) }

        // 3. Run bounded experiments. The first template supplies the candidate; later ones are follow-up evidence only.
        val experiments = ArrayList<CycleExperimentSummary>()
        val evidenceRefs = ArrayList<String>()
        var primaryOutcome: ExperimentRunOutcome? = null
        var runs = 0
        for ((index, templateId) in order.take(maxExperiments).withIndex()) {
            val template = HypothesisTemplates.byId(templateId) ?: continue
            val hypothesis = if (index == 0) derivedHypothesis else frozen(deriveHypothesis(
                template, cycleId, cycleHash + "|followup|$index", now, trades.size, failureByType, successReport.findings.map { it.category },
            ))
            if (index > 0) collectLearning(learningIds, learningStore.enqueueHypothesis(hypothesis))
            val runCtx = context.copy(generatedAtEpochMs = now)
            val outcome = hypothesisEngine.runExperiment(hypothesis, runCtx)
            runs++
            if (index == 0) primaryOutcome = outcome
            experiments.add(
                CycleExperimentSummary(
                    experimentId = outcome.record.experimentId,
                    hypothesisId = hypothesis.id,
                    templateId = templateId,
                    verdict = outcome.result.verdict,
                    summary = outcome.result.summary,
                    metrics = outcome.result.metrics,
                ),
            )
            evidenceRefs.add(outcome.record.experimentId)
            learningStore.recordExperimentOutcome(outcome, now).forEach { collectLearning(learningIds, it) }
            if (index > 0) {
                FailureIntelligence.analyzeExperiment(outcome.record, trades, failureCtx).let { report ->
                    learningStore.recordFailureAnalysis(hypothesis.id, report, now).forEach { collectLearning(learningIds, it) }
                }
            }
        }

        val primary = primaryOutcome
            ?: return finishNoCandidate(
                cycleId, base, series, now, failureReport, failureByType, successReport, derivedHypothesis, experiments, runs, maxExperiments,
                outcome = "NO_EXPERIMENT", reason = "No hypothesis template could be executed.", activeBefore, learningIds, evidenceRefs, request,
            ) { afterLearning(learningIds) }

        // 4. Only an ACCEPTED hypothesis with a real candidate change can create a version.
        if (primary.result.verdict != "ACCEPTED") {
            val afterReport = FailureIntelligence.analyzeExperiment(primary.record, trades, failureCtx)
            learningStore.recordFailureAnalysis(derivedHypothesis.id, afterReport, now).forEach { collectLearning(learningIds, it) }
            return finishNoCandidate(
                cycleId, base, series, now, failureReport, failureByType, successReport, derivedHypothesis, experiments, runs, maxExperiments,
                outcome = if (primary.result.verdict == "INCONCLUSIVE") "HYPOTHESIS_INCONCLUSIVE" else "HYPOTHESIS_REJECTED",
                reason = "Derived hypothesis verdict=${primary.result.verdict}; no strategy version was created. ${primary.result.summary.take(300)}",
                activeBefore, learningIds, evidenceRefs, request,
            ) { afterLearning(learningIds) }
        }

        val candidateSpec = candidateFor(primaryTemplate)
        if (candidateSpec == null) {
            return finishNoCandidate(
                cycleId, base, series, now, failureReport, failureByType, successReport, derivedHypothesis, experiments, runs, maxExperiments,
                outcome = "DIAGNOSTIC_ONLY_NO_CANDIDATE",
                reason = "Hypothesis ${primaryTemplateId} is a diagnostic research question; it accepted its criteria but defines no candidate strategy change. No version was created.",
                activeBefore, learningIds, evidenceRefs, request,
            ) { afterLearning(learningIds) }
        }
        val (candidateDef, positionManagement, changeSummary) = candidateSpec
        val uniqueVersion = "${candidateDef.version}-learn-${cycleHash.take(8)}"
        val versionId = "${candidateDef.id}@$uniqueVersion"
        versionStore.find(versionId)?.let { existing ->
            return LearningCycleOutcome(
                cycleId = cycleId,
                strategyId = candidateDef.id,
                baseStrategyVersion = base.version,
                symbol = series.symbol,
                timeframeLabel = series.timeframe.label,
                startedAtEpochMs = now,
                failureAnalysisId = failureReport.analysisId,
                failureByType = failureByType,
                failureSummary = failureReport.summary,
                successAnalysisId = successReport.analysisId,
                successSummary = successReport.summary,
                derivedHypothesis = derivedHypothesis,
                experiments = experiments,
                experimentsRun = runs,
                maxExperiments = maxExperiments,
                candidateVersionId = versionId,
                candidateState = existing.state.name,
                outcome = "ALREADY_RECORDED",
                outcomeReason = "Version $versionId already exists in state ${existing.state.name}; no state was changed and no promotion occurred.",
                awaitingHumanApproval = false,
                autoPromoted = false,
                activeStrategyVersionIdBefore = activeBefore,
                activeStrategyVersionIdAfter = versionStore.activeVersionId(candidateDef.id),
                learningRecordIds = learningIds.toList(),
                evidenceRefs = evidenceRefs.toList(),
            )
        }

        val candidate = candidateDef.copy(
            version = uniqueVersion,
            parentVersionId = "${base.id}@${base.version}",
        )
        val paramsPrev = base.parameters.associate { it.key to it.defaultValue.toString() } + mapOf(
            "stopRule" to base.stopRule.toString(),
            "targetRule" to base.targetRule.toString(),
            "positionManagement" to PositionManagement().toString(),
        )
        val paramsNew = candidate.parameters.associate { it.key to it.defaultValue.toString() } + mapOf(
            "stopRule" to candidate.stopRule.toString(),
            "targetRule" to candidate.targetRule.toString(),
            "positionManagement" to positionManagement.toString(),
        )
        val reason = "Accepted hypothesis ${derivedHypothesis.id} (${primaryTemplateId}) from learning cycle $cycleId; experiment ${primary.record.experimentId}."
        val draftResult = versionStore.createDraftVersion(
            definition = candidate,
            reasonForModification = reason,
            changeSummary = changeSummary,
            parametersPrevious = paramsPrev,
            parametersNew = paramsNew,
            parentVersionId = "${base.id}@${base.version}",
            experimentIds = listOf(primary.record.experimentId),
            nowMs = now,
        )
        val draft = when (draftResult) {
            is VersionStoreResult.Ok -> draftResult.record
            is VersionStoreResult.Error -> return finishNoCandidate(
                cycleId, base, series, now, failureReport, failureByType, successReport, derivedHypothesis, experiments, runs, maxExperiments,
                outcome = "VERSION_CREATE_FAILED", reason = "${draftResult.code}: ${draftResult.message}",
                activeBefore, learningIds, evidenceRefs, request,
            ) { afterLearning(learningIds) }
        }

        fun terminate(quarantine: Boolean, why: String): LearningCycleOutcome {
            val r = if (quarantine) versionStore.quarantineVersion(versionId, why, now) else versionStore.rejectVersion(versionId, why, now)
            val stored = versionStore.find(versionId)
            stored?.let { learningStore.recordStrategyVersion(it, now).forEach { collectLearning(learningIds, it) } }
            val state = (r as? VersionStoreResult.Ok)?.record?.state?.name ?: stored?.state?.name ?: "ERROR"
            return LearningCycleOutcome(
                cycleId = cycleId,
                strategyId = candidate.id,
                baseStrategyVersion = base.version,
                symbol = series.symbol,
                timeframeLabel = series.timeframe.label,
                startedAtEpochMs = now,
                failureAnalysisId = failureReport.analysisId,
                failureByType = failureByType,
                failureSummary = failureReport.summary,
                successAnalysisId = successReport.analysisId,
                successSummary = successReport.summary,
                derivedHypothesis = derivedHypothesis,
                experiments = experiments,
                experimentsRun = runs,
                maxExperiments = maxExperiments,
                candidateVersionId = versionId,
                candidateState = state,
                outcome = if (quarantine) "CANDIDATE_QUARANTINED" else "CANDIDATE_REJECTED",
                outcomeReason = why,
                awaitingHumanApproval = false,
                autoPromoted = false,
                activeStrategyVersionIdBefore = activeBefore,
                activeStrategyVersionIdAfter = versionStore.activeVersionId(candidate.id),
                learningRecordIds = learningIds.toList(),
                evidenceRefs = evidenceRefs.toList(),
            )
        }

        fun failTransition(r: VersionStoreResult, stage: String): LearningCycleOutcome? = when (r) {
            is VersionStoreResult.Ok -> null
            is VersionStoreResult.Error -> terminate(true, "$stage gate failed (${r.code}): ${r.message}")
        }

        when (val submitted = versionStore.submitCandidate(versionId, now)) {
            is VersionStoreResult.Ok -> Unit
            is VersionStoreResult.Error -> return terminate(true, "CANDIDATE submission failed (${submitted.code}): ${submitted.message}")
        }

        val metrics = primary.result.metrics
        val wfWindows = metrics["candidate.oos.testWindows"] ?: 0.0
        val wfTrades = metrics["candidate.oos.trades"] ?: 0.0
        val oosExp = metrics["candidate.oos.expectancyR"]
        val oosPf = metrics["candidate.oos.profitFactor"]
        val oosDd = metrics["candidate.oos.maxDrawdownPct"]
        val fullExp = metrics["candidate.expectancyR"]
        val wfSupported = wfWindows >= 1.0 && wfTrades >= 2.0 && (oosExp ?: 0.0) > 0.0
        val oosOk = wfSupported && primary.record.oosDetail.isNotBlank()

        // 5. BACKTESTED gate from a fresh Backtest Lab run on the candidate.
        val candReport = BacktestLabEngine.run(
            BacktestLabRequest(
                strategy = candidate,
                series = series,
                initialEquity = context.initialEquity,
                costs = context.costs,
                warmUpBars = context.wfoConfig.warmUpBars,
                positionManagement = positionManagement,
                generatedAtEpochMs = now,
            ),
        )
        val candMetrics = candReport.metrics
        val btOk = candReport.status == "OK" && candMetrics != null && candMetrics.tradeCount > 0 && primary.result.verdict == "ACCEPTED"
        val btEvidence = EvidenceRef(
            kind = "BACKTEST",
            refId = candReport.runId,
            summary = "Backtest Lab run ${candReport.runId}: status=${candReport.status}, trades=${candMetrics?.tradeCount ?: 0}, expectancyR=${fmt(candMetrics?.expectancyR)}, profitFactor=${fmt(candMetrics?.profitFactor)}, maxDD%=${fmt(candMetrics?.maxDrawdownPct)}, netPnl=${fmt(candMetrics?.netProfit)}. Data synthetic=${series.isSynthetic}. Config hash=${candReport.reproducibility?.configHash?.take(16) ?: "n/a"}.",
            passed = btOk,
            verdict = if (btOk) "PASSED" else "FAILED",
            reproducibleRef = candReport.reproducibility?.let { "backtest://${it.runId}?config=${it.configHash.take(16)}&data=${it.dataFingerprint.take(16)}" } ?: "",
            createdAtEpochMs = now,
            syntheticResearchOnly = series.isSynthetic,
        )
        evidenceRefs.add(candReport.runId)
        if (!btOk) return terminate(true, "Backtest gate failed: ${btEvidence.summary}")
        failTransition(versionStore.recordBacktest(versionId, btEvidence, now), "BACKTEST")?.let { return it }

        // 6. WALK_FORWARD_VALIDATED gate from the frozen-validation walk-forward of the accepted experiment.
        val wfEvidence = EvidenceRef(
            kind = "WALK_FORWARD",
            refId = primary.record.experimentId,
            summary = "Walk-forward evidence from experiment ${primary.record.experimentId}: testWindows=${wfWindows.toInt()}, OOS trades=${wfTrades.toInt()}, OOS expectancyR=${fmt(oosExp)}, OOS profitFactor=${fmt(oosPf)}, OOS maxDD%=${fmt(oosDd)}, constraint=${fmt(context.wfoConfig.maxDrawdownConstraintPct)}. ${primary.record.oosDetail.take(360)}",
            passed = wfSupported,
            verdict = if (wfSupported) "RESEARCH_SUPPORTED" else "INCONCLUSIVE",
            reproducibleRef = primary.result.reproducibleExperimentRef,
            createdAtEpochMs = now,
            syntheticResearchOnly = series.isSynthetic,
        )
        if (!wfSupported) return terminate(true, "Walk-forward gate failed: ${wfEvidence.summary}")
        failTransition(versionStore.recordWalkForward(versionId, wfEvidence, now), "WALK_FORWARD")?.let { return it }

        // 7. OUT_OF_SAMPLE_VALIDATED gate (independent test slice only).
        val oosEvidence = EvidenceRef(
            kind = "OUT_OF_SAMPLE",
            refId = primary.record.experimentId,
            summary = "Independent OOS test evidence from experiment ${primary.record.experimentId}: testWindows=${wfWindows.toInt()}, test trades=${wfTrades.toInt()}, OOS expectancyR=${fmt(oosExp)}, profitFactor=${fmt(oosPf)}, maxDD%=${fmt(oosDd)}. ${primary.record.oosDetail.take(360)}",
            passed = oosOk,
            verdict = if (oosOk) "PASSED" else "FAILED",
            reproducibleRef = primary.result.reproducibleExperimentRef,
            createdAtEpochMs = now,
            syntheticResearchOnly = series.isSynthetic,
        )
        if (!oosOk) return terminate(true, "Out-of-sample gate failed: ${oosEvidence.summary}")
        failTransition(versionStore.recordOutOfSample(versionId, oosEvidence, now), "OUT_OF_SAMPLE")?.let { return it }

        // 8. PAPER_FORWARD_TESTED gate from the shared PaperTradingEngine on a forward slice.
        val startIndex = paperForwardStartIndex(series.candles.size, context)
        val paperResult = PaperForwardEvaluator.run(
            strategy = candidate,
            series = series,
            startIndex = startIndex,
            initialEquity = context.initialEquity,
            costs = context.costs,
            positionManagement = positionManagement,
            templateId = request.templateId,
            templateVersion = request.templateVersion,
        )
        val paperEvidence = EvidenceRef(
            kind = "PAPER_FORWARD",
            refId = "paper-${paperResult.strategyId}-${paperResult.startIndex}-${paperResult.endIndex}-${cycleHash.take(8)}",
            summary = "Simulated paper-forward run on bars ${paperResult.startIndex}..${paperResult.endIndex} (${paperResult.barsProcessed} bars): decisions=${paperResult.decisionCount}, closed trades=${paperResult.tradeCount}, equity=${fmt(paperResult.equity, 2)}, expectancyR=${fmt(paperResult.expectancyR)}, maxDD%=${fmt(paperResult.maxDrawdownPct)}, risk-blocked/unknown decisions=${paperResult.returnedByRiskBlock}. ${paperResult.reason}",
            passed = paperResult.passed,
            verdict = paperResult.verdict,
            reproducibleRef = "paper-forward://${paperResult.strategyId}@${paperResult.strategyVersion}?start=${paperResult.startIndex}&end=${paperResult.endIndex}",
            createdAtEpochMs = now,
            syntheticResearchOnly = paperResult.dataIsSynthetic,
        )
        learningStore.recordPaperResult(
            resultId = "${cycleId}-${candidate.id.replace('.', '-')}-${cycleHash.take(6)}",
            title = "Paper-forward test: ${candidate.id} v${candidate.version}",
            whatWasLearned = "Simulated paper-forward bars ${paperResult.startIndex}..${paperResult.endIndex}: decisions=${paperResult.decisionCount}, closed trades=${paperResult.tradeCount}, netPnL=${fmt(paperResult.netPnl, 2)}, equity=${fmt(paperResult.equity, 2)}, expectancyR=${fmt(paperResult.expectancyR)}, maxDD%=${fmt(paperResult.maxDrawdownPct)}; risk-blocked/unknown decisions=${paperResult.returnedByRiskBlock}. Verdict=${paperResult.verdict}: ${paperResult.reason}",
            paperTradeIds = paperResult.tradeIds,
            paperJournalRefs = listOf("PaperForwardEvaluator strategy=${paperResult.strategyId}@${paperResult.strategyVersion} bars ${paperResult.startIndex}..${paperResult.endIndex}"),
            whatRemainsUncertain = listOf(
                "Paper-forward simulation is not live trading and uses OHLC fill assumptions with modelled costs.",
                "Only one forward slice of the synthetic series was tested.",
                "No real-money execution or brokerage order submission occurred.",
            ),
            nowMs = now,
        ).let { collectLearning(learningIds, it) }
        if (!paperResult.passed) return terminate(true, "Paper-forward gate failed: ${paperEvidence.summary}")
        failTransition(versionStore.recordPaperForward(versionId, paperEvidence, now), "PAPER_FORWARD")?.let { return it }

        // 9. Deterministic RISK_VALIDATION gate over real candidate backtest trades.
        val riskEval = riskReview(candReport.trades, context, candidate, series)
        val riskEvidence = EvidenceRef(
            kind = "RISK_VALIDATION",
            refId = "risk-${cycleId}-${candReport.runId}",
            summary = riskEval.summary,
            passed = riskEval.passed,
            verdict = if (riskEval.passed) "PASSED" else riskEval.state.name,
            reproducibleRef = "risk://${RiskEngine.POLICY_VERSION}/${candReport.runId}",
            createdAtEpochMs = now,
            syntheticResearchOnly = series.isSynthetic,
            policyVersion = RiskEngine.POLICY_VERSION,
        )
        evidenceRefs.add(riskEvidence.refId)
        if (!riskEval.passed) return terminate(true, "Risk review failed: ${riskEval.summary}")
        failTransition(versionStore.recordRiskReview(versionId, riskEvidence, now), "RISK_VALIDATION")?.let { return it }

        // 10. Independent ADVERSARIAL CRITIC review.
        val degradation = if (fullExp != null && oosExp != null) fullExp - oosExp else null
        val overfitWarning = !wfSupported || (degradation != null && degradation > 0.10)
        val costsModelled = context.costs.spreadTicks > 0.0 || context.costs.slippagePct > 0.0 ||
            context.costs.commissionPerTrade > 0.0 || context.costs.commissionPerUnit > 0.0 || context.costs.swapPerBar > 0.0
        val proposal = CriticProposal(
            proposalId = "learn-${cycleId}-${candidate.id.replace('.', '-')}",
            subject = "Candidate ${candidate.id} v${candidate.version} from hypothesis ${derivedHypothesis.id}",
            candidateDescription = "Derived from ${primaryTemplateId}; changes: ${changeSummary.joinToString("; ")}",
            hypothesisVerdict = primary.result.verdict,
            fullPeriodExpectancyR = fullExp,
            oosTestWindows = wfWindows.toInt(),
            oosTestTrades = wfTrades.toInt(),
            oosExpectancyR = oosExp,
            oosProfitFactor = oosPf,
            oosMaxDrawdownPct = oosDd,
            maxDrawdownConstraintPct = context.wfoConfig.maxDrawdownConstraintPct,
            overfitWarning = overfitWarning,
            lookAheadGuard = primary.record.lookAheadGuard,
            costsModelled = costsModelled,
            alternativeExplanations = (primary.result.alternativeExplanations + "Synthetic single-seed data may produce noise unrelated to the hypothesis.").distinct(),
            evidenceRefs = listOf(primary.record.experimentId, candReport.runId, riskEvidence.refId, paperEvidence.refId),
            riskReviewState = riskEval.state.name,
        )
        val review = AdversarialCriticEngine.review(proposal)
        val criticEvidence = EvidenceRef(
            kind = "CRITIC_REVIEW",
            refId = review.reviewId,
            summary = "${review.summary} Challenges: ${review.challenges.joinToString("; ") { "${it.id}=${if (it.passed) "PASS" else "FAIL"}" }}. ${review.conditions.firstOrNull().orEmpty()}",
            passed = review.verdict == "APPROVE",
            verdict = review.verdict,
            reproducibleRef = "critic://${review.reviewId}",
            createdAtEpochMs = now,
            syntheticResearchOnly = series.isSynthetic,
        )
        evidenceRefs.add(criticEvidence.refId)
        if (review.verdict != "APPROVE") {
            return terminate(false, "Adversarial critic rejected candidate: blocking failures=${review.blockingFailures.joinToString()}. ${review.summary}")
        }
        failTransition(versionStore.recordCriticReview(versionId, criticEvidence, now), "CRITIC_REVIEW")?.let { return it }

        // 11. Accepted for human review only. State stays PAPER_FORWARD_TESTED; never submit approval or promote here.
        val finalRecord = versionStore.find(versionId)
        finalRecord?.let { learningStore.recordStrategyVersion(it, now).forEach { collectLearning(learningIds, it) } }
        val activeAfter = versionStore.activeVersionId(candidate.id)
        return LearningCycleOutcome(
            cycleId = cycleId,
            strategyId = candidate.id,
            baseStrategyVersion = base.version,
            symbol = series.symbol,
            timeframeLabel = series.timeframe.label,
            startedAtEpochMs = now,
            failureAnalysisId = failureReport.analysisId,
            failureByType = failureByType,
            failureSummary = failureReport.summary,
            successAnalysisId = successReport.analysisId,
            successSummary = successReport.summary,
            derivedHypothesis = derivedHypothesis,
            experiments = experiments,
            experimentsRun = runs,
            maxExperiments = maxExperiments,
            candidateVersionId = versionId,
            candidateState = finalRecord?.state?.name ?: "PAPER_FORWARD_TESTED",
            outcome = "AWAITING_HUMAN_APPROVAL",
            outcomeReason = "All automated gates passed: BACKTEST, WALK_FORWARD, OUT_OF_SAMPLE, PAPER_FORWARD, RISK_VALIDATION and CRITIC_REVIEW. Version $versionId remains PAPER_FORWARD_TESTED until an explicit human approval and promotion confirmation are recorded by a human actor.",
            awaitingHumanApproval = true,
            autoPromoted = false,
            activeStrategyVersionIdBefore = activeBefore,
            activeStrategyVersionIdAfter = activeAfter,
            paperForward = paperResult,
            learningRecordIds = learningIds.toList(),
            evidenceRefs = evidenceRefs.toList(),
        )
    }

    private data class CandidateSpec(
        val definition: StrategyDefinition,
        val positionManagement: PositionManagement,
        val changeSummary: List<String>,
    )

    private fun candidateFor(template: HypothesisTemplate): Triple<StrategyDefinition, PositionManagement, List<String>>? {
        val base = ResearchStrategyFactory.baseTrend()
        return when (template.kind) {
            com.fot.core.autonomous.research.EvaluationKind.FILTER_COMPARISON -> {
                val cand = ResearchStrategyFactory.withFilter(base, template.filterKey)
                Triple(
                    cand,
                    PositionManagement(),
                    listOf(
                        "Applied filter '${template.filterKey}' from hypothesis template ${template.templateId} to ${base.id} v${base.version}.",
                        "Entry rules changed; exit, invalidation, stop-loss, target and risk requirements inherited from the frozen candidate definition ${cand.id} v${cand.version}.",
                    ),
                )
            }
            com.fot.core.autonomous.research.EvaluationKind.STOP_MODEL_COMPARISON -> {
                val cand = ResearchStrategyFactory.stopModelCandidate(base)
                Triple(
                    cand,
                    PositionManagement(),
                    listOf(
                        "Changed ATR stop multiple from 1.8 (baseline) to 2.5 (candidate) while keeping entries, exit, target and risk percentage.",
                        "Candidate definition ${cand.id} v${cand.version} selected by hypothesis template ${template.templateId}.",
                    ),
                )
            }
            com.fot.core.autonomous.research.EvaluationKind.POSITION_MANAGEMENT_COMPARISON -> {
                val pm = ResearchStrategyFactory.positionManagementCandidate()
                Triple(
                    base,
                    pm,
                    listOf(
                        "Entry/exit/stop/target rules unchanged; position management set to breakevenAtR=${pm.breakevenAtR}, partialExitAtR=${pm.partialExitAtR} (${pm.partialExitFraction * 100}%), trailingStopAtrMultiple=${pm.trailingStopAtrMultiple} (ATR ${pm.trailingStopAtrPeriod}), maxBarsInTrade=${pm.maxBarsInTrade}.",
                        "Management rule change selected by hypothesis template ${template.templateId}; recorded as a new immutable version.",
                    ),
                )
            }
            com.fot.core.autonomous.research.EvaluationKind.TEMPLATE_REGIME_COMPARISON -> {
                val cand = ResearchStrategyFactory.ictTemplateCandidate()
                Triple(
                    cand,
                    PositionManagement(),
                    listOf(
                        "Candidate strategy ${cand.id} v${cand.version} associated with builtin.ict_pro selected against baseline ${ResearchStrategyFactory.quantTemplateBaseline().id}.",
                        "Selected by hypothesis template ${template.templateId} in the configured target regime.",
                    ),
                )
            }
            com.fot.core.autonomous.research.EvaluationKind.WFO_STRATEGY_COMPARISON -> {
                val cand = ResearchStrategyFactory.structureMomentumCandidate()
                Triple(
                    cand,
                    PositionManagement(),
                    listOf(
                        "Candidate ${cand.id} v${cand.version}: Donchian(20) breakout proxy with EMA20 > EMA50, ADX(14) > 20 and ROC(10) > 0.",
                        "Selected by hypothesis template ${template.templateId}; stop ATR x1.8 and 2.0R target unchanged from research baseline.",
                    ),
                )
            }
            com.fot.core.autonomous.research.EvaluationKind.TIMEFRAME_COMPARISON,
            com.fot.core.autonomous.research.EvaluationKind.LOSS_REGIME_DIAGNOSTIC -> null
        }
    }

    private data class RiskReviewOutcome(val passed: Boolean, val state: RiskState, val summary: String)

    private fun riskReview(
        trades: List<SimulatedTrade>,
        context: HypothesisResearchContext,
        candidate: StrategyDefinition,
        series: MarketSeries,
    ): RiskReviewOutcome {
        if (trades.isEmpty()) {
            return RiskReviewOutcome(false, RiskState.UNKNOWN, "Risk review could not evaluate any candidate trade; state UNKNOWN (never PASS).")
        }
        val evaluated = trades.take(25)
        val counts = LinkedHashMap<String, Int>()
        var worst = RiskState.PASS
        val reasons = ArrayList<String>()
        for (trade in evaluated) {
            val eval = RiskEngine.evaluate(
                RiskInput(
                    symbol = trade.symbol,
                    direction = trade.direction,
                    entry = trade.entryPrice,
                    stopLoss = trade.initialStopPrice,
                    takeProfit = trade.targetPrice,
                    accountEquity = context.initialEquity,
                    requestedQuantity = null,
                    openExposure = 0.0,
                    dailyPnlPct = 0.0,
                    currentDrawdownPct = 0.0,
                    maxRiskPerTradePct = candidate.riskRequirements.maxRiskPerTradePercent,
                    maxDailyLossPct = candidate.riskRequirements.maxDailyLossPercent,
                    maxDrawdownPct = context.wfoConfig.maxDrawdownConstraintPct ?: 100.0,
                    minRiskReward = candidate.riskRequirements.minRiskReward,
                    feedStatus = if (series.isSynthetic) "SYNTHETIC" else "HISTORICAL",
                    dataFresh = true,
                ),
            )
            counts[eval.state.name] = (counts[eval.state.name] ?: 0) + 1
            worst = when {
                worst == RiskState.BLOCKED || eval.state == RiskState.BLOCKED -> RiskState.BLOCKED
                worst == RiskState.UNKNOWN || eval.state == RiskState.UNKNOWN -> RiskState.UNKNOWN
                worst == RiskState.WARNING || eval.state == RiskState.WARNING -> RiskState.WARNING
                else -> RiskState.PASS
            }
            if (eval.state == RiskState.BLOCKED || eval.state == RiskState.UNKNOWN) {
                reasons.add("trade ${trade.id}: ${eval.reasons.take(2).joinToString("; ")}")
            }
        }
        // WARNING is not a pass for the risk gate; the adversarial critic also rejects WARNING risk review.
        val passed = worst == RiskState.PASS
        val summary = "Deterministic RiskEngine ${RiskEngine.POLICY_VERSION} evaluated ${evaluated.size} of ${trades.size} candidate trade bracket(s) from Backtest Lab: states=${counts.entries.joinToString { "${it.key}=${it.value}" }}; worst=$worst. " +
            (if (reasons.isNotEmpty()) "Blocking/unknown reasons: ${reasons.take(3).joinToString(" | ")}. " else "") +
            "Risk review checks bracket validity, minimum R/R, fixed-fractional position sizing, exposure, daily loss, drawdown, cost ratio and feed status. UNKNOWN is never treated as PASS. Simulated research only."
        return RiskReviewOutcome(passed, worst, summary)
    }

    private fun paperForwardStartIndex(size: Int, context: HypothesisResearchContext): Int {
        val minNeeded = context.wfoConfig.warmUpBars + context.wfoConfig.inSampleBars + context.wfoConfig.testBars
        val forward = maxOf(size * 3 / 4, minNeeded - context.wfoConfig.inSampleBars)
        return forward.coerceIn(1, (size - 2).coerceAtLeast(1))
    }

    private fun deriveHypothesis(
        template: HypothesisTemplate,
        cycleId: String,
        seed: String,
        now: Long,
        tradeCount: Int,
        failureByType: Map<String, Int>,
        successCategories: List<String>,
    ): Hypothesis {
        val base = HypothesisTemplates.toHypothesis(template, now)
        val h = sha256(seed).take(8)
        return base.copy(
            id = "hyp-learn-${template.templateId.replace('_', '-')}-$h",
            plannedExperimentId = "exp-learn-${template.templateId.replace('_', '-')}-$h",
            limitations = base.limitations + listOf(
                "Derived by ContinuousLearningPipeline cycle $cycleId from $tradeCount simulated trade(s); failure types=${failureByType.entries.joinToString { "${it.key}=${it.value}" }.ifEmpty { "none" }}; success patterns=${successCategories.joinToString().ifEmpty { "none" }}.",
            ),
            reproducibleExperimentRef = "learn-cycle://$cycleId/template/${template.templateId}",
            createdAtEpochMs = now,
            frozenBeforeValidation = true,
            syntheticResearchOnly = true,
        )
    }

    private fun selectTemplateOrder(failureTypes: Set<String>, successCategories: List<String>, seed: String): List<String> {
        val preferred = ArrayList<String>()
        fun add(templateId: String) {
            if (HypothesisTemplates.byId(templateId) != null && templateId !in preferred) preferred.add(templateId)
        }
        val f = failureTypes
        val s = successCategories
        for (type in f) {
            when (type) {
                "EXCESSIVE_COSTS", "OVERTRADING" -> { add("filter_missed_opportunities"); add("volatility_filter_drawdown") }
                "PREMATURE_EXIT", "DELAYED_EXIT", "POOR_STOP_PLACEMENT" -> { add("position_management_expectancy"); add("stop_loss_model_expectancy") }
                "LATE_ENTRY", "BAD_ENTRY", "FALSE_BREAKOUT", "LIQUIDITY_TRAP" -> { add("sweep_displacement_quality"); add("fvg_confirmation_false_entries") }
                "INCORRECT_MARKET_REGIME", "INCORRECT_MTF_ALIGNMENT" -> { add("ema_alignment_trending_regime"); add("structure_momentum_oos") }
                "INDICATOR_LAG" -> { add("fvg_confirmation_false_entries"); add("timeframe_performance_differences") }
                "INSUFFICIENT_STATISTICAL_EVIDENCE" -> { add("volatility_filter_drawdown"); add("ema_alignment_trending_regime") }
                "STRATEGY_OVERFITTING" -> { add("structure_momentum_oos"); add("volatility_filter_drawdown") }
                "INCORRECT_MULTI_TIMEFRAME_ALIGNMENT" -> add("timeframe_performance_differences")
                "DATA_QUALITY_FAILURE", "EXECUTION_MODEL_FAILURE" -> Unit
            }
        }
        for (cat in s) {
            when (cat) {
                "FAVORABLE_REGIME", "REGIME_DEPENDENCE" -> add("ema_alignment_trending_regime")
                "ENTRY_PATTERN", "CONFIRMATION", "FILTER" -> add("fvg_confirmation_false_entries")
                "EXIT_LOGIC" -> add("position_management_expectancy")
                "TIMEFRAME_DEPENDENCY" -> add("timeframe_performance_differences")
            }
        }
        // Deterministic fallback rotation seeded by the cycle hash so different evidence can test different questions.
        val rotation = listOf(
            "sweep_displacement_quality",
            "volatility_filter_drawdown",
            "stop_loss_model_expectancy",
            "ema_alignment_trending_regime",
            "structure_momentum_oos",
            "position_management_expectancy",
            "fvg_confirmation_false_entries",
            "filter_missed_opportunities",
        )
        val offset = (seed.takeLast(4).toIntOrNull(16) ?: 0) % rotation.size
        rotation.drop(offset).forEach { add(it) }
        rotation.take(offset).forEach { add(it) }
        HypothesisTemplates.all.forEach { add(it.templateId) }
        return preferred
    }

    private fun finishNoCandidate(
        cycleId: String,
        base: StrategyDefinition,
        series: MarketSeries,
        now: Long,
        failureReport: FailureAnalysisReport,
        failureByType: Map<String, Int>,
        successReport: com.fot.core.autonomous.research.SuccessAnalysisReport,
        derivedHypothesis: Hypothesis,
        experiments: List<CycleExperimentSummary>,
        runs: Int,
        maxExperiments: Int,
        outcome: String,
        reason: String,
        activeBefore: String?,
        learningIds: ArrayList<String>,
        evidenceRefs: List<String>,
        request: LearningCycleRequest,
        onFinish: () -> Unit,
    ): LearningCycleOutcome {
        onFinish()
        return LearningCycleOutcome(
            cycleId = cycleId,
            strategyId = base.id,
            baseStrategyVersion = base.version,
            symbol = series.symbol,
            timeframeLabel = series.timeframe.label,
            startedAtEpochMs = now,
            failureAnalysisId = failureReport.analysisId,
            failureByType = failureByType,
            failureSummary = failureReport.summary,
            successAnalysisId = successReport.analysisId,
            successSummary = successReport.summary,
            derivedHypothesis = derivedHypothesis,
            experiments = experiments,
            experimentsRun = runs,
            maxExperiments = maxExperiments,
            outcome = outcome,
            outcomeReason = reason,
            awaitingHumanApproval = false,
            autoPromoted = false,
            activeStrategyVersionIdBefore = activeBefore,
            activeStrategyVersionIdAfter = versionStore.activeVersionId(base.id),
            learningRecordIds = learningIds.toList(),
            evidenceRefs = evidenceRefs,
        )
    }

    private fun afterLearning(learningIds: ArrayList<String>) {
        // Learning records are appended as they are produced; this hook exists so no-candidate paths
        // still expose the latest record ids in the returned outcome.
    }

    private fun collectLearning(target: MutableList<String>, result: LearningStoreResult?) {
        when (result) {
            is LearningStoreResult.Ok -> target.add(result.record.id)
            is LearningStoreResult.AlreadyExists -> target.add(result.record.id)
            is LearningStoreResult.OkResult -> Unit
            is LearningStoreResult.Error -> Unit
            null -> Unit
        }
    }

    private fun fmt(v: Double?, decimals: Int = 4): String =
        v?.let { if (it.isNaN() || it.isInfinite()) "n/a" else "%.${decimals}f".format(it) } ?: "n/a"

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
