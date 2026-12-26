package com.fot.core.p23.quant.factor

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.indicators.factor.FactorExpression
import com.fot.core.indicators.factor.FactorField
import com.fot.core.indicators.factor.FactorLibrary
import com.fot.core.model.Candle
import com.fot.core.model.FuturesState
import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs

class FormulaSearchTest {
    /** Test prices, 12 moves in every bar. [pull] draws the price back to its slow average; 0 is a price without memory. */
    private fun series(seed: Long, bars: Int, pull: Double = 0.0): MarketSeries {
        val random = Random(seed)
        var price = 1_000.0
        var slow = price
        return MarketSeries("TEST", Timeframe.M5, List(bars) { i ->
            val open = price
            var high = price
            var low = price
            repeat(12) { price += 0.3 * random.nextGaussian() - pull * (price - slow); high = maxOf(high, price); low = minOf(low, price) }
            slow += (price - slow) / 30
            Candle(1_600_000_000_000L + i * 300_000L, open, high, low, price, 100.0)
        }, isSynthetic = false, volumeAvailable = true)
    }

    private fun study(s: MarketSeries) = TimingStudy.of(s, tradedVolume = false)!!

    @Test fun aWrittenFormulaIsTheSameFormula() {
        FactorLibrary.all().forEach { f ->
            val again = FactorExpression.parse(f.expression.root.text())
            assertEquals(f.id, f.expression.root, again.root)
        }
    }

    @Test fun aRealEffectIsFoundAndNotTheTrendOnly() {
        val s = study(series(1, 20_000, pull = 0.01))
        val r = FormulaSearch(s, seed = 1).run(budget = 200)
        assertTrue("${r.tried.size}", r.tried.size in 100..200 && r.tried.toSet().size == r.tried.size)
        val best = r.held.first().result
        assertTrue("${best.expression.text} ${best.first} ${best.later} ${best.shiftedP}", abs(best.later.mean) > 0.1 && best.shiftedP <= 0.001)
        val means = best.groups.map { it.mean }
        assertEquals("the groups follow the direction of the formula", best.low, means.first() > means.last())
        assertTrue("new formulas were made", r.generations > 0)
        assertEquals("no sum of a price and a plain number", emptyList<String>(), r.found.mapNotNull { it.result.expression.unitConflict })
        assertEquals("the same search gives the same answer", r.found.map { it.result.expression.text }, FormulaSearch(study(series(1, 20_000, pull = 0.01)), seed = 1).run(budget = 200).found.map { it.result.expression.text })
    }

    @Test fun aPriceWithoutMemoryRarelyGivesAFormula() {
        val held = (1L..12L).map { FormulaSearch(study(series(100 + it, 10_000)), seed = it).run(budget = 60).held.size }
        assertTrue("$held", held.count { it > 0 } <= 2)
    }

    /** Two causes at once: the price returns to its slow average, and it rises while the volume was high. */
    private fun twoCauses(seed: Long, bars: Int): Triple<MarketSeries, DoubleArray, DoubleArray> {
        val random = Random(seed)
        var price = 1_000.0
        var slow = price
        val away = DoubleArray(bars)
        val volume = DoubleArray(bars)
        val candles = List(bars) { i ->
            volume[i] = if (i == 0) 0.0 else 0.97 * volume[i - 1] + 0.243 * random.nextGaussian()
            val push = if (i < 13) 0.0 else (1..12).sumOf { volume[i - it] } / 12
            val open = price
            var high = price
            var low = price
            repeat(12) { price += 0.3 * random.nextGaussian() - 0.006 * (price - slow) + 0.02 * push; high = maxOf(high, price); low = minOf(low, price) }
            slow += (price - slow) / 30
            away[i] = price - slow
            Candle(1_600_000_000_000L + i * 300_000L, open, high, low, price, 100 * kotlin.math.exp(volume[i]))
        }
        return Triple(MarketSeries("TEST", Timeframe.M5, candles, isSynthetic = false, volumeAvailable = true), away, volume)
    }

    @Test fun aStrongEffectDoesNotHideAnotherKind() {
        val found = (1L..8L).toList().parallelStream().map { seed ->
            val (market, away, volume) = twoCauses(seed, 12_000)
            val s = TimingStudy.of(market, tradedVolume = true)!!
            val held = FormulaSearch(s, seed = seed).run(budget = 200).held.map { s.score(it.result.expression) }
            fun names(cause: (Int) -> Double) = held.any { score ->
                val use = score.indices.filter { score[it].isFinite() }
                abs(RankCorrelation.of(DoubleArray(use.size) { score[use[it]] }, DoubleArray(use.size) { cause(s.bar(use[it])) })!!) > 0.5
            }
            names { away[it] } to names { t -> (0..11).sumOf { volume[t - it] } }
        }.toList()
        // One common list of the best found the first cause in 17 and the second in 24 of 40 markets, the kinds in 31 and 34.
        assertTrue("$found", found.count { it.first } >= 5 && found.count { it.second } >= 5)
    }

