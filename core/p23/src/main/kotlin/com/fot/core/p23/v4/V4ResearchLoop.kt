package com.fot.core.p23.v4

import com.fot.core.autonomous.ai.AdversarialCriticEngine
import com.fot.core.autonomous.ai.CriticProposal
import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.orchestration.AutonomousOrchestrator
import com.fot.core.model.Direction
import com.fot.core.p23.P23Facade
import com.fot.core.p23.agent.MemoryRecordResult
import com.fot.core.p23.agent.ResearchMemoryCategory
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.risk.RiskPolicyConfig
import com.fot.core.p23.research.VectorBtAdapter
import com.fot.core.p23.v4.protocol.ProtocolRunOptions
import com.fot.core.p23.v4.protocol.ResearchDossier
import com.fot.core.p23.v4.protocol.ResearchProtocol
import com.fot.core.p23.v4.protocol.ResearchProtocolSpec

data class ResearchLoopBudgets(
    val maxCycles: Int = 3,
    val maxExperiments: Int = 2,
    val maxRuntimeMs: Long = 15_000L,
    val maxConsecutiveFailures: Int = 1,
    val maxFollowUps: Int = 5,
) {
    fun sanitized(): ResearchLoopBudgets = copy(
        maxCycles = maxCycles.coerceIn(1, 20),
        maxExperiments = maxExperiments.coerceIn(0, 20),
        maxRuntimeMs = maxRuntimeMs.coerceIn(100L, 1_800_000L),
        maxConsecutiveFailures = maxConsecutiveFailures.coerceIn(1, 10),
        maxFollowUps = maxFollowUps.coerceIn(0, 20),
    )
}

data class V4ResearchLoopOutcome(
    val cycleIndex: Int,
    val hypothesisId: String,
    val action: String,
    val verdict: String? = null,
    val criticVerdict: String? = null,
    val riskState: String? = null,
    val duplicate: Boolean = false,
    val memoryReference: String? = null,
    val summary: String = "",
    val error: String? = null,
)

data class V4ResearchLoopReport(
    val loopId: String,
    val startedAtMs: Long,
    val completedAtMs: Long,
    val budgets: ResearchLoopBudgets,
    val cyclesExecuted: Int,
    val experimentsExecuted: Int,
    val duplicateSkipped: Int,
    val outcomes: List<V4ResearchLoopOutcome>,
    val followUpQuestions: List<String>,
    val memoryReferences: List<String>,
    val stopReason: String,
    val cancelled: Boolean,
    val timedOut: Boolean,
    val autoPromotionApplied: Boolean = false,
    val realMoneyExecution: Boolean = false,
    val memoryIntegrityProblems: List<String> = emptyList(),
    val limitations: List<String>,
    val note: String,
)

/**
 * Bounded autonomous research loop over existing queued hypotheses, the existing Hypothesis
 * Engine, memory store, deterministic critic and V4 risk context. It deduplicates already
 * evaluated hypotheses, collects follow-up questions, enforces cycle/experiment/time/failure
 * budgets and cooperative cancellation. It never modifies hypothesis criteria, never creates a
 * live order and never promotes or replaces a strategy.
 */
object V4AutonomousResearchLoop {
    const val VERSION = "FOT-V4-research-loop/1"

    /**
     * V5 R04: one full 15-step research-protocol run over a selected dataset, under this loop's
     * budgets (sanitized runtime cap; `maxExperiments = 0` stops before the experiment is defined).
     */
    fun runProtocol(
        protocol: ResearchProtocol,
        spec: ResearchProtocolSpec,
        budgets: ResearchLoopBudgets = ResearchLoopBudgets(),
        cancellation: OptimizationCancellation = OptimizationCancellation(),
    ): ResearchDossier = protocol.run(spec, budgets, ProtocolRunOptions(cancellation = cancellation))

