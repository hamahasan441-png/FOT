package com.fot.core.p23.v4

import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.stats.StatVerdict
import com.fot.core.autonomous.stats.ParameterSurfaceResult
import com.fot.core.autonomous.evolution.StrategySignal
import com.fot.core.autonomous.evolution.EvidenceRef
import com.fot.core.autonomous.evolution.PromotionState
import com.fot.core.autonomous.evolution.StrategyVersionRecord
import com.fot.core.autonomous.evolution.StrategyVersionStore
import com.fot.core.autonomous.evolution.VersionStoreResult
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.p23.common.Hashing
import com.fot.core.p23.marketdata.DataQualityState
import com.fot.core.p23.quant.BacktestVariant
import com.fot.core.p23.quant.InstitutionalBacktester
import com.fot.core.p23.quant.InstitutionalReplayDataset
import com.fot.core.p23.quant.ProfileConfig
import com.fot.core.p23.v3.ResearchEvolutionReport
import com.fot.core.p23.v3.ResearchVerdict
import com.fot.core.p23.v3.SensitivityPoint
import com.fot.core.p23.v3.MonteCarloResult
import com.fot.core.strategy.model.OwnerApproval
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

enum class V4StrategyLifecycle {
    DRAFT, RESEARCH, BACKTESTED, WALK_FORWARD_VALIDATED, OOS_VALIDATED, ROBUSTNESS_REVIEWED,
    APPROVED_FOR_PAPER, PAPER_MONITORING, REJECTED, ARCHIVED;

    val sequence: Int get() = when (this) {
        DRAFT -> 0; RESEARCH -> 1; BACKTESTED -> 2; WALK_FORWARD_VALIDATED -> 3; OOS_VALIDATED -> 4
        ROBUSTNESS_REVIEWED -> 5; APPROVED_FOR_PAPER -> 6; PAPER_MONITORING -> 7; REJECTED -> -1; ARCHIVED -> -2
    }
}

enum class V4PromotionGate(val label: String) {
    DATA_QUALITY("Data quality"),
    BACKTEST_VALIDITY("Backtest validity"),
    MIN_SAMPLE_SIZE("Minimum sample size"),
    REALISTIC_COSTS("Realistic costs"),
    WALK_FORWARD("Walk-forward"),
    OUT_OF_SAMPLE("Out-of-sample"),
    DRAWDOWN_POLICY("Drawdown policy"),
    SENSITIVITY("Sensitivity"),
    MONTE_CARLO("Monte Carlo"),
    INDEPENDENT_CRITIC("Independent critic"),
    RISK_REVIEW("Risk review"),
    HUMAN_APPROVAL("Human approval"),
}

enum class GateStatus { PASS, FAIL, MISSING, BLOCKED }

/** V5 R02: which statistical verdicts each gate cites as evidence (references only; status logic unchanged). */
val R02_CITATIONS: Map<V4PromotionGate, List<String>> = mapOf(
    V4PromotionGate.WALK_FORWARD to listOf("WFO_CONSISTENCY", "PURGE_EMBARGO"),
    V4PromotionGate.OUT_OF_SAMPLE to listOf("DEFLATED_SHARPE", "CSCV_PBO"),
    V4PromotionGate.SENSITIVITY to listOf("PARAMETER_STABILITY", "COST_STRESS"),
    V4PromotionGate.MONTE_CARLO to listOf("BLOCK_BOOTSTRAP"),
)

data class PromotionGateResult(
    val gate: V4PromotionGate,
    val status: GateStatus,
    val evidence: String,
    val detail: String,
)

data class PromotionGatePolicy(
    val minTrades: Int = 30,
    val minOosTrades: Int = 10,
    val maxDrawdownPct: Double = 20.0,
    val minSensitivityPoints: Int = 3,
    val minPositiveSensitivityPoints: Int = 2,
    val minMonteCarloTrials: Int = 200,
    val requireNonSynthetic: Boolean = true,
    val requireHumanApproval: Boolean = true,
)

/**
 * All gate evidence in one typed record. [fromReport] maps an existing ResearchEvolutionReport +
 * critic + risk audit + explicit costs into this record without inventing missing values.
 */
