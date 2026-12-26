package com.fot.core.p23.omega

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.p23.omega.engine.EngineId
import com.fot.core.p23.omega.engine.EngineInput
import com.fot.core.p23.omega.engine.EngineRegistry
import com.fot.core.p23.omega.engine.Family
import com.fot.core.p23.omega.engine.Need
import com.fot.core.p23.omega.engine.OmegaEngine
import com.fot.core.p23.omega.exam.EngineExam
import com.fot.core.p23.omega.exam.ExamOutcome
import com.fot.core.p23.omega.exam.ExamQuestion
import com.fot.core.p23.omega.exam.ExamReport
import com.fot.core.p23.omega.exam.ExamVerdict
import com.fot.core.p23.quant.factor.TimingStudy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineExamTest {
    private val step = TimingStudy.HORIZON
    private val first = TimingStudy.MAX_LOOKBACK + TimingStudy.SCORE_BARS

    /** The volume of the bar at the start of each case tells where the next bars go. Nothing else does. */
    private fun told(seed: Int, strength: Double): MarketSeries {
        val lot = kotlin.random.Random(seed)
        val sides = List(2_000) { if (lot.nextBoolean()) 1 else -1 }
        fun case(i: Int) = (i - 1 - first).floorDiv(step)
        val bars = MadeMarkets.walk(8_000, seed, drift = { i -> case(i).let { if (it < 0) 0.0 else sides[it] * strength } })
            .mapIndexed { i, b -> if (i >= first && (i - first) % step == 0) b.copy(volume = if (sides[(i - first) / step] > 0) 1_000.0 else 1.0, boughtVolume = 0.5) else b }
        return MadeMarkets.series(bars)
    }

    /** Stands in the place of a real engine and follows the volume of the last bar. */
    private class Reader(id: EngineId, private val sign: Int, private val seen: (EngineInput) -> Unit = {}) : OmegaEngine<Int>(id, 1, setOf(Need.BARS), 60) {
        override fun compute(x: EngineInput): Computed<Int> {
            seen(x)
            val side = if (x.bars.last().volume > 500) sign else -sign
            return Computed(side, listOf(evidence(x, "TOLD", if (side > 0) Direction.LONG else Direction.SHORT, 0.6, Family.TREND, x.bars.last().openTimeEpochMs, x.asOfMs, "made")), "")
        }
    }
    private class Silent(id: EngineId) : OmegaEngine<Int>(id, 1, setOf(Need.BARS), 60) { override fun compute(x: EngineInput) = Computed(0, emptyList(), "") }

    private fun exam(s: MarketSeries, engines: List<OmegaEngine<*>>): ExamReport = (EngineExam.run(s, true, 0.1, engines, { _, _ -> }, { false }) as ExamOutcome.Done).report

    @Test fun anEngineThatKnowsSomethingIsFoundAndOneThatIsUpsideDownToo() {
        val r = exam(told(3, 0.0006), listOf(Reader(EngineId.STRUCTURE, 1), Reader(EngineId.LEVELS, -1), Silent(EngineId.TRAPS)))
        val good = r.lines.first { it.engine == EngineId.STRUCTURE }
        assertEquals(good.why, ExamVerdict.HELPS, good.verdict)
        assertTrue("${good.gainPct}", good.gainPct!! > 0.3 && good.later!! > 0.2 && good.corrected!! < 0.01)
        val bad = r.lines.first { it.engine == EngineId.LEVELS }
        assertEquals(bad.why, ExamVerdict.WRONG_WAY, bad.verdict)
        assertEquals(-good.gainPct!!, bad.gainPct!!, 1e-9)
        assertEquals(ExamVerdict.TOO_RARE, r.lines.first { it.engine == EngineId.TRAPS }.verdict)
        assertEquals("each engine has one line", EngineId.entries.toList(), r.lines.map { it.engine })
        assertTrue(r.lines.all { it.why.isNotBlank() })
    }

    @Test fun anEngineNeverSeesABarThatWasNotFinished() {
        val s = told(5, 0.0006)
        val barMs = s.timeframe.minutes * 60_000L
        var calls = 0
        exam(s, listOf(Reader(EngineId.STRUCTURE, 1) { x ->
            calls++
            assertTrue(x.bars.last().openTimeEpochMs + barMs <= x.asOfMs)
            assertEquals("the bar of the case is the last one", 0, (s.candles.binarySearchBy(x.bars.last().openTimeEpochMs) { it.openTimeEpochMs } - first) % step)
        }))
        assertTrue("$calls", calls > 600)
    }

    @Test fun laterBarsDoNotChangeWhatAnEngineSaidBefore() {
        val s = told(6, 0.0006)
        fun sides(series: MarketSeries): List<Pair<Long, Double>> = buildList { exam(series, listOf(Reader(EngineId.STRUCTURE, 1) { x -> add(x.asOfMs to x.bars.last().volume) })) }
        val short = sides(s.copy(candles = s.candles.take(7_000)))
        assertEquals(short, sides(s).take(short.size))
    }

    @Test fun onAPriceWithoutMemoryNoEngineOfTheAppIsPraised() {
        val s = MadeMarkets.series(MadeMarkets.walk(TimingStudy.MIN_BARS + 60, 11))
        val r = exam(s, EngineRegistry.all)
        val praised = r.lines.filter { it.question == ExamQuestion.SIDE && it.verdict in setOf(ExamVerdict.HELPS, ExamVerdict.WRONG_WAY) }
        assertTrue("$praised", praised.isEmpty())
        assertEquals(ExamVerdict.NO_PROOF, r.together!!.verdict)
        assertNull(r.together!!.engine)
        val signals = r.signals
        assertTrue("$signals", signals.signals > 0 && signals.reachedStop > 0 && signals.reachedTarget + signals.reachedStop <= signals.signals && !signals.helps)
        assertTrue("costs are taken off", signals.meanAfterCosts!! < signals.mean!!)
        assertNotNull("the band is checked", r.lines.first { it.engine == EngineId.SCENARIO }.later)
        for (e in listOf(EngineId.SENTIMENT, EngineId.ENTRY, EngineId.LEARNING, EngineId.LIQUIDITY)) assertEquals(ExamVerdict.NOT_HERE, r.lines.first { it.engine == e }.verdict)
    }

    @Test fun aShortPastIsRefusedAndAStopIsHeard() {
        val short: List<Candle> = MadeMarkets.walk(3_000)
        assertTrue(EngineExam.run(MadeMarkets.series(short), true, 0.1, EngineRegistry.all, { _, _ -> }, { false }) is ExamOutcome.Unavailable)
        var done = 0
        assertEquals(ExamOutcome.Stopped, EngineExam.run(told(3, 0.0), true, 0.1, listOf(Reader(EngineId.STRUCTURE, 1)), { n, _ -> done = n }, { done >= 5 }))
        assertEquals(5, done)
    }
}
