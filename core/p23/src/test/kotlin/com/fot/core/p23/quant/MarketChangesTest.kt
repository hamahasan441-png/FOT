package com.fot.core.p23.quant

import com.fot.core.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.exp

class MarketChangesTest {
    private fun bars(seed: Long, count: Int, size: Double = 0.001, memory: Double = 0.0): List<Candle> {
        val random = Random(seed)
        var price = 1_000.0
        var move = 0.0
        return List(count) { i ->
            val open = price
            move = memory * move + size * random.nextGaussian()
            price *= exp(move)
            val high = maxOf(open, price) * (1 + size * random.nextDouble())
            val low = minOf(open, price) * (1 - size * random.nextDouble())
            Candle(i * 60_000L, open, high, low, price, 1.0)
        }
    }

    @Test fun theSameMarketIsRarelyCalledUnusual() {
        val all = (1L..40L).flatMap { MarketChanges.compare(bars(it, 10_000), bars(1_000 + it, 500)) }
        assertEquals("five properties each time", 200, all.size)
        assertTrue(all.all { it.periods == 20 && it.low <= it.middle && it.middle <= it.high })
        // Each measure alone is outside of 20 periods in one of 10.5 comparisons, all five together only in one of 21.
        val alone = all.chunked(5).count { five -> five.any { it.now < it.low || it.now > it.high } } / 40.0
        val together = all.chunked(5).count { five -> five.any { it.unusual } } / 40.0
        assertTrue("$alone", alone > 0.2)
        assertTrue("$together", together <= 0.13)
        val old = MarketChange("x", 3.0, 1.0, 1.5, 2.0, 20)
        assertTrue("a record from before is read as it was", old.unusual && !old.copy(changed = false).unusual)
    }

    @Test fun aRealChangeIsNamed() {
        val history = bars(1, 10_000)
        val wild = MarketChanges.compare(history, bars(2, 500, size = 0.002)).associateBy { it.measure }
        assertTrue(wild.getValue("Size of a move in %").let { it.unusual && it.now > 1.5 * it.high })
        assertTrue(wild.getValue("Range of a bar in %").unusual)
        val sticky = MarketChanges.compare(history, bars(3, 500, memory = 0.5)).associateBy { it.measure }
        assertTrue("$sticky", sticky.getValue("Memory of the moves").unusual)
    }

    @Test fun aShortHistoryGivesNoAnswer() {
        assertTrue(MarketChanges.compare(bars(1, 3_000), bars(2, 500)).isEmpty())
        assertTrue(MarketChanges.compare(bars(1, 10_000), bars(2, 100)).isEmpty())
        assertTrue(MarketChanges.compare(emptyList(), bars(2, 500)).isEmpty())
    }
}
