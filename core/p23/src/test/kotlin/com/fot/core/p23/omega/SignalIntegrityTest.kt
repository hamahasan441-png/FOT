package com.fot.core.p23.omega

import com.fot.core.charts.template.ReadingMode
import com.fot.core.marketdata.VolumeSemantics
import com.fot.core.model.Direction
import com.fot.core.p23.omega.chart.ChartReader
import com.fot.core.p23.omega.chart.ChartReading
import com.fot.core.p23.omega.chart.ReadingRequest
import com.fot.core.p23.omega.chart.ReadingWords
import com.fot.core.p23.omega.engine.*
import com.fot.core.p23.omega.exam.SignalExam
import com.fot.core.p23.quant.factor.TimingStudy
import com.fot.core.p23.quant.factor.eligibleOpen
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** All candles are test fixtures. The made feed ID exercises the production ledger without a live source. */
class SignalIntegrityTest {
    @get:Rule val folder = TemporaryFolder()
    private val step = 900_000L
    private val bars = MadeMarkets.walk(320, seed = 43)
    private val series = MadeMarkets.series(bars)
    private val at = bars.last().openTimeEpochMs + step
    private val world by lazy {
        WorldModel.read(EngineInput.at(series, at), EngineRuntime()).first.copy(
            verdict = Verdict.BUY, idea = TradeIdea(Direction.LONG, 100.0, 98.0, 104.0, at)
        )
    }

    @Test fun rulesAndDemoAreIsolatedAndOldAlertsStayQuiet() {
        val file = File(folder.root, "history.json")
        val ledger = SignalLedger(file) { at }
        assertFalse((ledger.offer(world.copy(synthetic = true), step) as SignalLedger.Offer.New).alert)
        val first = ledger.offer(world, step) as SignalLedger.Offer.New
        assertTrue(first.alert)
        val next = world.copy(closedMs = at + step, asOfMs = at + step)
        assertTrue(ledger.offer(next, step, at + step) is SignalLedger.Offer.Known)
        val other = next.copy(rules = WorldModel.rules(setOf(EngineId.SWEEPS)))
        assertTrue((ledger.offer(other, step, at + step) as SignalLedger.Offer.New).alert)
        val restart = SignalLedger(file) { at + step }
        val changed = world.copy(reasons = listOf("Revised data"))
        assertEquals(first.record, (restart.offer(changed, step) as SignalLedger.Offer.Known).record)
        assertEquals(3, restart.all().map { it.id }.distinct().size)
        assertFalse((SignalLedger(null).offer(world, step, at + step) as SignalLedger.Offer.New).alert)
        assertEquals(SignalLedger.Offer.None, ledger.offer(world.copy(asOfMs = at - 1), step))
    }

    @Test fun delayedPublicationUsesTheSameLaterOpenInTheSignalBookAndTheExam() {
        val file = File(folder.root, "late.json")
        val past = bars.dropLast(1) + bars.last().copy(open = 100.0, high = 101.0, low = 99.0, close = 100.0)
        val early = past.last().copy(openTimeEpochMs = at, high = 106.0)
        val later = past.last().copy(openTimeEpochMs = at + step, low = 97.0)
        val delayed = series.copy(candles = past + early + later, publicationLagMs = 1L)
        val state = world.copy(publicationLagMs = 1)
        val ledger = SignalLedger(file) { at + 1 }
        assertEquals(SignalLedger.Offer.None, ledger.offer(state, step))
        val known = state.copy(asOfMs = at + 1)
        val record = (ledger.offer(known, step) as SignalLedger.Offer.New).record
        assertEquals(at + 1, record.knownMs)
        assertEquals(0, ledger.settle(series.symbol, series.timeframe.label, series.feedId, past + early, step))
        val reopened = SignalLedger(file) { at + 2 * step + 1 }
        assertEquals(1, reopened.settle(series.symbol, series.timeframe.label, series.feedId, delayed.candles, step))
        val closed = reopened.all().single()
        assertEquals(SignalEnd.STOP, closed.end)
        assertEquals(at + 2 * step + 1, closed.endedMs!!)
        val exam = SignalExam(delayed, 0.0)
        exam.offer(known, past.lastIndex)
        assertEquals(1, exam.score(emptyList()).reachedStop)
        assertEquals(past.size, delayed.copy(candles = past + later).eligibleOpen(past.lastIndex))
    }