data class PromotionEvidence(
    val dataFingerprint: String = "",
    val dataQualityState: DataQualityState = DataQualityState.INVALID,
    val isSynthetic: Boolean = true,
    val dataProvenance: String = "",
    val dataIssues: List<String> = emptyList(),
    val backtestStatus: String? = null,
    val lookAheadGuard: Boolean = false,
    val pointInTimeData: Boolean = false,
    val sampleSize: Int? = null,
    val costsExplicit: Boolean = false,
    val costs: ExecutionCosts? = null,
    val walkForwardVerdict: String? = null,
    val pointInTimeOos: Boolean = false,
    val oosTradeCount: Int? = null,
    val oosEvidencePassed: Boolean? = null,
    val maxDrawdownPct: Double? = null,
    val sensitivity: List<SensitivityPoint> = emptyList(),
    /** V5 R07: the R02 parameter-stability surface recorded with the version, reviewed on gate SENSITIVITY. */
    val stabilitySurface: ParameterSurfaceResult? = null,
    val monteCarlo: MonteCarloResult? = null,
    val critic: CriticReportV4? = null,
    val riskAudit: RiskAuditTrail? = null,
    val humanApproval: OwnerApproval? = null,
    val strategyId: String = "",
    val strategyVersion: String = "",
    val parentVersionId: String? = null,
    val parameterHash: String = "",
    val logicHash: String = "",
    /**
     * V5 R02 statistical verdicts keyed by [StatVerdict.method]. Gates cite them as evidence
     * references; they never relax a gate (R02 §6.11).
     */
    val statVerdicts: List<StatVerdict> = emptyList(),
) {
    companion object {
        fun fromReport(
            report: ResearchEvolutionReport,
            dataset: InstitutionalReplayDataset,
            dataQualityState: DataQualityState,
            costsExplicit: Boolean,
            critic: CriticReportV4?,
            riskAudit: RiskAuditTrail?,
            humanApproval: OwnerApproval?,
            strategyId: String,
            strategyVersion: String,
            parentVersionId: String? = null,
            parameterHash: String = "",
            logicHash: String = "",
        ): PromotionEvidence {
            val base = report.baseBacktest
            val wf = report.walkForward
            val oosPassed = wf != null && wf.pointInTimeOos && wf.verdict in setOf("RESEARCH_SUPPORTED_OOS", "RESEARCH_SUPPORTED") && wf.totalTestTrades >= 10
            return PromotionEvidence(
                dataFingerprint = report.manifest.dataFingerprint,
                dataQualityState = dataQualityState,
                isSynthetic = dataset.isSynthetic,
                dataProvenance = dataset.quantBars.firstOrNull()?.provenance?.let { "${it.providerId}/${it.venue}/${it.sourceKind}" } ?: "missing",
                dataIssues = base.errors,
                backtestStatus = base.status,
                lookAheadGuard = base.lookAheadGuard,
                pointInTimeData = base.pointInTimeData,
                sampleSize = base.metrics?.sampleSize,
                costsExplicit = costsExplicit,
                costs = null, // explicit cost evidence must be supplied through the overload with explicitCosts
                walkForwardVerdict = wf?.verdict,
                pointInTimeOos = wf?.pointInTimeOos == true,
                oosTradeCount = wf?.totalTestTrades,
                oosEvidencePassed = oosPassed,
                maxDrawdownPct = base.metrics?.maxDrawdownPct,
                sensitivity = report.sensitivity,
                monteCarlo = report.monteCarlo,
                critic = critic,
                riskAudit = riskAudit,
                humanApproval = humanApproval,
                strategyId = strategyId,
                strategyVersion = strategyVersion,
                parentVersionId = parentVersionId,
                parameterHash = parameterHash,
                logicHash = logicHash,
            )
        }

        fun fromReport(
            report: ResearchEvolutionReport,
            dataset: InstitutionalReplayDataset,
            dataQualityState: DataQualityState,
            costsExplicit: Boolean,
            explicitCosts: ExecutionCosts?,
            critic: CriticReportV4?,
            riskAudit: RiskAuditTrail?,
            humanApproval: OwnerApproval?,
            strategyId: String,
            strategyVersion: String,
            parentVersionId: String? = null,
            parameterHash: String = "",
            logicHash: String = "",
        ): PromotionEvidence = fromReport(
            report, dataset, dataQualityState, costsExplicit, critic, riskAudit, humanApproval,
            strategyId, strategyVersion, parentVersionId, parameterHash, logicHash,
        ).copy(costs = explicitCosts)
    }
}

data class PromotionGateReport(
    val strategyId: String,
    val strategyVersion: String,
    val currentLifecycle: V4StrategyLifecycle,
    val evidenceSupportedLifecycle: V4StrategyLifecycle,
    val gates: List<PromotionGateResult>,
    val eligibleForHumanReview: Boolean,
    val autoPromotionApplied: Boolean = false,
    val note: String = "No automatic promotion or production strategy replacement. Required validation states cannot be skipped; explicit human approval and confirmation are still required.",
    val evaluatedAtMs: Long,
) {
    val passedCount: Int get() = gates.count { it.status == GateStatus.PASS }
    val failedGates: List<V4PromotionGate> get() = gates.filter { it.status != GateStatus.PASS }.map { it.gate }
    fun gate(id: V4PromotionGate): PromotionGateResult? = gates.firstOrNull { it.gate == id }
}

/**
 * Deterministic V4 12-gate promotion evaluator. It reads existing evidence and produces a gate
 * report only. It never mutates StrategyVersionStore, never promotes, and never replaces a
 * production strategy. Missing evidence stays MISSING, not PASS.
 */
object V4PromotionGateEvaluator {
    const val VERSION = "FOT-V4-promotion-gates/1"

