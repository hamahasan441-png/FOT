package com.fot.core.autonomous

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.MarketStress
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.stats.StatOutcome
import com.fot.core.autonomous.stats.StatPolicy
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleOperator
import com.fot.core.strategy.dsl.Rules
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.TargetRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Orders that come later, bars that are missing and a market state that does not come back. */
class MarketStressTest {
    private val policy = StatPolicy.DEFAULT

    /** After every push below 95 the price rises for [lasts] bars, or it falls for one bar when nothing follows. */
    private fun series(lasts: Int, each: Double, seed: Long = 1): MarketSeries {
        val r = Random(seed)
        val out = ArrayList<Candle>()
        fun bar(close: Double) {
            val open = out.lastOrNull()?.close ?: 100.0
            out += Candle(1_700_006_400_000L + out.size * 3_600_000L, open, maxOf(open, close) + 0.05, minOf(open, close) - 0.05, close, 100.0)
        }
        while (out.size < 4_000) {
            repeat(6 + r.nextInt(6)) { bar(100.0 + 0.3 * r.nextGaussian()) }
            bar(94.0)
            repeat(lasts) { bar(out.last().close + each) }
            repeat(3) { bar(out.last().close) }
        }
        return MarketSeries("TEST", Timeframe.H1, out)
    }

    private fun request(series: MarketSeries) = BacktestLabRequest(P22TestFixtures.simpleStrategy(minRiskReward = 0.01).copy(
        entryRules = RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(94.5)), exitRules = Rules.NEVER,
        stopRule = StopRule.Percent(3.0), targetRule = TargetRule.Percent(50.0)), series, costs = ExecutionCosts(slippagePct = 0.05), positionManagement = PositionManagement(maxBarsInTrade = 2))

    @Test fun aRuleThatNeedsAnOrderAtOnceFails() {
        val short = request(series(lasts = 1, each = 3.0))
        val report = BacktestLabEngine.run(short)
        assertTrue("${report.trades.size} ${report.metrics?.expectancyR}", report.trades.size > 100 && report.metrics!!.expectancyR!! > 0.3)
        val late = MarketStress.latency(short, report, policy)!!
        assertEquals(late.reason, StatOutcome.FAIL, late.outcome)
        assertEquals(0.0, late.value!!, 0.0)

        val long = request(series(lasts = 4, each = 1.0))
        val good = MarketStress.latency(long, BacktestLabEngine.run(long), policy)!!
        assertEquals(good.reason, StatOutcome.PASS, good.outcome)
        assertTrue(good.reason, good.value!! >= 1.0 && "With orders 1, 2 and 3 bars later" in good.reason)
    }

    @Test fun missingBarsDoNotHurtALastingEffect() {
        val request = request(series(lasts = 4, each = 1.0))
        val report = BacktestLabEngine.run(request)
        val v = MarketStress.missing(request, report, 7L, policy)!!
        assertEquals(v.reason, StatOutcome.PASS, v.outcome)
        assertEquals(v, MarketStress.missing(request, report, 7L, policy))
        val none = request.copy(costs = ExecutionCosts(slippagePct = 3.0))
        val lost = MarketStress.missing(none, BacktestLabEngine.run(none), 7L, policy)!!
        assertEquals(lost.reason, StatOutcome.FAIL, lost.outcome)
        // A part of the bars is measured on the same part of every copy.
        val part = request.copy(startIndex = 1_000, endIndex = 2_999)
        assertEquals(StatOutcome.PASS, MarketStress.missing(part, BacktestLabEngine.run(part), 7L, policy)!!.outcome)
    }

    @Test fun fewTradesAreNoAnswerAndAStopIsNoResult() {
        val request = request(series(lasts = 4, each = 1.0))
        val report = BacktestLabEngine.run(request)
        val few = report.copy(trades = report.trades.take(5))
        assertEquals(StatOutcome.INCONCLUSIVE, MarketStress.latency(request, few, policy)!!.outcome)
        assertEquals(StatOutcome.INCONCLUSIVE, MarketStress.missing(request, few, 1L, policy)!!.outcome)
        assertNull(MarketStress.latency(request, report, policy) { true })
        assertNull(MarketStress.missing(request, report, 1L, policy) { true })
    }

    @Test fun theCopiesLoseTheirShareAndKeepTheOrder() {
        for (seed in 1L..20L) {
            val keep = MarketStress.thinned(5_000, seed)
            assertEquals(4_900, keep.size)
            assertEquals(0, keep.first())
            assertTrue(keep.zipWithNext().all { (a, b) -> b > a })
        }
        assertTrue(MarketStress.thinned(5_000, 1) != MarketStress.thinned(5_000, 2))
    }

    @Test fun aRuleThatEarnsInOneStateSaysSo() {
        val some = BacktestLabEngine.run(request(series(lasts = 4, each = 1.0))).trades
        fun trades(vararg groups: Triple<String, Int, Double>): List<SimulatedTrade> = groups.flatMap { (state, n, r) -> List(n) { some[0].copy(entryRegime = state, rMultiple = r) } }
        val one = MarketStress.shift(trades(Triple("TREND_UP", 40, 1.0), Triple("RANGE", 40, -0.2)), policy)
        assertEquals(StatOutcome.FAIL, one.outcome)
        assertEquals(-0.2, one.value!!, 1e-9)
        assertTrue(one.reason, one.reason.startsWith("The rule earned most in the state trend up. Without those trades the other 40 do not earn"))
        assertEquals(StatOutcome.PASS, MarketStress.shift(trades(Triple("TREND_UP", 40, 1.0), Triple("RANGE", 40, 0.2)), policy).outcome)
        assertEquals(StatOutcome.INCONCLUSIVE, MarketStress.shift(trades(Triple("TREND_UP", 40, 1.0), Triple("RANGE", 3, 0.2)), policy).outcome)
        assertEquals(StatOutcome.INCONCLUSIVE, MarketStress.shift(emptyList(), policy).outcome)
    }
}
