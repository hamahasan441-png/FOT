package com.fot.core.p23.omega.risk

import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.live.BinanceSpotProvider
import com.fot.core.p23.omega.MadeMarkets
import com.fot.core.p23.omega.chart.ReadMarket
import com.fot.core.p23.omega.chart.ReadingWords
import com.fot.core.p23.omega.engine.EngineInput
import com.fot.core.p23.omega.engine.EngineRuntime
import com.fot.core.p23.omega.engine.TradeIdea
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RiskPlanTest {
    private fun reach(usual: Double, ranges: Double) = MoveReach(usual, ranges, true)
    private fun plan(side: Direction, stop: Double, target: Double?, cost: Double? = 0.24, reach: MoveReach = reach(4.0, 2.5032)) = RiskPlan(TradeIdea(side, 100.0, stop, target, 0L), reach, cost)

    @Test fun theEvenStopLiesBetweenBothMeasuresAndFollowsEachHalf() {
        // 0.6258 of the forecast is as wide as the ranges here, so all three agree.
        assertEquals(2.5032, reach(4.0, 2.5032).even, 1e-9)
        val wilder = reach(16.0, 2.5032).even
        assertEquals("four times the forecast is twice the stop", 2 * 2.5032, wilder, 1e-9)
        assertTrue(wilder > 2.5032 && wilder < 0.6258 * 16)
    }

    @Test fun aFartherStopIsReachedLessOftenAndTheCountedPointsAreKept() {
        val r = reach(4.0, 2.5)
        assertEquals(0.5524, r.touched(2.0), 1e-12)
        assertEquals(0.2638, r.touched(4.0), 1e-12)
        assertEquals((0.2638 + 0.1785) / 2, r.touched(4.5), 1e-12)
        assertEquals("nothing was counted beyond three usual moves", 0.0182, r.touched(100.0), 1e-12)
        val all = (0..60).map { r.touched(it * 0.25) }
        assertTrue(all.zipWithNext().all { (a, b) -> b <= a })
    }

    @Test fun thePlanCountsCostsAndTheTargetAgainstTheRisk() {
        val long = plan(Direction.LONG, 99.0, 105.0064)
        assertEquals(0.24, long.costOfRisk!!, 1e-9)
        assertEquals(0.24 / 2.5032, long.costOfEvenRisk!!, 1e-9)
        assertEquals(100 - 2.5032, long.evenStop, 1e-9)
        assertEquals(2.0, long.rewardOfEven!!, 1e-9)
        assertTrue("a stop so near is reached more often", long.touched > long.touchedEven)
        val short = plan(Direction.SHORT, 101.0, null, null)
        assertEquals(100 + 2.5032, short.evenStop, 1e-9)
        assertNull(short.costOfRisk); assertNull(short.costOfEvenRisk); assertNull(short.rewardOfEven)
    }

    @Test fun theWordsNameTheSourceOfTheNumbers() {
        val said = ReadingWords.risk(plan(Direction.LONG, 99.0, 104.0)) { "$it" }.toMap()
        assertEquals(setOf("Usual move in 20 bars", "Reached by ordinary movement", "Even stop", "Target against the even stop", "Costs with the even stop"), said.keys)
        assertTrue(said.toString(), "76 of 100 times" in said.getValue("Reached by ordinary movement"))
        assertEquals(3, ReadingWords.risk(plan(Direction.LONG, 99.0, null, null)) { "$it" }.size)
        assertFalse("guess" in ReadingWords.riskSource(MoveReach(1.0, 1.0, true)))
        assertTrue("guess" in ReadingWords.riskSource(MoveReach(1.0, 1.0, false)))
    }

    @Test fun anExpensivePlanIsNamedOnlyAboveTheLimitOfTheOwner() {
        val near = TradeIdea(Direction.LONG, 100.0, 99.0, 103.0, 0L)
        assertTrue(ReadingWords.expensive(near, 0.24, 20.0)!!.startsWith("Too expensive: the costs take 24 % of the risk and you allow 20 %."))
        assertNull(ReadingWords.expensive(near, 0.24, 25.0))
        assertNull(ReadingWords.expensive(near.copy(stop = 98.0), 0.24, 20.0))
    }

    @Test fun theReachComesFromTheEnginesOrIsNotKnown() {
        fun of(count: Int, tf: Timeframe, feed: String): MoveReach? {
            val s = MadeMarkets.series(MadeMarkets.walk(count, tf = tf), tf)
            val end = s.candles.last().openTimeEpochMs + tf.minutes * 60_000L
            return MoveReach.of(ReadMarket(s.symbol, tf.label, feed), EngineRuntime().read(EngineInput.at(s, end)), s.candles.last().close)
        }
        assertNull("too few bars for a forecast", of(600, Timeframe.H1, BinanceSpotProvider.FEED_ID))
        val r = of(2_000, Timeframe.H1, BinanceSpotProvider.FEED_ID)
        assertNotNull(r)
        // Steps of 0.2 percent make about 0.9 percent in twenty bars.
        assertTrue("${r!!.usual}", r.measured && r.usual / 100 in 0.003..0.03)
        assertFalse("another bar length was not measured", of(2_000, Timeframe.M15, BinanceSpotProvider.FEED_ID)!!.measured)
        assertFalse("another source was not measured", of(2_000, Timeframe.H1, "dukascopy")!!.measured)
    }
}