    @Test fun anEffectOfAKnownCauseIsNamed() {
        val s = study(series(1, 20_000, pull = 0.01))
        // The last 60 bars explain a return to the average, so this formula says nothing beyond the trend.
        val copy = s.examine(FactorExpression.parse("close / delay(close, 60)"))!!
        assertTrue("${copy.later}", copy.later.pValue < 0.001 && copy.low)
        assertEquals("The trend", copy.heldEqual.first { it.name == "The trend" }.name)
        assertTrue("${copy.heldEqual}", copy.explainedBy != null)
    }

    @Test fun theDecayFollowsTheSameValueInTime() {
        val s = study(series(1, 20_000, pull = 0.01))
        val now = s.examine(FactorExpression.parse("close / mean(close, 40)"))!!
        assertEquals("it begins with the earlier part", now.first, now.decay.first())
        assertEquals(TimingStudy.LAGS, now.decay.size)
        // The price is back at its average after some bars, so later moves know little of it.
        assertTrue("${now.decay}", abs(now.decay[0].mean) > 0.15 && now.decay.drop(1).all { abs(it.mean) < abs(now.decay[0].mean) / 2 })
        // The value of one move ago is the same value, seen one move later.
        val before = s.examine(FactorExpression.parse("delay(close / mean(close, 40), ${TimingStudy.HORIZON})"))!!
        for (k in 0 until TimingStudy.LAGS - 1) assertEquals("move ${k + 1}", now.decay[k + 1].mean, before.decay[k].mean, 0.01)
    }

    @Test fun theDecayIsBlindForTheLaterPart() {
        val one = series(5, 9_000, pull = 0.01)
        val s = study(one)
        val cut = s.bar(s.firstEnd) + 1
        // Other prices from the first later move on.
        val other = one.copy(candles = one.candles.take(cut + 1) + series(6, 9_000).candles.drop(cut + 1))
        val e = FactorExpression.parse("close / mean(close, 40)")
        assertEquals(s.examine(e)!!.decay, study(other).examine(e)!!.decay)
        assertTrue("the later part is another one", s.examine(e)!!.later != study(other).examine(e)!!.later)
    }

    @Test fun aScoreReadsNothingAfterItsBar() {
        val full = series(5, 9_000)
        val part = full.copy(candles = full.candles.take(7_000))
        val e = FactorExpression.parse("ts_rank(delta(close, 5), 20) * std(close, 10)")
        val known = study(part).score(e)
        assertEquals(known.toList(), study(full).score(e).take(known.size))
    }

    /** The crowd of a perpetual tells the next hour, and the price alone does not. */
    @Test fun whatAPerpetualStatesIsSearchedWithASmallBudget() {
        val random = Random(11)
        var crowd = 0.0
        var price = 1_000.0
        val s = MarketSeries("TEST", Timeframe.M5, List(20_000) { i ->
            val open = price
            var high = price
            var low = price
            repeat(12) { price += 0.3 * random.nextGaussian() - 0.02 * crowd; high = maxOf(high, price); low = minOf(low, price) }
            crowd = 0.98 * crowd + 0.2 * random.nextGaussian()
            Candle(1_600_000_000_000L + i * 300_000L, open, high, low, price, 100.0, futures = FuturesState(0.0, 0.0, 0.0001, 1_000.0 + i % 7, kotlin.math.exp(crowd), 1.0))
        }, isSynthetic = false, volumeAvailable = true)
        val r = FormulaSearch(study(s), seed = 1).run(budget = 40)
        val own = FactorLibrary.all().filter { f -> f.expression.fields.any { it.ofFutures } && FactorField.VOLUME !in f.expression.fields }.map { it.expression.signalFingerprint }
        assertEquals("all that can be calculated here", 8, own.size)
        assertTrue(r.tried.containsAll(own))
        val best = r.held.first().result
        assertTrue("${best.expression.text} ${best.later}", FactorField.LONG_SHORT in best.expression.fields && best.low && best.shiftedP <= 0.001)
    }

    @Test fun limitsHold() {
        assertNull("too short", TimingStudy.of(series(1, 2_000), false))
        val s = study(series(2, 8_000))
        val r = FormulaSearch(s, maxText = 80, seed = 3).run(budget = 120)
        assertTrue(r.tried.size <= 120)
        r.found.forEach { f ->
            assertTrue(f.result.expression.text, f.result.expression.text.length <= 72 && f.result.expression.lookback <= TimingStudy.MAX_LOOKBACK)
            assertTrue(FactorField.VOLUME !in f.result.expression.fields && !f.result.expression.crossSectional)
        }
        var calls = 0
        val stopped = FormulaSearch(s).run(budget = 120, cancelled = { ++calls > 30 })
        assertTrue(stopped.cancelled && stopped.found.isEmpty() && stopped.tried.size < 120)
    }
}
