package com.fot.core.p23.omega

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.p23.omega.chart.ReadingWords
import com.fot.core.p23.omega.engine.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** All prices are made for the tests. */
class WorldModelTest {
    @get:Rule val folder = TemporaryFolder()
    private val m15 = 15 * 60_000L

    private fun piece(id: String, side: Direction, clarity: Double, family: Family, parents: List<String> = emptyList(), known: Long = 10) =
        Evidence(id, EngineId.STRUCTURE, "TEST", side, clarity, family, 1, known, Certainty.CONFIRMED, "Made for a test", parents = parents)

    @Test fun `facts of one family have one voice`() {
        val many = (1..9).map { piece("a$it", Direction.LONG, 0.1 * it, Family.TREND) }
        val one = EvidenceGraph(listOf(many.last()), 10).voices.single()
        val all = EvidenceGraph(many, 10).voices.single()
        assertEquals(one.lean, all.lean, 0.0)
        assertEquals(9, all.heard)
    }

    @Test fun `evidence that was made from other evidence counts as its origin`() {
        val sweep = piece("sweep", Direction.SHORT, 0.4, Family.LEVEL)
        val trap = piece("trap", Direction.SHORT, 0.6, Family.AGGRESSION, parents = listOf("sweep"))
        val g = EvidenceGraph(listOf(sweep, trap), 10)
        assertEquals(listOf(Family.LEVEL), g.voices.map { it.family })
        assertEquals(setOf(Family.LEVEL), g.roots(trap))
        // Evidence that points at itself must not hang the graph.
        val a = piece("a", Direction.LONG, 0.5, Family.TREND, listOf("b")); val b = piece("b", Direction.LONG, 0.5, Family.VALUE, listOf("a"))
        assertTrue(EvidenceGraph(listOf(a, b), 10).voices.size <= 2)
    }

    @Test fun `later evidence is not there, and opposite evidence is torn`() {
        assertTrue(EvidenceGraph(listOf(piece("x", Direction.LONG, 0.5, Family.TREND, known = 11)), 10).nodes.isEmpty())
        val v = EvidenceGraph(listOf(piece("x", Direction.LONG, 0.5, Family.TREND), piece("y", Direction.SHORT, 0.4, Family.TREND)), 10).voices.single()
        assertTrue(v.torn); assertEquals(Direction.NEUTRAL, v.side)
    }

    private fun input(bars: List<Candle>, forming: Candle? = null) = EngineInput.at(MadeMarkets.series(bars), bars.last().openTimeEpochMs + m15, forming, spreadPct = 0.0005, news = emptyList())

    @Test fun `the same bars give the same reading, whatever comes later`() {
        val bars = MadeMarkets.walk(1_000, seed = 21)
        for (t in 300..1_000 step 175) {
            val ms = bars[t - 1].openTimeEpochMs + m15
            fun read(b: List<Candle>) = WorldModel.read(EngineInput.at(MadeMarkets.series(b), ms, spreadPct = 0.0005, news = emptyList()), EngineRuntime()).first
            val a = read(bars.take(t)); val b = read(bars)
            assertEquals(a.verdict, b.verdict); assertEquals(a.idea, b.idea); assertEquals(a.reasons, b.reasons); assertEquals(a.unknown, b.unknown)
        }
    }

    @Test fun `every side has a stop, a target and reasons, and a filter always wins`() {
        val seen = HashMap<Verdict, Int>()
        for (seed in 1..6) {
            val bars = MadeMarkets.walk(700, seed = seed)
            val runtime = EngineRuntime()
            for (t in 320..700 step 19) {
                val w = WorldModel.read(input(bars.take(t)), runtime).first
                seen.merge(w.verdict, 1, Int::plus)
                assertEquals(w.verdict == Verdict.BUY || w.verdict == Verdict.SELL, w.idea != null)
                assertTrue(w.reasons.isNotEmpty())
                w.idea?.let { i ->
                    assertEquals(if (w.verdict == Verdict.BUY) Direction.LONG else Direction.SHORT, i.side)
                    assertTrue(if (i.side == Direction.LONG) i.stop < i.entry && i.target!! > i.entry else i.stop > i.entry && i.target!! < i.entry)
                    assertTrue(w.reasons.size >= WorldModel.AGREE)
                }
                val old = WorldModel.read(EngineInput.at(MadeMarkets.series(bars.take(t)), bars[t - 1].openTimeEpochMs + 9 * m15), runtime).first
                assertEquals(Verdict.NO_TRADE, old.verdict)
            }
        }
        assertTrue("$seen", Verdict.WAIT in seen && (Verdict.BUY in seen || Verdict.SELL in seen))
    }

