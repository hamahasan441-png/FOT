package com.fot.core.p23.omega

import com.fot.core.charts.template.ReadingMode
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.p23.omega.chart.ChartReader
import com.fot.core.p23.omega.chart.ChartReading
import com.fot.core.p23.omega.chart.MarkRole
import com.fot.core.p23.omega.chart.ReadingContext
import com.fot.core.p23.omega.chart.ReadingMark
import com.fot.core.p23.omega.chart.ReadingMarks
import com.fot.core.p23.omega.chart.ReadingRequest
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
import java.util.concurrent.Executor

/** All prices are made for the tests. */
class ChartReaderTest {
    @get:Rule val folder = TemporaryFolder()
    private val m15 = 15 * 60_000L

    /** Runs the work when the test says so. */
    private class Hand : Executor {
        val jobs = ArrayDeque<Runnable>()
        override fun execute(job: Runnable) { jobs.addLast(job) }
        fun run() { while (jobs.isNotEmpty()) jobs.removeFirst().run() }
    }

    private inner class Desk(file: File? = null) {
        var now = 0L
        val hand = Hand()
        val shown = ArrayList<ChartReading>()
        val alerts = ArrayList<SignalRecord>()
        val problems = ArrayList<String>()
        val reader = ChartReader({ SignalLedger(file) { now } }, { shown += it }, { alerts += it }, { problems += it }, worker = hand)

        fun read(r: ReadingRequest): ChartReading { now = r.asOfMs; reader.ask(r); hand.run(); return shown.last() }
    }

    private fun live(bars: List<Candle>, count: Int, forming: Candle? = null) =
        ReadingRequest(MadeMarkets.series(bars.take(count)), bars[count - 1].openTimeEpochMs + m15 + 2_000, forming, ReadingContext(spreadPct = 0.0005, news = emptyList()), live = true)

    /** The first bar of a made market after which the reading has a side. */
    private fun firstSignal(bars: List<Candle>, from: Int = 320): Int = (from until bars.size - 60).first { t ->
        WorldModel.read(EngineInput.at(MadeMarkets.series(bars.take(t)), bars[t - 1].openTimeEpochMs + m15, spreadPct = 0.0005, news = emptyList()), EngineRuntime()).first.idea != null
    }

    private val bars by lazy { MadeMarkets.walk(700, seed = 3) }

    @Test fun `only the newest of several requests is read`() {
        val d = Desk()
        (400..410).forEach { d.reader.ask(live(bars, it)) }
        d.hand.run()
        assertEquals(1, d.shown.size)
        assertEquals(bars[409].openTimeEpochMs + m15, d.shown.single().world.closedMs)
    }

    @Test fun `nothing is shown after the chart was left`() {
        val d = Desk()
        d.reader.ask(live(bars, 400))
        d.reader.stop()
        d.hand.run()
        assertTrue(d.shown.isEmpty())
        d.read(live(bars, 401))
        assertEquals(1, d.shown.size)
    }

    @Test fun `a live signal is saved and told once, also after a restart`() {
        val file = File(folder.root, "signals.json")
        val at = firstSignal(bars)
        val d = Desk(file)
        val r = d.read(live(bars, at))
        val signal = r.signals.single()
        assertEquals(listOf(signal.id), d.alerts.map { it.id })
        assertEquals(signal, r.running)
        d.read(live(bars, at))
        val again = Desk(file)
        assertEquals(signal.copy(end = null), again.read(live(bars, at)).signals.single())
        assertTrue("the restart tells nothing again", again.alerts.isEmpty())
        // It gets its end from later bars, and the record of the entry stays as it was.
        val ended = again.read(live(bars, bars.size)).signals.first { it.id == signal.id }
        assertNotNull(ended.end)
        assertEquals(signal, ended.copy(end = null, endedMs = null, result = null))
        assertEquals(emptyList<String>(), d.problems + again.problems)
    }

    @Test fun `a market that is not on the chart gives the same signal, and only one of both tells it`() {
        val at = firstSignal(bars)
        val d = Desk(File(folder.root, "signals.json"))
        d.now = live(bars, at).asOfMs
        val answers = ArrayList<SignalRecord?>()
        d.reader.watch(live(bars, at - 1)) { answers += it }
        d.reader.watch(live(bars, at)) { answers += it }
        d.hand.run()
        assertTrue("it shows nothing", d.shown.isEmpty() && d.alerts.isEmpty())
        val told = answers.last()!!
        assertEquals(listOf(null, told.id), answers.map { it?.id })
        assertEquals("the chart finds the saved one", told, d.read(live(bars, at)).signals.single())
        assertTrue(d.alerts.isEmpty())
        d.reader.watch(live(bars, at)) { answers += it }
        d.hand.run()
        assertNull(answers.last())
        // Found more than one bar later it is history: saved, and nobody is told.
        val late = Desk(File(folder.root, "late.json"))
        live(bars, at).let { late.reader.watch(ReadingRequest(it.series, it.asOfMs + m15, null, it.context, live = true)) { new -> answers += new } }
        late.hand.run()
        assertNull(answers.last())
        assertEquals(1, SignalLedger(File(folder.root, "late.json")).all().size)
    }

