package com.fot.core.p23

import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.autonomous.stats.TrialMarket
import com.fot.core.autonomous.stats.TrialRegistry
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.p23.v4.protocol.ShownTrials
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ShownTrialsTest {
    @get:Rule val folder = TemporaryFolder()
    private fun series(bars: Int = 100, synthetic: Boolean = false) =
        MarketSeries("COIN", Timeframe.H1, List(bars) { Candle(1_600_000_000_000L + it * 3_600_000L, 1.0, 2.0, 0.5, 1.5, 1.0) }, isSynthetic = synthetic)
    private val base = ResearchStrategyFactory.baseTrend()
    private val other = ResearchStrategyFactory.structureMomentumCandidate()

    @Test fun aLaterTestOfAnyStrategyCorrectsForWhatTheOwnerSaw() {
        val file = folder.root.resolve("trials.jsonl")
        val trials = TrialRegistry(file) { 1L }
        assertNull(ShownTrials.count(trials, series(), listOf(base, other)))
        assertNull("a longer chart shows the same two strategies", ShownTrials.count(trials, series(120), listOf(base, other)))
        fun later(instrument: String) = TrialRegistry(file).count("some.other.family", "h1", TrialMarket(instrument, "4H", 1_600_000_000_000L, 1_600_100_000_000L)).trials
        assertEquals(2, later("COIN"))
        assertEquals("another market has other prices", 0, later("METAL"))
    }

    @Test fun inventedPricesDoNotCountAndAFailureIsSaid() {
        val file = folder.root.resolve("trials.jsonl")
        assertNull(ShownTrials.count(TrialRegistry(file), series(synthetic = true), listOf(base)))
        assertTrue(!file.exists())
        assertNull("this session stores no research", ShownTrials.count(null, series(), listOf(base)))
        file.writeText("damaged")
        assertTrue(ShownTrials.count(TrialRegistry(file), series(), listOf(base))!!.contains("could not be counted"))
        assertEquals("the damaged file stays as it is", "damaged", file.readText())
    }
}