    @Test fun `the running bar gives a tentative reading only`() {
        val bars = MadeMarkets.walk(500, seed = 3)
        val x = EngineInput.at(MadeMarkets.series(bars.take(499)), bars[498].openTimeEpochMs + m15 + 60_000, forming = bars[499])
        val w = WorldModel.tentative(x, EngineRuntime())!!
        assertEquals(Certainty.TENTATIVE, w.certainty)
        assertEquals(SignalLedger.Offer.None, SignalLedger(null).offer(w, m15))
        assertNull(WorldModel.tentative(input(bars), EngineRuntime()))
    }

    @Test fun `an engine runs again only when its data changed, and a failure is shown`() {
        val bars = MadeMarkets.walk(400)
        val events = ArrayList<OmegaEvent.Computed>()
        val runtime = EngineRuntime().also { r -> r.bus.listen { if (it is OmegaEvent.Computed) events += it } }
        runtime.read(input(bars)); events.clear()
        runtime.read(input(bars))
        assertTrue(events.all { it.reused })
        events.clear()
        runtime.read(input(bars + MadeMarkets.walk(401).last()))
        assertTrue(events.filter { it.result is EngineResult.Ready }.none { it.reused })
        // The clock of this runtime goes on by one millisecond with every look, and what is reused keeps the time of its calculation.
        var clock = 0L
        val timed = EngineRuntime(nanos = { clock += 1_000_000; clock })
        assertEquals(EngineId.entries.toSet(), timed.read(input(bars)).nanos.filterValues { it == 1_000_000L }.keys)
        assertEquals(timed.read(input(bars)).nanos.keys, EngineId.entries.toSet())
        assertTrue(ReadingWords.slowest(WorldModel.read(input(bars), timed).second), " 1.0 ms" in ReadingWords.slowest(WorldModel.read(input(bars), timed).second))
        val broken = object : OmegaEngine<String>(EngineId.STRUCTURE, 1, setOf(Need.BARS), 0) { override fun compute(x: EngineInput): Computed<String> = error("broken for a test") }
        assertEquals("IllegalStateException: broken for a test", (broken.read(input(bars)) as EngineResult.Failed).error)
    }

    @Test fun `a listener that fails does not stop the others`() {
        val bus = OmegaBus(); var got = 0
        bus.listen { error("made for a test") }
        val off = bus.listen { got++ }
        bus.send(OmegaEvent.World(1, WorldModel.read(input(MadeMarkets.walk(100)), EngineRuntime()).first))
        off(); bus.send(OmegaEvent.World(1, WorldModel.read(input(MadeMarkets.walk(100)), EngineRuntime()).first))
        assertEquals(1, got); assertEquals(2, bus.failures)
    }

    private fun buy(closed: Long, synthetic: Boolean = false) = WorldState("TESTUSD", "15m", "made-for-test", synthetic, closed, closed, Verdict.BUY, listOf("Made for a test"), TradeIdea(Direction.LONG, 100.0, 98.0, 104.0, closed), "", emptyList(), emptyList(), emptyList(), Certainty.CONFIRMED, null, emptyList())

