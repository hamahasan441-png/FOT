package com.fot.core.autonomous

import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.ReplayStrategySession
import com.fot.core.autonomous.execution.SharedExecutionEngine
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.autonomous.paper.PaperRiskPolicy
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.core.model.Candle
import com.fot.core.model.FuturesState
import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossEngineParityTest {
    private fun partialExitCandles(): List<Candle> = listOf(
        P22TestFixtures.candle(0, 100.0, 101.0, 99.0, 100.0),
        P22TestFixtures.candle(1, 100.0, 101.0, 99.0, 100.0),
        P22TestFixtures.candle(2, 100.0, 101.0, 99.0, 100.0),
        P22TestFixtures.candle(3, 100.0, 101.0, 99.0, 100.0),
        P22TestFixtures.candle(4, 100.0, 101.0, 99.0, 100.0),
        P22TestFixtures.candle(5, 100.0, 107.0, 100.0, 106.0),
        P22TestFixtures.candle(6, 106.0, 106.5, 105.5, 106.0),
        P22TestFixtures.candle(7, 106.0, 112.0, 106.0, 111.5),
        P22TestFixtures.candle(8, 111.0, 111.5, 105.5, 105.5),
    )

    private fun series(candles: List<Candle>): MarketSeries = MarketSeries(
        symbol = "EURUSD",
        timeframe = Timeframe.H1,
        candles = candles,
        feedId = "synthetic-demo-fixture",
        feedLabel = "Synthetic demo feed",
        isSynthetic = true,
    )

    private fun assertSameEconomics(label: String, expected: SimulatedTrade, actual: SimulatedTrade) {
        assertEquals("$label direction", expected.direction, actual.direction)
        assertEquals("$label entrySignalIndex", expected.entrySignalIndex, actual.entrySignalIndex)
        assertEquals("$label entryIndex", expected.entryIndex, actual.entryIndex)
        assertEquals("$label exitIndex", expected.exitIndex, actual.exitIndex)
        assertEquals("$label entryPrice", expected.entryPrice, actual.entryPrice, 1e-9)
        assertEquals("$label exitPrice", expected.exitPrice, actual.exitPrice, 1e-9)
        assertEquals("$label initialStopPrice", expected.initialStopPrice, actual.initialStopPrice, 1e-9)
        assertEquals("$label finalStopPrice", expected.finalStopPrice, actual.finalStopPrice, 1e-9)
        assertEquals("$label targetPrice", expected.targetPrice, actual.targetPrice, 1e-9)
        assertEquals("$label quantity", expected.quantity, actual.quantity, 1e-6)
        assertEquals("$label riskPerUnit", expected.riskPerUnit, actual.riskPerUnit, 1e-9)
        assertEquals("$label initialRiskAmount", expected.initialRiskAmount, actual.initialRiskAmount, 1e-6)
        assertEquals("$label grossPnl", expected.grossPnl, actual.grossPnl, 1e-6)
        assertEquals("$label commission", expected.commission, actual.commission, 1e-6)
        assertEquals("$label spreadCost", expected.spreadCost, actual.spreadCost, 1e-6)
        assertEquals("$label slippageCost", expected.slippageCost, actual.slippageCost, 1e-6)
        assertEquals("$label swapCost", expected.swapCost, actual.swapCost, 1e-6)
        assertEquals("$label netPnl", expected.netPnl, actual.netPnl, 1e-6)
        assertEquals("$label rMultiple", expected.rMultiple, actual.rMultiple, 1e-9)
        assertEquals("$label exitReason", expected.exitReason, actual.exitReason)
        assertEquals("$label ambiguousIntrabar", expected.ambiguousIntrabar, actual.ambiguousIntrabar)
        assertEquals("$label durationBars", expected.durationBars, actual.durationBars)
        assertEquals("$label entryRegime", expected.entryRegime, actual.entryRegime)
        assertEquals("$label partialExited", expected.partialExited, actual.partialExited)
        assertEquals("$label syntheticResearchOnly", expected.syntheticResearchOnly, actual.syntheticResearchOnly)
    }

    @Test fun backtest_replay_and_paper_agree_on_closed_trade_economics() {
        val candles = partialExitCandles()
        val strategy = P22TestFixtures.simpleStrategy()
        val costs = P22TestFixtures.zeroCosts()
        val pm = PositionManagement(partialExitAtR = 1.0, partialExitFraction = 0.5, breakevenAtR = 1.0)

        val backtest = BacktestLabEngine.run(
            BacktestLabRequest(
                strategy = strategy,
                series = series(candles),
                initialEquity = 100_000.0,
                costs = costs,
                warmUpBars = 0,
                startIndex = 0,
                positionManagement = pm,
                generatedAtEpochMs = P22TestFixtures.BASE_TIME,
            ),
        )
        assertEquals(1, backtest.trades.size)
        val btTrade = backtest.trades.first()
        assertEquals("STOP_LOSS", btTrade.exitReason)
        assertTrue(btTrade.partialExited)
        assertEquals(500.0, btTrade.netPnl, 1e-6)
        assertEquals(0.5, btTrade.rMultiple, 1e-6)

        val replay = ReplayStrategySession(
            strategy = strategy,
            candles = candles,
            symbol = "EURUSD",
            timeframeLabel = "1H",
            timeframe = Timeframe.H1,
            config = ExecutionConfig(
                initialEquity = 100_000.0,
                costs = costs,
                startIndex = 0,
                warmUpBars = 0,
                positionManagement = pm,
                forceCloseAtEnd = false,
                strategyId = strategy.id,
                strategyVersion = strategy.version,
            ),
        )
        replay.seekToEnd()
        val replaySnap = replay.snapshot()
        assertEquals(1, replaySnap.trades.size)
        assertSameEconomics("replay vs backtest", btTrade, replaySnap.trades.first())
        assertEquals(btTrade.netPnl, replaySnap.currentEquity - 100_000.0, 1e-6)

        val paper = PaperTradingEngine(
            strategy = strategy,
            candles = candles,
            symbol = "EURUSD",
            timeframeLabel = "1H",
            timeframe = Timeframe.H1,
            initialEquity = 100_000.0,
            costs = costs,
            positionManagement = pm,
            riskPolicy = PaperRiskPolicy(),
            feedLabel = "Synthetic demo feed",
            dataIsSynthetic = true,
        )
        paper.runToEnd()
        val closed = paper.closedTradesSnapshot()
        assertEquals(1, closed.size)
        assertSameEconomics("paper vs backtest", btTrade, closed.first().trade)
        assertEquals(btTrade.netPnl, paper.summary().realizedPnl, 1e-6)
        assertEquals(btTrade.netPnl, paper.summary().equity - 100_000.0, 1e-6)
    }

    @Test fun backtest_and_paper_agree_when_trading_costs_money() {
        val candles = partialExitCandles()
        val strategy = P22TestFixtures.simpleStrategy()
        val costs = P22TestFixtures.zeroCosts().copy(spreadTicks = 100.0, tickSize = 0.001, slippagePct = 0.05, commissionPerTrade = 2.0, swapPerBar = 0.001)
        val pm = PositionManagement(partialExitAtR = 1.0, partialExitFraction = 0.5, breakevenAtR = 1.0)
        val config = ExecutionConfig(initialEquity = 100_000.0, costs = costs, startIndex = 0, warmUpBars = 0, positionManagement = pm, forceCloseAtEnd = false, strategyId = strategy.id, strategyVersion = strategy.version)
        val backtest = SharedExecutionEngine(strategy, candles, "EURUSD", "1H", config, Timeframe.H1).run()
        val paper = PaperTradingEngine(strategy, candles, "EURUSD", "1H", Timeframe.H1, initialEquity = 100_000.0, costs = costs, positionManagement = pm, riskPolicy = PaperRiskPolicy())
        paper.runToEnd()
        assertSameEconomics("with costs", backtest.trades.single(), paper.closedTradesSnapshot().single().trade)
        val curve = paper.snapshot().equityCurve.map { it.equity }
        assertEquals(backtest.equityCurve.size, curve.size)
        backtest.equityCurve.zip(curve).forEachIndexed { i, (a, b) -> assertEquals("equity at bar $i", a, b, 1e-6) }
    }

    /** Bought at the open of bar 6 for 106 with 5.3 at risk. Half is sold inside bar 7, and the rest inside bar 8. */
    @Test fun backtest_and_paper_charge_the_same_funding() {
        val rates = mapOf(5 to FuturesState(0.02, 0.02), 6 to FuturesState(-0.0001, 0.001), 7 to FuturesState(0.0005, -0.0002), 8 to FuturesState(-0.01, 0.01))
        val candles = partialExitCandles().mapIndexed { i, c -> c.copy(futures = rates[i] ?: FuturesState(0.0, 0.0)) }
        val strategy = P22TestFixtures.simpleStrategy()
        val pm = PositionManagement(partialExitAtR = 1.0, partialExitFraction = 0.5, breakevenAtR = 1.0)
        val config = ExecutionConfig(initialEquity = 100_000.0, costs = P22TestFixtures.zeroCosts(), startIndex = 0, warmUpBars = 0, positionManagement = pm, forceCloseAtEnd = false, strategyId = strategy.id, strategyVersion = strategy.version)
        val backtest = SharedExecutionEngine(strategy, candles, "BTCUSDT", "1H", config, Timeframe.H1).run()
        val paper = PaperTradingEngine(strategy, candles, "BTCUSDT", "1H", Timeframe.H1, initialEquity = 100_000.0, costs = P22TestFixtures.zeroCosts(), positionManagement = pm, riskPolicy = PaperRiskPolicy())
        paper.runToEnd()
        val trade = backtest.trades.single()
        val units = 1_000 / 5.3
        // Bar 5 ends before the entry. Bar 6 gives something back at its close, because the trade is still open then. Bar 7 takes for all units
        // inside and gives to the half that is left. In bar 8 nobody knows whether the trade was still open when a long received something.
        assertEquals(units * 106 * (0.001 - 0.0001) + units * 111.5 * 0.0005 - units / 2 * 111.5 * 0.0002, trade.swapCost, 1e-9)
        assertSameEconomics("with funding", trade, paper.closedTradesSnapshot().single().trade)
        backtest.equityCurve.zip(paper.snapshot().equityCurve.map { it.equity }).forEachIndexed { i, (a, b) -> assertEquals("equity at bar $i", a, b, 1e-6) }
        assertEquals("one entry for every close at which something was paid", 2, paper.snapshot().audit.count { it.category == "FUNDING" })
    }

    @Test fun replay_step_seek_and_prefix_match_backtest_prefix() {
        val candles = partialExitCandles()
        val strategy = P22TestFixtures.simpleStrategy()
        val costs = P22TestFixtures.realisticCosts()
        val pm = PositionManagement(partialExitAtR = 1.0, partialExitFraction = 0.5, breakevenAtR = 1.0)
        val config = ExecutionConfig(
            initialEquity = 100_000.0,
            costs = costs,
            startIndex = 0,
            warmUpBars = 0,
            positionManagement = pm,
            forceCloseAtEnd = false,
            strategyId = strategy.id,
            strategyVersion = strategy.version,
        )
        val full = ReplayStrategySession(strategy, candles, "EURUSD", "1H", Timeframe.H1, config)
        full.seekToEnd()
        val endSnap = full.snapshot()
        assertTrue(full.stepBackward())
        assertEquals(7, full.snapshot().currentIndex)
        val at7 = full.snapshot()

        val truncated = ReplayStrategySession(strategy, candles.take(8), "EURUSD", "1H", Timeframe.H1, config)
        truncated.seekToEnd()
        val truncatedSnap = truncated.snapshot()
        assertEquals(7, truncatedSnap.currentIndex)
        assertEquals(truncatedSnap.trades, at7.trades)
        assertEquals(truncatedSnap.annotations, at7.annotations)
        assertEquals(truncatedSnap.equityCurve, at7.equityCurve)
        assertEquals(truncatedSnap.openPosition, at7.openPosition)

        // The replay prefix must match the shared kernel on the same 8-bar prefix (no future bars, no forced close).
        val sharedPrefix = com.fot.core.autonomous.execution.SharedExecutionEngine(
            strategy = strategy,
            candles = candles.take(8),
            symbol = "EURUSD",
            timeframeLabel = "1H",
            config = config,
            timeframe = Timeframe.H1,
        ).run()
        assertEquals(sharedPrefix.trades, at7.trades)
        assertEquals(sharedPrefix.equityCurve, at7.equityCurve)
        assertEquals(sharedPrefix.openPosition, at7.openPosition)

        // Backtest Lab on the full series (where the trade closes before the end) must match the replay end state.
        val backtestFull = BacktestLabEngine.run(
            BacktestLabRequest(
                strategy = strategy,
                series = series(candles),
                initialEquity = 100_000.0,
                costs = costs,
                warmUpBars = 0,
                startIndex = 0,
                positionManagement = pm,
                generatedAtEpochMs = P22TestFixtures.BASE_TIME,
            ),
        )
        assertEquals(backtestFull.trades, endSnap.trades)
        assertEquals(backtestFull.equityCurve, endSnap.equityCurve)

        assertTrue(full.stepForward())
        assertEquals(endSnap.trades, full.snapshot().trades)
        assertTrue(full.seek(7))
        assertEquals(at7.trades, full.snapshot().trades)
        full.seekToEnd()
        assertEquals(endSnap.trades, full.snapshot().trades)
    }

    @Test fun paper_engine_is_point_in_time_and_ignores_future_candle_changes() {
        val original = partialExitCandles()
        val mutated = original.toMutableList().also {
            it[8] = P22TestFixtures.candle(8, 111.0, 200.0, 50.0, 60.0)
        }
        val strategy = P22TestFixtures.simpleStrategy()
        val costs = P22TestFixtures.realisticCosts()
        val pm = PositionManagement(partialExitAtR = 1.0, partialExitFraction = 0.5, breakevenAtR = 1.0)
        val e1 = PaperTradingEngine(strategy, original, "EURUSD", "1H", Timeframe.H1, initialEquity = 100_000.0, costs = costs, positionManagement = pm, riskPolicy = PaperRiskPolicy(), dataIsSynthetic = true)
        val e2 = PaperTradingEngine(strategy, mutated, "EURUSD", "1H", Timeframe.H1, initialEquity = 100_000.0, costs = costs, positionManagement = pm, riskPolicy = PaperRiskPolicy(), dataIsSynthetic = true)
        repeat(8) {
            assertNotNull(e1.stepNext())
            assertNotNull(e2.stepNext())
        }
        assertEquals(e1.decisionsSnapshot(), e2.decisionsSnapshot())
        assertEquals(e1.ordersSnapshot(), e2.ordersSnapshot())
        assertEquals(e1.fillsSnapshot(), e2.fillsSnapshot())
        assertEquals(e1.equityCurveSnapshot(), e2.equityCurveSnapshot())
        assertEquals(e1.snapshot().position, e2.snapshot().position)
    }

    @Test fun replay_never_sees_future_candles() {
        val original = partialExitCandles()
        val mutated = original.toMutableList().also {
            it[8] = P22TestFixtures.candle(8, 111.0, 200.0, 50.0, 60.0)
        }
        val strategy = P22TestFixtures.simpleStrategy()
        val config = ExecutionConfig(initialEquity = 100_000.0, costs = P22TestFixtures.realisticCosts(), warmUpBars = 0, startIndex = 0, forceCloseAtEnd = false, strategyId = strategy.id, strategyVersion = strategy.version)
        val a = ReplayStrategySession(strategy, original, "EURUSD", "1H", Timeframe.H1, config)
        val b = ReplayStrategySession(strategy, mutated, "EURUSD", "1H", Timeframe.H1, config)
        a.seek(7)
        b.seek(7)
        val sa = a.snapshot()
        val sb = b.snapshot()
        assertEquals(sa.trades, sb.trades)
        assertEquals(sa.annotations, sb.annotations)
        assertEquals(sa.equityCurve, sb.equityCurve)
        assertEquals(sa.openPosition, sb.openPosition)
        assertEquals(sa.signalAtCurrentBar, sb.signalAtCurrentBar)
    }
}
