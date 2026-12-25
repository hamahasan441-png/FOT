package com.fot.core.p23.quant.scenario

import com.fot.core.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.exp

/** Bars made of 30 small steps each, so highs and lows are those of a path and not made up. */
internal fun walk(bars: Int, seed: Long, startMs: Long = 0, sigma: (Int) -> Double = { 0.01 }): List<Candle> {
    val random = Random(seed)
    var price = 100.0
    return List(bars) { i ->
        val open = price
        var high = open
        var low = open
        repeat(30) {
            price *= exp(random.nextGaussian() * sigma(i) / Math.sqrt(30.0))
            high = maxOf(high, price)
            low = minOf(low, price)
        }
        Candle(startMs + i * HOUR, open, high, low, price, 1.0)
    }
}

internal const val HOUR = 3_600_000L

class ScenarioModelTest {
    @Test
    fun aRandomWalkGivesTheUsualChancesAndNoClaim() {
        val readings = (1L..12L).map { ScenarioModel.read(walk(5_000, it), 12, HOUR)!! }
        // Luck gives one t above 1.645 in twenty, so three in twelve would be a fault of the method.
        assertTrue(readings.count { it.check.helps } <= 2)
        assertTrue(readings.count { it.check.sideHelps } <= 2)
        for (r in readings) {
            assertEquals(1.0, r.chances.up + r.chances.down + r.chances.neither, 1e-9)
            assertEquals(r.usual.neither, r.chances.neither, 0.08)
            assertEquals(1.0, r.trust.values.sum(), 1e-9)
            assertTrue("what was said happened about so often: ${r.check.misfit}", r.check.misfit < 0.06)
        }
    }

    @Test
    fun aMarketWithCalmAndWildTimesIsToldBetterThanUsual() {
        // Volatility jumps for 40 bars and falls back, so after a jump the usual move of now is too wide for what follows.
        val r = ScenarioModel.read(walk(8_000, 5) { i -> if (i % 200 < 40) 0.03 else 0.006 }, 12, HOUR)!!
        assertTrue("t ${r.check.t}", r.check.helps)
        assertFalse(r.check.sideHelps)
    }

    @Test
    fun laterBarsChangeNothing() {
        val bars = walk(3_000, 9) { i -> if (i / 100 % 2 == 0) 0.02 else 0.007 }
        val cut = bars.take(2_000)
        val a = ScenarioModel.read(cut, 10, HOUR)!!
        // The same past before another future.
        val b = ScenarioModel.read((cut + bars.drop(2_000).map { it.copy(open = it.open * 2, high = it.high * 3, low = it.low * 2, close = it.close * 2) }).take(2_000), 10, HOUR)!!
        assertEquals(a.chances, b.chances)
        assertEquals(cut.last().openTimeEpochMs, a.lastBarMs)
        assertEquals(cut.last().close, a.question.from, 0.0)
    }

    /** Every forecast of the test part must be the one that a phone would have made at that bar. */
    @Test
    fun theTestPartIsWhatWouldHaveBeenSaidThen() {
        val bars = walk(2_400, 3) { i -> if (i / 150 % 2 == 0) 0.02 else 0.007 }
        val whole = ScenarioModel.read(bars, 10, HOUR)!!.check
        val starts = generateSequence(bars.size - 11) { it - 10 }.takeWhile { it >= bars.size / 2 }.toList().asReversed()
        val cases = starts.mapNotNull { i ->
            val then = ScenarioModel.read(bars.take(i + 1), 10, HOUR)!!
            then.question.answer(bars.subList(i + 1, i + 11))!!.outcome?.let { ScenarioModel.Case(then.chances, then.usual, it) }
        }
        val then = ScenarioModel.check(cases, 0)
        assertTrue(cases.size > 100)
        assertEquals(cases.size, whole.cases)
        assertEquals(then.gain, whole.gain, 1e-9)
        assertEquals(then.t, whole.t, 1e-9)
    }

