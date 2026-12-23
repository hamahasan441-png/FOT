package com.fot.core.autonomous.evolution

import com.fot.core.autonomous.research.CriterionCheck
import com.fot.core.autonomous.research.ExperimentRunOutcome
import com.fot.core.autonomous.research.FailureAnalysisReport
import com.fot.core.autonomous.research.Hypothesis
import com.fot.core.autonomous.research.HypothesisResult
import com.fot.core.autonomous.research.SuccessAnalysisReport
import com.fot.core.autonomous.storage.JsonFileStore
import kotlinx.serialization.Serializable
import java.io.File
import java.util.Locale

@Serializable
enum class LearningSection(val label: String) {
    ACTIVE_RESEARCH("Active Research"),
    HYPOTHESIS_QUEUE("Hypothesis Queue"),
    COMPLETED_EXPERIMENTS("Completed Experiments"),
    SUCCESSFUL_PATTERNS("Successful Patterns"),
    FAILED_PATTERNS("Failed Patterns"),
    ROOT_CAUSE_REPORTS("Root Cause Reports"),
    STRATEGY_EVOLUTION("Strategy Evolution"),
    WALK_FORWARD_RESULTS("Walk-Forward Results"),
    OUT_OF_SAMPLE_RESULTS("Out-of-Sample Results"),
    PAPER_TRADING_RESULTS("Paper Trading Results"),
    REJECTED_CANDIDATES("Rejected Candidates"),
    APPROVED_STRATEGY_VERSIONS("Approved Strategy Versions"),
}

@Serializable
data class LearningRecord(
    val id: String,
    val section: LearningSection,
    val title: String,
    val whatWasLearned: String,
    val evidenceTradeIds: List<String> = emptyList(),
    val evidenceExperimentIds: List<String> = emptyList(),
    val evidenceHypothesisIds: List<String> = emptyList(),
    val marketRegime: String? = null,
    val cause: String? = null,
    val supportingEvidence: List<String> = emptyList(),
    val alternativeExplanations: List<String> = emptyList(),
    val whatChangedInStrategy: String? = null,
    val changeValidated: Boolean? = null,
    val whatRemainsUncertain: List<String> = emptyList(),
    val strategyVersionId: String? = null,
    val paperTradeIds: List<String> = emptyList(),
    val createdAtEpochMs: Long = 0L,
    val syntheticResearchOnly: Boolean = true,
)

@Serializable
data class LearningStoreFile(
    val schemaVersion: Int = 1,
    val records: List<LearningRecord> = emptyList(),
    val hypotheses: List<Hypothesis> = emptyList(),
    val hypothesisResults: List<HypothesisResult> = emptyList(),
)

sealed interface LearningStoreResult {
    data class Ok(val record: LearningRecord) : LearningStoreResult
    data class OkResult(val hypothesisResult: HypothesisResult) : LearningStoreResult
    data class AlreadyExists(val record: LearningRecord) : LearningStoreResult
    data class Error(val code: String, val message: String) : LearningStoreResult
}

/**
 * Persistent Learning Center ledger. Only real records supplied by experiments, failure/success
 * analysis, strategy evolution and paper trading are stored. Counts are computed from those
 * records; no fabricated numbers or statistics are generated here.
 */