    fun evaluate(
        evidence: PromotionEvidence,
        currentLifecycle: V4StrategyLifecycle = V4StrategyLifecycle.DRAFT,
        policy: PromotionGatePolicy = PromotionGatePolicy(),
        version: StrategyVersionRecord? = null,
        evaluatedAtMs: Long,
    ): PromotionGateReport {
        val gates = ArrayList<PromotionGateResult>()
        fun add(gate: V4PromotionGate, status: GateStatus, evidenceRef: String, detail: String) {
            val cited = R02_CITATIONS[gate].orEmpty().mapNotNull { method -> evidence.statVerdicts.firstOrNull { it.method == method } }
            val ref = if (cited.isEmpty()) evidenceRef else evidenceRef + cited.joinToString(prefix = "; ", separator = "; ") { "r02:${it.method}=${it.outcome}@${it.policyVersion}" }
            val text = if (cited.isEmpty()) detail else detail + cited.joinToString(prefix = " R02 evidence: ", separator = " ") { "${it.method} ${it.outcome} (n=${it.sampleSize}): ${it.reason}" }
            gates.add(PromotionGateResult(gate, status, ref, text))
        }

        // 1. Data quality
        when {
            evidence.dataFingerprint.isBlank() || evidence.dataProvenance.isBlank() -> add(V4PromotionGate.DATA_QUALITY, GateStatus.MISSING, "data fingerprint/provenance", "No dataset fingerprint or provenance supplied.")
            policy.requireNonSynthetic && evidence.isSynthetic -> add(V4PromotionGate.DATA_QUALITY, GateStatus.FAIL, "dataset:${evidence.dataProvenance}", "Synthetic fixture data cannot support promotion; use non-synthetic, quality-valid historical data.")
            evidence.dataQualityState != DataQualityState.VALID -> add(V4PromotionGate.DATA_QUALITY, GateStatus.FAIL, "quality=${evidence.dataQualityState}", "Data quality must be VALID; current=${evidence.dataQualityState.name}. Synthetic/stale/degraded data cannot pass promotion gates.")
            evidence.dataIssues.isNotEmpty() -> add(V4PromotionGate.DATA_QUALITY, GateStatus.FAIL, "issues=${evidence.dataIssues.size}", "Backtest/data issues present: ${evidence.dataIssues.joinToString("; ").take(240)}")
            else -> add(V4PromotionGate.DATA_QUALITY, GateStatus.PASS, "dataset:${evidence.dataFingerprint.take(16)}", "Non-synthetic data with VALID quality, fingerprint and provenance.")
        }

        // 2. Backtest validity
        when {
            evidence.backtestStatus == null -> add(V4PromotionGate.BACKTEST_VALIDITY, GateStatus.MISSING, "backtest", "No backtest status supplied.")
            evidence.backtestStatus == "OK" && evidence.lookAheadGuard && evidence.pointInTimeData && (evidence.sampleSize ?: 0) > 0 ->
                add(V4PromotionGate.BACKTEST_VALIDITY, GateStatus.PASS, "backtest:OK", "Backtest OK with point-in-time data, look-ahead guard and >0 trades.")
            else -> add(V4PromotionGate.BACKTEST_VALIDITY, GateStatus.FAIL, "backtest:${evidence.backtestStatus}", "Backtest status=${evidence.backtestStatus}, lookAheadGuard=${evidence.lookAheadGuard}, pointInTimeData=${evidence.pointInTimeData}, sampleSize=${evidence.sampleSize}.")
        }

        // 3. Minimum sample size
        when {
            evidence.sampleSize == null -> add(V4PromotionGate.MIN_SAMPLE_SIZE, GateStatus.MISSING, "sample", "Sample size missing.")
            evidence.sampleSize >= policy.minTrades -> add(V4PromotionGate.MIN_SAMPLE_SIZE, GateStatus.PASS, "sample=${evidence.sampleSize}", "Sample size ${evidence.sampleSize} >= ${policy.minTrades}.")
            else -> add(V4PromotionGate.MIN_SAMPLE_SIZE, GateStatus.FAIL, "sample=${evidence.sampleSize}", "Sample size ${evidence.sampleSize} < required ${policy.minTrades}.")
        }

        // 4. Realistic costs
        val cost = evidence.costs
        when {
            !evidence.costsExplicit || cost == null -> add(V4PromotionGate.REALISTIC_COSTS, GateStatus.MISSING, "costs", "Realistic cost model not explicitly supplied. Costs are never assumed to pass.")
            !costValid(cost) || !cost.isCostly -> add(V4PromotionGate.REALISTIC_COSTS, GateStatus.FAIL, "costs", "Cost model invalid or all-zero; require finite non-negative components with tickSize>0 and at least one non-zero cost.")
            else -> add(V4PromotionGate.REALISTIC_COSTS, GateStatus.PASS, "costs:${Hashing.sha256(cost.toString()).take(10)}", "Explicit non-zero cost model supplied; still model assumptions, not broker fills.")
        }

        // 5. Walk-forward
        when {
            evidence.walkForwardVerdict == null -> add(V4PromotionGate.WALK_FORWARD, GateStatus.MISSING, "walk-forward", "No walk-forward evidence supplied.")
            evidence.walkForwardVerdict in setOf("RESEARCH_SUPPORTED_OOS", "RESEARCH_SUPPORTED") && evidence.pointInTimeOos &&
                (evidence.oosTradeCount ?: 0) >= policy.minOosTrades ->
                add(V4PromotionGate.WALK_FORWARD, GateStatus.PASS, "walk-forward:${evidence.walkForwardVerdict}", "Walk-forward verdict=${evidence.walkForwardVerdict}, pointInTimeOos=true, OOS trades=${evidence.oosTradeCount}.")
            else -> add(V4PromotionGate.WALK_FORWARD, GateStatus.FAIL, "walk-forward:${evidence.walkForwardVerdict}", "Walk-forward verdict=${evidence.walkForwardVerdict}, pointInTimeOos=${evidence.pointInTimeOos}, oosTrades=${evidence.oosTradeCount} (min ${policy.minOosTrades}).")
        }

        // 6. Out-of-sample
        when {
            evidence.oosEvidencePassed == null || evidence.oosTradeCount == null -> add(V4PromotionGate.OUT_OF_SAMPLE, GateStatus.MISSING, "oos", "Explicit OOS evidence missing.")
            evidence.oosEvidencePassed && evidence.oosTradeCount >= policy.minOosTrades ->
                add(V4PromotionGate.OUT_OF_SAMPLE, GateStatus.PASS, "oos_trades=${evidence.oosTradeCount}", "OOS evidence passed with ${evidence.oosTradeCount} test trades (min ${policy.minOosTrades}).")
            else -> add(V4PromotionGate.OUT_OF_SAMPLE, GateStatus.FAIL, "oos_trades=${evidence.oosTradeCount}", "OOS passed=${evidence.oosEvidencePassed}, test trades=${evidence.oosTradeCount} (min ${policy.minOosTrades}).")
        }

        // 7. Drawdown policy
        val dd = evidence.maxDrawdownPct
        when {
            dd == null -> add(V4PromotionGate.DRAWDOWN_POLICY, GateStatus.MISSING, "drawdown", "Max drawdown missing.")
            dd.isFinite() && dd >= 0.0 && dd <= policy.maxDrawdownPct ->
                add(V4PromotionGate.DRAWDOWN_POLICY, GateStatus.PASS, "maxDD=${"%.2f".format(Locale.ROOT, dd)}%", "Max drawdown $dd% <= policy ${policy.maxDrawdownPct}%.")
            else -> add(V4PromotionGate.DRAWDOWN_POLICY, GateStatus.FAIL, "maxDD=$dd", "Max drawdown $dd% exceeds policy ${policy.maxDrawdownPct}% or is invalid.")
        }

        // 8. Sensitivity
        val evaluatedSensitivity = evidence.sensitivity.filter { it.status == "OK" && it.netReturnPct != null && it.tradeCount > 0 }
        val positiveSensitivity = evaluatedSensitivity.count { (it.netReturnPct ?: 0.0) > 0.0 }
        val fragile = evidence.stabilitySurface?.takeIf { it.fragile == true }
        when {
            // V5 R07: a FRAGILE stability surface (R02) is an evidence item on this gate and fails it.
            fragile != null -> add(V4PromotionGate.SENSITIVITY, GateStatus.FAIL, "stability=FRAGILE excess=${fragile.relativeExcess?.let { "%.3f".format(Locale.ROOT, it) } ?: "n/a"}", fragile.verdict.reason)
            evidence.sensitivity.isEmpty() -> add(V4PromotionGate.SENSITIVITY, GateStatus.MISSING, "sensitivity", "No parameter sensitivity results supplied.")
            evaluatedSensitivity.size < policy.minSensitivityPoints || positiveSensitivity < policy.minPositiveSensitivityPoints ->
                add(V4PromotionGate.SENSITIVITY, GateStatus.FAIL, "sensitivity=${evaluatedSensitivity.size}", "Evaluated points=${evaluatedSensitivity.size}/${policy.minSensitivityPoints}; positive points=$positiveSensitivity (min ${policy.minPositiveSensitivityPoints}). Neighborhood not robust enough.")
            else -> add(V4PromotionGate.SENSITIVITY, GateStatus.PASS, "sensitivity=${evaluatedSensitivity.size}", "Evaluated $positiveSensitivity/${evaluatedSensitivity.size} positive points across ${evidence.sensitivity.size} grid settings. Diagnostics only; no statistical robustness claim.")
        }

        // 9. Monte Carlo
        val mc = evidence.monteCarlo
        when {
            mc == null -> add(V4PromotionGate.MONTE_CARLO, GateStatus.MISSING, "monte-carlo", "No Monte Carlo result supplied.")
            mc.trials < policy.minMonteCarloTrials -> add(V4PromotionGate.MONTE_CARLO, GateStatus.FAIL, "mc_trials=${mc.trials}", "Monte Carlo trials ${mc.trials} < ${policy.minMonteCarloTrials}.")
            mc.verdict != ResearchVerdict.PASS -> add(V4PromotionGate.MONTE_CARLO, GateStatus.FAIL, "mc_verdict=${mc.verdict}", "Monte Carlo verdict=${mc.verdict}; FAIL/INCONCLUSIVE/INSUFFICIENT_DATA cannot pass. Negative-outcome fraction is a historical sample statistic, not a probability forecast.")
            mc.negativeReturnSampleFraction == null -> add(V4PromotionGate.MONTE_CARLO, GateStatus.MISSING, "mc_fraction", "Monte Carlo negative-outcome sample fraction missing.")
            else -> add(V4PromotionGate.MONTE_CARLO, GateStatus.PASS, "mc_trials=${mc.trials}", "Monte Carlo PASS with ${mc.trials} trials; 5th percentile return=${mc.p05FinalReturnPct}%.")
        }

        // 10. Independent critic
        val critic = evidence.critic
        when {
            critic == null -> add(V4PromotionGate.INDEPENDENT_CRITIC, GateStatus.MISSING, "critic", "Independent critic report missing.")
            critic.verdict != CriticVerdictV4.ACCEPT_FOR_FURTHER_TESTING ->
                add(V4PromotionGate.INDEPENDENT_CRITIC, GateStatus.FAIL, "critic:${critic.verdict}", "Critic verdict=${critic.verdict}; only ACCEPT_FOR_FURTHER_TESTING can satisfy this gate. Critic acceptance is never production approval.")
            !critic.independentDeterministic || critic.usedExternalModel ->
                add(V4PromotionGate.INDEPENDENT_CRITIC, GateStatus.FAIL, "critic_independence", "Critic must be independent and deterministic (independent=${critic.independentDeterministic}, usedExternalModel=${critic.usedExternalModel}).")
            critic.productionApprovalGranted ->
                add(V4PromotionGate.INDEPENDENT_CRITIC, GateStatus.FAIL, "critic_authority", "Critic attempted to grant production approval; not permitted.")
            critic.evidenceRefs.isEmpty() -> add(V4PromotionGate.INDEPENDENT_CRITIC, GateStatus.MISSING, "critic_refs", "Critic evidence references missing.")
            else -> add(V4PromotionGate.INDEPENDENT_CRITIC, GateStatus.PASS, critic.criticId, "Independent deterministic critic verdict ACCEPT_FOR_FURTHER_TESTING with evidence refs. Not production approval.")
        }

        // 11. Risk review
        val audit = evidence.riskAudit
        when {
            audit == null -> add(V4PromotionGate.RISK_REVIEW, GateStatus.MISSING, "risk", "Risk audit trail missing.")
            audit.finalState != RiskState.PASS -> add(V4PromotionGate.RISK_REVIEW, GateStatus.BLOCKED, audit.evaluationId, "Risk state=${audit.finalState}; only exact PASS satisfies the risk gate. Precedence BLOCKED > UNKNOWN > WARNING > PASS.")
            audit.missingInputs.isNotEmpty() || audit.blockers.isNotEmpty() -> add(V4PromotionGate.RISK_REVIEW, GateStatus.BLOCKED, audit.evaluationId, "Risk audit incomplete: missing=${audit.missingInputs.joinToString(",")}; blockers=${audit.blockers.joinToString("; ")}.")
            !audit.verifyPrecedence() -> add(V4PromotionGate.RISK_REVIEW, GateStatus.FAIL, audit.evaluationId, "Risk precedence verification failed.")
            else -> add(V4PromotionGate.RISK_REVIEW, GateStatus.PASS, audit.evaluationId, "Risk audit PASS with complete inputs and verified precedence. Evaluation id=${audit.evaluationId}.")
        }

        // 12. Human approval
        val approval = evidence.humanApproval
        val nativeApprovalOk = version?.let { v ->
            v.approval != null && v.state in setOf(PromotionState.HUMAN_APPROVAL, PromotionState.PROMOTED)
        } ?: true
        when {
            !policy.requireHumanApproval -> add(V4PromotionGate.HUMAN_APPROVAL, GateStatus.PASS, "policy", "Human approval not configured by explicit policy.")
            approval == null -> add(V4PromotionGate.HUMAN_APPROVAL, GateStatus.MISSING, "approval", "Explicit human approval is required and missing.")
            approval.approverId.isBlank() || approval.reference.isBlank() || approval.approvedAtEpochMs <= 0L ->
                add(V4PromotionGate.HUMAN_APPROVAL, GateStatus.FAIL, "approval", "Approval record incomplete (approverId/reference/approvedAtEpochMs required).")
            !nativeApprovalOk -> add(V4PromotionGate.HUMAN_APPROVAL, GateStatus.FAIL, "version", "Native version ${version?.versionId} state=${version?.state} lacks recorded human approval; cannot skip lifecycle.")
            else -> add(V4PromotionGate.HUMAN_APPROVAL, GateStatus.PASS, approval.reference, "Explicit human approval recorded by ${approval.approverId}; promotion still requires separate explicit confirmation.")
        }

        // Sequential evidence-supported lifecycle, never skipping required gates.
        fun passed(gate: V4PromotionGate): Boolean = gates.firstOrNull { it.gate == gate }?.status == GateStatus.PASS
        var supported = V4StrategyLifecycle.DRAFT
        if (passed(V4PromotionGate.DATA_QUALITY)) supported = V4StrategyLifecycle.RESEARCH
        if (supported == V4StrategyLifecycle.RESEARCH && passed(V4PromotionGate.BACKTEST_VALIDITY) && passed(V4PromotionGate.MIN_SAMPLE_SIZE)) supported = V4StrategyLifecycle.BACKTESTED
        if (supported == V4StrategyLifecycle.BACKTESTED && passed(V4PromotionGate.REALISTIC_COSTS) && passed(V4PromotionGate.WALK_FORWARD)) supported = V4StrategyLifecycle.WALK_FORWARD_VALIDATED
        if (supported == V4StrategyLifecycle.WALK_FORWARD_VALIDATED && passed(V4PromotionGate.OUT_OF_SAMPLE) && passed(V4PromotionGate.DRAWDOWN_POLICY)) supported = V4StrategyLifecycle.OOS_VALIDATED
        if (supported == V4StrategyLifecycle.OOS_VALIDATED && passed(V4PromotionGate.SENSITIVITY) && passed(V4PromotionGate.MONTE_CARLO) && passed(V4PromotionGate.INDEPENDENT_CRITIC)) supported = V4StrategyLifecycle.ROBUSTNESS_REVIEWED
        if (supported == V4StrategyLifecycle.ROBUSTNESS_REVIEWED && passed(V4PromotionGate.RISK_REVIEW) && passed(V4PromotionGate.HUMAN_APPROVAL)) supported = V4StrategyLifecycle.APPROVED_FOR_PAPER
        if (supported == V4StrategyLifecycle.APPROVED_FOR_PAPER && version?.state == PromotionState.PROMOTED) supported = V4StrategyLifecycle.PAPER_MONITORING
        val eligible = gates.all { it.status == GateStatus.PASS }
        val current = if (currentLifecycle == V4StrategyLifecycle.DRAFT && version != null) StrategyLifecycleMapping.fromNative(version) else currentLifecycle
        return PromotionGateReport(
            strategyId = evidence.strategyId.ifBlank { version?.strategyId.orEmpty() },
            strategyVersion = evidence.strategyVersion.ifBlank { version?.strategyVersion.orEmpty() },
            currentLifecycle = current,
            evidenceSupportedLifecycle = supported,
            gates = gates,
            eligibleForHumanReview = eligible,
            evaluatedAtMs = evaluatedAtMs,
        )
    }

