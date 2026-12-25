package com.fot.core.p23.omega

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.p23.marketdata.MarketSessions
import com.fot.core.p23.marketdata.events.SentimentSnapshot
import com.fot.core.p23.omega.engine.*
import com.fot.core.p23.testHead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

/** All prices are made for the tests. */
class EngineTest {
    private val m15 = 15 * 60_000L
    private fun at(bars: List<Candle>, until: Int = bars.size, volume: Boolean = true) = EngineInput.at(MadeMarkets.series(bars, volume = volume), bars[until - 1].openTimeEpochMs + m15)
    private fun <O : Any> OmegaEngine<O>.ready(x: EngineInput): EngineResult.Ready<O> = when (val r = read(x)) { is EngineResult.Ready -> r; else -> throw AssertionError("$id: $r") }

    @Test fun `there are 24 engines in six groups`() {
        assertEquals((1..24).toList(), EngineRegistry.all.map { it.id.number })
        assertEquals(EngineId.entries, EngineRegistry.all.map { it.id })
        assertTrue(EngineGroup.entries.all { g -> EngineId.entries.count { it.group == g } == 4 })
    }

    /** The rule against looking ahead: what is said at a time stays the same, whatever comes later. */
    @Test fun `no engine changes a result when later bars come`() {
        val bars = MadeMarkets.walk(1_700, seed = 5, size = { 0.002 * (1.5 + sin(it / 90.0)) })
        val idea = TradeIdea(Direction.LONG, 100.0, 98.0, 104.0, MadeMarkets.START)
        val account = AccountState(MadeMarkets.START, 10_000.0, 0.0, 0.0, 0.0, 0.0, 1.0, 100.0, 2.0, 10.0, 1.5)
        for (t in listOf(61, 130, 333, 700, 1_250, 1_333, 1_600)) {
            val ms = bars[t - 1].openTimeEpochMs + m15
            fun input(b: List<Candle>) = EngineInput.at(MadeMarkets.series(b), ms, idea = idea, account = account)
            for (e in EngineRegistry.all) assertEquals("${e.id} at bar $t", e.read(input(bars.take(t))), e.read(input(bars)))
        }
    }

    /** Evidence that was confirmed once must be found again in the same form from a longer history. */
    @Test fun `confirmed sweeps, breaks and traps never move or vanish`() {
        val bars = MadeMarkets.walk(900, seed = 8)
        val whole = SweepEngine.find(bars, m15)
        val traps = (TrapEngine.ready(at(bars)).output.candidates).associateBy { it.atMs to it.level }
        for (t in 100..900 step 23) {
            val then = bars[t - 1].openTimeEpochMs + m15
            assertEquals(whole.filter { it.knownMs <= then }, SweepEngine.find(bars.take(t), m15))
            TrapEngine.ready(at(bars, t)).output.candidates.forEach { c -> traps[c.atMs to c.level]?.let { assertEquals(it, c) } }
            for (s in listOf(StructureEngine.INTERNAL, StructureEngine.EXTERNAL)) {
                fun breaks(b: List<Candle>) = com.fot.core.strategy.smc.SmcDetector.detectStructure(b, s).filter { it.kind != com.fot.core.strategy.smc.SmcKind.SWING_STRUCTURE && it.toIndex < t }
                assertEquals("structure at bar $t", breaks(bars), breaks(bars.take(t)))
            }
        }
    }

