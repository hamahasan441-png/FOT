package com.fot.core.autonomous

import com.fot.core.autonomous.ai.RiskState
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.paper.PaperClosedTrade
import com.fot.core.autonomous.paper.PaperEngineSnapshot
import com.fot.core.autonomous.paper.PaperSessionRoll
import com.fot.core.autonomous.paper.PaperTradingEngine
import com.fot.core.autonomous.paper.SharedPaperRisk
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.strategy.model.StrategyDefinition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.util.Locale
import java.util.Random

/** A paper session that goes on for longer than the bars it holds, and one that shares its account. */
class PaperSessionRollTest {
    private val costs = ExecutionCosts(spreadTicks = 1.0, tickSize = 0.01, slippagePct = 0.02, commissionPct = 0.1)
    private val management = PositionManagement(maxBarsInTrade = 40)

    private fun walk(count: Int, seed: Long): List<Candle> {
        val dice = Random(seed)
        var price = 100.0
        return (0 until count).map { i ->
            val open = price
            val close = open * (1 + dice.nextGaussian() * 0.006)
            price = close
            P22TestFixtures.candle(i, open, maxOf(open, close) * (1 + dice.nextDouble() * 0.003), minOf(open, close) * (1 - dice.nextDouble() * 0.003), close)
        }
    }

    private fun engine(strategy: StrategyDefinition, bars: List<Candle>, saved: PaperEngineSnapshot? = null, shared: ((Long) -> SharedPaperRisk)? = null) = PaperTradingEngine(
        strategy = strategy, candles = bars, symbol = "BTCUSDT", timeframeLabel = "1H", timeframe = Timeframe.H1, costs = costs, positionManagement = management,
        dataIsSynthetic = false, restored = saved, openEnded = true, sharedRisk = shared,
    )

    // Without limits of its own, so that a long run keeps trading.
    private val open = { _: Long -> SharedPaperRisk(0.0, 0.0, 0.0) }
    private fun result(t: PaperClosedTrade) = "%d %d %s %.6f %.6f %.6f %s".format(Locale.ROOT, t.trade.entryTimeMs, t.trade.exitTimeMs, t.trade.direction, t.trade.entryPrice, t.trade.exitPrice, t.trade.rMultiple, t.trade.exitReason)

    @Test fun aSessionThatLosesItsOldestBarsTradesLikeTheWholeSeries() {
        val bars = walk(9_000, 7)
        for (strategy in listOf(ResearchStrategyFactory.baseTrend(), P22TestFixtures.simpleStrategy())) {
            val whole = engine(strategy, bars, shared = open).apply { runToEnd() }
            var held = bars.take(500)
            var live = engine(strategy, held, shared = open).apply { runToEnd() }
            var rolls = 0
            for (next in bars.drop(500).chunked(171)) {
                live.append(next)
                held = held + next
                live.runToEnd()
                if (held.size > 5_000) {
                    val before = live.snapshot()
                    val rolled = PaperSessionRoll.roll(before, held)
                    held = rolled.bars
                    live = engine(strategy, held, rolled.snapshot, open)
                    assertFalse(live.warnings.toString(), live.restoreRejected)
                    assertEquals("the account does not move", before.account, live.snapshot().account)
                    assertEquals(before.closedTrades.size, live.snapshot().closedTrades.size)
                    assertTrue(live.caughtUp)
                    rolls++
                }
            }
            assertTrue("$rolls", rolls >= 4)
            assertTrue(whole.closedTradesSnapshot().size > 60)
            assertEquals(whole.closedTradesSnapshot().map(::result), live.closedTradesSnapshot().map(::result))
            assertEquals(whole.summary().equity, live.summary().equity, 1e-3)
            assertTrue("the records do not grow for ever", live.snapshot().equityCurve.size <= 5_200)
        }
    }

