package com.fot.core.p23.omega

import com.fot.core.charts.template.ReadingMode
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.p23.omega.chart.*
import com.fot.core.p23.omega.engine.*
import org.junit.Assert.*
import org.junit.Test

/** Constructed prices, for verifying event ordering only. */
class SweepFollowThroughTest {
    private val step = 900_000L
    private val lag = 2_500L
    private val setup = MadeMarkets.closes(*(DoubleArray(50) { 100.0 } +
        doubleArrayOf(100.0, 101.0, 102.0, 103.0, 105.0, 103.0, 102.0, 101.0, 101.5, 102.0, 103.0, 103.5)))
        .toMutableList().apply { set(lastIndex, last().copy(high = 106.0)) }
    private val event = setup.last().openTimeEpochMs

    private fun after(n: Int, high: Double = 104.0, low: Double = 103.0, close: Double = 103.5) =
        Candle(event + n * step, (high + low) / 2, high, low, close, 100.0)

    private val completed = setup + after(1) + after(2, 102.8, 102.0, 102.2)
    private fun input(bars: List<Candle>, at: Long = bars.last().openTimeEpochMs + step + lag, revision: String = "fixture-v1") =
        EngineInput.at(MadeMarkets.series(bars).copy(isSynthetic = true, datasetId = revision, publicationLagMs = lag), at)

    private fun review(x: EngineInput): SweepReview =
        EngineRuntime().read(x, setOf(EngineId.SWEEPS)).of(SweepEngine)!!.reviews.single {
            it.key.pivotMs == setup[54].openTimeEpochMs && it.key.eventMs == event
        }

    @Test fun noEarlyConfirmationAndNoRevisionFromLaterBars() {
        val known = event + 3 * step + lag
        val before = review(input(completed, known - 1))
        assertEquals(SweepStage.WATCH, before.stage)
        assertNull(before.eligibleMs)
        val actual = review(input(completed))
        assertEquals(before.key, actual.key)
        assertEquals(Direction.SHORT, actual.key.side)
        assertEquals(event + step + lag, actual.watchedMs)
        assertEquals(SweepStage.CONFIRMED, actual.stage)
        assertEquals(known, actual.eligibleMs)
        assertTrue(actual.alignedGap)
        val future = after(3, 150.0, 40.0)
        assertEquals(actual, review(input(completed + future)))
        assertEquals(actual, review(input(completed.drop(2))))
        assertNotEquals(actual.key, review(input(completed, revision = "fixture-v2")).key)
    }

    @Test fun mirrorsHaveTheSameTimingAndGapEvidence() {
        val reflected = completed.map { it.copy(open = 200 - it.open, high = 200 - it.low, low = 200 - it.high, close = 200 - it.close) }
        val rising = review(input(reflected))
        assertEquals(Direction.LONG, rising.key.side)
        assertEquals(review(input(completed)).eligibleMs, rising.eligibleMs)
        assertTrue(rising.alignedGap)
    }

    @Test fun controlHasOneCandidatePerPathButOnlyOnePassesTheFilter() {
        val paths = listOf(completed, setup + after(1, 107.0, 101.5, 102.0),
            setup + (1..5).map { after(it) }, setup + after(2, 103.0, 101.5, 102.0))
        val filtered = paths.map { review(input(it)) }
        assertEquals(listOf(SweepStage.CONFIRMED, SweepStage.INVALIDATED, SweepStage.EXPIRED, SweepStage.INVALIDATED),
            filtered.map { it.stage })
        assertEquals(1, filtered.count { it.eligibleMs != null })
        assertTrue(filtered.drop(1).all { it.reason.isNotBlank() })
        assertTrue(filtered.last().reason.contains("Missing bar"))
    }

    @Test fun registeredEnginePublishesTheSameDiagnosticWithoutASecondVoteOrLiveOverlay() {
        fun read(live: Boolean): ChartReading {
            val x = input(completed)
            val shown = mutableListOf<ChartReading>()
            val reader = ChartReader({ SignalLedger(null) }, { shown += it }, worker = { it.run() })
            reader.ask(ReadingRequest(x.series.copy(isSynthetic = !live), x.asOfMs, live = live))
            return shown.single()
        }
        val replay = read(false)
        val diagnostic = review(input(completed))
        val onChart = replay.readings.of(SweepEngine)!!
        assertTrue(diagnostic in onChart.reviews)
        assertTrue(replay.readings.evidence.none { it.kind == diagnostic.key.rules })
        fun studyMarks(r: ChartReading) = ReadingMarks.of(ReadingMode.PRO, r, step)
            .filterIsInstance<ReadingMark.Spot>().filter { it.words == "Sweep confirmation study" }
        assertTrue(studyMarks(replay).any { it.atMs == diagnostic.eligibleMs && it.side == Direction.NEUTRAL })
        assertTrue(studyMarks(read(true)).isEmpty())
        assertTrue(ReadingWords.facts(ReadingMode.PRO, replay, Double::toString, Long::toString)
            .any { diagnostic.key.rules in it.value && "research only" in it.value })
    }
}
