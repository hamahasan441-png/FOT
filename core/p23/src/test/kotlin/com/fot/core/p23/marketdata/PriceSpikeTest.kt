package com.fot.core.p23.marketdata

import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.exp

/** Wrong prices that look like prices: each value alone is allowed, and only its neighbours show that it cannot be right. */
class PriceSpikeTest {
    private val hour = 3_600_000L
    private val calm = Random(4).let { random ->
        var p = 100.0
        List(2_000) { i ->
            val open = p
            p *= exp(0.004 * random.nextGaussian())
            Candle((i + 1) * hour, open, maxOf(open, p) * 1.002, minOf(open, p) * 0.998, p, 10.0)
        }
    }

    private fun check(bars: List<Candle>) = DataQualityValidator.validateSeries(bars, Timeframe.H1)
    private fun with(at: Int, change: (Candle) -> Candle) = calm.toMutableList().also { it[at] = change(it[at]) }

    @Test
    fun aCalmMarketHasNoSpike() {
        val r = check(calm)
        assertEquals(0, r.spikeCount)
        assertTrue(r.issues.isEmpty())
    }

    @Test
    fun aWrongWickAndAWrongCloseAreFoundAndNamed() {
        val wick = check(with(700) { it.copy(high = it.high * 1.4) })
        assertEquals(listOf(701 * hour), wick.spikes)
        assertTrue(wick.issues.single().contains("nothing was removed"))
        assertEquals("the owner decides, so the state stays", DataQualityState.VALID, wick.quality)
        val close = with(900) { it.copy(close = it.close / 10, low = it.close / 10) }
        assertEquals(listOf(901 * hour), check(close).spikes)
    }

    @Test
    fun aMoveThatStaysIsNoSpike() {
        val crash = calm.mapIndexed { i, c -> if (i < 1_200) c else c.copy(open = c.open * 0.7, high = c.high * 0.7, low = c.low * 0.7, close = c.close * 0.7) }
        assertEquals(0, check(crash).spikeCount)
        val wild = calm.mapIndexed { i, c -> if (i < 1_200) c else c.copy(high = maxOf(c.open, c.close) * 1.03, low = minOf(c.open, c.close) * 0.97) }
        assertEquals("a market that becomes wild moves its measure", 0, check(wild).spikeCount)
    }

    @Test
    fun manySpikesAreCountedAndTheListStaysShort() {
        val bars = calm.mapIndexed { i, c -> if (i >= 100 && i % 40 == 0) c.copy(high = c.high * 1.5) else c }
        val r = check(bars)
        assertEquals(47, r.spikeCount)
        assertEquals(DataQualityValidator.MAX_LISTED_ISSUES, r.spikes.size)
        assertEquals(1, r.issues.size)
        // Too few bars before it, or a row that is invalid anyway: no guess.
        assertEquals(0, check(calm.take(40).map { it.copy(high = it.high * 1.5) }).spikeCount)
    }
}