    @Test fun openPositionsAndWaitingOrdersMoveWithTheirBars() {
        val bars = walk(1_200, 11)
        val strategy = P22TestFixtures.simpleStrategy()
        var withOrder = 0
        var withPosition = 0
        val session = engine(strategy, bars.take(300), shared = open).apply { runToEnd() }
        for (i in 300 until 1_200) {
            session.append(listOf(bars[i]))
            session.runToEnd()
            val now = session.snapshot()
            if (now.pendingEntry == null && now.position == null) continue
            if (now.pendingEntry != null) withOrder++ else withPosition++
            if ((withOrder + withPosition) % 7 != 0) continue
            val rolled = PaperSessionRoll.roll(now, bars.take(i + 1), keepBars = 250, keepRecords = 5)
            val again = engine(strategy, rolled.bars, rolled.snapshot, open)
            assertFalse(again.warnings.toString(), again.restoreRejected)
            assertTrue(rolled.snapshot.decisions.size <= 6 && rolled.snapshot.audit.size <= 5)
            now.pendingEntry?.let { assertEquals(bars[it.signalBarIndex], rolled.bars[rolled.snapshot.pendingEntry!!.signalBarIndex]) }
            now.position?.let { p -> assertEquals(p.currentStop, rolled.snapshot.position!!.currentStop, 0.0); assertNotNull(rolled.snapshot.decisions.find { it.id == p.decisionId }) }
        }
        assertTrue("$withOrder orders, $withPosition positions", withOrder > 5 && withPosition > 5)
        val short = PaperSessionRoll.roll(session.snapshot(), bars, keepBars = 5_000)
        assertSame("nothing to drop", bars, short.bars)
    }

    @Test fun theLimitsOfASharedAccountCountAtTheTimeOfTheOrder() {
        val bars = walk(1_500, 11)
        val strategy = P22TestFixtures.simpleStrategy()
        val free = engine(strategy, bars, shared = open).apply { runToEnd() }
        val first = free.closedTradesSnapshot().first().trade
        val asked = ArrayList<Long>()

        // The account loses after the first entry was made. That entry stays, and no other one follows.
        val late = engine(strategy, bars, shared = { at -> asked += at; if (at <= first.entryTimeMs) SharedPaperRisk(0.0, 0.0, 0.0) else SharedPaperRisk(-2.0, -2.0, 2.0) }).apply { runToEnd() }
        assertEquals(listOf(first.entryTimeMs), late.closedTradesSnapshot().map { it.trade.entryTimeMs })
        assertTrue(late.decisionsSnapshot().any { it.riskStatus == RiskState.BLOCKED && it.riskReasons.any { r -> "Daily PnL" in r } })
        assertTrue("a fill is judged at the open of its bar", first.entryTimeMs in asked)

        // Its own losses do not stop a session that shares an account.
        val before = engine(strategy, bars, shared = { SharedPaperRisk(0.0, -5.0, 0.0) }).apply { runToEnd() }
        assertTrue(before.closedTradesSnapshot().isEmpty())
        assertTrue(engine(strategy, bars, shared = { SharedPaperRisk(0.0, 0.0, 10.0) }).apply { runToEnd() }.closedTradesSnapshot().isEmpty())
    }

    /**
     * The same bars must give the same trades for as long as [PaperTradingEngine.ENGINE_VERSION] is the same. When this
     * fails after a change that was meant, raise the version and put the new number here. Version 2 trades like version 1
     * for a session that is given neither shorter bars nor a measured spread, as here.
     */
    @Test fun anEngineThatTradesDifferentlyHasAnotherVersion() {
        val digest = MessageDigest.getInstance("SHA-256")
        val bars = walk(2_500, 21)
        for (strategy in listOf(ResearchStrategyFactory.baseTrend(), P22TestFixtures.simpleStrategy())) for (how in listOf(management, PositionManagement(partialExitAtR = 1.0, partialExitFraction = 0.5, breakevenAtR = 1.0, trailingStopAtrMultiple = 3.0))) {
            val run = PaperTradingEngine(strategy = strategy, candles = bars, symbol = "BTCUSDT", timeframeLabel = "1H", timeframe = Timeframe.H1, costs = costs, positionManagement = how, dataIsSynthetic = false, openEnded = true, sharedRisk = open)
            run.runToEnd()
            assertTrue(run.closedTradesSnapshot().size > 10)
            run.closedTradesSnapshot().forEach { digest.update(result(it).toByteArray()) }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }.take(16)
        assertEquals("version ${PaperTradingEngine.ENGINE_VERSION}", mapOf(1 to "889ec4f6220e6c87", 2 to "889ec4f6220e6c87")[PaperTradingEngine.ENGINE_VERSION], hash)
    }
}