    private fun costValid(c: ExecutionCosts): Boolean = listOf(
        c.spreadTicks, c.tickSize, c.commissionPerUnit, c.commissionPerTrade, c.commissionPct, c.slippagePct, c.swapPerBar,
    ).all { it.isFinite() && it >= 0.0 } && c.tickSize > 0.0 && c.latencyBars >= 0
}

object StrategyLifecycleMapping {
    fun fromNative(record: StrategyVersionRecord): V4StrategyLifecycle {
        if (record.archived) return V4StrategyLifecycle.ARCHIVED
        val evidenceKinds = record.evidence.filter { it.passed }.map { it.kind }.toSet()
        return when (record.state) {
            PromotionState.DRAFT -> V4StrategyLifecycle.DRAFT
            PromotionState.CANDIDATE -> V4StrategyLifecycle.RESEARCH
            PromotionState.BACKTESTED -> V4StrategyLifecycle.BACKTESTED
            PromotionState.WALK_FORWARD_VALIDATED -> V4StrategyLifecycle.WALK_FORWARD_VALIDATED
            PromotionState.OUT_OF_SAMPLE_VALIDATED -> V4StrategyLifecycle.OOS_VALIDATED
            PromotionState.PAPER_FORWARD_TESTED ->
                if ("RISK_VALIDATION" in evidenceKinds && "CRITIC_REVIEW" in evidenceKinds) V4StrategyLifecycle.ROBUSTNESS_REVIEWED else V4StrategyLifecycle.OOS_VALIDATED
            PromotionState.HUMAN_APPROVAL -> V4StrategyLifecycle.APPROVED_FOR_PAPER
            PromotionState.PROMOTED -> V4StrategyLifecycle.PAPER_MONITORING
            PromotionState.REJECTED, PromotionState.QUARANTINED -> V4StrategyLifecycle.REJECTED
        }
    }

