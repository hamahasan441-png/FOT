package com.fot.core.p23.quant

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.quant.level.LevelFeature
import com.fot.core.p23.quant.level.LevelModel
import com.fot.core.p23.quant.level.LevelStudy
import com.fot.core.p23.quant.level.LevelStudyOutcome
import com.fot.core.p23.quant.level.LevelStudyResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt

class LevelStudyTest {
    /**
     * Test prices, 24 moves in every bar. [pull] draws the price back to 1000 by that share of the
     * distance in every move; 0 is a fair price without memory.
     */
    private fun series(seed: Long, bars: Int, pull: Double = 0.0): MarketSeries {
        val random = Random(seed)
        var price = 1_000.0
        return MarketSeries("TEST", Timeframe.M5, List(bars) { i ->
            val open = price
            var high = price
            var low = price
            repeat(24) {
                price += 0.2 * random.nextGaussian() - pull * (price - 1_000.0)
                high = maxOf(high, price)
                low = minOf(low, price)
            }
            Candle(1_600_000_000_000L + i * 300_000L, open, high, low, price, 100.0)
        }, isSynthetic = false, volumeAvailable = true)
    }

    private fun study(series: MarketSeries, costs: ExecutionCosts = ExecutionCosts()): LevelStudyResult =
        (LevelStudy.run(series, costs, exchangeVolume = false) as? LevelStudyOutcome.Done ?: throw AssertionError("${LevelStudy.run(series, costs, false)}")).result

    @Test fun aPriceWithoutMemoryReversesAsOftenAsChanceSays() {
        val results = (1L..6L).map { study(series(it, 12_000)) }
        val excess = results.flatMap { r -> r.tests.map { it.excess } }
        val mean = excess.average()
        val error = sqrt(excess.sumOf { (it - mean) * (it - mean) }) / excess.size
        assertTrue("mean $mean, standard error $error, n ${excess.size}", abs(mean) < 3 * error && error < 0.012)
        val raw = results.flatMap { it.tests }.count { it.reversed }.toDouble() / excess.size
        assertTrue("the plain share $raw looks like an effect of levels", raw > 0.52)
        assertEquals(0, results.count { it.overallHolds })
        assertTrue(results.sumOf { it.held.size } <= 1)
        assertTrue(results.count { it.model.better } <= 1)
    }

    @Test fun aPriceThatReturnsToItsMeanIsFound() {
        val r = study(series(3, 25_000, pull = 0.002))
        assertTrue("first ${r.first}, later ${r.later}", r.overallHolds && r.first.excess > 0)
        val trend = r.features.first { it.feature == LevelFeature.TREND }
        assertTrue("$trend", trend.score.holds && trend.score.selection.mean < 0)
        assertTrue("${r.model}", r.model.better && r.model.lossModel < r.model.lossAverage)
        assertEquals(r.model.tests, r.model.bins.sumOf { it.tests })
        assertTrue(r.model.bins.last().reversed > r.model.bins.first().reversed)
    }

    @Test fun aTestReadsNothingAfterItsBar() {
        val full = series(7, 12_000)
        val part = full.copy(candles = full.candles.take(9_000))
        val known = study(part).tests
        assertEquals(known.map { listOf(it.index, it.endIndex, it.chance, it.reversed, it.values.toList()) },
            study(full).tests.filter { it.endIndex < 9_000 }.map { listOf(it.index, it.endIndex, it.chance, it.reversed, it.values.toList()) })
        assertTrue("tests do not overlap", known.zipWithNext().all { (a, b) -> a.endIndex < b.index })
    }

    @Test fun costsAreAShareOfTheMoveAndAShortHistoryIsRefused() {
        val s = series(1, 12_000)
        assertEquals(0.0, study(s, ExecutionCosts(slippagePct = 0.0)).costShare, 0.0)
        val one = study(s, ExecutionCosts(slippagePct = 0.02)).costShare
        assertEquals(2 * one, study(s, ExecutionCosts(slippagePct = 0.02, commissionPct = 0.02)).costShare, 1e-12)
        val refused = LevelStudy.run(s.copy(candles = s.candles.take(500)), ExecutionCosts(), false)
        assertTrue("$refused", refused is LevelStudyOutcome.Unavailable)
        assertTrue(LevelFeature.VOLUME !in study(s).features.map { it.feature })
    }

    @Test fun roundNumbersFollowTheRangeOfTheMarket() {
        assertEquals(0.0, LevelStudy.roundNumberDistance(1_950.0, 8.0), 1e-9)
        assertEquals(0.5, LevelStudy.roundNumberDistance(1_925.0, 8.0), 1e-9)
        assertEquals(0.0, LevelStudy.roundNumberDistance(1.0850, 0.0008), 1e-6)
        assertEquals(0.4, LevelStudy.roundNumberDistance(1.0870, 0.0008), 1e-6)
    }

    @Test fun theModelStartsFromTheChanceAndLearnsAnEffect() {
        val random = Random(5)
        val chance = DoubleArray(4_000) { 0.5 + 0.2 * random.nextDouble() }
        val values = List(chance.size) { doubleArrayOf(random.nextGaussian(), random.nextGaussian() * 50 + 7) }
        val fair = LevelModel.fit(chance, values, BooleanArray(chance.size) { random.nextDouble() < chance[it] }, 2)
        assertTrue(fair.weights.all { abs(it) < 0.12 } && abs(fair.intercept) < 0.12)
        val moved = LevelModel.fit(chance, values, BooleanArray(chance.size) { random.nextDouble() < chance[it] + 0.15 * (if (values[it][0] > 0) 1 else -1) }, 2)
        assertTrue(moved.weights[0] > 0.3 && abs(moved.weights[1]) < 0.12)
        assertTrue(moved.probability(0.6, doubleArrayOf(2.0, 7.0)) > 0.7)
        val one = LevelModel.fit(chance, values, BooleanArray(chance.size) { true }, 0)
        assertTrue("one outcome only stays finite", one.probability(0.5, doubleArrayOf()) in 0.9..1.0)
        assertFalse(fair.probability(0.5, doubleArrayOf(0.0, 7.0)).isNaN())
    }
}
