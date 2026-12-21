package com.fot.core.p23.qx

import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import org.junit.Assert.*
import org.junit.Test

class QxMasterCoordinatorTest {
    private val start = 1_800_000_000_000L
    private val step = 300_000L
    private fun request(extended: Boolean = true): QxAnalysisRequest {
        val bars = (0 until 160).map { i ->
            val p = 100.0 + i * 0.1 + listOf(0.0, 1.0, 2.0, 1.0, 0.0, -1.0, -2.0, -1.0)[i % 8]
            Candle(start + i * step, p, p + 0.8, p - 0.5, p + 0.2, 0.0)
        }
        return QxAnalysisRequest("master-test", "XAUUSD", Timeframe.M5, start + 160 * step,
            QxSource("fixture", "demo", QxSourceKind.SYNTHETIC_DEMO, "fixture"), bars,
            extendedMarketEvidence = extended)
    }

    @Test fun masterTracksScopeAndNeverCountsSharedSourceAsIndependentVotes() {
        val r = QxMasterCoordinator.analyze(request())
        assertEquals(QxMasterAuditState.CONSISTENT, r.state)
        assertEquals(QxVerdict.RESEARCH_ONLY, r.effectiveVerdict)
        assertEquals(14, r.expectedRoles.size)
        assertEquals(53, r.notWiredRoles.size)
        assertTrue(r.directionalEvidenceGroups <= 1)
        assertTrue(r.report.results.any { it.roleId == "B09" })
        assertFalse(r.orderExecutionAuthorized)
        val basic = QxMasterCoordinator.analyze(request(false))
        assertEquals(5, basic.expectedRoles.size)
        assertEquals(9, basic.notRequestedRoles.size)
    }

    @Test fun localQuestionsStayInsideTheReviewedSnapshot() {
        val q = request()
        val r = QxMasterCoordinator.analyze(q)
        val levels = QxEvidenceQuery.ask(r, "ئاستەکان؟")
        assertEquals(listOf("B03", "B04", "B05"), levels.roles.map { it.roleId })
        assertTrue(levels.roles.all { it.visibleFingerprint == r.report.visibleFingerprint })
        assertEquals(listOf("B06"), QxEvidenceQuery.ask(r, "b06").roles.map { it.roleId })
        assertTrue(QxEvidenceQuery.ask(r, "flow").roles.isEmpty())
        assertTrue(QxEvidenceQuery.ask(r, "place an order").roles.isEmpty())
        val invalid = QxMasterCoordinator.review(q, r.report.copy(visibleBars = 5))
        assertTrue(QxEvidenceQuery.ask(invalid, "all").roles.isEmpty())
    }

    @Test fun staleDuplicateMissingAndMismatchedRoleEvidenceRejected() {
        val q = request()
        val r = QxAnalysisEngine.analyze(q)
        val first = r.results.first()
        for (tampered in listOf(
            r.copy(results = r.results + first),
            r.copy(results = r.results.drop(1)),
            r.copy(results = listOf(first.copy(asOfMs = q.asOfMs - step)) + r.results.drop(1)),
            r.copy(results = listOf(first.copy(visibleFingerprint = "different")) + r.results.drop(1)),
            r.copy(results = listOf(first.copy(evidence = listOf("invented evidence"))) + r.results.drop(1)),
            r.copy(symbol = "OTHER"),
            r.copy(methodVersion = "unsupported"),
        )) {
            val review = QxMasterCoordinator.review(q, tampered)
            assertEquals(QxMasterAuditState.REJECTED, review.state)
            assertEquals(QxVerdict.WAIT, review.effectiveVerdict)
            assertFalse(review.orderExecutionAuthorized)
        }
    }

    @Test fun matchingButForgedFingerprintsAndCountsAreRejected() {
        val q = request()
        val r = QxAnalysisEngine.analyze(q)
        val forged = r.copy(visibleFingerprint = "forged",
            results = r.results.map { it.copy(visibleFingerprint = "forged") })
        for (tampered in listOf(forged, r.copy(visibleBars = r.visibleBars - 1),
            r.copy(lastClosedAtMs = q.asOfMs - step))) {
            val review = QxMasterCoordinator.review(q, tampered)
            assertEquals(QxMasterAuditState.REJECTED, review.state)
            assertEquals(QxVerdict.WAIT, review.effectiveVerdict)
        }
    }

    @Test fun candidateWithoutRiskCannotPassMasterBoundary() {
        val q = request()
        val forged = QxAnalysisEngine.analyze(q).copy(verdict = QxVerdict.BUY_CANDIDATE)
        val result = QxMasterCoordinator.review(q, forged)
        assertEquals(QxMasterAuditState.REJECTED, result.state)
        assertEquals(QxVerdict.WAIT, result.effectiveVerdict)
    }

    @Test fun blockedDataRemainsNoDataAndNoDirectionalEvidence() {
        val result = QxMasterCoordinator.analyze(request().copy(expectedVisibleFingerprint = "wrong"))
        assertEquals(QxMasterAuditState.DATA_BLOCKED, result.state)
        assertEquals(QxVerdict.NO_DATA, result.effectiveVerdict)
        assertEquals(0, result.directionalEvidenceGroups)
    }
}
