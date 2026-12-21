package com.fot.app

import com.fot.core.autonomous.execution.ExecutionFill
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.charts.overlay.TradeMarkerKind
import com.fot.core.charts.overlay.TradeOutcome
import com.fot.core.charts.overlay.TradeOverlaySpec
import com.fot.core.charts.overlay.TradeSource
import com.fot.core.model.Direction
import com.fot.core.strategy.backtest.TradeRecord
import com.fot.feature.workspace.terminal.TradeOverlayAdapters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** V5 C03: one trade looks identical in the backtest, replay and paper views (shared overlay spec). */
class C03TradeOverlayParityTest {
    private val backtest = TradeRecord(
        entrySignalIndex = 9, entryIndex = 10, exitIndex = 20, direction = Direction.LONG,
        entryTimeMs = 10_000L, exitTimeMs = 20_000L, entryPrice = 100.0, exitPrice = 106.0, stopPrice = 97.0, targetPrice = 106.0,
        quantity = 1.0, riskAmount = 3.0, grossPnl = 6.0, commission = 0.0, netPnl = 6.0, rMultiple = 2.0, exitReason = "TAKE_PROFIT",
    )

    private fun simulated(fills: List<ExecutionFill> = emptyList(), finalStop: Double = 97.0) = SimulatedTrade(
        id = "sim-1", symbol = "XAUUSD", timeframeLabel = "15m", strategyId = "s", strategyVersion = "1", direction = Direction.LONG,
        entrySignalIndex = 9, entryIndex = 10, exitIndex = 20, entryTimeMs = 10_000L, exitTimeMs = 20_000L, entryPrice = 100.0, exitPrice = 106.0,
        initialStopPrice = 97.0, finalStopPrice = finalStop, targetPrice = 106.0, quantity = 1.0, riskPerUnit = 3.0, initialRiskAmount = 3.0,
        grossPnl = 6.0, commission = 0.0, spreadCost = 0.0, slippageCost = 0.0, swapCost = 0.0, netPnl = 6.0, rMultiple = 2.0,
        exitReason = "TAKE_PROFIT", ambiguousIntrabar = false, intrabarAssumption = "", maeR = null, mfeR = null, durationBars = 10,
        entryRegime = "", partialExited = fills.isNotEmpty(), fills = fills,
    )

    @Test
    fun backtestReplayAndPaperProduceTheSameGlyphsAndColours() {
        val fromBacktest = TradeOverlayAdapters.fromBacktest(backtest)
        val fromReplay = TradeOverlayAdapters.fromSimulated(simulated(), TradeSource.REPLAY)
        val fromPaper = TradeOverlayAdapters.fromSimulated(simulated(), TradeSource.PAPER)
        assertEquals(TradeOutcome.WIN, fromBacktest.outcome)
        val sig = TradeOverlaySpec.signature(fromBacktest)
        assertEquals(sig, TradeOverlaySpec.signature(fromReplay))
        assertEquals(sig, TradeOverlaySpec.signature(fromPaper))
        assertEquals(TradeSource.BACKTEST, fromBacktest.source)
        assertEquals(TradeSource.PAPER, fromPaper.source)
    }

    @Test
    fun partialExitsAndAMovedStopAreDrawnFromEngineOutputOnly() {
        val partial = ExecutionFill(index = 15, timeMs = 15_000L, price = 103.0, quantity = 0.5, side = "SELL", commission = 0.0, spreadCost = 0.0, slippageCost = 0.0, reason = TradeOverlayAdapters.PARTIAL_EXIT_REASON)
        val overlay = TradeOverlayAdapters.fromSimulated(simulated(listOf(partial), finalStop = 100.0), TradeSource.REPLAY)
        val kinds = TradeOverlaySpec.markers(overlay).map { it.kind }
        assertTrue(TradeMarkerKind.PARTIAL_EXIT in kinds)
        assertTrue(TradeMarkerKind.TRAILING_STOP in kinds)
        assertEquals(100.0, overlay.stopHistory.single().price, 0.0)
        assertEquals(15_000L, overlay.stopHistory.single().timeMs)
    }
}