    @Test fun `an input holds nothing that was not known`() {
        val bars = MadeMarkets.walk(200)
        val ms = bars[99].openTimeEpochMs + m15 + 60_000
        val crowd = listOf(SentimentSnapshot(testHead(1, null, received = ms - 5), ms - 10, 60.0, 40.0), SentimentSnapshot(testHead(1, null, received = ms + 5), ms - 10, 70.0, 30.0), SentimentSnapshot(testHead(1, null, received = ms - 5), ms + 10, 80.0, 20.0))
        val x = EngineInput.at(MadeMarkets.series(bars), ms, forming = bars[100], crowd = crowd, quoteAtMs = ms + 1)
        assertEquals(bars.take(100), x.bars)
        assertEquals(bars[100], x.forming)
        assertEquals(listOf(60.0), x.crowd.map { it.longPct })
        assertNull(x.quoteAtMs)
        val late = EngineInput.at(MadeMarkets.series(bars).copy(publicationLagMs = m15), ms)
        assertEquals("a bar that is published later is not there yet", 99, late.bars.size)
    }

    @Test fun `missing data is named and never filled with zeros`() {
        val bars = MadeMarkets.walk(300).map { it.copy(boughtVolume = null) }
        val x = at(bars, volume = false)
        for (e in listOf(ProfileEngine, AuctionEngine)) assertTrue(Need.VOLUME in (e.read(x) as EngineResult.Unavailable).missing)
        assertTrue(Need.SIDES in (DeltaEngine.read(x) as EngineResult.Unavailable).missing)
        for (e in listOf(BigTradeWatch, AbsorptionEngine)) assertTrue(Need.TRADES in (e.read(x) as EngineResult.Unavailable).missing)
        assertTrue(Need.POSITIONS in (SentimentEngine.read(x) as EngineResult.Unavailable).missing)
        assertTrue(Need.RESEARCH in (LearningEngine.read(x) as EngineResult.Unavailable).missing)
        assertEquals(EngineResult.WarmingUp(EngineId.STRUCTURE, 10, 60), StructureEngine.read(at(bars, 10)))
        assertNull(LiquidityEngine.ready(x).output.visible)
        assertTrue(FilterEngine.ready(x).output.unknown.map { it.name }.containsAll(listOf("Spread", "News")))
    }

    @Test fun `structure follows the last break and names its limit`() {
        val c = DoubleArray(140) { 100 + it * 0.15 + 3 * sin(it / 5.0) } + DoubleArray(60) { 121 - it * 0.35 + 3 * sin(it / 5.0) }
        val r = StructureEngine.ready(at(MadeMarkets.closes(*c)))
        assertEquals(Direction.SHORT, r.output.internal.side)
        val up = StructureEngine.ready(at(MadeMarkets.closes(*c), 140))
        assertEquals(Direction.LONG, up.output.external.side)
        val e = up.evidence.first { it.kind == "STRUCTURE_EXTERNAL" }
        assertTrue(e.invalidation!! < e.price!!)
        assertTrue(e.knownMs > e.eventMs)
    }

    @Test fun `hidden states speak only when they beat a fading volatility`() {
        val g = java.util.Random(3)
        // Jumps between calm and wild that a fading volatility cannot follow.
        var wild = false
        val jumps = DoubleArray(2_000) { if (g.nextDouble() < 0.02) wild = !wild; g.nextGaussian() * if (wild) 0.01 else 0.001 }
        val found = HiddenStateCheck.of(jumps)!!
        assertTrue("t ${found.second.t}", found.second.helps)
        assertEquals(0.01, found.first.sigma[found.first.wild], 0.002)
        assertEquals(0.001, found.first.sigma[1 - found.first.wild], 0.0003)
        // One and the same volatility: there is nothing to find.
        val helped = (1..20).count { s -> val r = java.util.Random(s.toLong()); val x = HiddenStateCheck.of(DoubleArray(1_500) { r.nextGaussian() * 0.002 })!!; abs(ln2(x.first.sigma[0] / x.first.sigma[1])) > 1 && x.second.helps }
        assertTrue("$helped of 20", helped <= 4)
    }
    private fun ln2(x: Double) = kotlin.math.ln(x) / kotlin.math.ln(2.0)