    fun v4EvidenceRefsFromFolder(): List<String> = emptyList()
}

// ---------------------------------------------------------------------------- bounded optimizer

data class ApprovedParameterRange(
    val key: String,
    val min: Double,
    val max: Double,
    val step: Double,
)

data class BoundedOptimizationBudget(
    val maxEvaluations: Int = 6,
    val maxGridCandidates: Int = 64,
    val maxBars: Int = 240,
    val timeoutMs: Long = 5_000L,
)

class OptimizationCancellation {
    private val flag = AtomicBoolean(false)
    val isCancelled: Boolean get() = flag.get()
    /** Set when not the owner but the state of the phone stopped the work. */
    @Volatile var phoneReason: String? = null
        private set
    /** The wish of the owner counts more than the phone. */
    @Synchronized fun cancel() { phoneReason = null; flag.set(true) }
    @Synchronized fun hold(reason: String) { if (!isCancelled) { phoneReason = reason; flag.set(true) } }
}

data class BoundedOptimizationCandidate(
    val parameterValue: Double,
    val status: String,
    val tradeCount: Int?,
    val netReturnPct: Double?,
    val expectancyR: Double?,
    val maxDrawdownPct: Double?,
    val profitFactor: Double?,
    val objectiveValue: Double?,
    val error: String? = null,
)