    @Test fun `whoever waits for a look at a market always gets an answer`() {
        val hand = Hand(); val problems = ArrayList<String>(); var answers = 0
        val reader = ChartReader({ throw IllegalStateException("disk") }, {}, {}, { problems += it }, worker = hand)
        reader.watch(live(bars, 400)) { answers++ }
        hand.run()
        assertEquals(1, answers); assertEquals(1, problems.size)
    }

    @Test fun `a replay saves nothing and does not know the future`() {
        val file = File(folder.root, "signals.json")
        val at = firstSignal(bars)
        val d = Desk(file)
        val signal = d.read(live(bars, at)).signals.single()
        d.read(live(bars, bars.size))
        val saved = SignalLedger(file).all()
        fun past(count: Int) = ReadingRequest(MadeMarkets.series(bars.take(count)), bars[count - 1].openTimeEpochMs + m15)
        assertTrue("before the signal it is not there", d.read(past(at - 1)).signals.isEmpty())
        val then = d.read(past(at))
        assertEquals("its end was not known then", listOf(signal), then.signals)
        for (t in listOf(at + 1, at + 40, 500)) d.read(past(t))
        assertEquals(saved, SignalLedger(file).all())
    }

    @Test fun `demo bars are read but never saved`() {
        val at = firstSignal(bars)
        val d = Desk()
        val made = live(bars, at).let { ReadingRequest(it.series.copy(isSynthetic = true), it.asOfMs, null, it.context) }
        val r = d.read(made)
        assertTrue(r.world.synthetic); assertNotNull(r.world.idea)
        assertTrue(r.signals.isEmpty() && d.alerts.isEmpty())
    }

    @Test fun `the running bar changes only the tentative part`() {
        val d = Desk()
        val r = d.read(live(bars, 500, forming = bars[500]))
        val without = Desk().read(live(bars, 500))
        assertEquals(Certainty.TENTATIVE, r.tentative!!.certainty)
        assertNull(without.tentative)
        assertEquals(without.world.verdict, r.world.verdict); assertEquals(without.world.idea, r.world.idea); assertEquals(without.world.reasons, r.world.reasons)
        assertEquals("a signal of the running bar is not saved", without.signals.map { it.id }, r.signals.map { it.id })
    }

    @Test fun `prices that come fast do not calculate everything each time`() {
        val d = Desk()
        val first = d.read(live(bars, 500, forming = bars[500].copy(close = bars[500].open)))
        val soon = d.read(live(bars, 500, forming = bars[500]))
        assertTrue("the last guess of the same bar stays for a moment", first.tentative === soon.tentative)
        val next = d.read(live(bars, 501, forming = bars[501]))
        assertFalse("another bar has its own", first.tentative === next.tentative)
    }

    @Test fun `deleted signals are gone from the chart and from the file`() {
        val file = File(folder.root, "signals.json")
        val d = Desk(file)
        d.read(live(bars, firstSignal(bars)))
        d.reader.forget(); d.hand.run()
        assertTrue(d.shown.last().signals.isEmpty())
        assertEquals(0, d.shown.last().track.open)
        assertTrue(SignalLedger(file).all().isEmpty())
    }

    @Test fun `a fault is told and the next request is read`() {
        var broken = true
        val hand = Hand(); val problems = ArrayList<String>(); val shown = ArrayList<ChartReading>()
        val reader = ChartReader({ if (broken) throw IllegalStateException("disk") else SignalLedger(null) }, { shown += it }, {}, { problems += it }, worker = hand)
        reader.ask(live(bars, 400)); hand.run()
        assertEquals(1, problems.size); assertTrue(shown.isEmpty())
        broken = false
        reader.ask(live(bars, 401)); hand.run()
        assertEquals(1, shown.size)
    }

