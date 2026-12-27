package com.fot.core.p23.omega.snrz

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.omega.MadeMarkets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class SnrzEngineTest {
    /** Goes from price to price in steps of 1, so a move of a few points is a turn of the line. */
    private fun path(vararg points: Double): List<Candle> {
        val closes = ArrayList<Double>()
        // Small waves first: they give an average range and no zone near the test.
        repeat(16) { closes += points[0] + if (it % 2 == 0) 0.0 else 0.4 }
        for (k in 1 until points.size) {
            val up = points[k] > closes.last()
            while (if (up) closes.last() < points[k] else closes.last() > points[k]) closes += if (up) minOf(closes.last() + 1, points[k]) else maxOf(closes.last() - 1, points[k])
        }
        return MadeMarkets.closes(*closes.toDoubleArray())
    }

    private fun zones(vararg points: Double) = SnrzTracker(SnrzFrame.M15).also { t -> path(*points).forEach(t::push) }.zones.map { it.view() }
    private fun at(price: Double, vararg points: Double) = zones(*points).filter { price in it.low..it.high && it.area != SnrzArea.GAP }
    /** The same way upside down. */
    private fun turned(vararg points: Double) = DoubleArray(points.size) { 200 - points[it] }

    @Test fun `two movements make a support valid and the mirror makes a valid resistance`() {
        val way = doubleArrayOf(110.0, 100.0, 106.0, 103.0, 108.0)
        val z = at(100.0, *way).single()
        assertEquals(Direction.LONG to SnrzTopic.VALID, z.side to z.topic)
        val m = at(100.0, *turned(*way)).single()
        assertEquals(Direction.SHORT to SnrzTopic.VALID, m.side to m.topic)
        assertNull("One movement is not enough.", at(100.0, 110.0, 100.0, 106.0, 103.0, 105.0).single().topic)
    }

    @Test fun `a close beyond a valid zone turns it and only the second return after a new turn is PO2`() {
        val broken = doubleArrayOf(110.0, 100.0, 106.0, 103.0, 108.0, 95.0)
        assertEquals(Direction.SHORT to SnrzTopic.INVERSION, at(100.0, *broken).single().let { it.side to it.topic })
        // It comes back once, fails and breaks the low that it came from.
        val again = at(100.0, *broken, 100.0, 92.0).single { it.support }
        assertEquals(SnrzTopic.PO2, again.topic)
        assertEquals(1, again.touches)
        assertEquals("Without the new low it stays an inversion.", SnrzTopic.INVERSION, at(100.0, *broken, 100.0, 96.0).single { it.support }.topic)
        // The second-touch zone is broken itself.
        assertEquals(Direction.LONG to SnrzTopic.PO2_INVERSION, at(100.0, *broken, 100.0, 92.0, 106.0).first { it.support }.let { it.side to it.topic })
    }

    @Test fun `a plain support that breaks becomes resistance and a second break makes a false breakout`() {
        val way = doubleArrayOf(110.0, 100.0, 104.0, 96.0)
        assertEquals(Direction.SHORT to SnrzTopic.FLIP, at(100.0, *way).single { it.support }.let { it.side to it.topic })
        assertEquals(Direction.LONG to SnrzTopic.FALSE_BREAKOUT, at(100.0, *way, 104.0).single { it.support && it.bornMs == at(100.0, *way).single { s -> s.support }.bornMs }.let { it.side to it.topic })
    }

    @Test fun `a rise that takes two resistances marks its support`() {
        val z = at(90.0, 110.0, 100.0, 104.0, 95.0, 98.0, 90.0, 105.0).single()
        assertEquals(Direction.LONG to SnrzTopic.TWO_BREAKS, z.side to z.topic)
        assertNull("One is not enough.", at(90.0, 110.0, 100.0, 104.0, 95.0, 98.0, 90.0, 99.0).single().topic)
    }

    @Test fun `the space above an old resistance is a gap`() {
        val z = zones(90.0, 100.0, 96.0, 106.0, 102.0, 105.0).single { it.area == SnrzArea.GAP }
        assertEquals(listOf(100.0, 102.0, Direction.LONG), listOf(z.low, z.high, z.side))
    }

    @Test fun `weeks begin on Monday and an unfinished one is left out`() {
        val day = 86_400_000L
        val monday = 4 * day + 2_900 * 7 * day
        val days = List(17) { Candle(monday - 2 * day + it * day, 1.0 + it, 2.0 + it, 0.5 + it, 1.5 + it, 1.0) }
        val weeks = SnrzInput.build(days, SnrzFrame.D1, SnrzFrame.W1)
        assertEquals("The first two days are the end of a week that began before them.", listOf(monday, monday + 7 * day), weeks.map { it.openTimeEpochMs })
        assertEquals(1, SnrzInput.build(days.dropLast(2), SnrzFrame.D1, SnrzFrame.W1).size)
        assertEquals(listOf(3.0, 10.0, 2.5, 9.5), weeks[0].let { listOf(it.open, it.high, it.low, it.close) })
    }

    private fun input(bars: List<Candle>, asOf: Long = Long.MAX_VALUE) = SnrzInput.of("TESTUSD", "made", false, listOf(MadeMarkets.series(bars, Timeframe.M5)), asOf)
    private fun read(bars: List<Candle>, asOf: Long = Long.MAX_VALUE) = SnrzEngine.read(input(bars, asOf))!!

    @Test fun `a signal never changes when later bars come`() {
        val bars = MadeMarkets.walk(9_000, 7, Timeframe.M5)
        val whole = read(bars)
        assertTrue("There must be something to compare.", whole.signals.size > 20)
        for (n in listOf(3_001, 5_003, 7_777)) {
            val end = bars[n - 1].openTimeEpochMs + SnrzFrame.M5.ms
            val then = read(bars.subList(0, n))
            assertEquals(whole.signals.filter { it.closedMs <= end }.map { it.asOf(end) }, then.signals)
            // Bars that end later are left out by the time alone.
            assertEquals(then.signals, read(bars, end).signals)
        }
    }

    @Test fun `up and down follow the same rules`() {
        val bars = MadeMarkets.walk(8_000, 11, Timeframe.M5)
        val flipped = bars.map { Candle(it.openTimeEpochMs, 300 - it.open, 300 - it.low, 300 - it.high, 300 - it.close, it.volume) }
        fun List<SnrzSignal>.told(turn: Boolean) = map { s -> listOf(s.route, s.closedMs, if (turn) s.side != Direction.LONG else s.side == Direction.LONG, s.strength, s.end, "%.6f %.6f %.6f %.6f".format(*listOf(s.entry, s.stop, s.first, s.second).map { if (turn) 300 - it else it }.toTypedArray())) }
        val up = read(bars).signals
        assertTrue(up.any { it.long } && up.any { !it.long })
        assertEquals(up.told(false), read(flipped).signals.told(true))
    }

    @Test fun `every plan has its prices in order and enough room`() {
        val all = (1..4).flatMap { read(MadeMarkets.walk(8_000, it, Timeframe.M5)).signals }
        for (s in all) {
            val way = if (s.long) listOf(s.stop, s.entry, s.first, s.second) else listOf(s.second, s.first, s.entry, s.stop)
            assertEquals(way.sorted(), way)
            assertTrue(s.times(s.first) >= 0.999 && s.times(s.second) >= SnrzEngine.ROOM_MIN - 1e-9)
            assertEquals(s.side, s.zone.side)
            assertEquals(s.side, s.confirmation.side)
            assertTrue("The confirmation answers the return to the zone.", s.confirmation.sinceMs >= s.zone.sinceMs)
            assertTrue(s.strength in 1..100 && s.reasons.size >= 3)
        }
        // One plan at a time for each pair.
        for (run in all.groupBy { it.route }.values) assertTrue(run.zipWithNext().all { (a, b) -> b.closedMs >= (a.endedMs ?: 0) || b.closedMs < a.closedMs })
    }

    /** Prices without memory give nobody an edge. A result far from zero would mean that the rules see the future. */
    @Test fun `on prices without memory the signals gain and lose nothing`() {
        val r = (1..24).toList().parallelStream().flatMap { seed -> read(MadeMarkets.walk(10_000, 100 + seed, Timeframe.M5)).signals.mapNotNull { it.result }.stream() }.toList()
        assertTrue("${r.size}", r.size > 400)
        val m = r.average()
        val t = m / sqrt(r.sumOf { (it - m) * (it - m) } / (r.size - 1) / r.size)
        assertTrue("mean $m, t $t of ${r.size}", abs(t) < 3.0 && abs(m) < 0.15)
    }

    @Test fun `too few bars are said and a market without the small bars has no pair`() {
        val short = read(MadeMarkets.walk(200, 3, Timeframe.M5))
        assertEquals(SnrzState.TOO_SHORT, short.routes.getValue(SnrzRoute.H1_M5).state)
        assertTrue(short.routes.getValue(SnrzRoute.H1_M5).signals.isEmpty())
        val hours = SnrzEngine.read(SnrzInput.of("T", "made", false, listOf(MadeMarkets.series(MadeMarkets.walk(3_000, 3, Timeframe.H1), Timeframe.H1)), Long.MAX_VALUE))!!
        assertEquals(setOf(SnrzRoute.W1_H4, SnrzRoute.D1_H1), hours.routes.keys)
        assertNull(SnrzEngine.read(input(MadeMarkets.walk(2_000, 3, Timeframe.M5))) { true })
    }

    private val base get() = read(MadeMarkets.walk(8_000, 2, Timeframe.M5)).signals.first().copy(side = Direction.LONG, closedMs = 0, entry = 100.0, stop = 98.0, first = 102.0, second = 106.0, firstMs = null, end = null, endedMs = null, result = null)
    private fun bar(n: Int, open: Double, high: Double, low: Double, close: Double) = Candle(n * 300_000L, open, high, low, close, 1.0)

    @Test fun `half is taken at the first target and the rest is safe at the entry`() {
        fun end(vararg bars: Candle) = SnrzWalk.follow(base, bars.toList(), 300_000, 0)
        assertEquals(SnrzEnd.STOP to -1.0, end(bar(0, 100.0, 103.0, 97.0, 101.0)).let { it.end to it.result })
        val half = end(bar(0, 100.0, 102.5, 99.0, 102.0))
        assertNotNull(half.firstMs); assertNull(half.end); assertEquals(100.0, half.stopNow, 0.0)
        assertEquals(SnrzEnd.EVEN to 0.5, end(bar(0, 100.0, 102.5, 99.0, 102.0), bar(1, 102.0, 103.0, 99.9, 101.0)).let { it.end to it.result })
        assertEquals(SnrzEnd.SECOND to 2.0, end(bar(0, 100.0, 102.5, 99.0, 102.0), bar(1, 102.0, 106.5, 101.0, 106.0)).let { it.end to it.result })
        assertEquals("It opened behind the stop.", -2.0, end(bar(0, 96.0, 97.0, 95.0, 96.0)).result!!, 1e-9)
        assertEquals(SnrzEnd.LOST, SnrzWalk.follow(base, listOf(bar(5, 100.0, 101.0, 99.0, 100.0)), 300_000, 9).end)
        assertNull(SnrzTrack.of(listOf(half)).mean)
    }
}