data class BoundedOptimizationReport(
    val optimizerVersion: String,
    val symbol: String,
    val variant: BacktestVariant,
    val approvedParameterKeys: List<String>,
    val totalGridCandidates: Int,
    val sampledGridCandidates: Int,
    val evaluatedCandidates: Int,
    val candidates: List<BoundedOptimizationCandidate>,
    val bestCandidate: BoundedOptimizationCandidate?,
    val seed: Long,
    val parameterHash: String,
    val configHash: String,
    val status: String,
    val cancelled: Boolean,
    val timedOut: Boolean,
    val budgetExhausted: Boolean,
    val barsTruncated: Boolean,
    val autoPromotionApplied: Boolean = false,
    val note: String,
    val errors: List<String> = emptyList(),
    /** V5 R07: optimizer allowlist policy version the request was checked against. */
    val policyVersion: String = "",
)

/**
 * Bounded deterministic optimizer over the existing InstitutionalBacktester kernel. It only
 * optimizes parameters listed in the versioned optimizer policy ([OptimizerPolicy], V5 R07; today
 * only valueAreaPct), within the policy bounds, caps grid/evaluation/bars/time, checks
 * cancellation, and never promotes or mutates strategy versions.
 */
object BoundedStrategyOptimizer {
    const val VERSION = "FOT-V4-bounded-optimizer/1"
    const val PARAMETER_NOT_ALLOWED = "PARAMETER_NOT_ALLOWED"

