package com.fot.core.strategy.backtest

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.strategy.TestFixtures
import com.fot.core.strategy.TestFixtures.HOUR_MS
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleOperator
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.TargetRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BacktestEngineTest {
    private fun bar(i: Int, open: Double, high: Double, low: Double, close: Double): Candle =
        TestFixtures.candle(TestFixtures.BASE_TIME + i * HOUR_MS, open, high, low, close)

    private fun longTargetSetup(): List<Candle> = listOf(
        bar(0, 100.0, 101.0, 99.0, 100.0),
        bar(1, 100.0, 102.0, 100.0, 101.0),
        bar(2, 101.0, 104.0, 101.0, 103.0),
        bar(3, 103.0, 107.0, 103.0, 106.0), // entry signal at close
        bar(4, 106.0, 110.0, 104.0, 108.0), // entry at open 106
        bar(5, 108.0, 130.0, 107.0, 120.0), // target 127.2 hit
        bar(6, 120.0, 121.0, 119.0, 120.0),
    )

    private val zeroCost = CostModel(commissionPerTrade = 0.0, slippagePct = 0.0)

    @Test
    fun longTradeEntersAtNextBarOpenAndTargetComputesExactRMultiple() {
        val strategy = TestFixtures.simpleStrategy()
        val report = BacktestEngine.run(
            BacktestRequest(
                strategy = strategy,
                candles = longTargetSetup(),
                initialEquity = 100_000.0,
                costModel = zeroCost,
                warmUpBars = 0,
            ),
        )
        assertEquals(BacktestStatus.OK, report.status)
        assertTrue(report.errors.isEmpty())
        assertTrue(report.lookAheadGuard)
        assertTrue(report.syntheticResearchOnly)
        assertEquals(1, report.trades.size)
        val trade = report.trades.single()
        assertEquals(Direction.LONG, trade.direction)
        assertEquals(3, trade.entrySignalIndex)
        assertEquals(4, trade.entryIndex)
        assertEquals(5, trade.exitIndex)
        assertEquals(106.0, trade.entryPrice, 1e-9)
        assertEquals(95.4, trade.stopPrice, 1e-9)
        assertEquals(127.2, trade.targetPrice, 1e-9)
        assertEquals(127.2, trade.exitPrice, 1e-9)
        assertEquals("TAKE_PROFIT", trade.exitReason)
        assertEquals(1000.0, trade.netPnl, 1e-6)
        assertEquals(2.0, trade.rMultiple, 1e-9)
        assertEquals(500.0, trade.riskAmount, 1e-9)
        assertEquals(100_000.0 * 0.005 / 10.6, trade.quantity, 1e-9)
        val metrics = report.metrics
        assertNotNull(metrics)
        assertEquals(1.0, metrics!!.totalReturnPct, 1e-6)
        assertEquals(100.0, metrics.winRatePct!!, 1e-9)
        assertEquals(1, metrics.tradeCount)
        assertEquals(2.0, metrics.expectancyR!!, 1e-9)
        assertNull(metrics.profitFactor)
        assertEquals(7, report.equityCurve.size)
        assertEquals(101_000.0, report.equityCurve.last(), 1e-6)
        assertEquals(7, report.equityCurve.size)
    }

    @Test
    fun stopLossIsAssumedFirstWhenStopAndTargetAreTouchedInSameBar() {
        val candles = longTargetSetup().toMutableList()
        candles[5] = bar(5, 108.0, 130.0, 90.0, 100.0)
        val report = BacktestEngine.run(
            BacktestRequest(
                strategy = TestFixtures.simpleStrategy(),
                candles = candles,
                initialEquity = 100_000.0,
                costModel = zeroCost,
                warmUpBars = 0,
            ),
        )
        val trade = report.trades.single()
        assertEquals("STOP_LOSS", trade.exitReason)
        assertEquals(95.4, trade.exitPrice, 1e-9)
        assertEquals(-500.0, trade.netPnl, 1e-6)
        assertEquals(-1.0, trade.rMultiple, 1e-9)
        assertEquals(-0.5, report.metrics!!.totalReturnPct, 1e-6)
        assertTrue(
            "Max drawdown should reflect the open-trade peak and the stop-out, not 100%",
            report.metrics!!.maxDrawdownPct > 0.5 && report.metrics!!.maxDrawdownPct < 0.7,
        )
    }

    @Test
    fun exitSignalAndInvalidationFillAtNextBarOpen() {
        val candles = listOf(
            bar(0, 100.0, 101.0, 99.0, 100.0),
            bar(1, 100.0, 103.0, 100.0, 102.0),
            bar(2, 102.0, 105.0, 102.0, 104.0),
            bar(3, 104.0, 107.0, 104.0, 106.0),
            bar(4, 106.0, 110.0, 104.0, 108.0),
            bar(5, 108.0, 109.0, 100.0, 101.0), // after exit at open, close < 105 prevents re-entry
            bar(6, 101.0, 102.0, 100.0, 101.0),
            bar(7, 101.0, 102.0, 98.5, 99.2), // exit signal at close
            bar(8, 99.2, 100.0, 97.0, 99.0), // exit at open 99.2
        )
        val exitReport = BacktestEngine.run(
            BacktestRequest(TestFixtures.simpleStrategy(), candles, 100_000.0, zeroCost, warmUpBars = 0),
        )
        val exitTrade = exitReport.trades.single()
        assertEquals("EXIT_SIGNAL", exitTrade.exitReason)
        assertEquals(8, exitTrade.exitIndex)
        assertEquals(99.2, exitTrade.exitPrice, 1e-9)

        val invalidation = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(107.0))
        val invReport = BacktestEngine.run(
            BacktestRequest(
                TestFixtures.simpleStrategy(invalidation = invalidation),
                candles,
                100_000.0,
                zeroCost,
                warmUpBars = 0,
            ),
        )
        val invTrade = invReport.trades.single()
        assertEquals("INVALIDATION", invTrade.exitReason)
        assertEquals(5, invTrade.exitIndex)
        assertEquals(108.0, invTrade.exitPrice, 1e-9)
    }

    @Test
    fun shortTradeUsesInvertedBracketAndSymmetricExit() {
        val shortEntry = RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(95.0))
        val strategy = TestFixtures.simpleStrategy(
            id = "test.short",
            shortEntry = shortEntry,
            stop = StopRule.Percent(5.0),
            target = TargetRule.RiskReward(1.5),
        )
        val candles = listOf(
            bar(0, 100.0, 101.0, 99.0, 100.0),
            bar(1, 100.0, 100.0, 98.0, 99.0),
            bar(2, 99.0, 99.0, 93.0, 94.0), // short signal at close
            bar(3, 94.0, 95.0, 90.0, 92.0), // short entry at open 94
            bar(4, 92.0, 93.0, 86.0, 87.0), // target 86.95 hit
        )
        val report = BacktestEngine.run(
            BacktestRequest(strategy, candles, 100_000.0, zeroCost, warmUpBars = 0),
        )
        assertEquals(BacktestStatus.OK, report.status)
        val trade = report.trades.single()
        assertEquals(Direction.SHORT, trade.direction)
        assertEquals(2, trade.entrySignalIndex)
        assertEquals(3, trade.entryIndex)
        assertEquals(4, trade.exitIndex)
        assertEquals(94.0, trade.entryPrice, 1e-9)
        assertEquals(98.7, trade.stopPrice, 1e-9)
        assertEquals(86.95, trade.targetPrice, 1e-9)
        assertEquals("TAKE_PROFIT", trade.exitReason)
        assertEquals(750.0, trade.netPnl, 1e-6)
        assertEquals(1.5, trade.rMultiple, 1e-9)
    }

    @Test
    fun costsAndSlippageReduceResultAndAreAppliedAdversely() {
        val free = BacktestEngine.run(
            BacktestRequest(TestFixtures.simpleStrategy(), longTargetSetup(), 100_000.0, zeroCost, warmUpBars = 0),
        )
        val cost = CostModel(commissionPerTrade = 5.0, slippagePct = 0.1)
        val paid = BacktestEngine.run(
            BacktestRequest(TestFixtures.simpleStrategy(), longTargetSetup(), 100_000.0, cost, warmUpBars = 0),
        )
        val freeTrade = free.trades.single()
        val paidTrade = paid.trades.single()
        assertTrue(paidTrade.entryPrice > freeTrade.entryPrice)
        assertEquals(106.0 * 1.001, paidTrade.entryPrice, 1e-9)
        assertTrue(paidTrade.netPnl < freeTrade.netPnl)
        assertEquals(10.0, paidTrade.commission, 1e-9)
        assertEquals(paidTrade.grossPnl - paidTrade.commission, paidTrade.netPnl, 1e-9)
    }

    @Test
    fun warmUpBarsBlockSignalsBeforeEvaluationStart() {
        val candles = listOf(
            bar(0, 100.0, 108.0, 99.0, 106.0),
            bar(1, 100.0, 108.0, 99.0, 106.0),
            bar(2, 100.0, 108.0, 99.0, 106.0),
            bar(3, 100.0, 102.0, 99.0, 101.0),
            bar(4, 99.0, 101.0, 98.0, 100.0),
            bar(5, 100.0, 101.0, 99.0, 100.0),
            bar(6, 100.0, 101.0, 99.0, 100.0),
            bar(7, 100.0, 101.0, 99.0, 100.0),
        )
        val report = BacktestEngine.run(
            BacktestRequest(TestFixtures.simpleStrategy(), candles, 100_000.0, zeroCost, warmUpBars = 4),
        )
        assertEquals(BacktestStatus.OK, report.status)
        assertEquals(0, report.trades.size)
        assertEquals(4, report.startIndex)
        assertEquals(4, report.equityCurve.size)
        assertEquals(0.0, report.metrics!!.totalReturnPct, 1e-9)
        assertEquals(100_000.0, report.equityCurve.last(), 1e-9)
        assertNull(report.metrics!!.winRatePct)
        assertEquals(0, report.metrics!!.sampleSize)
    }

    @Test
    fun ambiguousLongAndShortSignalsOnSameBarForceNoTrade() {
        val both = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(105.0))
        val strategy = TestFixtures.simpleStrategy(shortEntry = both)
        val candles = listOf(
            bar(0, 100.0, 101.0, 99.0, 100.0),
            bar(1, 104.0, 107.0, 104.0, 106.0),
            bar(2, 106.0, 110.0, 105.0, 108.0),
            bar(3, 108.0, 112.0, 107.0, 110.0),
        )
        val report = BacktestEngine.run(BacktestRequest(strategy, candles, 100_000.0, zeroCost, warmUpBars = 0))
        assertEquals(BacktestStatus.OK, report.status)
        assertEquals(0, report.trades.size)
    }

    @Test
    fun futureBarChangesDoNotAlterEarlierEquityCurveOrClosedTrades() {
        val original = TestFixtures.waveSeries(80)
        val modified = original.mapIndexed { index, candle ->
            if (index <= 50) candle else candle.copy(
                open = candle.open + 40.0,
                high = candle.high + 40.0,
                low = candle.low - 5.0,
                close = candle.close + 40.0,
            )
        }
        val request = BacktestRequest(
            strategy = TestFixtures.simpleStrategy(
                entry = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(108.0)),
                exit = RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(102.0)),
            ),
            candles = original,
            initialEquity = 100_000.0,
            costModel = zeroCost,
            warmUpBars = 0,
        )
        val reportA = BacktestEngine.run(request)
        val reportB = BacktestEngine.run(request.copy(candles = modified))
        assertEquals(BacktestStatus.OK, reportA.status)
        assertTrue("Need at least one trade in the no-lookahead fixture", reportA.trades.isNotEmpty())
        for (i in 0..50) {
            assertEquals("Equity at bar $i must not depend on future bars", reportA.equityCurve[i], reportB.equityCurve[i], 1e-9)
        }
        val closedA = reportA.trades.filter { it.exitIndex <= 50 }
        val closedB = reportB.trades.filter { it.exitIndex <= 50 }
        assertEquals(closedA, closedB)
        // Sanity: the future change did affect later results, proving the fixture is non-trivial.
        assertFalse(reportA.equityCurve.last() == reportB.equityCurve.last() && reportA.trades.size == reportB.trades.size)
    }

    @Test
    fun insufficientDataUnsupportedTimeframeAndInvalidStrategyReturnExplicitStatuses() {
        val short = TestFixtures.waveSeries(10)
        val insufficient = BacktestEngine.run(
            BacktestRequest(TestFixtures.simpleStrategy(), short, 100_000.0, zeroCost, warmUpBars = 50),
        )
        assertEquals(BacktestStatus.INSUFFICIENT_DATA, insufficient.status)
        assertNull(insufficient.metrics)
        assertTrue(insufficient.trades.isEmpty())
        assertTrue(insufficient.errors.isNotEmpty())
        assertTrue(insufficient.lookAheadGuard && insufficient.syntheticResearchOnly)

        val wrongTimeframe = BacktestEngine.run(
            BacktestRequest(TestFixtures.simpleStrategy(), TestFixtures.waveSeries(40), 100_000.0, zeroCost, timeframe = Timeframe.M5, warmUpBars = 0),
        )
        assertEquals(BacktestStatus.UNSUPPORTED_TIMEFRAME, wrongTimeframe.status)
        assertNull(wrongTimeframe.metrics)

        val invalid = TestFixtures.simpleStrategy().copy(entryRules = RuleExpr.And(emptyList()))
        val invalidReport = BacktestEngine.run(
            BacktestRequest(invalid, TestFixtures.waveSeries(40), 100_000.0, zeroCost, warmUpBars = 0),
        )
        assertEquals(BacktestStatus.INVALID_STRATEGY, invalidReport.status)
        assertTrue(invalidReport.errors.any { it.contains("AND group") })
        assertFalse(invalidReport.isUsable)
    }

    @Test
    fun openPositionAtEndOfRangeIsClosedAtFinalClose() {
        val candles = listOf(
            bar(0, 100.0, 101.0, 99.0, 100.0),
            bar(1, 104.0, 107.0, 104.0, 106.0), // signal
            bar(2, 106.0, 109.0, 105.0, 108.0), // entry at 106, no stop/target
            bar(3, 108.0, 109.0, 107.0, 108.5),
        )
        val report = BacktestEngine.run(BacktestRequest(TestFixtures.simpleStrategy(), candles, 100_000.0, zeroCost, warmUpBars = 0))
        val trade = report.trades.single()
        assertEquals("END_OF_DATA", trade.exitReason)
        assertEquals(3, trade.exitIndex)
        assertEquals(108.5, trade.exitPrice, 1e-9)
        assertEquals(100_000.0 + (108.5 - 106.0) * trade.quantity, report.equityCurve.last(), 1e-6)
    }
}
