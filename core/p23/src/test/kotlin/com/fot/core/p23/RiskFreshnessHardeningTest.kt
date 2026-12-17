package com.fot.core.p23

import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.orchestration.AutonomousOrchestrator
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.risk.RiskContextEvaluator
import com.fot.core.p23.risk.RiskFreshnessPolicy
import com.fot.core.p23.risk.RiskPolicyConfig
import com.fot.core.p23.risk.RiskRequest
import com.fot.core.p23.risk.SimulationRiskContextModel
import com.fot.core.p23.v4.RiskAuditBuilder
import com.fot.core.p23.v4.V4RiskContextResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RiskFreshnessHardeningTest {
    private fun series(timeframe: Timeframe = Timeframe.M1, count: Int = 160, synthetic: Boolean = true): MarketSeries {
        val base = P23TestFixtures.syntheticSeries(timeframe = timeframe, count = count)
        return if (synthetic) base else base.copy(
            isSynthetic = false,
            feedId = "historical-test-feed",
            feedLabel = "Test historical feed",
            dataWarnings = emptyList(),
        )
    }

    private fun closeAt(series: MarketSeries): Long =
        series.candles.last().openTimeEpochMs + series.timeframe.minutes * 60_000L

    private fun freshRequest() = RiskRequest(
        symbol = "EURUSD",
        direction = Direction.LONG,
        entry = 1.08500,
        stopLoss = 1.08400,
        takeProfit = 1.08750,
    )

    @Test
    fun timeframe_aware_policy_uses_three_bars_and_removes_the_one_hour_floor() {
        val policy = RiskFreshnessPolicy.DEFAULT
        assertEquals(180_000L, policy.marketDataMaxAgeMs(1))
        assertEquals(900_000L, policy.marketDataMaxAgeMs(5))
        assertEquals(10_800_000L, policy.marketDataMaxAgeMs(60))
        assertEquals(259_200_000L, policy.marketDataMaxAgeMs(1_440))
        assertEquals(5_000L, policy.clockSkewToleranceMs)

        // Fresh 1m data at the exact three-bar boundary passes.
        val m1 = series(Timeframe.M1)
        val m1Closed = closeAt(m1)
        val fresh1m = SimulationRiskContextModel.contextFor("EURUSD", m1, m1Closed + 180_000L)
        assertTrue(fresh1m.dataFresh == true)
        assertEquals(180_000L, fresh1m.maxDataAgeMs)
        val fresh1mEval = RiskContextEvaluator.evaluate(fresh1m, freshRequest())
        assertTrue(fresh1mEval.missingEvidence.none { it.startsWith("freshnessWindow") })
        assertEquals(RiskState.PASS, fresh1mEval.risk.state)

        // One millisecond past three 1m bars is stale; the old one-hour floor must not rescue it.
        val stale1m = SimulationRiskContextModel.contextFor("EURUSD", m1, m1Closed + 180_001L)
        assertFalse(stale1m.dataFresh == true)
        val stale1mEval = RiskContextEvaluator.evaluate(stale1m, freshRequest())
        assertEquals(RiskState.UNKNOWN, stale1mEval.risk.state)
        assertTrue(stale1mEval.missingEvidence.contains("freshnessWindow.stale"))
        assertFalse(stale1mEval.risk.approvedForSimulatedPaper)
        val stale1mAudit = RiskAuditBuilder.build(stale1mEval, stale1m, RiskPolicyConfig(), m1Closed + 180_001L)
        assertTrue(stale1mAudit.verifyPrecedence())
        assertFalse(stale1mAudit.allowsSimulatedEntry)
        val fiveMinutesOld = SimulationRiskContextModel.contextFor("EURUSD", m1, m1Closed + 300_000L)
        assertFalse("5-minute-old 1m data must not be fresh under the old 1h floor", fiveMinutesOld.dataFresh == true)

        // Fresh 5m data at three bars passes; one millisecond past is stale.
        val m5 = series(Timeframe.M5)
        val m5Closed = closeAt(m5)
        val fresh5m = SimulationRiskContextModel.contextFor("EURUSD", m5, m5Closed + 900_000L)
        assertTrue(fresh5m.dataFresh == true)
        assertEquals(900_000L, fresh5m.maxDataAgeMs)
        assertEquals(RiskState.PASS, RiskContextEvaluator.evaluate(fresh5m, freshRequest()).risk.state)
        val stale5m = SimulationRiskContextModel.contextFor("EURUSD", m5, m5Closed + 900_001L)
        assertFalse(stale5m.dataFresh == true)
        val stale5mEval = RiskContextEvaluator.evaluate(stale5m, freshRequest())
        assertEquals(RiskState.UNKNOWN, stale5mEval.risk.state)
        assertTrue(stale5mEval.missingEvidence.contains("freshnessWindow.stale"))

        // Higher timeframe: H1 gets three hours, not a universal one-hour minimum.
        val h1 = series(Timeframe.H1)
        val h1Closed = closeAt(h1)
        val freshH1 = SimulationRiskContextModel.contextFor("EURUSD", h1, h1Closed + 10_800_000L)
        assertTrue(freshH1.dataFresh == true)
        assertEquals(10_800_000L, freshH1.maxDataAgeMs)
        assertEquals(RiskState.PASS, RiskContextEvaluator.evaluate(freshH1, freshRequest()).risk.state)
        val staleH1 = SimulationRiskContextModel.contextFor("EURUSD", h1, h1Closed + 10_800_001L)
        assertFalse(staleH1.dataFresh == true)
        val staleH1Eval = RiskContextEvaluator.evaluate(staleH1, freshRequest())
        assertEquals(RiskState.UNKNOWN, staleH1Eval.risk.state)
        assertTrue(staleH1Eval.missingEvidence.contains("freshnessWindow.stale"))
    }

    @Test
    fun future_timestamps_are_accepted_only_within_five_second_clock_skew_tolerance() {
        val h1 = series(Timeframe.H1)
        val closed = closeAt(h1)
        val base = SimulationRiskContextModel.contextFor("EURUSD", h1, closed + 1_000L)

        // Market timestamp 5s in the future is tolerated.
        val withinMarket = closed - 5_000L
        val withinMarketCtx = base.copy(
            evaluatedAtMs = withinMarket,
            account = base.account!!.copy(asOfMs = withinMarket),
        )
        val withinMarketEval = RiskContextEvaluator.evaluate(withinMarketCtx, freshRequest())
        assertFalse(withinMarketEval.missingEvidence.contains("freshnessWindow.invalidOrder"))
        assertTrue(withinMarketEval.contextComplete)
        assertEquals(RiskState.PASS, withinMarketEval.risk.state)

        // Market timestamp 5s+1ms in the future is rejected.
        val beyondMarket = closed - 5_001L
        val beyondMarketCtx = base.copy(
            evaluatedAtMs = beyondMarket,
            account = base.account!!.copy(asOfMs = beyondMarket),
        )
        val beyondMarketEval = RiskContextEvaluator.evaluate(beyondMarketCtx, freshRequest())
        assertEquals(RiskState.UNKNOWN, beyondMarketEval.risk.state)
        assertTrue(beyondMarketEval.missingEvidence.contains("freshnessWindow.invalidOrder"))
        assertFalse(beyondMarketEval.risk.approvedForSimulatedPaper)

        // Account timestamp 5s in the future is tolerated.
        val evalAt = closed + 1_000L
        val withinAccountCtx = base.copy(account = base.account!!.copy(asOfMs = evalAt + 5_000L))
        val withinAccountEval = RiskContextEvaluator.evaluate(withinAccountCtx, freshRequest())
        assertFalse(withinAccountEval.missingEvidence.any { it.startsWith("account.freshness") })
        assertTrue(withinAccountEval.contextComplete)
        assertEquals(RiskState.PASS, withinAccountEval.risk.state)

        // Account timestamp 5s+1ms in the future is rejected.
        val beyondAccountCtx = base.copy(account = base.account!!.copy(asOfMs = evalAt + 5_001L))
        val beyondAccountEval = RiskContextEvaluator.evaluate(beyondAccountCtx, freshRequest())
        assertEquals(RiskState.UNKNOWN, beyondAccountEval.risk.state)
        assertTrue(beyondAccountEval.missingEvidence.contains("account.freshness.futureTimestamp"))
        assertFalse(beyondAccountEval.risk.approvedForSimulatedPaper)
    }

    @Test
    fun missing_empty_and_stale_contexts_fail_closed_with_separate_account_labels() {
        val m1 = series(Timeframe.M1)
        val closed = closeAt(m1)
        val now = closed + 1_000L
        val base = SimulationRiskContextModel.contextFor("EURUSD", m1, now)

        val missingTimestamp = RiskContextEvaluator.evaluate(base.copy(lastDataAtMs = null), freshRequest())
        assertEquals(RiskState.UNKNOWN, missingTimestamp.risk.state)
        assertTrue(missingTimestamp.missingEvidence.contains("lastDataAtMs"))
        assertFalse(missingTimestamp.risk.approvedForSimulatedPaper)

        val missingEvaluatedAt = RiskContextEvaluator.evaluate(base.copy(evaluatedAtMs = null), freshRequest())
        assertEquals(RiskState.UNKNOWN, missingEvaluatedAt.risk.state)
        assertTrue(missingEvaluatedAt.missingEvidence.contains("evaluatedAtMs"))

        val missingAccountAge = RiskContextEvaluator.evaluate(base.copy(maxAccountAgeMs = null), freshRequest())
        assertEquals(RiskState.UNKNOWN, missingAccountAge.risk.state)
        assertTrue(missingAccountAge.missingEvidence.contains("maxAccountAgeMs"))

        // Empty series cannot pass even with a valid account and request.
        val emptySeries = m1.copy(candles = emptyList())
        val emptyCtx = SimulationRiskContextModel.contextFor("EURUSD", emptySeries, now)
        assertFalse(emptyCtx.dataFresh == true)
        assertNull(emptyCtx.lastDataAtMs)
        val emptyEval = RiskContextEvaluator.evaluate(emptyCtx, freshRequest())
        assertEquals(RiskState.UNKNOWN, emptyEval.risk.state)
        assertTrue(emptyEval.missingEvidence.contains("lastDataAtMs"))
        assertTrue(emptyEval.missingEvidence.contains("dataFresh.false"))
        assertFalse(emptyEval.risk.approvedForSimulatedPaper)

        // Account freshness is separate from market freshness: market is fresh, account is stale.
        val maxAccountAge = base.maxAccountAgeMs!!
        val staleAccountCtx = base.copy(account = base.account!!.copy(asOfMs = now - maxAccountAge - 1L))
        assertTrue(staleAccountCtx.dataFresh == true)
        val staleAccountEval = RiskContextEvaluator.evaluate(staleAccountCtx, freshRequest())
        assertEquals(RiskState.UNKNOWN, staleAccountEval.risk.state)
        assertTrue(staleAccountEval.missingEvidence.contains("account.freshness.stale"))
        assertFalse(staleAccountEval.missingEvidence.contains("freshnessWindow.stale"))
        assertFalse(staleAccountEval.risk.approvedForSimulatedPaper)

        // Exact account boundary is accepted.
        val boundaryAccountCtx = base.copy(account = base.account!!.copy(asOfMs = now - maxAccountAge))
        val boundaryAccountEval = RiskContextEvaluator.evaluate(boundaryAccountCtx, freshRequest())
        assertFalse(boundaryAccountEval.missingEvidence.contains("account.freshness.stale"))
        assertEquals(RiskState.PASS, boundaryAccountEval.risk.state)

        // Missing account timestamp stays attached but fails closed.
        val missingAccountTsCtx = base.copy(account = base.account!!.copy(asOfMs = null))
        val missingAccountTsEval = RiskContextEvaluator.evaluate(missingAccountTsCtx, freshRequest())
        assertEquals(RiskState.UNKNOWN, missingAccountTsEval.risk.state)
        assertTrue(missingAccountTsEval.missingEvidence.contains("account.asOfMs"))
        assertFalse(missingAccountTsEval.risk.approvedForSimulatedPaper)
    }

    @Test
    fun paper_session_summary_timestamp_is_additive_and_drives_v4_account_freshness() {
        val m1 = series(Timeframe.M1)
        val closed = closeAt(m1)
        val now = closed + 1_000L
        val orchestrator = AutonomousOrchestrator(clock = { now })
        val engine = orchestrator.createPaperEngine(
            strategy = ResearchStrategyFactory.baseTrend(),
            series = m1,
            templateId = "builtin.quant_flow",
            templateVersion = "v1",
        )
        val unstepped = engine.summary()
        assertNull(unstepped.asOfMs)
        val unsteppedCtx = V4RiskContextResolver.fromPaperSummary("EURUSD", m1, unstepped, now)!!
        assertNotNull(unsteppedCtx.account)
        assertNull(unsteppedCtx.account!!.asOfMs)
        val unsteppedEval = RiskContextEvaluator.evaluate(unsteppedCtx, freshRequest())
        assertEquals(RiskState.UNKNOWN, unsteppedEval.risk.state)
        assertTrue(unsteppedEval.missingEvidence.contains("account.asOfMs"))
        assertTrue(unsteppedEval.contextSource.contains("PAPER_SESSION_ENGINE"))
        assertTrue(RiskAuditBuilder.build(unsteppedEval, unsteppedCtx, RiskPolicyConfig(), now).dynamicContextUsed)

        // After only the first bar, the summary timestamp is the first bar close, which is stale
        // relative to the end-of-series evaluation clock and must fail closed.
        val firstStep = engine.stepNext()
        assertNotNull(firstStep)
        assertEquals(firstStep!!.timeMs, engine.summary().asOfMs)
        val midCtx = V4RiskContextResolver.fromPaperSummary("EURUSD", m1, engine.summary(), now)!!
        val midEval = RiskContextEvaluator.evaluate(midCtx, freshRequest())
        assertEquals(RiskState.UNKNOWN, midEval.risk.state)
        assertTrue(midEval.missingEvidence.contains("account.freshness.stale"))

        // Process the rest of the series so the summary timestamp is the last processed bar close.
        var lastStepTime = firstStep.timeMs
        while (true) {
            val next = engine.stepNext() ?: break
            lastStepTime = next.timeMs
        }
        val stepped = engine.summary()
        assertEquals(lastStepTime, stepped.asOfMs)
        val steppedCtx = V4RiskContextResolver.fromPaperSummary("EURUSD", m1, stepped, now)!!
        assertEquals(stepped.asOfMs, steppedCtx.account!!.asOfMs)
        val steppedEval = RiskContextEvaluator.evaluate(steppedCtx, freshRequest())
        assertFalse(steppedEval.missingEvidence.contains("account.asOfMs"))
        assertFalse(steppedEval.missingEvidence.contains("account.freshness.stale"))
        assertTrue(steppedEval.risk.state == RiskState.PASS || steppedEval.risk.state == RiskState.WARNING)

        // A stale paper account summary fails closed even while market data is fresh.
        val staleSummary = stepped.copy(asOfMs = now - steppedCtx.maxAccountAgeMs!! - 1L)
        val staleCtx = V4RiskContextResolver.fromPaperSummary("EURUSD", m1, staleSummary, now)!!
        assertTrue(staleCtx.dataFresh == true)
        val staleEval = RiskContextEvaluator.evaluate(staleCtx, freshRequest())
        assertEquals(RiskState.UNKNOWN, staleEval.risk.state)
        assertTrue(staleEval.missingEvidence.contains("account.freshness.stale"))
        assertFalse(staleEval.risk.approvedForSimulatedPaper)
    }

    @Test
    fun historical_feed_is_accepted_only_when_fresh_and_delayed_feed_fails_closed() {
        val historical = series(Timeframe.M1, synthetic = false)
        val closed = closeAt(historical)
        val freshNow = closed + 1_000L
        val freshCtx = SimulationRiskContextModel.contextFor("EURUSD", historical, freshNow)
        assertEquals("HISTORICAL", freshCtx.feedStatus)
        assertTrue(freshCtx.dataFresh == true)
        assertEquals(RiskState.PASS, RiskContextEvaluator.evaluate(freshCtx, freshRequest()).risk.state)

        // Historical feed used for a current paper-risk request must still be fresh.
        val orchestrator = AutonomousOrchestrator(clock = { freshNow })
        val engine = orchestrator.createPaperEngine(
            strategy = ResearchStrategyFactory.baseTrend(),
            series = historical,
            templateId = "builtin.quant_flow",
            templateVersion = "v1",
        )
        val freshSummary = engine.summary().copy(asOfMs = closed)
        val freshV4Ctx = V4RiskContextResolver.fromPaperSummary("EURUSD", historical, freshSummary, freshNow)!!
        assertEquals("HISTORICAL", freshV4Ctx.feedStatus)
        assertTrue(freshV4Ctx.dataFresh == true)
        assertEquals(RiskState.PASS, RiskContextEvaluator.evaluate(freshV4Ctx, freshRequest()).risk.state)

        val staleNow = closed + 180_001L
        val staleCtx = SimulationRiskContextModel.contextFor("EURUSD", historical, staleNow)
        assertFalse(staleCtx.dataFresh == true)
        val staleEval = RiskContextEvaluator.evaluate(staleCtx, freshRequest())
        assertEquals(RiskState.UNKNOWN, staleEval.risk.state)
        assertTrue(staleEval.missingEvidence.contains("freshnessWindow.stale"))
        assertFalse(staleEval.risk.approvedForSimulatedPaper)

        // Delayed feed semantics are never accepted as current, even with fresh timestamps.
        val delayedCtx = freshCtx.copy(feedStatus = "DELAYED")
        val delayedEval = RiskContextEvaluator.evaluate(delayedCtx, freshRequest())
        assertEquals(RiskState.UNKNOWN, delayedEval.risk.state)
        assertTrue(delayedEval.risk.checks.any { it.name == "FEED_STATUS" && it.status == RiskState.UNKNOWN })
        assertFalse(delayedEval.risk.approvedForSimulatedPaper)
    }

    @Test
    fun custom_v4_provider_stale_or_invalid_context_cannot_bypass_validation() {
        val m1 = series(Timeframe.M1)
        val closed = closeAt(m1)
        val now = closed + 1_000L
        val dir = File(System.getProperty("java.io.tmpdir"), "fot-risk-freshness-" + System.nanoTime())
        val facade = P23Facade(
            filesDir = dir,
            nowMs = { now },
            persist = false,
            syntheticSeries = { _, tf, limit -> P23TestFixtures.syntheticSeries(timeframe = tf, count = limit).candles },
        )
        val base = SimulationRiskContextModel.contextFor("EURUSD", m1, now)
        val staleCtx = base.copy(dataFresh = false, lastDataAtMs = closed - 600_000L)

        facade.toolBackend.v4RiskContextProvider = { _, _, _, _ -> staleCtx }
        val stale = facade.evaluateV4PaperRisk("EURUSD", Direction.LONG, 1.085, 1.084, 1.0875, series = m1, atMs = now)
        assertEquals(RiskState.UNKNOWN, stale.risk.state)
        assertTrue(stale.missingEvidence.contains("freshnessWindow.stale"))
        assertFalse(stale.risk.approvedForSimulatedPaper)

        facade.toolBackend.v4RiskContextProvider = { _, _, _, _ -> null }
        val missing = facade.evaluateV4PaperRisk("EURUSD", Direction.LONG, 1.085, 1.084, 1.0875, series = m1, atMs = now)
        assertEquals(RiskState.UNKNOWN, missing.risk.state)
        assertTrue(missing.missingEvidence.contains("riskContext"))
        assertFalse(missing.risk.approvedForSimulatedPaper)

        facade.toolBackend.v4RiskContextProvider = { _, _, _, _ -> base.copy(account = base.account!!.copy(asOfMs = null)) }
        val missingAccount = facade.evaluateV4PaperRisk("EURUSD", Direction.LONG, 1.085, 1.084, 1.0875, series = m1, atMs = now)
        assertEquals(RiskState.UNKNOWN, missingAccount.risk.state)
        assertTrue(missingAccount.missingEvidence.contains("account.asOfMs"))
        assertFalse(missingAccount.risk.approvedForSimulatedPaper)

        // Precedence: a stale/unknown context plus an invalid bracket remains BLOCKED.
        val blocked = RiskContextEvaluator.evaluate(
            staleCtx,
            RiskRequest("EURUSD", Direction.LONG, entry = 1.10, stopLoss = 1.11, takeProfit = 1.12),
        )
        assertEquals(RiskState.BLOCKED, blocked.risk.state)
        assertTrue(blocked.missingEvidence.contains("freshnessWindow.stale"))
        val audit = RiskAuditBuilder.build(blocked, staleCtx, RiskPolicyConfig(), now)
        assertTrue(audit.verifyPrecedence())
        assertFalse(audit.allowsSimulatedEntry)
    }
}