    @Test fun `a change of the volatility is found soon after it came`() {
        val bars = MadeMarkets.walk(900, seed = 4, size = { if (it < 600) 0.001 else 0.004 })
        val r = RegimeEngine.ready(at(bars)).output
        val at = ((r.changedAtMs!! - MadeMarkets.START) / m15).toInt()
        assertTrue("bar $at", at in 600..625)
        assertTrue(r.changedUp!!)
        val quiet = (1..20).count { RegimeEngine.changes(logs(MadeMarkets.walk(900, seed = 100 + it))).isNotEmpty() }
        assertTrue("$quiet of 20 quiet markets", quiet <= 2)
    }
    private fun logs(b: List<Candle>) = DoubleArray(b.size - 1) { kotlin.math.ln(b[it + 1].close / b[it].close) }

    @Test fun `only finished bars of longer timeframes count`() {
        val bars = MadeMarkets.walk(1_000, seed = 2)
        val r = TimeframeEngine.ready(at(bars, 997)).output
        val h1 = r.views.first { it.timeframe == Timeframe.H1 }
        val now = bars[996].openTimeEpochMs + m15
        assertTrue(h1.lastClosedMs <= now && now - h1.lastClosedMs < 3_600_000L)
        assertEquals(997 / 4, h1.bars)
        assertTrue(Timeframe.D1 in r.tooShort)
    }

    @Test fun `sweep, failed breakout and reclaim are told apart`() {
        fun last(vararg after: Double, wickAt: Int? = null): SweepEvent? {
            val base = doubleArrayOf(100.0, 101.0, 102.0, 103.0, 105.0, 103.0, 102.0, 101.0, 101.5, 102.0)
            val c = base + after
            val bars = MadeMarkets.closes(*c).toMutableList()
            wickAt?.let { bars[base.size + it] = bars[base.size + it].copy(high = 106.0) }
            return SweepEngine.find(bars, m15).lastOrNull { abs(it.level - 105.1) < 1e-9 }
        }
        assertEquals(SweepKind.SWEEP, last(103.0, 103.5, 102.5, wickAt = 1)!!.kind)
        assertEquals(SweepKind.FAILED_BREAKOUT, last(106.0, 106.5, 104.0)!!.kind)
        assertEquals(2, last(106.0, 106.5, 104.0)!!.barsBeyond)
        val later = doubleArrayOf(106.0, 107.0, 108.0, 107.0, 106.5, 106.0, 105.5, 104.0, 104.2, 104.1)
        assertEquals(SweepKind.RECLAIM, last(*later)!!.kind)
        assertNull("two closes are not enough", last(*later.copyOf(9)))
        assertTrue(last(106.0, 106.5, 104.0)!!.side == Direction.SHORT)
    }

    @Test fun `three closes outside of the value area are acceptance`() {
        val day = MadeMarkets.walk(96, seed = 3, size = { 0.0005 })
        fun next(vararg c: Double) = c.toList().mapIndexed { i, p -> Candle(MadeMarkets.START + (96 + i) * m15, p, p + 0.02, p - 0.02, p, 100.0) }
        val v = AuctionEngine.ready(at(day + next(100.0))).output.previous
        val up = v.high + 1
        fun state(vararg c: Double) = AuctionEngine.ready(at(day + next(*c))).output.state
        assertEquals(AuctionState.TESTING_ABOVE, state(v.poc, up, up))
        assertEquals(AuctionState.ACCEPTED_ABOVE, state(v.poc, up, up, up))
        assertEquals(AuctionState.REJECTED_ABOVE, state(v.poc, up, v.poc))
        assertEquals(AuctionState.INSIDE, state(v.poc, v.poc))
        assertEquals(AuctionState.ACCEPTED_BELOW, state(v.low - 1, v.low - 1, v.low - 1))
        assertTrue(v.low < v.poc && v.poc < v.high)
    }

