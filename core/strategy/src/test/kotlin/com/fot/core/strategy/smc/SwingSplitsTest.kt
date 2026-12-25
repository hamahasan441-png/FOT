package com.fot.core.strategy.smc

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every price is made for the test. */
class SwingSplitsTest {
    private fun bars(vararg close: Int) = close.mapIndexed { i, c -> Candle(i * 60_000L, c.toDouble(), c + 0.5, c - 0.5, c.toDouble(), 1.0) }

    // Highs at 3 and 9, one low between them at 6.
    private val higher = bars(10, 12, 14, 16, 14, 12, 10, 13, 16, 19, 16, 13, 11)
    private val lower = bars(10, 12, 14, 16, 14, 12, 10, 12, 13, 15, 13, 12, 11)

    @Test fun `a higher high that the other market does not make speaks for a fall`() {
        val found = SwingSplits.find(higher, lower)
        assertEquals(listOf(SwingSplit(Direction.SHORT, 3, 9, 11, chartWent = true)), found)
        assertEquals("the same seen from the other market", listOf(SwingSplit(Direction.SHORT, 3, 9, 11, chartWent = false)), SwingSplits.find(lower, higher))
        assertTrue("markets that agree say nothing", SwingSplits.find(higher, higher).isEmpty())
    }

    @Test fun `a lower low that the other market does not make speaks for a rise`() {
        fun down(of: List<Candle>) = of.map { it.copy(open = 100 - it.open, high = 100 - it.low, low = 100 - it.high, close = 100 - it.close) }
        assertEquals(listOf(SwingSplit(Direction.LONG, 3, 9, 11, chartWent = true)), SwingSplits.find(down(higher), down(lower)))
        // Two markets that move against each other agree when one makes a higher high and the other a lower low.
        assertTrue(SwingSplits.find(higher, down(higher), alike = false).isEmpty())
        assertEquals(listOf(SwingSplit(Direction.SHORT, 3, 9, 11, chartWent = true)), SwingSplits.find(higher, down(lower), alike = false))
    }

    @Test fun `nothing is known before the second swing is confirmed`() {
        for (n in 0..10) assertTrue("$n bars", SwingSplits.find(higher.take(n + 1), lower.take(n + 1)).isEmpty())
        assertEquals(1, SwingSplits.find(higher.take(12), lower.take(12)).size)
    }

    @Test fun `a hole of the other market at a swing gives no answer`() {
        for (hole in 7..11) assertTrue("$hole", SwingSplits.find(higher, lower.mapIndexed { i, c -> c.takeIf { i != hole } }).isEmpty())
        assertEquals("a hole elsewhere does no harm", 1, SwingSplits.find(higher, lower.mapIndexed { i, c -> c.takeIf { i != 6 } }).size)
    }
}
