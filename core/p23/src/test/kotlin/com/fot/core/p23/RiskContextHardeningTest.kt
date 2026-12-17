package com.fot.core.p23

import com.fot.core.autonomous.ai.RiskState
import com.fot.core.model.Direction
import com.fot.core.p23.risk.RiskContextEvaluator
import com.fot.core.p23.risk.RiskRequest
import com.fot.core.p23.risk.SimulationRiskContextModel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RiskContextHardeningTest {
    private fun series() = P23TestFixtures.syntheticSeries(symbol = "EURUSD", count = 80)
    private fun freshNow(): Long {
        val s = series()
        return s.candles.last().openTimeEpochMs + s.timeframe.minutes * 60_000L + 1_000L
    }

    @Test
    fun missingContextStaleContextAndMissingEquityAreUnknownAndVetoPaperEntries() {
        val request = RiskRequest(symbol = "EURUSD", direction = Direction.LONG, entry = 1.08500, stopLoss = 1.08400, takeProfit = 1.08750)

        val missing = RiskContextEvaluator.evaluate(null, request)
        assertTrue(missing.risk.state != RiskState.PASS)
        assertFalse(missing.risk.approvedForSimulatedPaper)
        assertFalse(missing.contextComplete)
        assertTrue(missing.missingEvidence.contains("riskContext"))

        val ctxFreshNow = freshNow()
        val validCtx = SimulationRiskContextModel.contextFor("EURUSD", series(), ctxFreshNow)
        assertNotNull(validCtx.account)
        val staleCtx = validCtx.copy(dataFresh = false, feedStatus = "STALE")
        val stale = RiskContextEvaluator.evaluate(staleCtx, request)
        assertTrue("stale data must never PASS", stale.risk.state != RiskState.PASS)
        assertFalse(stale.risk.approvedForSimulatedPaper)

        val noEquityCtx = validCtx.copy(account = validCtx.account!!.copy(equity = null))
        val noEquity = RiskContextEvaluator.evaluate(noEquityCtx, request)
        assertTrue("missing equity must never PASS", noEquity.risk.state != RiskState.PASS)
        assertFalse(noEquity.risk.approvedForSimulatedPaper)
        assertTrue(noEquity.missingEvidence.contains("account.equity"))

        val noInstrumentCtx = validCtx.copy(instrument = null)
        val noInstrument = RiskContextEvaluator.evaluate(noInstrumentCtx, request)
        assertTrue(noInstrument.risk.state != RiskState.PASS)
        assertTrue(noInstrument.missingEvidence.contains("instrument"))

        val unknownSymbol = RiskContextEvaluator.evaluate(validCtx, request.copy(symbol = "UNKNOWNPAIR"))
        assertTrue(unknownSymbol.risk.state != RiskState.PASS)
        assertFalse(unknownSymbol.risk.approvedForSimulatedPaper)

        val wrongDirection = RiskContextEvaluator.evaluate(validCtx, request.copy(direction = Direction.NEUTRAL, entry = null, stopLoss = null, takeProfit = null))
        assertTrue(wrongDirection.risk.state != RiskState.PASS)
        assertFalse(wrongDirection.risk.approvedForSimulatedPaper)
    }

    @Test
    fun nonSimulationAccountOrContextIsBlockedAndEngineVerdictIsAuthoritative() {
        val ctxFreshNow = freshNow()
        val validCtx = SimulationRiskContextModel.contextFor("EURUSD", series(), ctxFreshNow)
        val request = RiskRequest(symbol = "EURUSD", direction = Direction.LONG, entry = 1.08500, stopLoss = 1.08400, takeProfit = 1.08750)
        val liveAccount = validCtx.copy(account = validCtx.account!!.copy(simulationOnly = false))
        val liveEval = RiskContextEvaluator.evaluate(liveAccount, request)
        assertEqualsStateNotPass(liveEval.risk.state)
        assertTrue(liveEval.blockers.any { it.contains("research/paper only") })
        val liveCtx = validCtx.copy(simulationOnly = false)
        val liveCtxEval = RiskContextEvaluator.evaluate(liveCtx, request)
        assertEqualsStateNotPass(liveCtxEval.risk.state)
        assertTrue(liveCtxEval.blockers.any { it.contains("research/paper only") })

        // Even a complete simulation context cannot report PASS if the deterministic Risk Engine rejects the setup.
        val badRr = RiskContextEvaluator.evaluate(
            validCtx,
            RiskRequest(symbol = "EURUSD", direction = Direction.LONG, entry = 1.08500, stopLoss = 1.08400, takeProfit = 1.08550),
        )
        assertEqualsStateNotPass(badRr.risk.state)
        assertFalse(badRr.risk.approvedForSimulatedPaper)
    }

    private fun assertEqualsStateNotPass(state: RiskState) {
        assertTrue("expected non-PASS risk state, was $state", state != RiskState.PASS)
    }
}