class LearningStore(
    file: File? = null,
    private val clock: () -> Long = { 0L },
) {
    private val store: JsonFileStore<LearningStoreFile>? = file?.let {
        JsonFileStore(
            file = it,
            serializer = LearningStoreFile.serializer(),
            schemaSupported = { f -> f.schemaVersion == 1 },
            schemaWarning = { f -> "Unsupported learning store schema ${f.schemaVersion}" },
        )
    }
    private val records = LinkedHashMap<String, LearningRecord>()
    private val hypotheses = LinkedHashMap<String, Hypothesis>()
    private val results = LinkedHashMap<String, HypothesisResult>()
    var lastLoadWarning: String? = null
        private set
    var lastPersistWarning: String? = null
        private set

    init {
        val decoded = store?.load { LearningStoreFile() } ?: LearningStoreFile()
        lastLoadWarning = store?.lastLoadWarning
        decoded.records.forEach { records[it.id] = it }
        decoded.hypotheses.forEach { hypotheses[it.id] = it }
        decoded.hypothesisResults.forEach { results[it.hypothesisId] = it }
    }

    @Synchronized fun allRecords(): List<LearningRecord> = records.values.toList()
    @Synchronized fun bySection(section: LearningSection): List<LearningRecord> = records.values.filter { it.section == section }
    @Synchronized fun counts(): Map<LearningSection, Int> = LearningSection.entries.associateWith { s -> records.values.count { it.section == s } }
    @Synchronized fun count(section: LearningSection): Int = records.values.count { it.section == section }
    @Synchronized fun find(recordId: String): LearningRecord? = records[recordId]
    @Synchronized fun allHypotheses(): List<Hypothesis> = hypotheses.values.toList()
    @Synchronized fun hypothesis(id: String): Hypothesis? = hypotheses[id]
    @Synchronized fun result(hypothesisId: String): HypothesisResult? = results[hypothesisId]
    @Synchronized fun allResults(): List<HypothesisResult> = results.values.toList()
    @Synchronized fun sectionsSnapshot(): Map<LearningSection, List<LearningRecord>> = LearningSection.entries.associateWith { bySection(it) }

    /** Appends an immutable learning record. Existing ids are never overwritten. */
    @Synchronized fun add(record: LearningRecord): LearningStoreResult {
        records[record.id]?.let { return LearningStoreResult.AlreadyExists(it) }
        if (record.id.isBlank() || record.title.isBlank() || record.whatWasLearned.isBlank()) {
            return LearningStoreResult.Error("INVALID_RECORD", "Learning record needs id, title and whatWasLearned")
        }
        val stamped = record.copy(createdAtEpochMs = if (record.createdAtEpochMs > 0L) record.createdAtEpochMs else clock())
        records[stamped.id] = stamped
        if (!persist()) {
            records.remove(stamped.id)
            return LearningStoreResult.Error("PERSIST_FAILED", "Learning record could not be persisted")
        }
        return LearningStoreResult.Ok(stamped)
    }

    /** Saves a hypothesis definition. Once saved, an identical id with different content is rejected. */
    @Synchronized fun saveHypothesis(hypothesis: Hypothesis): LearningStoreResult? {
        val existing = hypotheses[hypothesis.id]
        if (existing != null) {
            return if (existing == hypothesis) null else LearningStoreResult.Error("HYPOTHESIS_IMMUTABLE", "Hypothesis ${hypothesis.id} already exists with different content; hypotheses cannot be changed after creation/validation")
        }
        hypotheses[hypothesis.id] = hypothesis
        if (!persist()) {
            hypotheses.remove(hypothesis.id)
            return LearningStoreResult.Error("PERSIST_FAILED", "Hypothesis could not be persisted")
        }
        return null
    }

    /** Saves the single result for a frozen hypothesis. Existing different results are rejected. */
    @Synchronized fun saveResult(result: HypothesisResult): LearningStoreResult {
        val hyp = hypotheses[result.hypothesisId]
            ?: return LearningStoreResult.Error("HYPOTHESIS_NOT_FOUND", "Hypothesis ${result.hypothesisId} is not stored; save the frozen hypothesis before results")
        val existing = results[result.hypothesisId]
        if (existing != null) {
            return if (existing == result) LearningStoreResult.OkResult(existing) else LearningStoreResult.Error("RESULT_IMMUTABLE", "A different result is already recorded for hypothesis ${hyp.id}; hypotheses cannot be silently re-validated")
        }
        results[result.hypothesisId] = result
        if (!persist()) {
            results.remove(result.hypothesisId)
            return LearningStoreResult.Error("PERSIST_FAILED", "Hypothesis result could not be persisted")
        }
        return LearningStoreResult.OkResult(result)
    }

    /** Adds a queued hypothesis to the persisted queue (definition + Hypothesis Queue learning record). */
    @Synchronized fun enqueueHypothesis(hypothesis: Hypothesis, note: String = "Hypothesis generated from a pre-registered research question template. Criteria are fixed before results are viewed."): LearningStoreResult {
        val err = saveHypothesis(hypothesis)
        if (err != null) return err
        return add(
            LearningRecord(
                id = "learn.queue.${hypothesis.id}",
                section = LearningSection.HYPOTHESIS_QUEUE,
                title = hypothesis.researchQuestion,
                whatWasLearned = note,
                evidenceHypothesisIds = listOf(hypothesis.id),
                supportingEvidence = hypothesis.acceptanceCriteria + hypothesis.rejectionCriteria,
                alternativeExplanations = emptyList(),
                whatChangedInStrategy = "No strategy change; hypothesis queued before validation.",
                changeValidated = null,
                whatRemainsUncertain = listOf("Hypothesis is untested until an experiment is run with frozen criteria."),
                createdAtEpochMs = hypothesis.createdAtEpochMs,
            ),
        )
    }

    @Synchronized fun recordActiveResearch(hypothesisId: String, title: String, note: String, nowMs: Long = clock()): LearningStoreResult = add(
        LearningRecord(
            id = "learn.active.$hypothesisId",
            section = LearningSection.ACTIVE_RESEARCH,
            title = title,
            whatWasLearned = note,
            evidenceHypothesisIds = listOf(hypothesisId),
            whatChangedInStrategy = "Research only; no automatic strategy change.",
            changeValidated = null,
            whatRemainsUncertain = listOf("Research question is open; evidence is incomplete."),
            createdAtEpochMs = nowMs,
        ),
    )

    @Synchronized fun recordExperimentOutcome(outcome: ExperimentRunOutcome, nowMs: Long = clock()): List<LearningStoreResult> {
        val out = ArrayList<LearningStoreResult>()
        val result = outcome.result
        val record = outcome.record
        val hyp = hypotheses[result.hypothesisId]
        if (hyp == null) {
            out.add(LearningStoreResult.Error("HYPOTHESIS_NOT_FOUND", "Hypothesis ${result.hypothesisId} is not stored; queue it before running experiments"))
            return out
        }
        val saved = saveResult(result)
        out.add(saved)
        if (saved is LearningStoreResult.Error) return out

        val passed = result.acceptanceChecks.filter { it.passed }
        val failed = result.acceptanceChecks.filter { !it.passed }
        val triggeredRejections = result.rejectionChecks.filter { it.passed }
        out.add(
            add(
                LearningRecord(
                    id = "learn.completed.${result.experimentId}",
                    section = LearningSection.COMPLETED_EXPERIMENTS,
                    title = "${hyp.templateId}: ${result.verdict}",
                    whatWasLearned = result.summary,
                    evidenceExperimentIds = listOf(result.experimentId),
                    evidenceHypothesisIds = listOf(hyp.id),
                    marketRegime = extractRegime(result.summary),
                    cause = result.verdict,
                    supportingEvidence = passed.map { "${it.criterion} -> ${it.evidence}" } + result.metrics.entries.take(12).map { "${it.key}=${fmt(it.value)}" },
                    alternativeExplanations = result.alternativeExplanations,
                    whatChangedInStrategy = "No strategy change was applied automatically. Any candidate change requires a new immutable version and explicit human approval.",
                    changeValidated = result.verdict == "ACCEPTED" && (result.metrics["candidate.oos.testWindows"] ?: 0.0) > 0.0,
                    whatRemainsUncertain = result.remainingUncertainty + failed.map { "Unmet acceptance: ${it.criterion}" } + triggeredRejections.map { "Triggered rejection: ${it.criterion}" },
                    createdAtEpochMs = if (nowMs > 0L) nowMs else result.completedAtEpochMs,
                ),
            ),
        )

        // Walk-forward result record from real metrics in the experiment.
        val wfWindows = result.metrics["candidate.oos.testWindows"] ?: 0.0
        val wfTrades = result.metrics["candidate.oos.trades"] ?: 0.0
        val wfExpR = result.metrics["candidate.oos.expectancyR"]
        val wfNet = result.metrics["candidate.oos.netPnl"]
        out.add(
            add(
                LearningRecord(
                    id = "learn.wf.${result.experimentId}",
                    section = LearningSection.WALK_FORWARD_RESULTS,
                    title = "Walk-forward: ${hyp.templateId}",
                    whatWasLearned = "Candidate OOS test windows=${wfWindows.toInt()}, OOS test trades=${wfTrades.toInt()}, OOS expectancyR=${fmt(wfExpR)}, OOS netPnL=${fmt(wfNet)}. Verdict=${result.verdict}. Walk-forward results are synthetic research evidence only.",
                    evidenceExperimentIds = listOf(result.experimentId),
                    evidenceHypothesisIds = listOf(hyp.id),
                    cause = "Walk-forward verdict ${result.verdict} with frozen validation and isolated test slices.",
                    supportingEvidence = listOfNotNull(
                        result.metrics["baseline.oos.expectancyR"]?.let { "baseline.oos.expectancyR=${fmt(it)}" },
                        wfExpR?.let { "candidate.oos.expectancyR=${fmt(it)}" },
                        result.metrics["candidate.oos.profitFactor"]?.let { "candidate.oos.profitFactor=${fmt(it)}" },
                        result.metrics["candidate.oos.maxDrawdownPct"]?.let { "candidate.oos.maxDrawdownPct=${fmt(it)}" },
                    ) + (record.oosDetail.take(400)),
                    alternativeExplanations = result.alternativeExplanations,
                    whatChangedInStrategy = "None; walk-forward evidence alone never promotes a version.",
                    changeValidated = result.verdict == "ACCEPTED" && wfTrades >= 2.0,
                    whatRemainsUncertain = if (wfWindows < 1.0) listOf("No walk-forward test window completed; OOS evidence is absent.") else result.remainingUncertainty,
                    createdAtEpochMs = if (nowMs > 0L) nowMs else result.completedAtEpochMs,
                ),
            ),
        )
        // Out-of-sample result record (honest when zero windows were evaluated).
        out.add(
            add(
                LearningRecord(
                    id = "learn.oos.${result.experimentId}",
                    section = LearningSection.OUT_OF_SAMPLE_RESULTS,
                    title = "Out-of-sample: ${hyp.templateId}",
                    whatWasLearned = if (wfWindows >= 1.0) "Independent OOS test windows=${wfWindows.toInt()}, trades=${wfTrades.toInt()}, expectancyR=${fmt(wfExpR)}, netPnL=${fmt(wfNet)}." else "No independent OOS test window was evaluated (validation gate not passed or insufficient data). No out-of-sample claim is made.",
                    evidenceExperimentIds = listOf(result.experimentId),
                    evidenceHypothesisIds = listOf(hyp.id),
                    cause = if (wfWindows >= 1.0) "Frozen candidate passed validation and was tested once per fold." else "Validation/test window criteria were not met.",
                    supportingEvidence = listOfNotNull(
                        wfExpR?.let { "candidate.oos.expectancyR=${fmt(it)}" },
                        result.metrics["candidate.oos.maxDrawdownPct"]?.let { "candidate.oos.maxDrawdownPct=${fmt(it)}" },
                        result.metrics["candidate.oos.testWindows"]?.let { "candidate.oos.testWindows=${it.toInt()}" },
                    ) + "Synthetic research only; no live OOS data is configured.",
                    alternativeExplanations = result.alternativeExplanations,
                    whatChangedInStrategy = "None.",
                    changeValidated = wfWindows >= 1.0 && wfTrades >= 2.0 && (wfExpR ?: 0.0) > 0.0,
                    whatRemainsUncertain = result.remainingUncertainty,
                    createdAtEpochMs = if (nowMs > 0L) nowMs else result.completedAtEpochMs,
                ),
            ),
        )
        return out
    }

    @Synchronized fun recordFailureAnalysis(hypothesisId: String?, report: FailureAnalysisReport, nowMs: Long = clock()): List<LearningStoreResult> {
        val out = ArrayList<LearningStoreResult>()
        out.add(
            add(
                LearningRecord(
                    id = "learn.rootcause.${report.analysisId}",
                    section = LearningSection.ROOT_CAUSE_REPORTS,
                    title = "Root cause report: ${report.scope} ${report.tradeId ?: report.experimentId ?: report.symbol}",
                    whatWasLearned = report.summary,
                    evidenceTradeIds = report.findings.mapNotNull { it.tradeId }.distinct(),
                    evidenceExperimentIds = listOfNotNull(report.experimentId),
                    evidenceHypothesisIds = listOfNotNull(hypothesisId),
                    marketRegime = extractRegime(report.findings.flatMap { it.marketConditionsAtEntry }.joinToString(" ")),
                    cause = report.rootCauseConclusion,
                    supportingEvidence = report.findings.flatMap { f -> listOf("[${f.type.label}] ${f.observedEvent}") + f.supportingEvidence.take(3) }.take(30),
                    alternativeExplanations = report.findings.flatMap { it.alternativeExplanations }.distinct(),
                    whatChangedInStrategy = "None. Corrections are unverified proposals only until tested as a new frozen hypothesis.",
                    changeValidated = false,
                    whatRemainsUncertain = listOf(report.rootCauseConclusion, "Verification status of every finding is UNVERIFIED_PROPOSAL.") + report.dataQualityWarnings.take(5),
                    createdAtEpochMs = if (nowMs > 0L) nowMs else report.generatedAtEpochMs,
                ),
            ),
        )
        if (report.findings.isNotEmpty()) {
            out.add(
                add(
                    LearningRecord(
                        id = "learn.failed.${report.analysisId}",
                        section = LearningSection.FAILED_PATTERNS,
                        title = "Failure patterns: ${report.findingsByType.entries.joinToString { "${it.key}=${it.value}" }}",
                        whatWasLearned = "Rule-based failure inspection of ${report.scope.lowercase()} found ${report.findings.size} finding(s) across ${report.findingsByType.size} failure type(s): ${report.findingsByType.entries.joinToString { "${it.key} (${it.value})" }}. $report.rootCauseConclusion",
                        evidenceTradeIds = report.findings.mapNotNull { it.tradeId }.distinct(),
                        evidenceExperimentIds = listOfNotNull(report.experimentId),
                        evidenceHypothesisIds = listOfNotNull(hypothesisId),
                        cause = report.rootCauseConclusion,
                        supportingEvidence = report.findings.map { "[${it.type.label}] ${it.title}: ${it.observedEvent}" }.take(30),
                        alternativeExplanations = report.findings.flatMap { it.alternativeExplanations }.distinct(),
                        whatChangedInStrategy = "None; failure findings are hypotheses for future experiments.",
                        changeValidated = false,
                        whatRemainsUncertain = listOf(report.rootCauseConclusion, "Association rules do not prove causation.") + report.findings.map { "Verification: ${it.verificationStatus}" }.distinct(),
                        createdAtEpochMs = if (nowMs > 0L) nowMs else report.generatedAtEpochMs,
                    ),
                ),
            )
        }
        return out
    }

    @Synchronized fun recordSuccessAnalysis(report: SuccessAnalysisReport, nowMs: Long = clock()): LearningStoreResult? {
        if (report.findings.isEmpty()) return null
        return add(
            LearningRecord(
                id = "learn.success.${report.analysisId}",
                section = LearningSection.SUCCESSFUL_PATTERNS,
                title = "Success patterns: ${report.findings.joinToString { it.category }}",
                whatWasLearned = report.summary,
                evidenceTradeIds = report.findings.mapNotNull { it.tradeId }.distinct(),
                evidenceExperimentIds = listOfNotNull(report.experimentId),
                cause = "Patterns observed in ${report.winningTradesAnalyzed} winning trade(s) out of ${report.tradesAnalyzed} simulated trade(s); unvalidated association only.",
                supportingEvidence = report.findings.map { "[${it.category}] ${it.title}: ${it.observedEvent}" }.take(20),
                alternativeExplanations = report.findings.flatMap { it.alternativeExplanations }.distinct(),
                whatChangedInStrategy = "None; success patterns are hypotheses, not proof of edge.",
                changeValidated = report.findings.all { it.validationStatus.startsWith("OOS_RESEARCH_SUPPORTED") } && report.findings.isNotEmpty(),
                whatRemainsUncertain = report.caveats + report.findings.map { it.robustnessNote }.distinct(),
                createdAtEpochMs = if (nowMs > 0L) nowMs else report.generatedAtEpochMs,
            ),
        )
    }

    @Synchronized fun recordPaperResult(
        resultId: String,
        title: String,
        whatWasLearned: String,
        paperTradeIds: List<String>,
        paperJournalRefs: List<String>,
        whatRemainsUncertain: List<String>,
        nowMs: Long = clock(),
    ): LearningStoreResult = add(
        LearningRecord(
            id = "learn.paper.$resultId",
            section = LearningSection.PAPER_TRADING_RESULTS,
            title = title,
            whatWasLearned = whatWasLearned,
            evidenceTradeIds = paperTradeIds,
            paperTradeIds = paperTradeIds,
            supportingEvidence = paperJournalRefs.take(20),
            alternativeExplanations = listOf("Simulated paper fills use OHLC assumptions and modelled costs; results are not live trading performance."),
            whatChangedInStrategy = "None automatically; paper-forward evidence is one input to the version promotion gate.",
            changeValidated = false,
            whatRemainsUncertain = whatRemainsUncertain + "No real-money trading or brokerage execution occurred.",
            createdAtEpochMs = nowMs,
        ),
    )

    @Synchronized fun recordStrategyVersion(record: StrategyVersionRecord, nowMs: Long = clock()): List<LearningStoreResult> {
        val out = ArrayList<LearningStoreResult>()
        val changes = record.changeSummary.joinToString("; ")
        out.add(
            add(
                LearningRecord(
                    id = "learn.evolution.${record.versionId}",
                    section = LearningSection.STRATEGY_EVOLUTION,
                    title = "${record.strategyId} v${record.strategyVersion} -> ${record.state.name}",
                    whatWasLearned = "Version ${record.versionId} state=${record.state.name}. Reason: ${record.reasonForModification}. Changes: $changes.",
                    evidenceExperimentIds = record.experimentIds,
                    evidenceHypothesisIds = emptyList(),
                    supportingEvidence = record.evidence.map { "${it.kind}: ${it.refId} (${if (it.passed) "PASSED" else "FAILED"}) — ${it.summary}" },
                    alternativeExplanations = listOf("Evidence may not cover all market regimes or future conditions."),
                    whatChangedInStrategy = if (record.parametersPrevious.isNotEmpty() || record.parametersNew.isNotEmpty()) "Previous=${record.parametersPrevious}; new=${record.parametersNew}; $changes" else changes,
                    changeValidated = record.state == PromotionState.PROMOTED || record.state == PromotionState.HUMAN_APPROVAL,
                    whatRemainsUncertain = listOf("Synthetic research only; human approval and rollback capability govern promotion.") + listOfNotNull(record.rejectionOrQuarantineReason),
                    strategyVersionId = record.versionId,
                    createdAtEpochMs = if (nowMs > 0L) nowMs else record.createdAtEpochMs,
                ),
            ),
        )
        if (record.state == PromotionState.REJECTED || record.state == PromotionState.QUARANTINED) {
            out.add(
                add(
                    LearningRecord(
                        id = "learn.rejected.${record.versionId}",
                        section = LearningSection.REJECTED_CANDIDATES,
                        title = "Rejected candidate: ${record.strategyId} v${record.strategyVersion} (${record.state.name})",
                        whatWasLearned = "Candidate ${record.versionId} was ${record.state.name.lowercase()}: ${record.rejectionOrQuarantineReason ?: "no reason recorded"}. Active strategy was not overwritten.",
                        evidenceExperimentIds = record.experimentIds,
                        cause = record.rejectionOrQuarantineReason,
                        supportingEvidence = record.evidence.filter { !it.passed || it.verdict in setOf("REJECTED", "INCONCLUSIVE", "CHALLENGE_FAILED") }.map { "${it.kind}: ${it.summary}" },
                        alternativeExplanations = listOf("Candidate may have failed due to small synthetic sample rather than a flawed concept."),
                        whatChangedInStrategy = "Candidate did not replace any accepted version.",
                        changeValidated = false,
                        whatRemainsUncertain = listOf("A new pre-registered hypothesis is required before testing another modification."),
                        strategyVersionId = record.versionId,
                        createdAtEpochMs = if (nowMs > 0L) nowMs else record.createdAtEpochMs,
                    ),
                ),
            )
        }
        if (record.state == PromotionState.PROMOTED) {
            out.add(
                add(
                    LearningRecord(
                        id = "learn.approved.${record.versionId}",
                        section = LearningSection.APPROVED_STRATEGY_VERSIONS,
                        title = "Approved strategy version: ${record.strategyId} v${record.strategyVersion}",
                        whatWasLearned = "Version ${record.versionId} was promoted after explicit owner approval: ${record.approval?.reference ?: "missing reference"}. Rollback reference: ${record.rollbackReference ?: "none"}.",
                        evidenceExperimentIds = record.experimentIds,
                        supportingEvidence = record.evidence.map { "${it.kind}: ${it.refId} (${it.verdict ?: if (it.passed) "PASSED" else "FAILED"})" } + "Approver: ${record.approval?.approverId ?: "unknown"}",
                        alternativeExplanations = emptyList(),
                        whatChangedInStrategy = record.changeSummary.joinToString("; "),
                        changeValidated = true,
                        whatRemainsUncertain = listOf("Synthetic research only; no live trading is authorized or possible. Performance may degrade in future regimes."),
                        strategyVersionId = record.versionId,
                        createdAtEpochMs = if (nowMs > 0L) nowMs else (record.promotedAtEpochMs ?: record.createdAtEpochMs),
                    ),
                ),
            )
        }
        return out
    }

    private fun persist(): Boolean {
        val s = store ?: return true
        val ok = s.save(LearningStoreFile(records = records.values.toList(), hypotheses = hypotheses.values.toList(), hypothesisResults = results.values.toList()))
        lastPersistWarning = s.persistWarning
        return ok
    }

    private fun extractRegime(text: String): String? {
        val regimes = listOf("TRENDING_UP", "TRENDING_DOWN", "TRANSITION", "RANGE", "UNKNOWN")
        return regimes.firstOrNull { text.contains(it) }
    }
    private fun fmt(v: Double?): String = v?.let { if (it.isNaN() || it.isInfinite()) "n/a" else "%.4f".format(Locale.ROOT, it) } ?: "n/a"
}