    fun run(
        dataset: InstitutionalReplayDataset,
        variant: BacktestVariant = BacktestVariant.G_ADAPTIVE_FULL,
        approvedRanges: List<ApprovedParameterRange>,
        costs: ExecutionCosts?,
        initialEquity: Double = 100_000.0,
        seed: Long = 42L,
        budget: BoundedOptimizationBudget = BoundedOptimizationBudget(),
        cancellation: OptimizationCancellation = OptimizationCancellation(),
        nowMs: () -> Long = { System.currentTimeMillis() },
        policyLoad: OptimizerPolicy.LoadResult = OptimizerPolicy.bundled(),
    ): BoundedOptimizationReport {
        val started = nowMs()
        val errors = ArrayList<String>()
        val policy = (policyLoad as? OptimizerPolicy.LoadResult.Ok)?.policy
        fun failure(status: String, note: String): BoundedOptimizationReport = BoundedOptimizationReport(
            optimizerVersion = VERSION, symbol = dataset.symbol, variant = variant,
            approvedParameterKeys = approvedRanges.map { it.key }, totalGridCandidates = 0, sampledGridCandidates = 0,
            evaluatedCandidates = 0, candidates = emptyList(), bestCandidate = null, seed = seed,
            parameterHash = Hashing.sha256(approvedRanges.toString()).take(16),
            configHash = Hashing.sha256("${VERSION}|${dataset.symbol}|${variant.name}|$approvedRanges").take(16),
            status = status, cancelled = cancellation.isCancelled, timedOut = false, budgetExhausted = false,
            barsTruncated = false, autoPromotionApplied = false, note = note, errors = errors,
            policyVersion = policy?.policyVersion.orEmpty(),
        )
        if (approvedRanges.isEmpty()) {
            errors.add("NO_APPROVED_PARAMETERS: optimization requires explicit approved parameter ranges.")
            return failure("REJECTED_INVALID_SPEC", "No approved parameter ranges supplied.")
        }
        if (policy == null) {
            errors.add("POLICY_UNAVAILABLE: ${(policyLoad as OptimizerPolicy.LoadResult.Invalid).reason}")
            return failure("REJECTED_POLICY_UNAVAILABLE", "Optimizer policy could not be loaded; nothing is optimized.")
        }
        val invalidKeys = approvedRanges.filter { policy.entry(it.key) == null }
        if (invalidKeys.isNotEmpty()) {
            errors.add("$PARAMETER_NOT_ALLOWED (UNAPPROVED_PARAMETER): ${invalidKeys.joinToString { it.key }} not in optimizer policy ${policy.policyVersion} allowlist ${policy.keys}.")
            return failure("REJECTED_UNAPPROVED_PARAMETER", "Optimizer refuses unapproved parameters; no evaluation run.")
        }
        val outOfBounds = approvedRanges.filter { r ->
            val e = policy.entry(r.key)!!
            r.min < e.min || r.max > e.max || r.step < e.step
        }
        if (outOfBounds.isNotEmpty()) {
            errors.add("PARAMETER_OUT_OF_POLICY_BOUNDS: ${outOfBounds.joinToString { r -> val e = policy.entry(r.key)!!; "${r.key} [${r.min}, ${r.max}] step ${r.step} outside policy [${e.min}, ${e.max}] step >= ${e.step}" }}.")
            return failure("REJECTED_INVALID_SPEC", "Requested range is outside the owner-approved policy bounds.")
        }
        val range = approvedRanges.firstOrNull { it.key == "valueAreaPct" }
        if (range == null || !range.min.isFinite() || !range.max.isFinite() || !range.step.isFinite() || range.step <= 0.0 ||
            range.min <= 0.0 || range.max >= 100.0 || range.min > range.max) {
            errors.add("INVALID_RANGE: valueAreaPct range must satisfy 0 < min <= max < 100 with finite positive step.")
            return failure("REJECTED_INVALID_SPEC", "Invalid approved parameter range.")
        }
        if (costs == null) {
            errors.add("COST_MODEL_REQUIRED: explicit costs are required for bounded optimization.")
            return failure("REJECTED_INVALID_SPEC", "No explicit cost model supplied.")
        }
        if (budget.maxEvaluations <= 0 || budget.maxGridCandidates <= 0 || budget.maxBars < 20 || budget.timeoutMs <= 0L) {
            errors.add("INVALID_BUDGET: bounds must be positive and maxBars >= 20.")
            return failure("REJECTED_INVALID_SPEC", "Invalid bounds.")
        }
        if (dataset.quantBars.size < 20) {
            errors.add("INSUFFICIENT_DATA: dataset has ${dataset.quantBars.size} bars; need >= 20.")
            return failure("INSUFFICIENT_DATA", "Not enough bars for bounded optimization.")
        }
        val fullGrid = ArrayList<Double>()
        var value = range.min
        var guard = 0
        while (value <= range.max + 1e-9 && guard < 100_000) {
            val rounded = Math.round(value * 1e6) / 1e6
            if (rounded > range.min - 1e-9 && rounded < range.max + 1e-9) fullGrid.add(rounded.coerceIn(range.min, range.max))
            value += range.step
            guard++
        }
        if (fullGrid.isEmpty()) {
            errors.add("EMPTY_GRID: range produced no candidates.")
            return failure("REJECTED_INVALID_SPEC", "No grid candidates.")
        }
        val totalGrid = fullGrid.size
        val gridExceeded = totalGrid > budget.maxGridCandidates
        val sampled = if (gridExceeded) {
            val last = fullGrid.lastIndex
            (0 until budget.maxGridCandidates).map { i -> fullGrid[(i * last) / (budget.maxGridCandidates - 1).coerceAtLeast(1)] }.distinct()
        } else fullGrid.distinct()
        val barsTruncated = dataset.quantBars.size > budget.maxBars
        val effectiveDataset = if (barsTruncated) {
            dataset.copy(
                series = dataset.series.copy(
                    candles = dataset.series.candles.takeLast(budget.maxBars),
                    regimeByIndex = dataset.series.regimeByIndex?.takeLast(budget.maxBars),
                ),
                quantBarsOverride = dataset.quantBars.takeLast(budget.maxBars),
            )
        } else dataset
        val candidates = ArrayList<BoundedOptimizationCandidate>()
        var timedOut = false
        var cancelled = false
        var evalBudgetExhausted = false
        for ((index, ta) in sampled.withIndex()) {
            if (cancellation.isCancelled) { cancelled = true; break }
            if (nowMs() - started > budget.timeoutMs) { timedOut = true; break }
            if (candidates.size >= budget.maxEvaluations) { evalBudgetExhausted = true; break }
            val profile = effectiveDataset.profileConfig.copy(valueAreaPct = ta)
            val report = runCatching {
                InstitutionalBacktester.runVariant(
                    dataset = effectiveDataset, variant = variant, costs = costs, initialEquity = initialEquity,
                    profileConfigOverride = profile,
                )
            }.getOrNull()
            if (cancellation.isCancelled) { cancelled = true; break }
            if (nowMs() - started > budget.timeoutMs) { timedOut = true; break }
            if (report == null) {
                candidates.add(BoundedOptimizationCandidate(ta, "FAILED", null, null, null, null, null, null, "Backtester threw an exception."))
            } else {
                val m = report.metrics
                val objective = if (report.status == "OK" && m != null) {
                    val exp = m.expectancyR ?: 0.0
                    exp - (m.maxDrawdownPct / 100.0) * 0.05 + ((m.profitFactor ?: 0.0).coerceIn(0.0, 3.0) * 0.01)
                } else null
                candidates.add(
                    BoundedOptimizationCandidate(
                        parameterValue = ta, status = report.status, tradeCount = m?.sampleSize, netReturnPct = m?.netReturnPct,
                        expectancyR = m?.expectancyR, maxDrawdownPct = m?.maxDrawdownPct, profitFactor = m?.profitFactor,
                        objectiveValue = objective, error = report.errors.firstOrNull(),
                    ),
                )
            }
            if (index == sampled.lastIndex && sampled.size > budget.maxEvaluations) evalBudgetExhausted = true
        }
        val budgetExhausted = gridExceeded || evalBudgetExhausted || sampled.size > candidates.size && !cancelled && !timedOut
        val best = candidates.filter { it.status == "OK" && it.objectiveValue != null }
            .sortedWith(compareByDescending<BoundedOptimizationCandidate> { it.objectiveValue }.thenBy { it.maxDrawdownPct ?: Double.MAX_VALUE }.thenBy { it.parameterValue })
            .firstOrNull()
        val status = when {
            cancelled -> "CANCELLED"
            timedOut -> "TIMED_OUT"
            candidates.none { it.status == "OK" } -> "NO_VALID_RESULT"
            gridExceeded || evalBudgetExhausted -> "COMPLETED_BOUNDED"
            else -> "COMPLETED"
        }
        val note = buildString {
            append("Bounded optimization over one approved parameter (valueAreaPct) using existing InstitutionalBacktester kernel. ")
            append("Evaluated ${candidates.size}/${totalGrid} grid candidates (sampled=${sampled.size}, maxEvaluations=${budget.maxEvaluations}, maxGridCandidates=${budget.maxGridCandidates}, maxBars=${budget.maxBars}, timeoutMs=${budget.timeoutMs}, seed=$seed). ")
            append("Best candidate is a draft proposal only; in-sample selection can overfit; no auto-promotion and no production strategy replacement.")
        }
        return BoundedOptimizationReport(
            optimizerVersion = VERSION, symbol = dataset.symbol, variant = variant,
            approvedParameterKeys = approvedRanges.map { it.key }, totalGridCandidates = totalGrid, sampledGridCandidates = sampled.size,
            evaluatedCandidates = candidates.size, candidates = candidates, bestCandidate = best, seed = seed,
            parameterHash = Hashing.sha256("valueAreaPct|${best?.parameterValue}|${range.min}|${range.max}|${range.step}").take(16),
            configHash = Hashing.sha256("$VERSION|${dataset.symbol}|${variant.name}|$approvedRanges|$costs|$seed").take(16),
            status = status, cancelled = cancelled, timedOut = timedOut, budgetExhausted = budgetExhausted,
            barsTruncated = barsTruncated, autoPromotionApplied = false, note = note, errors = errors,
        )
    }

