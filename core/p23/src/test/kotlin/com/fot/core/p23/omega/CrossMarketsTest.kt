package com.fot.core.p23.omega

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.omega.engine.CrossMarkets
import com.fot.core.p23.omega.engine.EngineInput
import com.fot.core.p23.omega.engine.EngineRuntime
import com.fot.core.p23.omega.engine.WorldModel
import com.fot.core.strategy.smc.SmcDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Every price is made for the test. */
class CrossMarketsTest {
    private val step = Timeframe.M15.minutes * 60_000L
    private val bars = MadeMarkets.walk(700, seed = 3)
    private fun other(b: List<Candle>, name: String = "OTHERUSD", feed: String = "other-feed") = MadeMarkets.series(b).copy(symbol = name, feedId = feed, feedLabel = "Made, other")
    private fun at(b: List<Candle> = bars) = EngineInput.at(MadeMarkets.series(b), b.last().openTimeEpochMs + step)

    /** Moves like [of] at twice its price, with a little of its own. */
    private fun like(of: List<Candle>): List<Candle> = of.zip(MadeMarkets.walk(of.size, seed = 9, size = { 0.0003 })).map { (c, own) ->
        val f = 2 * own.close / 100
        Candle(c.openTimeEpochMs, c.open * f, c.high * f, c.low * f, c.close * f, 1.0)
    }

    @Test fun `two markets that move alike are compared at the same bars`() {
        val c = CrossMarkets.read(at(), listOf(other(like(bars)))).single()
        assertEquals("OTHERUSD" to "Made, other", c.symbol to c.feed)
        assertEquals(bars.last().openTimeEpochMs + step, c.asOfMs)
        assertEquals(0L, c.lateMs)
        assertEquals(1.0, c.shared, 0.0)
        assertTrue("${c.basis.correlation}", c.basis.correlation!! > 0.9)
        val alone = CrossMarkets.read(at(), listOf(other(MadeMarkets.walk(700, seed = 44)))).single()
        assertTrue("${alone.basis.correlation}", abs(alone.basis.correlation!!) < 0.3)
        assertNull("markets that do not move alike cannot disagree", alone.split)
    }

    @Test fun `later bars of the other market are never read`() {
        val whole = other(like(bars))
        for (n in listOf(120, 333, 500, 699)) {
            val mine = at(bars.take(n))
            val a = CrossMarkets.read(mine, listOf(whole)).single()
            val b = CrossMarkets.read(mine, listOf(whole.copy(candles = whole.candles.take(n)))).single()
            assertEquals(b.asOfMs to b.split, a.asOfMs to a.split)
            assertEquals(b.basis.correlation, a.basis.correlation)
        }
        // A source that publishes a moment after the end of the bar is one bar behind at that end.
        assertEquals(step, CrossMarkets.read(at(bars.take(500)), listOf(whole.copy(publicationLagMs = 1_000))).single().lateMs)
    }

    @Test fun `an old market and other trading hours are said`() {
        val c = CrossMarkets.read(at(), listOf(other(like(bars).dropLast(10).filterIndexed { i, _ -> i % 2 == 0 }))).single()
        assertTrue("${c.lateMs}", c.lateMs in 10 * step..12 * step)
        assertEquals(0.49, c.shared, 0.011)
        assertTrue("a market that ended long ago is left out", CrossMarkets.read(at(), listOf(other(like(bars).take(100)))).isEmpty())
    }

    @Test fun `only real markets of the same bar size stand next to a real one, and each only once`() {
        val same = other(like(bars))
        val all = listOf(same, same.copy(), same.copy(isSynthetic = true, feedId = "demo"), same.copy(timeframe = Timeframe.H1, feedId = "hours"), MadeMarkets.series(bars)) + List(6) { other(like(bars), "M$it") }
        assertEquals(listOf("OTHERUSD", "M0", "M1", "M2"), CrossMarkets.read(at(), all).map { it.symbol })
    }

    @Test fun `a disagreement at the last highs is shown and never changes the answer`() {
        // A place where the chart just made a higher high. The other market is held below its earlier high there.
        val (n, peak, before) = (400..700).firstNotNullOf { n ->
            val peaks = SmcDetector.findSwings(bars.take(n)).filter { it.isHigh }
            Triple(n, peaks.last(), peaks[peaks.size - 2]).takeIf { peaks.last().price > peaks[peaks.size - 2].price * 1.001 && SmcDetector.findSwings(bars.take(n)).last() == peaks.last() }
        }
        val chart = bars.take(n)
        val same = like(chart)
        val top = same.subList(before.index - 2, before.index + 3).maxOf { it.high }
        val held = same.mapIndexed { i, c -> if (i !in peak.index - 2..peak.index + 2) c else { val f = minOf(1.0, top * 0.9995 / c.high); c.copy(open = c.open * f, high = c.high * f, low = c.low * f, close = c.close * f) } }
        val x = at(chart)
        val beside = CrossMarkets.read(x, listOf(other(held)))
        val split = beside.single().split!!
        assertEquals(Direction.SHORT, split.side)
        assertTrue(split.chartWent)
        assertEquals("known when two bars after it have ended", chart[peak.index + 2].openTimeEpochMs + step, split.knownAtMs)
        val publication = 750L
        val delayed = other(held).copy(publicationLagMs = publication)
        val available = EngineInput.at(x.series, x.asOfMs + publication)
        assertEquals(split.copy(knownAtMs = split.knownAtMs + publication), CrossMarkets.read(available, listOf(delayed)).single().split)
        // A single subsequent peer shock can destroy today's correlation. It cannot revoke a confirmed split.
        val next = chart.last().copy(openTimeEpochMs = x.asOfMs)
        val shock = held.last().copy(openTimeEpochMs = x.asOfMs, high = 1_000.0, close = 1_000.0)
        val later = CrossMarkets.read(at(chart + next), listOf(other(held + shock))).single()
        assertTrue(abs(later.basis.correlation!!) < CrossMarkets.ALIKE)
        assertEquals(split, later.split)
        val without = WorldModel.read(x, EngineRuntime()).first
        val with = WorldModel.read(x, EngineRuntime(), beside).first
        assertEquals("it is context and no vote", without.verdict to without.reasons, with.verdict to with.reasons)
        assertEquals(beside, with.cross)
    }
}
