package com.fot.core.p23.omega

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random
import kotlin.random.asJavaRandom

/** Markets that are made for tests. No price here is real. */
internal object MadeMarkets {
    const val START = 1_700_006_400_000L // a full day, UTC

    /** [drift] and [size] are for one bar: the mean move and its standard deviation. */
    fun walk(count: Int, seed: Int = 1, tf: Timeframe = Timeframe.M15, start: Double = 100.0, size: (Int) -> Double = { 0.002 }, drift: (Int) -> Double = { 0.0 }): List<Candle> {
        val r = Random(seed); val g = r.asJavaRandom()
        var p = start
        return List(count) { i ->
            val open = p
            val steps = DoubleArray(8) { g.nextGaussian() * size(i) / 2.83 + drift(i) / 8 }
            var hi = open; var lo = open; var x = open
            for (s in steps) { x *= exp(s); hi = max(hi, x); lo = min(lo, x) }
            p = x
            val volume = 50 + 100 * r.nextDouble()
            Candle(START + i * tf.minutes * 60_000L, open, hi, lo, x, volume, boughtVolume = volume * (0.5 + 0.4 * (x - open) / max(hi - lo, 1e-12)).coerceIn(0.0, 1.0))
        }
    }

    fun series(bars: List<Candle>, tf: Timeframe = Timeframe.M15, volume: Boolean = true) =
        MarketSeries("TESTUSD", tf, bars, "made-for-test", "Made for a test", isSynthetic = false, volumeSemantics = "Made volume", volumeAvailable = volume)

    /** Bars from closes; each one opens almost at the last close, so no two bars end at the same price. [wick] reaches beyond both ends. */
    fun closes(vararg c: Double, wick: Double = 0.1, tf: Timeframe = Timeframe.M15): List<Candle> = c.indices.map { i ->
        val o = if (i == 0) c[0] else c[i - 1] + 0.02 * (c[i] - c[i - 1])
        Candle(START + i * tf.minutes * 60_000L, o, max(o, c[i]) + wick, min(o, c[i]) - wick, c[i], 100.0, boughtVolume = 50.0)
    }
}
