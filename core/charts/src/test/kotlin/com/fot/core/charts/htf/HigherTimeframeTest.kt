package com.fot.core.charts.htf

import com.fot.core.model.Candle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random

/** V5 C03: higher-timeframe overlay aggregation. */
class HigherTimeframeTest {
    private val m15 = 15 * HigherTimeframe.MINUTE_MS
    private val h4 = 240 * HigherTimeframe.MINUTE_MS

    private fun series(n: Int, startMs: Long = 1_700_000_000_000L - (1_700_000_000_000L % (240 * 60_000L)), stepMs: Long = m15): List<Candle> {
        val rnd = Random(11)
        var p = 50.0
        return List(n) { i ->
            val o = p
            val c = o + rnd.nextDouble(-1.0, 1.0)
            p = c
            Candle(startMs + i * stepMs, o, maxOf(o, c) + rnd.nextDouble(0.0, 1.0), minOf(o, c) - rnd.nextDouble(0.0, 1.0), c, 1.0)
        }
    }

    @Test
    fun developingBarNeverSeesFutureData_pointInTime() {
        val candles = series(200)
        val final = HigherTimeframe.aggregate(candles, m15, h4)
        for (asOf in candles.indices) {
            val bars = HigherTimeframe.aggregate(candles, m15, h4, asOfIndex = asOf)
            // Identical to aggregating a series that physically ends at the as-of bar.
            assertEquals(HigherTimeframe.aggregate(candles.take(asOf + 1), m15, h4), bars)
            val last = bars.last()
            assertTrue(last.lastIndex <= asOf)
            val seen = candles.subList(last.firstIndex, asOf + 1)
            assertEquals(seen.maxOf { it.high }, last.high, 0.0)
            assertEquals(seen.minOf { it.low }, last.low, 0.0)
            assertEquals(candles[asOf].close, last.close, 0.0)
            // Completed HTF bars never change once complete.
            bars.filter { it.complete }.forEach { done -> assertEquals(final.first { it.startMs == done.startMs }, done) }
            // 16 M15 bars per 4H: the developing bar is complete only on its 16th bar.
            assertEquals((asOf - last.firstIndex) == 15, last.complete)
        }
    }

    @Test
    fun aggregatesFourHourBarsFromFifteenMinutes() {
        val candles = series(64)
        val bars = HigherTimeframe.aggregate(candles, m15, h4)
        assertEquals(4, bars.size)
        bars.forEachIndexed { i, b ->
            assertEquals(i * 16, b.firstIndex)
            assertEquals(i * 16 + 15, b.lastIndex)
            assertEquals(h4, b.endMs - b.startMs)
            assertTrue(b.complete)
        }
        assertEquals(240, HigherTimeframe.defaultFor(15))
        assertEquals(1440, HigherTimeframe.defaultFor(240))
        assertEquals("4H", HigherTimeframe.label(240))
    }

    @Test
    fun gapsStartNewBucketsAndPartialFirstBucketIsKept() {
        val start = series(1)[0].openTimeEpochMs + 8 * m15 // mid-bucket start
        val a = series(8, startMs = start)
        val b = series(4, startMs = start + 3 * h4) // gap of several HTF periods
        val bars = HigherTimeframe.aggregate(a + b, m15, h4)
        assertEquals(2, bars.size)
        assertEquals(0, bars[0].firstIndex)
        assertEquals(7, bars[0].lastIndex)
        assertTrue(bars[0].complete) // last bar of the first period closes at its end
        assertFalse(bars[1].complete)
    }

    @Test
    fun dailyBucketsFollowLocalMidnightsAcrossDst() {
        val zone = ZoneId.of("America/New_York")
        // 2024-03-10 is the spring-forward day in New York: 23 hours long.
        val start = LocalDateTime.of(2024, 3, 9, 0, 0).atZone(zone).toInstant().toEpochMilli()
        val hour = 60 * HigherTimeframe.MINUTE_MS
        val candles = series(24 + 23 + 24, startMs = start, stepMs = hour)
        val bars = HigherTimeframe.aggregate(candles, hour, HigherTimeframe.DAY_MS, zone = zone)
        assertEquals(3, bars.size)
        assertEquals(listOf(24, 23, 24), bars.map { it.lastIndex - it.firstIndex + 1 })
        assertEquals(23 * hour, bars[1].endMs - bars[1].startMs)
        assertTrue(bars.all { it.complete })
    }
}
