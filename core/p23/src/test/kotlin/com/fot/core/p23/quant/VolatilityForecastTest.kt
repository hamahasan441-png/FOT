package com.fot.core.p23.quant

import com.fot.core.model.Candle
import com.fot.core.p23.omega.MadeMarkets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.random.asJavaRandom

class VolatilityForecastTest {
    private val step = 15 * 60_000L

    /** Volatility that moves slowly around its usual level, with a wild hour in the afternoon. */
    private fun waves(count: Int, seed: Int): Pair<List<Candle>, DoubleArray> {
        val g = Random(seed).asJavaRandom()
        var x = 0.0
        val size = DoubleArray(count) { i -> x = 0.985 * x + 0.12 * g.nextGaussian(); 0.002 * exp(x) * if ((i / 4) % 24 in 14..16) 2.5 else 1.0 }
        return MadeMarkets.walk(count, seed, size = { size[it] }) to size
    }

    @Test fun aMarketWithMemoryIsForecastBetterThanByTheOldRule() {
        val (bars, size) = waves(6_000, 4)
        val f = VolatilityForecast.of(bars, 12, step)!!
        val har = f.scores.first { it.model == VolatilityModel.HAR }
        assertTrue("${har.better} ${har.t}", har.better > 0.1 && har.t > 3 && har.betterByClose > 0)
        assertEquals(VolatilityModel.MIXED, f.model)
        assertEquals(f.sigma, f.by.getValue(f.model), 0.0)
        assertEquals("an earlier forecast is the one that was made then", f.ratios.keys.max(), f.ratios.keys.filter { it < bars.size - 12 }.max())
        // Over many ends the forecast is nearer to the truth than the old rule. The next hours are known here.
        var own = 0.0; var old = 0.0; var n = 0
        for (end in 3_000..5_900 step 100) {
            val g = VolatilityForecast.of(bars.take(end), 12, step)!!
            val truth = sqrt((end until end + 12).sumOf { size[it] * size[it] })
            own += ln(g.sigma / truth).let { it * it }; old += ln(g.plain / truth).let { it * it }; n++
        }
        assertTrue("${sqrt(own / n)} against ${sqrt(old / n)}", own < 0.8 * old)
    }

    @Test fun aMarketWithoutMemoryKeepsAForecastNearItsUsualSize() {
        val f = VolatilityForecast.of(MadeMarkets.walk(5_000, 8), 12, step)!!
        assertEquals(0.002 * sqrt(12.0), f.sigma, 0.0008)
        assertTrue(f.scores.all { it.cases > 150 })
    }

    @Test fun laterBarsDoNotChangeAForecast() {
        val bars = waves(4_000, 6).first
        val a = VolatilityForecast.of(bars.take(3_000), 6, step)!!
        val b = VolatilityForecast.of(bars.toMutableList().also { for (i in 3_000 until 4_000) it[i] = it[i].copy(high = it[i].high * 1.5) }.take(3_000), 6, step)!!
        assertEquals(a.sigma, b.sigma, 0.0)
        assertEquals(a.scores.map { it.loss }, b.scores.map { it.loss })
        // The same inside of one call: what was said at a bar stays when only later bars are others.
        val whole = VolatilityForecast.of(bars, 6, step)!!
        val other = VolatilityForecast.of(bars.mapIndexed { i, c -> if (i < 3_500) c else c.copy(high = c.high * 1.001, low = c.low / 1.001) }, 6, step)!!
        val early = whole.ratios.keys.filter { it < 3_500 }
        assertTrue("${early.size}", whole.model == other.model && early.size > 200)
        for (s in early) assertEquals(whole.ratios.getValue(s), other.ratios.getValue(s), 1e-12)
    }

    @Test fun oneTradeAtAWildPriceDoesNotSpoilTheYearsAfterIt() {
        val bars = waves(4_000, 9).first
        val wild = bars.toMutableList().also { it[1_500] = it[1_500].copy(low = it[1_500].low / 10_000) }
        val a = VolatilityForecast.of(bars, 12, step)!!; val b = VolatilityForecast.of(wild, 12, step)!!
        assertEquals("${a.sigma} and ${b.sigma}", 1.0, b.sigma / a.sigma, 0.15)
        assertEquals(a.model, b.model)
    }

    @Test fun tooFewBarsOrADeadPriceGiveNoForecast() {
        assertNull(VolatilityForecast.of(MadeMarkets.walk(900), 12, step))
        assertNull(VolatilityForecast.of(List(2_000) { Candle(MadeMarkets.START + it * step, 1.0, 1.0, 1.0, 1.0, 1.0) }, 12, step))
        assertNotNull(VolatilityForecast.of(MadeMarkets.walk(1_100), 1, step))
    }

    @Test fun theSureNumberCountsTheMemoryOfNeighbours() {
        val g = Random(2).asJavaRandom()
        val plain = DoubleArray(400) { 0.2 + g.nextGaussian() }
        val twice = DoubleArray(800) { plain[it / 2] }
        assertTrue("${VolatilityForecast.sure(plain)} ${VolatilityForecast.sure(twice)}", VolatilityForecast.sure(twice) < 1.25 * VolatilityForecast.sure(plain))
        assertEquals(0.0, VolatilityForecast.sure(DoubleArray(20) { 1.0 }), 0.0)
    }
}
