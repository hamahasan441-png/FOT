package com.fot.core.autonomous

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.paper.PaperBarStore
import com.fot.core.autonomous.paper.PaperEngineSnapshot
import com.fot.core.autonomous.paper.PaperOrderState
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.core.marketdata.SeriesKey
import com.fot.core.model.Candle
import com.fot.core.model.InstrumentId
import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.sin

/** Paper sessions that go on with bars that arrive one by one. */
class PaperOpenSessionTest {
    @get:Rule val temp = TemporaryFolder()

    private val candles: List<Candle> = (0 until 400).map { i ->
        fun price(k: Int) = 100.0 + 8 * sin(k / 9.0) + 5 * sin(k / 31.0)
        val open = price(i)
        val close = price(i + 1)
        P22TestFixtures.candle(i, open, maxOf(open, close) + 0.3, minOf(open, close) - 0.3, close)
    }
    private val costs = ExecutionCosts(spreadTicks = 1.0, tickSize = 0.01, slippagePct = 0.02, commissionPct = 0.1)

    private fun engine(bars: List<Candle>, open: Boolean, start: Int = 0, saved: PaperEngineSnapshot? = null) = PaperTradingEngine(
        strategy = P22TestFixtures.simpleStrategy(), candles = bars, symbol = "BTCUSDT", timeframeLabel = "1H", timeframe = Timeframe.H1,
        costs = costs, startIndex = start, dataIsSynthetic = false, restored = saved, openEnded = open,
    )

    @Test fun barsThatArriveOneByOneGiveTheResultOfTheWholeSeries() {
        val whole = engine(candles, open = false).apply { runToEnd() }
        val live = engine(candles.take(50), open = true)
        live.runToEnd()
        assertTrue(live.caughtUp)
        for (bar in candles.drop(50)) {
            assertEquals(listOf(bar), live.append(listOf(bar)))
            assertEquals(1, live.runToEnd())
        }
        assertTrue(whole.closedTradesSnapshot().size >= 3)
        assertEquals(whole.closedTradesSnapshot(), live.closedTradesSnapshot())
        assertEquals(whole.equityCurveSnapshot(), live.equityCurveSnapshot())
        assertTrue(live.append(candles).isEmpty())
    }

    @Test fun anEntryDecidedOnTheNewestBarWaitsForTheNextOne() {
        val signal = P22TestFixtures.candle(1, 100.0, 106.5, 99.5, 106.0)
        val live = engine(listOf(P22TestFixtures.candle(0, 100.0, 100.5, 99.5, 100.0), signal), open = true)
        live.runToEnd()
        assertEquals(PaperOrderState.PENDING, live.ordersSnapshot().single().state)
        assertTrue(live.fillsSnapshot().isEmpty())
        live.append(listOf(P22TestFixtures.candle(2, 107.0, 108.0, 106.5, 107.5)))
        live.runToEnd()
        val fill = live.fillsSnapshot().single()
        assertEquals(2, fill.barIndex)
        assertTrue(fill.price > 107.0)
        assertEquals(0.001 * fill.price * fill.quantity, fill.commission, 1e-9)

        val closed = engine(listOf(P22TestFixtures.candle(0, 100.0, 100.5, 99.5, 100.0), signal), open = false).apply { runToEnd() }
        assertTrue("a session with fixed bars makes no order it can never fill", closed.ordersSnapshot().isEmpty())
        assertThrows(IllegalArgumentException::class.java) { closed.append(listOf(P22TestFixtures.candle(2, 107.0, 108.0, 106.5, 107.5))) }
    }

    @Test fun theOwnerClosesAPositionAtTheNextOpen() {
        val live = engine(candles.take(50), open = true)
        assertNull("no position yet", live.requestExit())
        var next = 50
        while (live.snapshot().position == null) { live.append(listOf(candles[next++])); live.runToEnd() }
        val position = live.snapshot().position!!
        val asked = live.requestExit("I leave")!!
        assertEquals(PaperTradingEngine.OWNER_EXIT, asked.reason)
        assertEquals("a second request changes nothing", asked, live.requestExit())
        assertEquals("nothing closes without a new bar", position, live.snapshot().position)
        assertTrue(live.decisionsSnapshot().last().why.contains("I leave"))

        // The request survives a restart, and its fill pays the costs of every other exit.
        val again = engine(candles.take(next), open = true, saved = live.snapshot())
        assertFalse(again.restoreRejected)
        again.append(listOf(candles[next]))
        again.runToEnd()
        val trade = again.closedTradesSnapshot().last().trade
        assertEquals(PaperTradingEngine.OWNER_EXIT, trade.exitReason)
        assertEquals(next, trade.exitIndex)
        assertNull(again.snapshot().position)
        val fill = again.fillsSnapshot().last()
        assertEquals(0.001 * fill.price * fill.quantity, fill.commission, 1e-9)
        assertEquals(costs.slippagePct / 100 * candles[next].open + costs.tickSize / 2, kotlin.math.abs(fill.price - candles[next].open), costs.tickSize)

        val fixed = engine(candles.take(next), open = false, saved = live.snapshot().copy(pendingExit = null))
        assertNull("a session with fixed bars has no later open", fixed.requestExit())
    }

    @Test fun aSessionGoesOnOnlyWithItsOwnBars() {
        val key = SeriesKey("feed", InstrumentId("BTCUSDT"), Timeframe.H1)
        val dir = temp.newFolder()
        assertTrue(PaperBarStore(dir).replace(key, candles.take(200)))
        val first = engine(candles.take(200), open = true, start = 100).apply { runToEnd() }
        val saved = first.snapshot()
        assertEquals(100, saved.startIndex)

        val again = engine(PaperBarStore(dir).bars(key), open = true, start = 100, saved = saved)
        assertFalse(again.restoreRejected)
        assertEquals(saved, again.snapshot())

        // The feed starts at another bar after a restart. Bar numbers of the session would point to other bars.
        val moved = engine(candles.drop(20).take(200), open = true, start = 200, saved = saved)
        assertTrue(moved.restoreRejected)
        assertEquals(100_000.0, moved.summary().equity, 0.0)
        // Sessions saved before the first bar was recorded are checked by the time of the last processed bar.
        assertTrue(engine(candles.drop(20).take(200), open = true, start = 200, saved = saved.copy(firstBarTimeMs = null)).restoreRejected)
    }

    @Test fun barsThatCannotBeWrittenAreReported() {
        val blocked = temp.newFile()
        val key = SeriesKey("feed", InstrumentId("BTCUSDT"), Timeframe.H1)
        assertFalse(PaperBarStore(blocked).replace(key, candles.take(3)))
    }
}