    @Test
    fun theQuestionHasOneAnswer() {
        val q = ScenarioQuestion(100.0, 110.0, 90.0, 3)
        fun bar(high: Double, low: Double) = Candle(0, 100.0, high, low, 100.0, 1.0)
        assertNull(q.answer(listOf(bar(105.0, 95.0))))
        assertEquals(ScenarioOutcome.NEITHER, q.answer(List(3) { bar(105.0, 95.0) })!!.outcome)
        assertEquals(ScenarioQuestion.Answer(ScenarioOutcome.UP, 1), q.answer(listOf(bar(105.0, 95.0), bar(110.0, 95.0), bar(105.0, 80.0))))
        assertEquals(ScenarioOutcome.DOWN, q.answer(listOf(bar(105.0, 90.0)))!!.outcome)
        assertNull("one bar with both prices does not say what came first", q.answer(listOf(bar(120.0, 80.0)))!!.outcome)
        assertEquals("a bar after the end does not count", ScenarioOutcome.NEITHER, q.answer(List(3) { bar(105.0, 95.0) } + bar(120.0, 95.0))!!.outcome)
    }

    @Test
    fun tooFewBarsOrNoMoveGiveNoReading() {
        val needed = ScenarioModel.needs(12)
        assertNull(ScenarioModel.read(walk(needed - 1, 1), 12, HOUR))
        assertNotNull(ScenarioModel.read(walk(needed, 1), 12, HOUR))
        assertNull(ScenarioModel.read(List(needed) { Candle(it * HOUR, 5.0, 5.0, 5.0, 5.0, 1.0) }, 12, HOUR))
    }

    @Test
    fun theScoreRewardsWhatHappened() {
        val sure = ScenarioChances(0.8, 0.1, 0.1)
        val even = ScenarioChances(0.34, 0.33, 0.33)
        val right = ScenarioModel.check(List(40) { ScenarioModel.Case(sure, even, if (it % 10 == 0) ScenarioOutcome.DOWN else ScenarioOutcome.UP) }, 0)
        assertTrue(right.helps && right.sideHelps && right.gain > 0)
        assertTrue(right.misfit < 0.1)
        val wrong = ScenarioModel.check(List(40) { ScenarioModel.Case(sure, even, ScenarioOutcome.DOWN) }, 0)
        assertTrue(wrong.gain < 0 && !wrong.helps && abs(wrong.misfit) > 0.5)
        assertFalse("ten cases prove nothing", ScenarioModel.check(List(10) { ScenarioModel.Case(sure, even, ScenarioOutcome.UP) }, 0).helps)
    }

    /** What was said at 70 % has to come in 65 to 75 % of at least 100 cases. Before that nobody knows. */
    @Test
    fun chancesCountOnlyWhenTheyMeanWhatTheySay() {
        val said = ScenarioChances(0.7, 0.2, 0.1)
        val even = ScenarioChances(0.34, 0.33, 0.33)
        fun check(cases: Int, ups: Int, downs: Int) = ScenarioModel.check(List(cases) { ScenarioModel.Case(said, even, if (it * 100 / cases < ups) ScenarioOutcome.UP else if (it * 100 / cases < ups + downs) ScenarioOutcome.DOWN else ScenarioOutcome.NEITHER) }, 0)
        assertTrue(check(100, 70, 20).knows)
        assertTrue(check(100, 66, 24).knows)
        assertNull("99 cases are too few", check(99, 70, 20).kept)
        assertFalse(check(99, 70, 20).knows)
        // Better than the usual chances and still not true.
        val proud = check(200, 60, 25)
        assertTrue(proud.helps && proud.kept == false && !proud.knows)
        val modest = check(200, 85, 10)
        assertTrue(modest.helps && modest.kept == false && !modest.knows)
        // True, but no news.
        assertFalse(ScenarioModel.check(List(200) { ScenarioModel.Case(said, said, if (it % 10 < 7) ScenarioOutcome.UP else if (it % 10 < 9) ScenarioOutcome.DOWN else ScenarioOutcome.NEITHER) }, 0).knows)
    }
}
