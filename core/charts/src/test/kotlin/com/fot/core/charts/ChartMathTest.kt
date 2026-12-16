package com.fot.core.charts

import com.fot.core.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartMathTest {
    private fun candle(close: Double) = Candle(0L, close, close + 1, close - 1, close, 100.0)

    @Test
    fun `sma matches hand calculation`() {
        val result = ChartMath.sma(listOf(candle(1.0), candle(2.0), candle(3.0), candle(4.0)), 3)
        assertNull(result[0])
        assertNull(result[1])
        assertEquals(2.0, result[2]!!, 1e-9)
        assertEquals(3.0, result[3]!!, 1e-9)
    }

    @Test
    fun `price range pads and handles flat series`() {
        assertNull(ChartMath.priceRange(emptyList()))
        val range = ChartMath.priceRange(listOf(candle(100.0), candle(100.0)))!!
        assertTrue(range.start < 100.0 && range.endInclusive > 100.0)
    }

    @Test
    fun `synthetic generator is deterministic and preserves ohlc invariants`() {
        val a = SyntheticCandles.generate(count = 1_000, seed = 7L)
        val b = SyntheticCandles.generate(count = 1_000, seed = 7L)
        assertEquals(a.size, 1_000)
        assertEquals(a, b)
        for (c in a) {
            assertTrue(c.high >= maxOf(c.open, c.close))
            assertTrue(c.low <= minOf(c.open, c.close))
            assertTrue(c.low > 0.0)
            assertTrue(c.volume > 0.0)
        }
        assertEquals(a[0].openTimeEpochMs + 300_000L, a[1].openTimeEpochMs)
    }

    @Test
    fun `generates 100k bars for benchmark spike`() {
        val bars = SyntheticCandles.generate(count = 100_000, seed = 100_000L)
        assertEquals(100_000, bars.size)
        assertNotNull(ChartMath.priceRange(bars.takeLast(300)))
    }

    @Test
    fun `viewport clamps out of bounds`() {
        assertEquals(ChartViewport(0, 0), ChartViewport(5, 10).clamp(0))
        assertEquals(ChartViewport(90, 10), ChartViewport(500, 10).clamp(100))
        assertEquals(IntRange(90, 99), ChartViewport(500, 10).visibleRange(100))
    }

    @Test
    fun `open decisions keep renderer capabilities honest`() {
        val caps = ChartCapabilities.phase2Preview()
        assertTrue(caps.any { it.id == "CHT-007" && it.state == ChartCapabilityState.BLOCKED_BY_DECISION })
        assertTrue(caps.any { it.id == "CHT-001" && it.state == ChartCapabilityState.PREVIEW_ONLY })
    }
}