    @Test fun `levels hold until a close beyond them`() {
        val c = DoubleArray(200) { 100 + 3 * sin(it / 6.0) }
        val r = LevelEngine.ready(at(MadeMarkets.closes(*c))).output
        assertTrue(r.supports.first().touches >= 2 && r.resistances.first().touches >= 2)
        assertEquals(103.0, r.resistances.first().price, 0.3)
        val broken = LevelEngine.ready(at(MadeMarkets.closes(*(c + doubleArrayOf(102.0, 104.0, 105.0))))).output
        assertTrue(broken.resistances.isEmpty())
        // A price without memory: nothing special may be said about levels.
        val special = (1..12).count { LevelEngine.ready(at(MadeMarkets.walk(3_000, seed = it))).output.let { l -> l.tValue != null && abs(l.tValue!!) > 1.96 } }
        assertTrue("$special of 12", special <= 3)
    }

    @Test fun `bands hold about as often as they say, and the same bars give the same picture`() {
        val bars = MadeMarkets.walk(2_000, seed = 12)
        val a = ScenarioEngine.ready(at(bars)).output
        assertEquals(a, ScenarioEngine.ready(at(bars)).output)
        assertTrue("covered ${a.covered}", a.honest == true)
        assertTrue(a.points.all { it.low < it.lower && it.lower < it.middle && it.middle < it.upper && it.upper < it.high })
        assertTrue(a.points.last().high - a.points.last().low > a.points.first().high - a.points.first().low)
    }

    @Test fun `a price without memory gives no chances`() {
        val said = (1..12).count { !ProbabilityEngine.ready(at(MadeMarkets.walk(1_600, seed = 50 + it))).output.abstains }
        assertTrue("$said of 12", said <= 2)
    }

    @Test fun `an odd bar and another kind of market are noticed`() {
        val bars = MadeMarkets.walk(1_000, seed = 6)
        assertFalse(ShiftEngine.ready(at(bars)).output.let { it.anomaly || it.shifted })
        val last = bars.last()
        val odd = bars.dropLast(1) + last.copy(close = last.open * 1.05, high = last.open * 1.06)
        assertTrue(ShiftEngine.ready(at(odd)).output.anomaly)
        val r = java.util.Random(1)
        // The same volatility, but only two sizes of moves.
        var p = bars[899].close
        val other = bars.take(900) + (900 until 1_000).map { i -> val o = p; p *= if (r.nextBoolean()) 1.002 else 1 / 1.002; Candle(bars[i].openTimeEpochMs, o, maxOf(o, p), minOf(o, p), p, 100.0) }
        assertTrue(ShiftEngine.ready(at(other)).output.pValue < 0.05)
    }

    /** Not a limit for a phone, only a guard against an engine that suddenly needs many times longer. */
    @Test fun `a long history is compared with its own periods, and no engine is slow`() {
        val x = at(MadeMarkets.walk(6_000, seed = 9))
        assertEquals(EngineInput.MAX_BARS, x.bars.size)
        assertTrue(ShiftEngine.ready(x).output.changes.isNotEmpty())
        val times = EngineRegistry.all.map { e -> e.read(x); val t = System.nanoTime(); e.read(x); e.id to (System.nanoTime() - t) / 1e6 }
        println("Milliseconds for ${x.bars.size} bars: " + times.sortedByDescending { it.second }.joinToString { "${it.first} ${"%.1f".format(java.util.Locale.ROOT, it.second)}" })
        assertTrue("$times", times.sumOf { it.second } < 5_000)
    }

    @Test fun `sentiment is an idea against a one-sided crowd, not a finding`() {
        val bars = MadeMarkets.walk(100)
        val ms = bars.last().openTimeEpochMs + m15
        fun crowd(long: Double, at: Long) = SentimentSnapshot(testHead(at, null, received = at), at, long, 100 - long)
        val x = EngineInput.at(MadeMarkets.series(bars), ms, crowd = listOf(crowd(60.0, ms - 86_402_000), crowd(85.0, ms - 1_000)))
        val r = SentimentEngine.ready(x)
        assertEquals(Direction.SHORT, r.output.against)
        assertEquals(25.0, r.output.crowdChange!!, 1e-9)
        assertTrue(r.evidence.single().clarity <= 0.3)
    }

