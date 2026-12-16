package com.fot.core.autonomous

import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.RegimeClassifier
import com.fot.core.autonomous.execution.ReplaySpeed
import com.fot.core.autonomous.execution.ReplayStrategySession
import com.fot.core.autonomous.execution.SharedExecutionEngine
import com.fot.core.autonomous.execution.SharedStrategyEvaluator
import com.fot.core.autonomous.observer.TimeframeAggregator
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedKernelTest {
    private val strategy = ResearchStrategyFactory.baseTrend()

    @Test fun pointInTime_evaluation_never_sees_future_candles() {
        val candles = P22TestFixtures.series(Timeframe.H1, 200).candles
        val samples = listOf(55, 80, 120, 170, 199)
        for (i in samples) {
            val expected = SharedStrategyEvaluator.evaluateSeries(strategy, candles.take(i + 1)).last()
            val actual = SharedStrategyEvaluator.evaluateAt(strategy, candles, i)
            assertEquals("longEntry at $i", expected.longEntry, actual.longEntry)
            assertEquals("shortEntry at $i", expected.shortEntry, actual.shortEntry)
            assertEquals("exitLong at $i", expected.exitLong, actual.exitLong)
            assertEquals("invalidationLong at $i", expected.invalidationLong, actual.invalidationLong)
            assertEquals("regimePass at $i", expected.regimePass, actual.regimePass)
            assertEquals("index", i, actual.index)
            assertEquals("time", candles[i].openTimeEpochMs, actual.timeMs)

            // Change every future candle drastically; the decision at i must not move.
            val mutated = candles.mapIndexed { idx, c ->
                if (idx > i) c.copy(open = c.open * 7.0, high = c.high * 7.5, low = c.low * 6.5, close = c.close * 7.2) else c
            }
            val after = SharedStrategyEvaluator.evaluateAt(strategy, mutated, i)
            assertEquals("future perturbation must not change longEntry at $i", actual.longEntry, after.longEntry)
            assertEquals("future perturbation must not change exitLong at $i", actual.exitLong, after.exitLong)
            assertEquals("future perturbation must not change regimePass at $i", actual.regimePass, after.regimePass)
        }
    }

    @Test fun regime_classifier_is_causal() {
        val candles = P22TestFixtures.series(Timeframe.H1, 180).candles
        val full = RegimeClassifier.classifySeries(candles)
        for (k in listOf(60, 100, 179)) {
            val prefix = RegimeClassifier.classifySeries(candles.take(k + 1))
            assertEquals("regime prefix parity up to $k", full.take(k + 1), prefix)
        }
    }

    @Test fun replay_prefix_matches_shared_engine_and_has_no_future_data() {
        val series = P22TestFixtures.series(Timeframe.H1, 240)
        val candles = series.candles
        val costs = ExecutionCosts(spreadTicks = 1.0, tickSize = 0.0001, slippagePct = 0.01)
        val regimes = RegimeClassifier.classifySeries(candles)
        val config = ExecutionConfig(
            initialEquity = 100_000.0,
            costs = costs,
            startIndex = 0,
            warmUpBars = 50,
            positionManagement = PositionManagement(),
            forceCloseAtEnd = true,
            strategyId = strategy.id,
            strategyVersion = strategy.version,
        )
        val session = ReplayStrategySession(
            strategy = strategy,
            candles = candles,
            symbol = series.symbol,
            timeframeLabel = series.timeframe.label,
            timeframe = series.timeframe,
            config = config,
            templateId = "builtin.quant_flow",
            templateName = "Quant Flow",
            feedLabel = series.feedLabel,
            dataIsSynthetic = true,
        )
        assertTrue(session.seek(90))
        val snap = session.snapshot()
        assertEquals(90, snap.currentIndex)
        assertEquals("4H-style prefix mismatch", "1H", snap.timeframeLabel)

        val prefix = candles.take(91)
        val expected = SharedExecutionEngine(
            strategy = strategy,
            candles = prefix,
            symbol = series.symbol,
            timeframeLabel = "1H",
            config = config.copy(endIndex = 90, forceCloseAtEnd = false, entryRegimeByIndex = regimes.take(91)),
            timeframe = Timeframe.H1,
        ).run()
        assertEquals("trades in replay prefix must equal the shared kernel prefix run", expected.trades, snap.trades)
        assertEquals("open position must equal prefix run snapshot", expected.openPosition, snap.openPosition)
        assertEquals("annotations must equal prefix run annotations", expected.annotations, snap.annotations)
        assertEquals("equity curve must equal prefix run", expected.equityCurve, snap.equityCurve)
        assertTrue("all annotations must be at or before the current bar", snap.annotations.all { it.index <= 90 })
        assertTrue("all trades must exit at or before the current bar", snap.trades.all { it.exitIndex <= 90 })
        assertTrue("all open-position fills must be at or before the current bar", snap.openPosition == null || snap.trades.all { it.entryIndex <= 90 })

        // Trade explanations cover every closed trade and include fill explanations.
        val explanations = session.tradeExplanations()
        assertEquals(snap.trades.size, explanations.size)
        for (ex in explanations) {
            assertTrue(ex.tradeId.isNotBlank())
            assertTrue(ex.steps.size >= 4)
            assertTrue(ex.fillExplanations.isNotEmpty())
            assertTrue(ex.intrabarAssumption.contains("OHLC"))
        }

        // No look-ahead: changing every future candle after bar 90 must not alter the snapshot at bar 90.
        val mutatedFuture = candles.mapIndexed { idx, c ->
            if (idx > 90) c.copy(open = c.open * 3.1, high = c.high * 3.3, low = c.low * 2.9, close = c.close * 3.2) else c
        }
        val session2 = ReplayStrategySession(
            strategy = strategy,
            candles = mutatedFuture,
            symbol = series.symbol,
            timeframeLabel = "1H",
            timeframe = Timeframe.H1,
            config = config,
            templateId = "builtin.quant_flow",
            templateName = "Quant Flow",
            feedLabel = series.feedLabel,
            dataIsSynthetic = true,
        )
        assertTrue(session2.seek(90))
        val snap2 = session2.snapshot()
        assertEquals("future perturbation must not change replay trades", snap.trades, snap2.trades)
        assertEquals("future perturbation must not change replay open position", snap.openPosition, snap2.openPosition)
        assertEquals("future perturbation must not change replay annotations", snap.annotations, snap2.annotations)
        assertEquals("future perturbation must not change replay equity", snap.currentEquity, snap2.currentEquity, 0.0)
        assertEquals(snap.signalAtCurrentBar, snap2.signalAtCurrentBar)
    }

    @Test fun replay_controls_step_pause_seek_and_speed_are_presentational() {
        val series = P22TestFixtures.series(Timeframe.H1, 160)
        val session = ReplayStrategySession(
            strategy = strategy,
            candles = series.candles,
            symbol = series.symbol,
            timeframeLabel = "1H",
            timeframe = Timeframe.H1,
            config = ExecutionConfig(warmUpBars = 50, forceCloseAtEnd = true, strategyId = strategy.id, strategyVersion = strategy.version),
            feedLabel = series.feedLabel,
        )
        assertTrue(session.isPaused)
        val start = session.snapshot()
        assertNotNull(start.signalAtCurrentBar)
        assertTrue(start.lookAheadGuard)
        assertTrue(start.pointInTimeData)

        val before = session.snapshot()
        assertTrue(session.advanceIfPlaying().not())
        assertEquals(before.currentIndex, session.snapshot().currentIndex)
        session.start()
        assertFalse(session.isPaused)
        assertTrue(session.advanceIfPlaying())
        val afterStep = session.snapshot()
        assertEquals(before.currentIndex + 1, afterStep.currentIndex)
        assertTrue(session.stepBackward())
        val back = session.snapshot()
        assertEquals(before.currentIndex, back.currentIndex)
        assertEquals("stepping back must reproduce the exact same causal snapshot", before.trades, back.trades)
        assertEquals(before.annotations, back.annotations)
        assertEquals(before.currentEquity, back.currentEquity, 0.0)

        session.setSpeed(ReplaySpeed.FAST)
        assertEquals(ReplaySpeed.FAST, session.snapshot().speed)
        session.setSpeed(4.0)
        assertEquals(ReplaySpeed.FASTER, session.snapshot().speed)
        session.pause()
        assertFalse(session.advanceIfPlaying())
        session.seekToEnd()
        val end = session.snapshot()
        assertTrue(end.isAtEnd)
        assertTrue(end.trades.all { it.exitIndex <= end.currentIndex })
        assertFalse(session.stepForward())
        session.seekToStart()
        assertEquals(end.minIndex, session.snapshot().currentIndex)
        assertFalse(session.seek(-1))
        assertFalse(session.seek(10_000))
    }

    @Test fun timeframe_aggregation_uses_completed_buckets_only() {
        val source = P22TestFixtures.series(Timeframe.H1, 96).candles
        val h4 = TimeframeAggregator.aggregate(source, Timeframe.H1, Timeframe.H4)
        assertEquals(24, h4.size)
        for (k in 0 until 24) {
            val group = source.subList(k * 4, k * 4 + 4)
            val bar = h4[k]
            assertEquals(group.first().openTimeEpochMs, bar.openTimeEpochMs)
            assertEquals(group.first().open, bar.open, 1e-12)
            assertEquals(group.last().close, bar.close, 1e-12)
            assertEquals(group.maxOf { it.high }, bar.high, 1e-12)
            assertEquals(group.minOf { it.low }, bar.low, 1e-12)
            assertEquals(group.sumOf { it.volume }, bar.volume, 1e-9)
        }
        // An incomplete final H4 bucket is not emitted: 42 H1 bars -> 10 completed buckets, same as the first 10 of full aggregation.
        val partial = TimeframeAggregator.aggregate(source.take(42), Timeframe.H1, Timeframe.H4)
        assertEquals(10, partial.size)
        assertEquals(h4.take(10), partial)
        assertTrue(TimeframeAggregator.aggregate(source, Timeframe.H4, Timeframe.H1).isEmpty())
    }
}