    @Test fun timingStudyWaitsForPublicationAndPurgesTheLabelAtTheSplit() {
        val data = MadeMarkets.series(MadeMarkets.walk(8_000, seed = 92)).copy(publicationLagMs = 1L)
        val study = requireNotNull(TimingStudy.of(data, false))
        val t = study.bar(0)
        val open = data.eligibleOpen(t)
        assertEquals(t + 2, open)
        assertEquals(t + 1, data.copy(publicationLagMs = 0).eligibleOpen(t))
        val after = data.candles[open + TimingStudy.HORIZON].open
        assertEquals((after / data.candles[open].open - 1) * 100, study.percent(0), 0.0)
        val end = data.eligibleOpen(study.bar(study.firstEnd - 1)) + TimingStudy.HORIZON
        val later = study.bar(study.firstEnd)
        assertTrue(data.candles[end].openTimeEpochMs <= data.candles[later].openTimeEpochMs + step + 1)
    }

    @Test fun scannerCannotSettleOrPublishWhenAskedForReplayOrDemo() {
        val ledger = SignalLedger(null) { at }
        ledger.offer(world, step)
        val before = ledger.all()
        val future = bars.last().copy(openTimeEpochMs = at, high = 120.0, low = 80.0)
        val reader = ChartReader({ ledger }, {}, onProblem = { fail(it) }, worker = { it.run() })
        var replies = 0
        for (demo in listOf(false, true)) {
            val request = ReadingRequest(series.copy(candles = bars + future, isSynthetic = demo), at + step, live = demo)
            reader.watch(request) { replies++; assertNull(it) }
            reader.ask(request)
        }
        assertEquals(2, replies)
        assertEquals(before, ledger.all())
    }

    @Test fun historicalSummaryHasNoKnowledgeOfLaterSignalsOrOutcomes() {
        val ledger = SignalLedger(null) { at }
        ledger.offer(world, step)
        val future = bars.last().copy(openTimeEpochMs = at, high = 120.0, low = 80.0)
        ledger.settle(series.symbol, series.timeframe.label, series.feedId, bars + future, step)
        assertEquals(1, ledger.track().finished)
        val shown = mutableListOf<ChartReading>()
        val reader = ChartReader({ ledger }, { shown += it }, worker = { it.run() })
        reader.ask(ReadingRequest(series, at - step))
        reader.ask(ReadingRequest(series, at))
        assertEquals(listOf(0, 1), shown.map { it.track.open })
        assertTrue(shown.all { it.track.finished == 0 })
        assertNull(shown.last().signals.single().end)
    }

    @Test fun cachedReadsNoticeCorrectionsEvenWhenFirstAndLastBarsAreUnchanged() {
        val runtime = EngineRuntime()
        val mutable = bars.toMutableList()
        val x = EngineInput.at(series.copy(candles = mutable), at)
        fun delta() = runtime.read(x, setOf(EngineId.DELTA)).of(DeltaEngine)!!
        val old = delta()
        mutable[311] = mutable[311].copy(boughtVolume = 0.0)
        assertNotEquals(old, delta())
        assertEquals(EngineRuntime().read(x, setOf(EngineId.DELTA)).of(DeltaEngine), delta())
    }

    @Test fun quotedSizeAndTickCountsCannotBecomeExecutedDelta() {
        for (kind in listOf(VolumeSemantics.QUOTED, VolumeSemantics.BROKER_TICK)) {
            val s = series.copy(volumeSemantics = kind.label)
            val shown = mutableListOf<ChartReading>()
            ChartReader({ SignalLedger(null) }, { shown += it }, worker = { it.run() }).ask(ReadingRequest(s, at))
            val reading = shown.single()
            assertNull(reading.readings.of(DeltaEngine))
            assertTrue("proxy" in ReadingWords.line(ReadingMode.PRO, reading).orEmpty())
            val facts = ReadingWords.facts(ReadingMode.PRO, reading, Double::toString, Long::toString)
            assertTrue(facts.any { it.name == "Order book unavailable" })
            assertTrue(facts.any { "proxy" in it.value })
        }
    }

    @Test fun futureQuotesAndNegativePublicationLagCannotBypassTheCutoff() {
        assertNull(EngineInput.at(series, at, quoteAtMs = at + 1, spreadPct = 0.2).spreadPct)
        assertEquals(0.2, EngineInput.at(series, at, quoteAtMs = at, spreadPct = 0.2).spreadPct!!, 0.0)
        assertThrows(IllegalArgumentException::class.java) { EngineInput.at(series.copy(publicationLagMs = -1L), at) }
        assertTrue(CrossMarkets.read(EngineInput.at(series, at), listOf(series.copy(symbol = "OTHER", publicationLagMs = -1L))).isEmpty())
    }
}