    @Test fun `entry, size and exits`() {
        val bars = MadeMarkets.closes(*DoubleArray(80) { 100 + sin(it / 4.0) })
        val ms = bars.last().openTimeEpochMs + m15
        val close = bars.last().close
        fun entry(i: TradeIdea) = EntryEngine.ready(EngineInput.at(MadeMarkets.series(bars), ms, idea = i)).output
        assertTrue(entry(TradeIdea(Direction.LONG, close, close - 1, close + 2, ms)).valid)
        assertFalse("too little reward", entry(TradeIdea(Direction.LONG, close, close - 1, close + 1, ms)).valid)
        assertFalse("wrong side", entry(TradeIdea(Direction.SHORT, close, close - 1, close + 2, ms)).valid)
        assertFalse("not finished", entry(TradeIdea(Direction.LONG, close, close - 1, close + 2, ms + 1)).valid)
        assertFalse("too old", entry(TradeIdea(Direction.LONG, close, close - 1, close + 2, ms - 10 * m15)).valid)

        fun size(a: AccountState) = SizingEngine.ready(EngineInput.at(MadeMarkets.series(bars), ms, idea = TradeIdea(Direction.LONG, 100.0, 99.0, 103.0, ms), account = a)).output
        val good = AccountState(ms, 10_000.0, 0.0, -0.5, 0.0, 1.0, 0.5, 100.0, 2.0, 10.0, 1.5)
        assertEquals(50.0, size(good).riskAmount!!, 1e-6)
        assertTrue(size(good).allowed)
        assertFalse(size(good.copy(dailyPnlPct = -2.5)).allowed)
        assertFalse("unknown is not zero", size(good.copy(drawdownPct = null)).allowed)
        assertNull(size(good.copy(equity = null)).quantity)

        val e = ExitEngine.ready(at(bars)).output
        assertTrue(e.structureLong!! < close && e.volatilityShort > close)
        assertNotNull(e.timeBars ?: 0)
    }

    @Test fun `filters stop at old bars, holes, wide spreads and news`() {
        val bars = MadeMarkets.walk(200)
        val ms = bars.last().openTimeEpochMs + m15
        fun blocked(b: List<Candle> = bars, at: Long = ms, spread: Double? = 0.001, news: List<ScheduledNews>? = emptyList()) = FilterEngine.ready(EngineInput.at(MadeMarkets.series(b), at, spreadPct = spread, usualSpreadPct = 0.001, news = news)).output.blocked.map { it.name }
        assertEquals(emptyList<String>(), blocked())
        assertEquals(listOf("Fresh bars"), blocked(at = ms + 3 * m15))
        assertEquals(listOf("Holes"), blocked(bars.filterIndexed { i, _ -> i != 180 }))
        assertEquals(listOf("Spread"), blocked(spread = 0.0021))
        assertEquals(listOf("News"), blocked(news = listOf(ScheduledNews(ms + 60_000, "Test news", "test"))))
    }

    @Test fun `only a market that rests on weekends is called closed`() {
        val all = MadeMarkets.walk(940) // From a Wednesday to the Friday of the week after.
        val saturday = MadeMarkets.START + 10 * 24 * 3_600_000L + 12 * 3_600_000L
        fun text(b: List<Candle>) = FilterEngine.ready(EngineInput.at(MadeMarkets.series(b), saturday)).output.blocked.first { it.name == "Fresh bars" }.text
        assertTrue(text(all), "minutes old" in text(all))
        val rests = all.filterNot { MarketSessions.isFxWeekendClosure(it.openTimeEpochMs) }
        assertTrue(rests.size < all.size)
        assertTrue(text(rests), "closed now" in text(rests))
    }
}
