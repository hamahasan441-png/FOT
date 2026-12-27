package com.fot.feature.autonomous

import com.fot.core.autonomous.execution.ExecutionFill
import com.fot.core.autonomous.execution.SimulatedTrade
import com.fot.core.model.Direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LabReplayAnalysisTest {
    @Test fun firstBarLossAndEarlyDrawdownsUseOnlyTheCapitalSeenSoFar() {
        val history = listOf(90.0, 120.0, 96.0, 132.0, 1.0, 500.0)
        val full = ReplayCapital(100.0, history)
        assertEquals(-10.0, full.returnPct(0), 1e-8)
        assertEquals(10.0, full.drawdownPct(0), 1e-8)
        assertEquals(20.0, full.drawdownPct(2), 1e-8)
        assertEquals(0.0, full.drawdownPct(3), 1e-8)
        assertEquals(20.0, full.maxDrawdownPct(3), 1e-8)
        for (i in history.indices) {
            val prefix = ReplayCapital(100.0, history.take(i + 1))
            assertEquals(prefix.returnPct(i), full.returnPct(i), 0.0)
            assertEquals(prefix.maxDrawdownPct(i), full.maxDrawdownPct(i), 0.0)
            assertEquals(prefix.drawdownPct(i), full.drawdownPct(i), 0.0)
        }
    }

    @Test fun hitTestingMatchesPaddedAndPannedCandles() {
        assertEquals(0, replayHit(0..0, 0.04f))
        assertNull(replayHit(0..1, 0.2f))
        assertNull(replayHit(4..15, -0.01f))
        assertNull(replayHit(4..15, Float.NaN))
        assertEquals(13, replayHit(7..18, 0.5f))
        assertEquals(180, replayHit(125..180, 1f))
    }

    @Test fun eventNavigationSkipsTiesAndHasStableBoundaries() {
        val events = eventBars(longArrayOf(10, 20, 30, 40, 50), listOf(40, 20, 19, 40, 53))
        assertEquals(listOf(1, 3), events)
        assertEquals(3, jumpEvent(events, 1, 4, true))
        assertEquals(1, jumpEvent(events, 3, 4, false))
        assertEquals(1, jumpEvent(events, 2, 4, false))
        assertEquals(3, jumpEvent(events, 2, 4, true))
        assertEquals(0, jumpEvent(events, 1, 4, false))
        assertEquals(4, jumpEvent(emptyList(), 2, 4, true))
    }

    @Test fun frameTimeDeterminesPlaybackEvenWhenFramesAreDropped() {
        assertEquals(7, ReplaySpeed.NORMAL.position(7, 399_999_999, 100))
        assertEquals(8, ReplaySpeed.NORMAL.position(7, 400_000_000, 100))
        assertEquals(11, ReplaySpeed.HUNDRED.position(7, 16_666_666, 100))
        assertEquals(100, ReplaySpeed.HUNDRED.position(7, 1_000_000_000, 100))
        assertEquals(ReplaySpeed.HALF, ReplaySpeed.HUNDRED.next())
    }

    @Test fun inspectorHidesTradeOutcomesUntilTheExitBarIncludingWhenRewinding() {
        val trade = SimulatedTrade(
            id = "1", symbol = "TEST", timeframeLabel = "1m", strategyId = "demo", strategyVersion = "1",
            direction = Direction.LONG, entrySignalIndex = 0, entryIndex = 1, exitIndex = 3,
            entryTimeMs = 60_000, exitTimeMs = 180_000, entryPrice = 100.0, exitPrice = 110.0,
            initialStopPrice = 95.0, finalStopPrice = 105.0, targetPrice = 110.0, quantity = 1.0,
            riskPerUnit = 5.0, initialRiskAmount = 5.0, grossPnl = 10.0, commission = 0.5,
            spreadCost = 0.5, slippageCost = 1.0, swapCost = 0.0, netPnl = 8.0, rMultiple = 1.6,
            exitReason = "TARGET", ambiguousIntrabar = true, intrabarAssumption = "stop first",
            maeR = null, mfeR = null, durationBars = 2, entryRegime = "", partialExited = false, fills = emptyList(),
        )
        val partial = trade.copy(entryPrice = 102.0, quantity = 2.0, initialRiskAmount = 10.0, fills = listOf(
            ExecutionFill(1, 60_000, 100.0, 1.0, "ENTRY", 0.0, 0.0, 0.0, "initial"),
            ExecutionFill(2, 120_000, 104.0, 1.0, "ENTRY", 0.0, 0.0, 0.0, "remainder"),
        ))
        assertNull(partial.entryAt(59_999))
        assertEquals(ReplayEntry(100.0, 1.0, 5.0), partial.entryAt(60_000))
        assertEquals(ReplayEntry(102.0, 2.0, 10.0), partial.entryAt(120_000))
        assertEquals(trade.inspection(60_000), partial.inspection(60_000))
        assertTrue(trade.inspection(59_999).isEmpty())
        val open = trade.inspection(60_000).toMap()
        assertEquals("Open", open["Status"])
        assertEquals("95.0", open["Initial stop"])
        assertNull(open["Net P&L"])
        assertNull(open["Exit reason"])
        assertNull(open["Intrabar assumption"])
        val closed = trade.inspection(180_000).toMap()
        assertEquals("TARGET", closed["Exit reason"])
        assertEquals("2.00", closed["Total costs"])
        assertEquals("+8.00", closed["Net P&L"])
        assertEquals("stop first", closed["Intrabar assumption"])
        assertEquals(open, trade.inspection(179_999).toMap())
        assertEquals(open, trade.copy(exitPrice = 1.0, netPnl = -100.0, exitReason = "STOP").inspection(60_000).toMap())
    }
}