    /**
     * Creates a NEW immutable DRAFT candidate from the parent version and optimizer result using
     * the existing StrategyVersionStore. Parent version is never modified; no promotion occurs.
     */
    fun createDraftCandidate(
        store: StrategyVersionStore,
        parent: StrategyVersionRecord,
        optimization: BoundedOptimizationReport,
        newVersion: String,
        nowMs: Long,
    ): VersionStoreResult {
        val best = optimization.bestCandidate
            ?: return VersionStoreResult.Error("NO_OPTIMIZATION_CANDIDATE", "Bounded optimization has no valid best candidate to propose.")
        if (newVersion.isBlank() || newVersion == parent.strategyVersion) {
            return VersionStoreResult.Error("NEW_VERSION_REQUIRED", "Draft candidate requires a new, distinct version string.")
        }
        if (store.find("${parent.strategyId}@$newVersion") != null) {
            return VersionStoreResult.Error("VERSION_EXISTS_IMMUTABLE", "Version ${parent.strategyId}@$newVersion already exists; parent and existing versions are immutable.")
        }
        val candidateDef = parent.definition.copy(
            version = newVersion,
            name = "${parent.name} · bounded draft ${"%.2f".format(Locale.ROOT, best.parameterValue)}",
        )
        return store.createDraftVersion(
            definition = candidateDef,
            reasonForModification = "Bounded optimization candidate from ${parent.versionId}; valueAreaPct=${best.parameterValue}; not promoted.",
            changeSummary = listOf(
                "Generated by ${optimization.optimizerVersion} hash=${optimization.configHash}",
                "Approved parameter valueAreaPct=${best.parameterValue} (parent logic preserved)",
                "Draft only; requires full validation, 12 promotion gates and explicit human approval",
            ),
            parametersPrevious = parent.parametersNew,
            parametersNew = parent.parametersNew + ("valueAreaPct" to best.parameterValue.toString()),
            parentVersionId = parent.versionId,
            experimentIds = listOf(optimization.configHash, optimization.parameterHash),
            nowMs = nowMs,
        )
    }
}

object V4StrategyEvolutionProposalFactory {
    private val json = Json { encodeDefaults = true; prettyPrint = false }
    fun parameterHash(parameters: Map<String, String>): String = Hashing.sha256(parameters.toSortedMap().entries.joinToString("|") { "${it.key}=${it.value}" })
    fun logicHash(record: StrategyVersionRecord): String = Hashing.sha256(json.encodeToString(record.definition.copy(parameters = emptyList(), name = "", version = "", description = "")))
    fun proposalSummary(record: StrategyVersionRecord, propositionNote: String): String =
        "${record.strategyId}@${record.strategyVersion} parent=${record.parentVersionId ?: "none"} parameterHash=${record.parameterHash.take(12)} logicHash=${record.logicHash.take(12)} state=${record.state} lifecycle=${StrategyLifecycleMapping.fromNative(record)} immutable=${record.immutableDefinition}. $propositionNote"
}

/**
 * V5 R07: turns review signals (degradation, unfamiliar regime, fragile parameters) into a NEW immutable
 * DRAFT candidate. The candidate then goes through the R04 protocol, the 12 gates and a human decision;
 * nothing here advances it past DRAFT, edits the parent or touches the active version.
 */
object V4ReviewCandidateFactory {
    fun startReview(
        store: StrategyVersionStore,
        parent: StrategyVersionRecord,
        signals: List<StrategySignal>,
        newVersion: String,
        nowMs: Long,
    ): VersionStoreResult {
        if (signals.isEmpty()) return VersionStoreResult.Error("NO_SIGNAL", "A review starts only from a recorded signal.")
        if (newVersion.isBlank() || newVersion == parent.strategyVersion) {
            return VersionStoreResult.Error("NEW_VERSION_REQUIRED", "Review candidate requires a new, distinct version string.")
        }
        if (store.find("${parent.strategyId}@$newVersion") != null) {
            return VersionStoreResult.Error("VERSION_EXISTS_IMMUTABLE", "Version ${parent.strategyId}@$newVersion already exists.")
        }
        return store.createDraftVersion(
            definition = parent.definition.copy(version = newVersion, name = "${parent.name} · review draft"),
            reasonForModification = "Review started from ${signals.joinToString { it.flag.name }} on ${parent.versionId}; not promoted.",
            changeSummary = signals.map { "${it.flag.label}: ${it.evidence}" } + listOf(
                "Draft only; requires the R04 research protocol, all 12 promotion gates and explicit human approval",
            ),
            parametersPrevious = parent.parametersNew,
            parametersNew = parent.parametersNew,
            parentVersionId = parent.versionId,
            nowMs = nowMs,
        )
    }
}
