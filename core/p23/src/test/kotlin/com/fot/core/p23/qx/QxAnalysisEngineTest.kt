package com.fot.core.p23.qx

import com.fot.core.autonomous.ai.RiskInput
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

class QxAnalysisEngineTest {
    private val start = 1_800_000_000_000L
    private val step = 300_000L
    private fun candles(count: Int = 48): List<Candle> = (0 until count).map { i ->
        val price = 100.0 + i * 0.5 + listOf(0.0, 1.0, 2.0, 1.0, 0.0, -1.0, -2.0, -1.0)[i % 8]
        Candle(start + i * step, price, price + 0.8, price - 0.5, price + 0.2, 10.0)
    }
    private fun request(bars: List<Candle> = candles()) = QxAnalysisRequest(
        "qx-test", "XAUUSD", Timeframe.M5, start + 48 * step,
        QxSource("fixture", "demo", QxSourceKind.SYNTHETIC_DEMO, "synthetic fixture"),
        bars,
    )

    @Test fun registryHasExactStableRolesAndDependencyClosure() {
        val roles = QxBrainRegistry.all()
        assertEquals(67, roles.size)
        assertEquals(67, roles.map { it.id }.toSet().size)
        assertEquals(14, roles.count { it.wiring == QxWiring.CORE_ADAPTER })
        assertEquals(listOf("B64", "B56", "B00"), QxBrainRegistry.requiredClosure(setOf("B00")).map { it.id })
        assertNull(QxBrainRegistry.get("B99"))
    }
    @Test fun researchOnlyIsReproducibleAndNeverGrantsExecution() {
        val a = QxAnalysisEngine.analyze(request())
        val b = QxAnalysisEngine.analyze(request())
        assertEquals(QxVerdict.RESEARCH_ONLY, a.verdict)
        assertEquals(a, b)
        assertEquals(48, a.visibleBars)
        assertEquals(5, a.results.size)
        assertFalse(a.orderExecutionAuthorized)
        assertFalse(a.isCalibratedProbability)
        assertFalse(a.providerVerified)
        assertEquals(a, Json.decodeFromString<QxAnalysisReport>(Json.encodeToString(a)))
    }
    @Test fun openAndFutureCandlesCannotChangeClosedPrefix() {
        val a = QxAnalysisEngine.analyze(request())
        val future = candles(51).drop(48).map { it.copy(close = 99999.0) }
        val b = QxAnalysisEngine.analyze(request(candles() + future))
        assertEquals(a, b)
    }
    @Test fun fingerprintMismatchBlocksAllAnalysis() {
        val a = QxAnalysisEngine.analyze(request().copy(expectedVisibleFingerprint = "incorrect"))
        assertEquals(QxVerdict.NO_DATA, a.verdict)
        assertEquals(QxRoleStatus.BLOCKED, a.results.first().status)
    }
    @Test fun missingInvalidAndDuplicateDataFailClosed() {
        val invalid = candles().toMutableList().apply { this[5] = this[5].copy(high = 1.0) }
        val duplicate = candles().toMutableList().apply { this[6] = this[5] }
        for (bars in listOf(emptyList(), invalid, duplicate)) {
            assertEquals(QxVerdict.NO_DATA, QxAnalysisEngine.analyze(request(bars)).verdict)
        }
    }
    @Test fun unverifiedLiveAndStaleDataDoNotBecomeLive() {
        val r = request()
        assertEquals(QxVerdict.NO_DATA, QxAnalysisEngine.analyze(r.copy(
            source = r.source.copy(kind = QxSourceKind.UNVERIFIED_LIVE))).verdict)
        assertEquals(QxVerdict.NO_DATA, QxAnalysisEngine.analyze(r.copy(asOfMs = r.asOfMs + 100 * step)).verdict)
    }
    @Test fun invalidRiskCanNeverBeBypassed() {
        val plan = RiskInput(symbol = "XAUUSD", direction = Direction.LONG)
        val a = QxAnalysisEngine.analyze(request().copy(hypotheticalPlan = plan))
        assertEquals(QxVerdict.WAIT, a.verdict)
        assertFalse(a.orderExecutionAuthorized)
        assertNotNull(a.risk)
        assertFalse(a.risk!!.isPass)
    }
    @Test fun opposingPlanCannotBePromotedByPriceOrRisk() {
        val plan = RiskInput(symbol = "XAUUSD", direction = Direction.SHORT,
            entry = 125.0, stopLoss = 126.0, takeProfit = 122.0,
            accountEquity = 10_000.0, requestedQuantity = 1.0)
        val a = QxAnalysisEngine.analyze(request().copy(hypotheticalPlan = plan))
        assertEquals(QxVerdict.WAIT, a.verdict)
        assertFalse(a.orderExecutionAuthorized)
    }
    @Test fun absentVolumeDoesNotAffectFingerprintOrPretendToBeFlow() {
        val a = QxAnalysisEngine.analyze(request())
        val b = QxAnalysisEngine.analyze(request(candles().map { it.copy(volume = 9999.0) }))
        assertEquals(a, b)
        assertTrue(a.results.none { it.roleId in (13..22).map { n -> "B" + n.toString().padStart(2, '0') } })
    }
}