    fun run(
        series: MarketSeries,
        orchestrator: AutonomousOrchestrator,
        facade: P23Facade,
        budgets: ResearchLoopBudgets = ResearchLoopBudgets(),
        cancellation: OptimizationCancellation = OptimizationCancellation(),
        nowMs: () -> Long,
    ): V4ResearchLoopReport {
        val b = budgets.sanitized()
        val started = nowMs()
        val loopId = "v4-loop-${Hashing.sha256("${series.symbol}|${series.timeframe.label}|$started|${b.maxCycles}").take(10)}"
        val outcomes = ArrayList<V4ResearchLoopOutcome>()
        val followUps = ArrayList<String>()
        val memoryRefs = ArrayList<String>()
        var cyclesExecuted = 0
        var experimentsExecuted = 0
        var duplicateSkipped = 0
        var consecutiveFailures = 0
        var stopReason = "QUEUE_EXHAUSTED"
        var cancelled = false
        var timedOut = false
        val limitations = ArrayList<String>()
        val dataset = facade.validateSeries(series, started)
        val datasetFingerprint = VectorBtAdapter.datasetFingerprint(series.candles, series.timeframe.minutes)
        val hypothesisQueue = orchestrator.hypothesisQueue().ifEmpty {
            runCatching { orchestrator.seedHypothesisQueue(started) }.getOrDefault(emptyList())
        }
        if (hypothesisQueue.isEmpty()) {
            stopReason = "NO_HYPOTHESES"
        } else if (b.maxExperiments == 0) {
            stopReason = "EXPERIMENT_BUDGET_ZERO"
        }
        val seen = HashSet<String>()
        for (hypothesis in hypothesisQueue) {
            if (cancellation.isCancelled) { cancelled = true; stopReason = "CANCELLED"; break }
            if (nowMs() - started > b.maxRuntimeMs) { timedOut = true; stopReason = "TIME_BUDGET_REACHED"; break }
            if (cyclesExecuted >= b.maxCycles) { stopReason = "MAX_CYCLES_REACHED"; break }
            if (experimentsExecuted >= b.maxExperiments) { stopReason = "MAX_EXPERIMENTS_REACHED"; break }
            cyclesExecuted++
            val existingResult = orchestrator.learningStore.result(hypothesis.id)
            val isDuplicate = hypothesis.id in seen || existingResult != null
            if (isDuplicate) {
                duplicateSkipped++
                outcomes.add(
                    V4ResearchLoopOutcome(
                        cycleIndex = cyclesExecuted, hypothesisId = hypothesis.id,
                        action = "DUPLICATE_SKIPPED", verdict = existingResult?.verdict,
                        duplicate = true, summary = "Already evaluated/seen in this loop or persisted store; not re-run.",
                    ),
                )
                continue
            }
            seen.add(hypothesis.id)
            if (nowMs() - started > b.maxRuntimeMs) { timedOut = true; stopReason = "TIME_BUDGET_REACHED"; break }
            val outcome = runCatching { orchestrator.runHypothesis(hypothesis, series, nowMs = nowMs()) }.getOrNull()
            experimentsExecuted++
            if (outcome == null) {
                consecutiveFailures++
                val err = "Existing Hypothesis Engine failed to execute ${hypothesis.id}."
                val record = facade.recordMemory(
                    runId = "$loopId-${hypothesis.id}", category = ResearchMemoryCategory.FAILED_EXPERIMENT,
                    statement = "Bounded research loop $loopId failed to execute ${hypothesis.id}: $err",
                    evidenceRefs = listOf("loop:$loopId", "hypothesis:${hypothesis.id}"),
                    limitations = listOf("No experiment result produced; failure recorded honestly."),
                    uncertaintyNote = "No verdict or edge claim from a failed experiment.",
                    recordedAtMs = nowMs(), datasetFingerprint = datasetFingerprint,
                    symbol = series.symbol, timeframe = series.timeframe.label,
                    qualityState = dataset.quality.name, verificationState = "OBSERVED_FAILURE",
                )
                val memRef = when (record) {
                    is MemoryRecordResult.Recorded -> "memory:${record.entry.id}"
                    is MemoryRecordResult.Rejected -> "NOT_RECORDED:${record.code}"
                }
                if (memRef.startsWith("memory:")) memoryRefs.add(memRef)
                outcomes.add(
                    V4ResearchLoopOutcome(
                        cycleIndex = cyclesExecuted, hypothesisId = hypothesis.id, action = "EXPERIMENT_FAILED",
                        memoryReference = memRef, error = err, summary = err,
                    ),
                )
                if (consecutiveFailures >= b.maxConsecutiveFailures) {
                    stopReason = "MAX_CONSECUTIVE_FAILURES_REACHED"
                    break
                }
                continue
            }
            consecutiveFailures = 0
            val record = outcome.record
            val riskEval = facade.evaluateV4PaperRisk(series.symbol, Direction.NEUTRAL, null, null, null, series = series, atMs = nowMs())
            val riskState = riskEval.risk.state
            val oosWindows = (record.metrics["candidate.oos.testWindows"] ?: 0.0).toInt()
            val oosTrades = (record.metrics["candidate.oos.trades"] ?: 0.0).toInt()
            val criticProposal = CriticProposal(
                proposalId = hypothesis.id, subject = "${hypothesis.id} on ${series.symbol} ${series.timeframe.label}",
                hypothesisVerdict = record.verdict, fullPeriodExpectancyR = record.metrics["candidate.expectancyR"],
                oosTestWindows = oosWindows, oosTestTrades = oosTrades,
                oosExpectancyR = record.metrics["candidate.oos.expectancyR"],
                oosProfitFactor = record.metrics["candidate.oos.profitFactor"],
                oosMaxDrawdownPct = record.metrics["candidate.oos.maxDrawdownPct"],
                maxDrawdownConstraintPct = RiskPolicyConfig().maxDrawdownPct,
                overfitWarning = series.isSynthetic || oosWindows < 1 || oosTrades < 10,
                lookAheadGuard = record.lookAheadGuard, costsModelled = true,
                alternativeExplanations = record.alternativeExplanations.ifEmpty { listOf("Alternative explanation not supplied; missing evidence defaults to critic rejection.") },
                evidenceRefs = listOfNotNull(hypothesis.id, record.experimentId, record.reproducibleRef.takeIf { it.isNotBlank() }, "dataset:$datasetFingerprint").distinct(),
                riskReviewState = riskState.name,
            )
            val critic = AdversarialCriticEngine.review(criticProposal)
            val category = when {
                series.isSynthetic -> ResearchMemoryCategory.KNOWN_DATA_LIMITATION
                record.verdict == "REJECTED" -> ResearchMemoryCategory.REJECTED_HYPOTHESIS
                record.verdict == "ACCEPTED" -> ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT
                record.verdict == "INCONCLUSIVE" -> ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT
                else -> ResearchMemoryCategory.FAILED_EXPERIMENT
            }
            val statement = when (category) {
                ResearchMemoryCategory.KNOWN_DATA_LIMITATION -> "Bounded loop $loopId on synthetic data for ${hypothesis.id}: verdict=${record.verdict}; critic=${critic.verdict}; risk=${riskState.name}. Synthetic data cannot establish market edge and no run card verified claim is made."
                ResearchMemoryCategory.REJECTED_HYPOTHESIS -> "Bounded loop $loopId rejected hypothesis ${hypothesis.id}: ${record.summary.take(200)}"
                ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT -> "Bounded loop $loopId produced ${record.verdict} for ${hypothesis.id} (requires verified Run Card + critic acceptance before any VERIFIED_FINDING claim). ${record.summary.take(180)}"
                else -> "Bounded loop outcome for ${hypothesis.id}: ${record.verdict}."
            }
            val memResult = facade.recordMemory(
                runId = record.experimentId, category = category, statement = statement,
                evidenceRefs = listOf("experiment:${record.experimentId}", "hypothesis:${hypothesis.id}", "loop:$loopId") + listOfNotNull(record.reproducibleRef.takeIf { it.isNotBlank() }),
                limitations = (record.limitations + record.uncertaintyNotesOrEmpty()).distinct().take(8),
                uncertaintyNote = "Critic=${critic.verdict}; risk=${riskState.name}; no calibrated probability; no automatic promotion.",
                recordedAtMs = nowMs(), datasetFingerprint = datasetFingerprint,
                strategyVersion = hypothesis.strategyConfigurations.firstOrNull() ?: "baseline",
                regime = series.regimeByIndex?.lastOrNull() ?: "UNKNOWN",
                symbol = series.symbol, timeframe = series.timeframe.label,
                qualityState = dataset.quality.name,
                invalidationConditions = listOf("Invalidate when dataset fingerprint, hypothesis criteria, strategy version or costs change."),
                verificationState = when (category) {
                    ResearchMemoryCategory.KNOWN_DATA_LIMITATION -> "KNOWN_LIMITATION"
                    ResearchMemoryCategory.REJECTED_HYPOTHESIS -> "REJECTED"
                    ResearchMemoryCategory.INCONCLUSIVE_EXPERIMENT -> "INCONCLUSIVE"
                    else -> "OBSERVED_FAILURE"
                },
            )
            val memRef = when (memResult) {
                is MemoryRecordResult.Recorded -> "memory:${memResult.entry.id}"
                is MemoryRecordResult.Rejected -> "NOT_RECORDED:${memResult.code}"
            }
            if (memRef.startsWith("memory:")) memoryRefs.add(memRef)
            if (followUps.size < b.maxFollowUps) {
                val followUp = when {
                    series.isSynthetic -> "Follow-up: re-test ${hypothesis.id} on non-synthetic provider data with independent OOS and explicit costs; synthetic result is not edge evidence."
                    record.verdict == "ACCEPTED" && critic.verdict != "APPROVE" -> "Follow-up: address critic blocking failures for ${hypothesis.id} (${critic.blockingFailures.joinToString().ifBlank { "missing evidence" }}) before another experiment."
                    record.verdict == "REJECTED" -> "Follow-up: investigate regime/window boundaries where ${hypothesis.id} fails without changing frozen criteria."
                    else -> "Follow-up: collect stronger OOS/cost evidence for ${hypothesis.id} in a fresh pre-registered experiment."
                }
                if (followUp !in followUps) followUps.add(followUp)
            }
            outcomes.add(
                V4ResearchLoopOutcome(
                    cycleIndex = cyclesExecuted, hypothesisId = hypothesis.id, action = "EXPERIMENT_RUN",
                    verdict = record.verdict, criticVerdict = critic.verdict, riskState = riskState.name,
                    duplicate = false, memoryReference = memRef, summary = record.summary.take(240),
                ),
            )
            if (nowMs() - started > b.maxRuntimeMs) { timedOut = true; stopReason = "TIME_BUDGET_REACHED"; break }
        }
        if (cancellation.isCancelled && !cancelled) { cancelled = true; stopReason = "CANCELLED" }
        limitations.add("Follow-up questions are recorded for future pre-registration and are NOT auto-executed; only existing queued hypotheses within budget run.")
        limitations.add("Loop uses existing queued hypotheses frozen before results; it never mutates criteria, promotes versions or sends real orders.")
        limitations.add("Risk state in outcome is a paper-safety evaluation for context; no simulated paper entry is requested by the research loop.")
        val integrity = runCatching { facade.verifyMemoryIntegrity() }.getOrDefault(emptyList())
        return V4ResearchLoopReport(
            loopId = loopId, startedAtMs = started, completedAtMs = nowMs(), budgets = b,
            cyclesExecuted = cyclesExecuted, experimentsExecuted = experimentsExecuted,
            duplicateSkipped = duplicateSkipped, outcomes = outcomes.toList(), followUpQuestions = followUps.toList(),
            memoryReferences = memoryRefs.distinct(), stopReason = stopReason, cancelled = cancelled, timedOut = timedOut,
            autoPromotionApplied = false, realMoneyExecution = false, memoryIntegrityProblems = integrity,
            limitations = limitations.distinct(),
            note = "Bounded autonomous research loop $VERSION: cycles=$cyclesExecuted/${b.maxCycles}, experiments=$experimentsExecuted/${b.maxExperiments}, duplicatesSkipped=$duplicateSkipped, maxRuntimeMs=${b.maxRuntimeMs}, stopReason=$stopReason. No automatic promotion; no production strategy replacement.",
        )
    }

    private fun com.fot.core.autonomous.research.ExperimentRecord.uncertaintyNotesOrEmpty(): List<String> =
        listOfNotNull("Critic and risk outcomes are evaluated separately; synthetic/limited samples cannot establish edge.")
}
