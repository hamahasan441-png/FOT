package com.fot.feature.workspace.terminal

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.charts.SyntheticCandles
import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.strategy.backtest.BacktestStatus
import com.fot.core.strategy.builder.BuildResult
import com.fot.core.strategy.builder.StrategyBuilder
import com.fot.core.strategy.catalog.StrategyCatalog
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleOperator
import com.fot.core.strategy.model.RiskRequirements
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyCategory
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the terminal and the Strategy Builder show comes from the shared engine through [SharedBacktestAdapter].
 * These tests were written for the first backtest engine, which is gone. The bars and the expected numbers are the same.
 */
class SharedBacktestAdapterTest {
    private fun run(strategy: StrategyDefinition, candles: List<Candle>, costs: ExecutionCosts = zeroCost, warmUpBars: Int = 0, timeframe: Timeframe? = null) =
        SharedBacktestAdapter.runBacktest(strategy, candles, 100_000.0, costs, timeframe, warmUpBars)

    private fun bar(i: Int, open: Double, high: Double, low: Double, close: Double): Candle =
        TestFixtures.candle(TestFixtures.BASE_TIME + i * TestFixtures.HOUR_MS, open, high, low, close)

    private fun longTargetSetup(): List<Candle> = listOf(
        bar(0, 100.0, 101.0, 99.0, 100.0),
        bar(1, 100.0, 102.0, 100.0, 101.0),
        bar(2, 101.0, 104.0, 101.0, 103.0),
        bar(3, 103.0, 107.0, 103.0, 106.0), // entry signal at close
        bar(4, 106.0, 110.0, 104.0, 108.0), // entry at open 106
        bar(5, 108.0, 130.0, 107.0, 120.0), // target 127.2 hit
        bar(6, 120.0, 121.0, 119.0, 120.0),
    )

    /** The same bars up to the one that hits the target. */
    private fun untilTheTarget() = longTargetSetup().dropLast(1)

    private val zeroCost = ExecutionCosts(commissionPerTrade = 0.0, slippagePct = 0.0)

    @Test
    fun longTradeEntersAtNextBarOpenAndTargetComputesExactRMultiple() {
        val report = run(TestFixtures.simpleStrategy(), untilTheTarget())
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
        assertEquals(6, report.equityCurve.size)
        assertEquals(101_000.0, report.equityCurve.last(), 1e-6)
    }

    @Test
    fun aRuleThatIsStillTrueAtTheCloseOfTheExitBarBuysAtTheNextOpen() {
        // The position ended inside bar 5, and its close is known before bar 6 opens. The first engine waited one more bar.
        val (first, again) = run(TestFixtures.simpleStrategy(), longTargetSetup()).trades
        assertEquals(run(TestFixtures.simpleStrategy(), untilTheTarget()).trades.single(), first)
        assertEquals(listOf(5, 6), listOf(again.entrySignalIndex, again.entryIndex))
        assertEquals(120.0, again.entryPrice, 1e-9)
        assertEquals("END_OF_DATA", again.exitReason)
    }