    @Test fun `one alert for each signal, also after a restart`() {
        val file = File(folder.root, "signals.json")
        val t = MadeMarkets.START + 100 * m15
        var now = t + 1_000
        val first = SignalLedger(file) { now }.offer(buy(t), m15) as SignalLedger.Offer.New
        assertTrue(first.alert)
        now += 5_000
        val again = SignalLedger(file) { now }
        assertEquals(first.record, (again.offer(buy(t), m15) as SignalLedger.Offer.Known).record)
        assertEquals("the next bar with the same side is the same signal", first.record, (again.offer(buy(t + m15), m15) as SignalLedger.Offer.Known).record)
        assertEquals(1, again.all().size)
    }

    @Test fun `loading the past and made data give no alert`() {
        val t = MadeMarkets.START
        val l = SignalLedger(null) { t + 100 * m15 }
        assertFalse((l.offer(buy(t), m15) as SignalLedger.Offer.New).alert)
        assertFalse((SignalLedger(null) { t + 1 }.offer(buy(t, synthetic = true), m15) as SignalLedger.Offer.New).alert)
    }

    @Test fun `a signal ends once, and the stop counts when a bar reached both`() {
        val t = MadeMarkets.START + 10 * m15
        fun bar(k: Int, o: Double, h: Double, l: Double, c: Double) = Candle(t + k * m15, o, h, l, c, 1.0)
        fun result(vararg b: Candle): SignalRecord {
            val l = SignalLedger(null) { t }
            l.offer(buy(t), m15)
            val before = Candle(t - m15, 100.0, 100.0, 100.0, 100.0, 1.0)
            l.settle("TESTUSD", "15m", "made-for-test", listOf(before) + b, m15)
            return l.all().single()
        }
        assertNull(result(bar(0, 100.0, 101.0, 99.0, 100.0)).end)
        result(bar(0, 101.0, 102.0, 100.0, 101.0), bar(1, 101.0, 105.0, 101.0, 104.0)).let { assertEquals(SignalEnd.TARGET, it.end); assertEquals("measured from the next open", 1.0, it.result!!, 1e-9) }
        result(bar(0, 100.0, 105.0, 97.0, 100.0)).let { assertEquals(SignalEnd.STOP, it.end); assertEquals(-1.0, it.result!!, 1e-9) }
        result(bar(0, 100.0, 101.0, 99.0, 100.0), bar(1, 96.0, 97.0, 95.0, 96.0)).let { assertEquals("a gap costs more", -2.0, it.result!!, 1e-9) }
        val l = SignalLedger(null) { t }
        l.offer(buy(t), m15); l.settle("TESTUSD", "15m", "made-for-test", listOf(bar(50, 100.0, 105.0, 99.0, 104.0)), m15)
        assertEquals(SignalEnd.LOST, l.all().single().end)
        assertEquals(0, l.track().finished)
        assertNotNull(l.track().words)
    }

    /** The rules know nothing about a price without memory, so before costs they must neither win nor lose. */
    @Test fun `on prices without memory the readings earn nothing`() {
        // Each market has its own engines, so the markets can run side by side.
        val results = (1..12).toList().parallelStream().map { seed ->
            val bars = MadeMarkets.walk(1_100, seed = 300 + seed)
            val l = SignalLedger(null) { Long.MAX_VALUE }
            val runtime = EngineRuntime()
            for (t in 320 until 1_000) {
                l.settle("TESTUSD", "15m", "made-for-test", bars.take(t), m15)
                // One reading in five bars keeps the test short.
                if (t % 5 == 0) l.offer(WorldModel.read(input(bars.take(t)), runtime).first, m15)
            }
            l.settle("TESTUSD", "15m", "made-for-test", bars, m15)
            l.all().mapNotNull { it.result }
        }.toList().flatten()
        val m = results.average(); val sd = kotlin.math.sqrt(results.sumOf { (it - m) * (it - m) } / (results.size - 1))
        val z = m / (sd / kotlin.math.sqrt(results.size.toDouble()))
        println("World model on made prices without memory: ${results.size} signals, mean $m, t $z")
        assertTrue("only ${results.size} signals", results.size >= 100)
        assertTrue("t $z over ${results.size} signals", kotlin.math.abs(z) < 3)
    }
}
