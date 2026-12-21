package com.fot.core.p23.qx

import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.data.DatasetFingerprint
import com.fot.core.model.Direction
import kotlinx.serialization.Serializable

@Serializable
enum class QxMasterAuditState { CONSISTENT, DATA_BLOCKED, REJECTED }

@Serializable
data class QxMasterReview(
    val report: QxAnalysisReport,
    val state: QxMasterAuditState,
    val effectiveVerdict: QxVerdict,
    val expectedRoles: List<String>,
    val availableRoles: List<String>,
    val unavailableRoles: List<String>,
    val notRequestedRoles: List<String>,
    val notWiredRoles: List<String>,
    val directionalEvidenceGroups: Int,
    val issues: List<String>,
) {
    val orderExecutionAuthorized: Boolean get() = false
}

/**
 * Read-only QX master evidence boundary. No LLM invocation and no promotion.
 * One closed OHLC window is one shared evidence group, not independent votes.
 * Core analysis remains the sole calculation engine; this boundary checks its output.
 */
object QxMasterCoordinator {
    private val baseRoles = setOf("B00", "B01", "B02", "B56", "B64")

    fun analyze(request: QxAnalysisRequest): QxMasterReview =
        audit(request, QxAnalysisEngine.analyze(request), replay = false)

    /** Imported evidence must agree with local computation, including risk and all role payloads. */
    fun review(request: QxAnalysisRequest, report: QxAnalysisReport): QxMasterReview =
        audit(request, report, replay = true)

    private fun audit(request: QxAnalysisRequest, report: QxAnalysisReport, replay: Boolean): QxMasterReview {
        val registry = QxBrainRegistry.all()
        val expected = QxBrainRegistry.requiredClosure(baseRoles +
            if (request.extendedMarketEvidence) QxMarketEvidence.roleIds else emptyList()).map { it.id }
        val issues = mutableListOf<String>()
        val byRole = report.results.associateBy { it.roleId }
        if (report.runId != request.runId || report.symbol != request.symbol ||
            report.timeframe != request.timeframe || report.asOfMs != request.asOfMs || report.source != request.source)
            issues += "Report identity does not match the requested analysis."
        if (report.schemaVersion != QxBrainRegistry.SCHEMA_VERSION ||
            report.methodVersion != QxAnalysisEngine.VERSION)
            issues += "Unsupported report schema or method."
        if (byRole.size != report.results.size) issues += "Duplicate role results."
        if (byRole.keys != expected.toSet()) issues += "Missing or unexpected role results."
        if (report.results.any { it.asOfMs != report.asOfMs || it.visibleFingerprint != report.visibleFingerprint })
            issues += "Role evidence is from a different time or data window."
        if (report.results.any { it.methodVersion.isBlank() || it.evidence.isEmpty() })
            issues += "Role method or evidence is missing."
        if (report.verdict != QxVerdict.NO_DATA && (report.visibleFingerprint.isNullOrBlank() ||
            report.visibleBars !in 6..QxAnalysisEngine.MAX_VISIBLE_BARS ||
            report.lastClosedAtMs == null || report.lastClosedAtMs > request.asOfMs ||
            request.expectedVisibleFingerprint?.let { it != report.visibleFingerprint } == true ||
            byRole[QxBrainRegistry.DATA]?.status != QxRoleStatus.AVAILABLE))
            issues += "Data integrity evidence is missing or inconsistent."
        // Do not trust a fingerprint merely because every result repeats it.
        // Recompute the same bounded closed prefix from the request itself.
        if (report.verdict != QxVerdict.NO_DATA) {
            val step = request.timeframe.minutes * 60_000L
            if (request.asOfMs < step || request.candles.size > QxAnalysisEngine.MAX_INPUT_BARS) {
                issues += "Analysis input is outside supported bounds."
            } else {
                val visible = request.candles.filter { it.openTimeEpochMs <= request.asOfMs - step }
                if (visible.size !in 6..QxAnalysisEngine.MAX_VISIBLE_BARS) {
                    issues += "Closed input window is outside supported bounds."
                } else {
                    val closed = if (request.source.volumeAvailable) visible else visible.map { it.copy(volume = 0.0) }
                    val actual = DatasetFingerprint.v2(closed, request.timeframe.minutes, request.source.volumeAvailable)
                    if (actual != report.visibleFingerprint || closed.size != report.visibleBars ||
                        closed.last().openTimeEpochMs + step != report.lastClosedAtMs)
                        issues += "Report fingerprint, bar count or final closed time does not match request."
                }
            }
        }
        if (report.verdict != QxVerdict.NO_DATA && request.source.kind == QxSourceKind.UNVERIFIED_LIVE)
            issues += "Unverified live input cannot produce an accepted analysis."
        val candidate = report.verdict == QxVerdict.BUY_CANDIDATE || report.verdict == QxVerdict.SELL_CANDIDATE
        val desired = when (report.verdict) {
            QxVerdict.BUY_CANDIDATE -> Direction.LONG
            QxVerdict.SELL_CANDIDATE -> Direction.SHORT
            else -> Direction.NEUTRAL
        }
        if (candidate) {
            val plan = request.hypotheticalPlan
            if (plan == null || plan.symbol != request.symbol || plan.direction != desired ||
                report.risk?.state != RiskState.PASS || report.risk?.deterministic != true ||
                byRole[QxBrainRegistry.RISK]?.status != QxRoleStatus.AVAILABLE)
                issues += "Candidate lacks matching deterministic risk PASS."
            if (listOf("B01", "B02").any { byRole[it]?.status != QxRoleStatus.AVAILABLE || byRole[it]?.direction != desired })
                issues += "Candidate lacks agreeing price and structure."
            if (report.results.any { it.roleId !in setOf("B00", "B56", "B64") &&
                    it.status == QxRoleStatus.AVAILABLE && it.direction != Direction.NEUTRAL && it.direction != desired })
                issues += "Directional evidence conflicts with candidate."
        }
        if (replay && issues.isEmpty() && report != QxAnalysisEngine.analyze(request))
            issues += "Submitted evidence or risk differs from deterministic replay."
        val state = when {
            issues.isNotEmpty() -> QxMasterAuditState.REJECTED
            report.verdict == QxVerdict.NO_DATA -> QxMasterAuditState.DATA_BLOCKED
            else -> QxMasterAuditState.CONSISTENT
        }
        val available = expected.filter { byRole[it]?.status == QxRoleStatus.AVAILABLE }
        return QxMasterReview(report, state,
            if (state == QxMasterAuditState.REJECTED) QxVerdict.WAIT else report.verdict,
            expected, available, expected - available.toSet(),
            registry.filter { it.wiring == QxWiring.CORE_ADAPTER && it.id !in expected }.map { it.id },
            registry.filter { it.wiring == QxWiring.NOT_WIRED_TO_QX }.map { it.id },
            if (state == QxMasterAuditState.CONSISTENT && report.results.any {
                it.roleId !in setOf("B00", "B56", "B64") && it.status == QxRoleStatus.AVAILABLE &&
                    it.direction != Direction.NEUTRAL
            }) 1 else 0,
            issues.toList())
    }
}