    @Test
    fun stopLossIsAssumedFirstWhenStopAndTargetAreTouchedInSameBar() {
        val candles = longTargetSetup().toMutableList()
        candles[5] = bar(5, 108.0, 130.0, 90.0, 100.0)
        val report = run(TestFixtures.simpleStrategy(), candles)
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
        val exitReport = run(TestFixtures.simpleStrategy(), candles)
        val exitTrade = exitReport.trades.single()
        assertEquals("EXIT_SIGNAL", exitTrade.exitReason)
        assertEquals(8, exitTrade.exitIndex)
        assertEquals(99.2, exitTrade.exitPrice, 1e-9)

        val invalidation = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(107.0))
        val invReport = run(TestFixtures.simpleStrategy(invalidation = invalidation), candles)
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
        val report = run(strategy, candles)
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
        val free = run(TestFixtures.simpleStrategy(), untilTheTarget())
        val cost = ExecutionCosts(commissionPerTrade = 5.0, slippagePct = 0.1)
        val paid = run(TestFixtures.simpleStrategy(), untilTheTarget(), cost)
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
        val report = run(TestFixtures.simpleStrategy(), candles, warmUpBars = 4)
        assertEquals(BacktestStatus.OK, report.status)
        assertEquals(0, report.trades.size)
        assertEquals(4, report.startIndex)
        assertEquals(4, report.equityCurve.size)
        assertEquals(0.0, report.metrics!!.totalReturnPct, 1e-9)
        assertEquals(100_000.0, report.equityCurve.last(), 1e-9)
        assertNull(report.metrics!!.winRatePct)
        assertEquals(0, report.metrics!!.tradeCount)
        assertEquals("the sample is the bars that were read", 4, report.metrics!!.sampleSize)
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
        val report = run(strategy, candles)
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
        val strategy = TestFixtures.simpleStrategy(
            entry = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(108.0)),
            exit = RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(102.0)),
        )
        val reportA = run(strategy, original)
        val reportB = run(strategy, modified)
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
        val insufficient = run(TestFixtures.simpleStrategy(), short, warmUpBars = 50)
        assertEquals(BacktestStatus.INSUFFICIENT_DATA, insufficient.status)
        assertNull(insufficient.metrics)
        assertTrue(insufficient.trades.isEmpty())
        assertTrue(insufficient.errors.isNotEmpty())
        assertTrue(insufficient.lookAheadGuard && insufficient.syntheticResearchOnly)

        val wrongTimeframe = run(TestFixtures.simpleStrategy(), TestFixtures.waveSeries(40), timeframe = Timeframe.M5)
        assertEquals(BacktestStatus.UNSUPPORTED_TIMEFRAME, wrongTimeframe.status)
        assertNull(wrongTimeframe.metrics)

        val invalid = TestFixtures.simpleStrategy().copy(entryRules = RuleExpr.And(emptyList()))
        val invalidReport = run(invalid, TestFixtures.waveSeries(40))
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
        val report = run(TestFixtures.simpleStrategy(), candles)
        val trade = report.trades.single()
        assertEquals("END_OF_DATA", trade.exitReason)
        assertEquals(3, trade.exitIndex)
        assertEquals(108.5, trade.exitPrice, 1e-9)
        assertEquals(100_000.0 + (108.5 - 106.0) * trade.quantity, report.equityCurve.last(), 1e-6)
    }

    @Test
    fun catalogStrategiesRunOnSyntheticCandlesWithoutFabricatedEvidence() {
        val candles = SyntheticCandles.generate(
            count = 420,
            timeframeMinutes = 60,
            startPrice = 100.0,
            seed = 7L,
            endTimeMs = TestFixtures.BASE_TIME,
        )
        StrategyCatalog.examples().forEach { strategy ->
            val report = run(strategy, candles, ExecutionCosts(), warmUpBars = 210)
            assertEquals("${strategy.id} should run deterministically on synthetic candles", BacktestStatus.OK, report.status)
            assertEquals(report.trades.size, report.metrics!!.tradeCount)
            assertTrue(report.lookAheadGuard)
            assertTrue(report.syntheticResearchOnly)
            assertTrue(report.trades.all { it.entryIndex > it.entrySignalIndex })
            assertNull(strategy.testReports.firstOrNull())
        }
    }

    @Test
    fun walkForwardSelectsBestInSampleVariantAndEvaluatesItOutOfSample() {
        val base = TestFixtures.simpleStrategy(
            entry = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(108.0)),
            exit = RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(103.0)),
        )
        val variantB = base.copy(
            id = "test.variant.b",
            version = "1.0.1",
            entryRules = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(106.0)),
            exitRules = RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(104.0)),
        )
        val report = walkForward(listOf("variant-a" to base, "variant-b" to variantB), TestFixtures.waveSeries(300), inSampleBars = 60, outOfSampleBars = 30)
        assertEquals(8, report.windows.size)
        report.windows.map { it.window }.forEachIndexed { i, w ->
            assertEquals(i, w.index)
            assertEquals(60, w.inSampleEnd - w.inSampleStart + 1)
            assertEquals(30, w.outOfSampleEnd - w.outOfSampleStart + 1)
            assertEquals(w.inSampleEnd + 1, w.outOfSampleStart)
            if (i > 0) assertEquals(report.windows[i - 1].window.outOfSampleEnd + 1, w.outOfSampleStart)
        }
        assertEquals(0, report.windows.first().window.inSampleStart)
        assertTrue(report.windows.last().window.outOfSampleEnd <= 299)
        assertTrue(report.syntheticResearchOnly)
        assertTrue(report.lookAheadGuard)
        assertEquals(8, report.aggregate.windowCount)
        assertTrue(report.aggregate.evaluatedWindows > 0)
        assertTrue(report.aggregate.variantSelections.isNotEmpty())
        assertEquals(report.aggregate.variantSelections.values.sum(), report.aggregate.evaluatedWindows)
        report.windows.forEach { window ->
            assertEquals(setOf("variant-a", "variant-b"), window.inSampleReports.keys)
            // The first of the best ones on the bars before the test window.
            assertEquals(window.inSampleReports.maxByOrNull { it.value.metrics!!.totalReturnPct }!!.key, window.selectedVariant)
            assertNotNull(window.outOfSampleReport)
            assertEquals(window.window.outOfSampleStart, window.outOfSampleReport!!.startIndex)
            assertEquals(window.window.outOfSampleEnd, window.outOfSampleReport!!.endIndex)
        }
        assertTrue(report.aggregate.totalOutOfSampleTrades > 0)
        assertNotNull(report.aggregate.outOfSampleWinRatePct)
        assertNotNull(report.aggregate.compoundedOutOfSampleReturnPct)
        assertTrue(report.aggregate.note.contains("not evidence of live performance"))
    }

    @Test
    fun walkForwardHandlesNoVariantsAndTooShortDataWithoutFabricatingMetrics() {
        val empty = walkForward(emptyList(), TestFixtures.waveSeries(50), inSampleBars = 120, outOfSampleBars = 60)
        assertTrue(empty.windows.isEmpty())
        assertEquals(0, empty.aggregate.evaluatedWindows)
        assertNull(empty.aggregate.outOfSampleWinRatePct)
        assertTrue(empty.aggregate.note.contains("No strategy variants"))

        val tooShort = walkForward(listOf("only" to TestFixtures.simpleStrategy()), TestFixtures.waveSeries(50), inSampleBars = 40, outOfSampleBars = 20)
        assertTrue(tooShort.windows.isEmpty())
        assertEquals(0, tooShort.aggregate.windowCount)
        assertNull(tooShort.aggregate.averageOutOfSampleReturnPct)
        assertNull(tooShort.aggregate.compoundedOutOfSampleReturnPct)
        assertTrue(tooShort.aggregate.note.contains("Not enough candles"))
    }

    private fun walkForward(variants: List<Pair<String, StrategyDefinition>>, candles: List<Candle>, inSampleBars: Int, outOfSampleBars: Int) =
        SharedBacktestAdapter.runWalkForward(variants, candles, 100_000.0, ExecutionCosts(), inSampleBars, outOfSampleBars, warmUpBars = 0, timeframe = null)

    private object TestFixtures {
        const val BASE_TIME: Long = 1_797_292_800_000L
        const val HOUR_MS: Long = 3_600_000L

        fun candle(time: Long, open: Double, high: Double, low: Double, close: Double): Candle = Candle(time, open, high, low, close, 1_000.0)

        fun simpleStrategy(
            id: String = "test.price.breakout",
            entry: RuleExpr = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(105.0)),
            exit: RuleExpr = RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(100.0)),
            invalidation: RuleExpr? = null,
            shortEntry: RuleExpr? = null,
            stop: StopRule = StopRule.Percent(10.0),
            target: TargetRule = TargetRule.RiskReward(2.0),
        ): StrategyDefinition {
            val builder = StrategyBuilder.create(id, "Test price breakout", StrategyCategory.TREND_FOLLOWING)
                .description("Price-only strategy used by automated tests.")
                .version("1.0.0")
                .assetClasses(AssetClass.FX)
                .timeframeFilter(setOf(Timeframe.H1))
                .entry(entry)
                .exit(exit)
                .stop(stop)
                .target(target)
                .risk(RiskRequirements(maxRiskPerTradePercent = 0.5, minRiskReward = 1.5))
                .regimeAssumption("Test regime assumption.")
                .weakness("Test-only strategy; no research evidence.")
                .createdAt(BASE_TIME)
            invalidation?.let { builder.invalidation(it) }
            shortEntry?.let {
                builder.shortEntry(it)
                builder.shortExit(RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(100.0)))
            }
            return (builder.build(BASE_TIME) as BuildResult.Success).strategy
        }

        /** Deterministic wavy candle series for lookahead / walk-forward tests. */
        fun waveSeries(count: Int, start: Long = BASE_TIME, stepMs: Long = HOUR_MS): List<Candle> {
            val out = ArrayList<Candle>(count)
            var prev = 100.0
            for (i in 0 until count) {
                val phase = i / 12
                val base = if (phase % 2 == 0) 100.0 + (i % 12) * 1.0 else 112.0 - (i % 12) * 1.0
                val open = prev
                val close = base
                val high = maxOf(open, close) + 0.6
                val low = minOf(open, close) - 0.6
                out.add(Candle(start + i * stepMs, open, high, low, close, 1_000.0 + (i % 7) * 50.0))
                prev = close
            }
            return out
        }
    }
}