    @Test fun `each mode shows its part of the same reading`() {
        val d = Desk()
        val long = MadeMarkets.walk(900, seed = 3)
        val r = d.read(live(long, firstSignal(long, 420)))
        fun marks(mode: ReadingMode) = ReadingMarks.of(mode, r, m15)
        fun roles(all: List<ReadingMark>) = all.mapNotNull { when (it) { is ReadingMark.Line -> it.role; is ReadingMark.Zone -> it.role; is ReadingMark.Spot -> it.role; else -> null } }.toSet()
        assertTrue(marks(ReadingMode.OFF).isEmpty())
        val plan = setOf(MarkRole.ENTRY, MarkRole.STOP, MarkRole.TARGET, MarkRole.SIGNAL)
        for (mode in listOf(ReadingMode.SMART, ReadingMode.PRO, ReadingMode.X)) {
            val lines = marks(mode).filterIsInstance<ReadingMark.Line>().associate { it.role to it.price }
            assertTrue("$mode", roles(marks(mode)).containsAll(plan))
            assertEquals("$mode shows the plan of the saved signal", listOf(r.running!!.price, r.running!!.stop, r.running!!.target), listOf(lines[MarkRole.ENTRY], lines[MarkRole.STOP], lines[MarkRole.TARGET]))
        }
        assertTrue("Smart stays small", marks(ReadingMode.SMART).size <= 8 && roles(marks(ReadingMode.SMART)).none { it in setOf(MarkRole.POC, MarkRole.HVN, MarkRole.EVIDENCE) })
        assertTrue(roles(marks(ReadingMode.PRO)).containsAll(setOf(MarkRole.POC, MarkRole.VALUE_EDGE)) && marks(ReadingMode.PRO).any { it is ReadingMark.Strip })
        val fan = marks(ReadingMode.X).filterIsInstance<ReadingMark.Fan>().single()
        assertEquals("the scenarios begin where the bars end", r.world.closedMs, fan.fromMs)
        assertTrue(MarkRole.EVIDENCE in roles(marks(ReadingMode.X)) && marks(ReadingMode.X).none { it is ReadingMark.Strip })
        // Whoever taps a mark finds its evidence.
        for (mode in ReadingMode.entries) marks(mode).mapNotNull { it.source }.forEach { id -> assertTrue("$mode $id", id in r.evidence || r.signals.any { it.id == id }) }
    }

    @Test fun `the words name what is missing and every engine`() {
        val r = Desk().read(live(bars, 500))
        val pro = ReadingWords.facts(ReadingMode.PRO, r, { "%.2f".format(it) }, { "$it" })
        assertTrue("without single trades the large ones are unknown: $pro", pro.first { it.engine == EngineId.BIG_TRADES }.value.contains("single trades"))
        assertTrue(ReadingWords.facts(ReadingMode.X, r, { "%.2f".format(it) }, { "$it" }).any { it.name == "Regime" })
        assertTrue(ReadingWords.facts(ReadingMode.SMART, r, { "" }, { "" }).isEmpty())
        val engines = ReadingWords.engines(r)
        assertEquals((1..24).toList(), engines.map { it.first.number })
        assertTrue(engines.all { it.second.isNotBlank() })
        assertTrue(ReadingMarks.spoken(ReadingMarks.of(ReadingMode.PRO, r, m15)) { "%.2f".format(it) }.contains("POC"))
    }

    @Test fun `the page says what research knows, and nothing when it knows nothing`() {
        assertEquals(emptyList<Any>(), ReadingWords.research(Desk().read(live(bars, 500))))
        val plain = live(bars, 500)
        fun known(at: Long) = ResearchState(at, plain.market.symbol, plain.market.timeframe, 412, listOf(IdeaView("a", "A small idea", IdeaStatus.OPEN, 0.2), IdeaView("b", "A better idea", IdeaStatus.OPEN, 0.7), IdeaView("c", "An old idea", IdeaStatus.REFUTED, 0.9)),
            listOf(FormulaView("delta(close, 5)", 2, 0.05, 0.04, true)), emptyList(), listOf(LessonView("A cross of averages", "here", "It is not better than chance.", "the market is another one")), formulasTried = 240)
        fun read(at: Long) = Desk().read(ReadingRequest(plain.series, plain.asOfMs, null, ReadingContext(spreadPct = 0.0005, news = emptyList(), research = known(at)), live = true))
        val r = read(plain.asOfMs)
        val facts = ReadingWords.research(r).associate { it.name to it.value }
        assertTrue("$facts", facts.getValue("Tried here").startsWith("412 ") && facts["Most worth a test"] == "A better idea" && "+0.040" in facts.getValue("Formula that held") && "Again when the market is another one." in facts.getValue("Did not work"))
        assertEquals("the ones that failed are counted", "1 of 240 formulas held", ReadingWords.engines(r).first { it.first == EngineId.FORMULAS }.second)
        assertEquals("what was found out later is not known yet", emptyList<Any>(), ReadingWords.research(read(plain.asOfMs + 1)))
        assertEquals("research is no evidence for a side", r.world.verdict, Desk().read(plain).world.verdict)
    }

    @Test fun `the direction of the running bar is asked, not claimed`() {
        val r = Desk().read(live(bars, 500, forming = bars[500]))
        val w = r.world
        fun with(t: Verdict?) = ReadingWords.change(ChartReading(r.market, r.asOfMs, w, r.readings, t?.let { w.copy(verdict = it, certainty = Certainty.TENTATIVE) }, emptyList(), null, r.track, 0))
        assertNull(with(null)); assertNull(with(w.verdict)); assertNull(with(Verdict.WAIT))
        assertEquals("Buy?", with(Verdict.BUY).takeIf { w.verdict != Verdict.BUY } ?: "Buy?")
        assertEquals(setOf("up", "down", "sideways"), Direction.entries.map(ReadingWords::way).toSet())
    }
}
