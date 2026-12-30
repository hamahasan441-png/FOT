package com.fot.core.p23.qx.mission.levels

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.model.Candle
import com.fot.core.p23.qx.mission.levels.LevelRequest.Companion.BAR
import org.junit.Assert.*
import org.junit.Test

class LevelReplayTest {
    private val request = LevelRequest(costs = ExecutionCosts(tickSize = 0.01, slippagePct = 0.0, commissionPerUnit = 0.01), cashRisk = 10.0)
    private val range = UtcRange(0, BAR * 40)
    private fun decisions(sign: Int) = listOf(Decision("first", BAR, sign, 1.0), Decision("second", BAR, -sign, 1.0))

    @Test fun firstExecutableQuoteBothSidesGapsAndSpreadOnce() {
        for (s in listOf(1, -1)) {
            val x = LevelReplay(request, decisions(s), range)
            x.quote(BAR - 1, 150.0, 150.2)
            x.quote(BAR + 249, 110.0, 110.2)
            x.quote(BAR + 250, 100.0, 100.2)
            x.quote(BAR + 251, 100.0 - 1.2 * s, 100.2 - 1.2 * s)
            val r = x.finish()
            val t = r.trades.single()
            assertFalse(r.incomplete)
            assertEquals(1, r.excluded.values.sum())
            assertEquals(if (s == 1) 100.2 else 100.0, t.entry, 1e-8)
            assertEquals(if (s == 1) 98.8 else 101.4, t.exit, 1e-8)
            assertEquals(BAR + 250, t.entryMs)
            assertEquals(10.0, t.risk, 1e-8)
            assertEquals(-12.0, t.gross, 1e-8)
            assertEquals(2.0, t.spread, 1e-8)
            assertEquals(0.20, t.fees, 1e-8)
            assertEquals(-14.20, t.net, 1e-8)
            assertEquals(-1.42, t.r, 1e-8)
            assertEquals("stop", t.reason)
        }
    }

    @Test fun limitIsProtectedAndMarketOrdersPayAdverseSlippage() {
        val x = LevelReplay(request.copy(costs = request.costs.copy(slippagePct = 0.1)), decisions(1), range)
        x.quote(BAR + 250, 100.0, 100.2)
        x.quote(BAR + 500, 105.0, 105.2)
        val t = x.finish().trades.single()
        assertEquals(100.31, t.entry, 1e-8)
        assertEquals(101.81, t.target, 1e-8)
        assertEquals(t.target, t.exit, 0.0)
        assertEquals(1.1, t.slippage, 1e-8)
        assertEquals(14.8, t.net, 1e-8)
    }

    @Test fun barOnlyAlwaysStopsFirstAndBidIsNotMidpoint() {
        val b = Candle(BAR, 100.0, 104.0, 96.0, 101.0, 0.0)
        for (s in listOf(1, -1)) {
            val x = LevelReplay(request.copy(prices = LevelPrices.BID, latencyMs = 0, costs = request.costs.copy(spreadTicks = 20.0)), decisions(s), range)
            x.bar(b)
            val t = x.finish().trades.single()
            assertTrue(t.ambiguous)
            assertEquals("stop", t.reason)
            assertEquals(if (s > 0) 100.2 else 100.0, t.entry, 1e-8)
            assertEquals(-1.02, t.r, 1e-8)
            assertEquals(BAR * 2, t.exitMs)
        }
    }

    @Test fun uncertainOutcomesAreNotCompletedTrades() {
        val x = LevelReplay(request, decisions(1), range)
        x.quote(BAR + 250, 100.0, 100.2)
        assertTrue(x.finish().incomplete)
        assertEquals(0, x.finish().trades.size)
        assertThrows(IllegalArgumentException::class.java) { x.quote(BAR, 100.0, 100.2) }
        assertThrows(IllegalArgumentException::class.java) { x.quote(BAR + 400, 100.3, 100.2) }
    }
}
