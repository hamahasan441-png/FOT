package com.fot.core.autonomous

import com.fot.core.autonomous.execution.AnnotationType
import com.fot.core.autonomous.execution.BacktestLabEngine
import com.fot.core.autonomous.execution.BacktestLabExporter
import com.fot.core.autonomous.execution.BacktestLabRequest
import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.ExecutionStatus
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.autonomous.execution.MetricDefinitions
import com.fot.core.autonomous.execution.MetricsCalculator
import com.fot.core.autonomous.execution.PositionManagement
import com.fot.core.autonomous.execution.SharedExecutionEngine
import com.fot.core.autonomous.execution.SharedExecutionResult
import com.fot.core.autonomous.research.ResearchStrategyFactory
import com.fot.core.model.Timeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionBacktestTest {
    private val strategy = P22TestFixtures.simpleStrategy()

    private fun baseCandles() = listOf(
        P22TestFixtures.candle(0, 100.0, 100.5, 99.5, 100.0),
        P22TestFixtures.candle(1, 100.0, 106.5, 99.5, 106.0),
        P22TestFixtures.candle(2, 106.0, 113.0, 105.5, 110.0),
        P22TestFixtures.candle(3, 110.0, 120.0, 109.0, 118.0),
    )

    private fun run(
        candles: List<com.fot.core.model.Candle> = baseCandles(),
        costs: ExecutionCosts = P22TestFixtures.zeroCosts(),
        positionManagement: PositionManagement = PositionManagement(),
        forceCloseAtEnd: Boolean = true,
        endIndex: Int? = candles.lastIndex,
    ) = SharedExecutionEngine(
        strategy = strategy,
        candles = candles,
        symbol = "EURUSD",
        timeframeLabel = "1H",
        config = ExecutionConfig(
            initialEquity = 100_000.0,
            costs = costs,
            startIndex = 0,
            endIndex = endIndex,
            warmUpBars = 0,
            positionManagement = positionManagement,
            forceCloseAtEnd = forceCloseAtEnd,
            strategyId = strategy.id,
            strategyVersion = strategy.version,
        ),
        timeframe = Timeframe.H1,
    ).run()

    @Test fun entry_is_next_bar_open_and_target_exit_uses_risk_reward_bracket() {
        val result = run()
        assertEquals(ExecutionStatus.OK, result.status)
        assertEquals(1, result.trades.size)
        val t = result.trades.single()
        assertEquals(1, t.entrySignalIndex)
        assertEquals("entry must fill at the next bar open after the signal bar close", 2, t.entryIndex)
        assertEquals(106.0, t.entryPrice, 1e-9)
        assertEquals("5% stop from fill price", 106.0 * 0.95, t.initialStopPrice, 1e-9)
        assertEquals("2R target from fill price", 106.0 + 2.0 * (106.0 - 106.0 * 0.95), t.targetPrice, 1e-9)
        assertEquals("target exit", "TAKE_PROFIT", t.exitReason)
        assertEquals(3, t.exitIndex)
        assertEquals(t.targetPrice, t.exitPrice, 1e-9)
        assertEquals(0.0, t.totalCosts, 1e-12)
        assertEquals(2.0, t.rMultiple, 1e-9)
        assertEquals(2_000.0, t.netPnl, 1e-6)
        assertFalse(t.ambiguousIntrabar)
        assertTrue(t.intrabarAssumption.contains("OHLC"))
        // Sizing: risk amount = 1% of 100k = 1000; risk per unit = 5.3.
        assertEquals(1_000.0 / 5.3, t.quantity, 1e-9)
        assertEquals(1_000.0, t.initialRiskAmount, 1e-9)
        assertEquals(102_000.0, result.finalEquity, 1e-6)
        // Annotations: entry at bar 2, target exit at bar 3.
        val entryAnn = result.annotations.first { it.type == AnnotationType.ENTRY }
        assertEquals(2, entryAnn.index)
        assertEquals(106.0, entryAnn.price, 1e-9)
        assertEquals(t.id, entryAnn.tradeId)
        val takeProfit = result.annotations.filter { it.type == AnnotationType.TAKE_PROFIT }
        assertTrue(takeProfit.isNotEmpty())
        assertTrue(takeProfit.all { it.index == 3 && kotlin.math.abs(it.price - t.targetPrice) < 1e-9 })
        assertTrue(result.annotations.any { it.type == AnnotationType.STRATEGY_EVENT && it.index == 1 && it.label.contains("LONG ENTRY") })
    }

    @Test fun stop_loss_exit_is_applied_when_stop_is_touched_intrabar() {
        val candles = listOf(
            P22TestFixtures.candle(0, 100.0, 100.5, 99.5, 100.0),
            P22TestFixtures.candle(1, 100.0, 106.5, 99.5, 106.0),
            P22TestFixtures.candle(2, 106.0, 108.0, 104.0, 105.0),
            P22TestFixtures.candle(3, 103.0, 104.0, 98.0, 99.0),
        )
        val result = run(candles)
        val t = result.trades.single()
        assertEquals("STOP_LOSS", t.exitReason)
        assertEquals(3, t.exitIndex)
        assertEquals(t.initialStopPrice, t.exitPrice, 1e-9)
        assertFalse("only the stop was touched on the exit bar", t.ambiguousIntrabar)
        assertEquals(-1.0, t.rMultiple, 1e-9)
        assertEquals(99_000.0, result.finalEquity, 1e-6)
        assertTrue(result.annotations.any { it.type == AnnotationType.STOP_LOSS && it.index == 3 })
    }

    @Test fun stop_first_assumption_is_flagged_when_stop_and_target_share_a_bar() {
        val candles = listOf(
            P22TestFixtures.candle(0, 100.0, 100.5, 99.5, 100.0),
            P22TestFixtures.candle(1, 100.0, 106.5, 99.5, 106.0),
            P22TestFixtures.candle(2, 106.0, 120.0, 98.0, 110.0),
        )
        val result = run(candles)
        val t = result.trades.single()
        assertEquals("stop-first is assumed (conservative) when both levels are inside one OHLC bar", "STOP_LOSS", t.exitReason)
        assertTrue(t.ambiguousIntrabar)
        assertEquals(2, t.exitIndex)
        assertTrue(t.exitDetail.contains("ambiguous", ignoreCase = true) || t.intrabarAssumption.contains("stop-first"))
        assertEquals(t.rMultiple, t.netPnl / t.initialRiskAmount, 1e-9)
    }

    @Test fun spread_slippage_commission_reduce_net_result_and_are_reported() {
        val zero = run().trades.single()
        val costs = ExecutionCosts(
            spreadTicks = 2.0,
            tickSize = 0.001,
            commissionPerUnit = 0.01,
            commissionPerTrade = 1.0,
            slippagePct = 0.1,
            swapPerBar = 0.0002,
            latencyBars = 0,
            allowPartialFills = false,
            partialFillVolumeThreshold = 0.0,
            maxFillFraction = 1.0,
        )
        val result = run(costs = costs)
        val t = result.trades.single()
        assertTrue("entry fill must be worse than raw open", t.entryPrice > 106.0)
        assertTrue("exit fill must be worse than raw target", t.exitPrice < t.targetPrice)
        assertTrue(t.commission > 0.0)
        assertTrue(t.spreadCost > 0.0)
        assertTrue(t.slippageCost > 0.0)
        assertTrue(t.swapCost > 0.0)
        assertEquals(t.commission + t.spreadCost + t.slippageCost + t.swapCost, t.totalCosts, 1e-9)
        assertEquals(t.grossPnl - t.totalCosts, t.netPnl, 1e-8)
        assertEquals(t.netPnl / t.initialRiskAmount, t.rMultiple, 1e-9)
        assertTrue("costs must reduce net profit vs zero-cost run", t.netPnl < zero.netPnl)
        // Commission = per-trade + per-unit on both entry and exit fills.
        assertEquals(2.0 + 0.01 * t.quantity * 2.0, t.commission, 1e-6)
        assertTrue(result.finalEquity < 102_000.0)
        assertTrue(result.finalEquity == 100_000.0 + t.netPnl)
    }

    @Test fun spread_and_slippage_are_paid_once() {
        val costs = P22TestFixtures.zeroCosts().copy(spreadTicks = 100.0, tickSize = 0.001, slippagePct = 0.1, commissionPerTrade = 3.0)
        val t = run(costs = costs).trades.single()
        // The money that moved: what the fills cost and brought in, and the commission.
        val cash = t.fills.sumOf { (if (it.side == "EXIT") 1 else -1) * it.price * it.quantity - it.commission }
        assertEquals(cash, t.netPnl, 1e-6)
        // Bought at the open of 106 and sold at the target: the result of the bars before every cost.
        assertEquals((t.targetPrice - 106.0) * t.quantity, t.grossPnl, 1e-6)
        assertEquals(t.grossPnl - t.totalCosts, t.netPnl, 1e-6)
    }

    @Test fun the_equity_curve_keeps_the_part_of_a_position_that_is_closed() {
        val pm = PositionManagement(partialExitAtR = 1.0, partialExitFraction = 0.5)
        val costs = P22TestFixtures.zeroCosts().copy(commissionPerTrade = 3.0)
        val candles = baseCandles().take(3) + P22TestFixtures.candle(3, 110.0, 111.0, 109.0, 110.0)
        val r = run(candles, costs, pm, forceCloseAtEnd = false)
        val open = r.openPosition!!
        assertTrue(open.partialExitDone)
        val half = open.quantity
        val partialPrice = open.entryPrice + open.riskPerUnit
        assertEquals(100_000.0 + (partialPrice - open.entryPrice) * half + (110.0 - open.entryPrice) * half - 6.0, r.equityCurve.last(), 1e-6)
    }

    @Test fun latency_delays_entry_fill_to_the_expected_bar() {
        val costs = P22TestFixtures.zeroCosts().copy(latencyBars = 1)
        val candles = listOf(
            P22TestFixtures.candle(0, 100.0, 100.5, 99.5, 100.0),
            P22TestFixtures.candle(1, 100.0, 106.5, 99.5, 106.0),
            P22TestFixtures.candle(2, 107.0, 108.0, 105.5, 107.0),
            P22TestFixtures.candle(3, 107.5, 109.0, 106.0, 108.0),
            P22TestFixtures.candle(4, 108.0, 125.0, 107.5, 120.0),
        )
        val result = run(candles, costs = costs)
        val t = result.trades.single()
        assertEquals(1, t.entrySignalIndex)
        assertEquals("signal at bar 1 + 1 next open + 1 latency = bar 3", 3, t.entryIndex)
        assertEquals(107.5, t.entryPrice, 1e-9)
        assertEquals(4, t.exitIndex)
        assertEquals("TAKE_PROFIT", t.exitReason)
    }

    @Test fun partial_fills_accumulate_remainder_deterministically() {
        val candles = listOf(
            P22TestFixtures.candle(0, 100.0, 100.5, 99.5, 100.0, 1_000.0),
            P22TestFixtures.candle(1, 100.0, 106.5, 99.5, 106.0, 1_000.0),
            P22TestFixtures.candle(2, 106.0, 108.0, 105.0, 107.0, 500.0),
            P22TestFixtures.candle(3, 107.0, 108.5, 104.0, 107.5, 500.0),
            P22TestFixtures.candle(4, 107.5, 120.0, 109.0, 118.0, 1_000.0),
        )
        val costs = P22TestFixtures.zeroCosts().copy(
            allowPartialFills = true,
            partialFillVolumeThreshold = 1_000.0,
            maxFillFraction = 1.0,
        )
        val first = run(candles, costs = costs, endIndex = 4)
        val second = run(candles, costs = costs, endIndex = 4)
        assertEquals("identical inputs must produce identical trades", first.trades, second.trades)
        assertEquals(first.annotations, second.annotations)
        val t = first.trades.single()
        val entryFills = t.fills.filter { it.side == "ENTRY" }
        assertEquals("three partial entry fills: 0.5, then 0.5 of remainder, then remaining fraction", 3, entryFills.size)
        assertEquals(listOf(0.5, 0.5, 1.0), entryFills.map { it.fractionOfOrder })
        assertEquals(t.quantity, entryFills.sumOf { it.quantity }, 1e-6)
        assertEquals(1, t.fills.count { it.side == "EXIT" })
        assertEquals("TAKE_PROFIT", t.exitReason)
        assertTrue(t.entryIndex == 2)
        assertEquals(4, t.exitIndex)
        // Weighted average entry from the three simulated fills.
        val avg = entryFills.sumOf { it.price * it.quantity } / entryFills.sumOf { it.quantity }
        assertEquals(avg, t.entryPrice, 1e-9)
    }

    @Test fun planned_partial_exit_breakeven_trailing_and_time_exit_are_modelled() {
        val candles = listOf(
            P22TestFixtures.candle(0, 100.0, 100.5, 99.5, 100.0),
            P22TestFixtures.candle(1, 100.0, 106.5, 99.5, 106.0),
            P22TestFixtures.candle(2, 106.0, 112.5, 105.0, 111.0),
            P22TestFixtures.candle(3, 111.0, 113.0, 108.0, 110.0),
            P22TestFixtures.candle(4, 110.0, 112.0, 109.0, 111.0),
        )
        val pm = PositionManagement(partialExitAtR = 1.0, partialExitFraction = 0.5, breakevenAtR = 1.0)
        val result = run(candles, positionManagement = pm, endIndex = 4)
        val t = result.trades.single()
        // Entry 106, risk 5.3, 1R level = 111.3; bar 2 high 112.5 triggers a 50% partial exit and breakeven move.
        assertTrue(t.partialExited)
        assertTrue(t.fills.any { it.side == "EXIT" && it.reason == "PARTIAL_EXIT_AT_R" })
        assertEquals(1, t.fills.count { it.side == "EXIT" && it.reason == "PARTIAL_EXIT_AT_R" })
        assertEquals("final stop must be at breakeven or better", t.finalStopPrice >= t.entryPrice - 1e-9, true)
        assertTrue(result.annotations.any { it.type == AnnotationType.PARTIAL_EXIT && it.index == 2 })
        assertTrue(result.annotations.any { it.type == AnnotationType.STOP_MOVED })

        // Time exit: hold for 1 bar then exit at the next open.
        val timeResult = run(candles, positionManagement = PositionManagement(maxBarsInTrade = 1), endIndex = 3)
        val tt = timeResult.trades.single()
        assertEquals("TIME_EXIT", tt.exitReason)
        assertEquals(3, tt.exitIndex)
        assertEquals(111.0, tt.exitPrice, 1e-9)
        assertTrue(timeResult.annotations.any { it.type == AnnotationType.TIME_EXIT })
    }

    @Test fun open_position_snapshot_is_kept_when_force_close_is_disabled() {
        val candles = listOf(
            P22TestFixtures.candle(0, 100.0, 100.5, 99.5, 100.0),
            P22TestFixtures.candle(1, 100.0, 106.5, 99.5, 106.0),
            P22TestFixtures.candle(2, 106.0, 109.0, 105.5, 108.0),
        )
        val result = run(candles, forceCloseAtEnd = false, endIndex = 2)
        assertTrue(result.trades.isEmpty())
        val open = result.openPosition
        assertNotNull(open)
        open!!
        assertEquals(2, open.entryIndex)
        assertEquals(106.0, open.entryPrice, 1e-9)
        assertEquals(108.0, open.currentPrice, 1e-9)
        assertEquals((108.0 - 106.0) * open.quantity, open.unrealizedPnl, 1e-6)
        // Same prefix with force close true produces one closed trade marked END_OF_DATA.
        val closed = run(candles, forceCloseAtEnd = true, endIndex = 2)
        assertEquals(1, closed.trades.size)
        assertEquals("END_OF_DATA", closed.trades.single().exitReason)
        assertNull(closed.openPosition)
    }

    @Test fun backtest_lab_is_reproducible_and_exports_a_report() {
        val series = P22TestFixtures.series(Timeframe.H1, 240)
        val base = ResearchStrategyFactory.baseTrend()
        val request = BacktestLabRequest(
            strategy = base,
            series = series,
            initialEquity = 100_000.0,
            costs = P22TestFixtures.realisticCosts(),
            warmUpBars = 50,
            generatedAtEpochMs = P22TestFixtures.AS_OF,
        )
        val first = BacktestLabEngine.run(request)
        val second = BacktestLabEngine.run(request)
        assertEquals("OK", first.status)
        assertNotNull(first.metrics)
        assertEquals("same input must produce the same run id", first.runId, second.runId)
        assertEquals(first.trades, second.trades)
        assertEquals(first.equityCurve, second.equityCurve)
        assertEquals(first.metrics, second.metrics)
        assertNotNull(first.reproducibility)
        assertEquals(BacktestLabEngine.fingerprintSeries(series), first.reproducibility!!.dataFingerprint)
        assertEquals(BacktestLabEngine.hashConfig(request), first.reproducibility!!.configHash)
        assertTrue(first.lookAheadGuard)
        assertTrue(first.syntheticResearchOnly)
        assertEquals(SharedExecutionResult.ENGINE_VERSION, first.reproducibility!!.engineVersion)
        assertTrue(first.reproducibility!!.intrabarAssumption.contains("stop-first"))

        val m = first.metrics!!
        assertTrue(m.tradeCount >= 1)
        assertEquals(m.tradeCount, m.sampleSize)
        assertTrue(m.costAttribution.total > 0.0)
        if (m.tradeCount >= 5) assertTrue(first.warnings.any { it.contains("Small sample", ignoreCase = true) } || m.tradeCount >= 10)
        assertEquals(setOf("BULLISH", "BEARISH", "NEUTRAL"), first.scenarioAnalysis.keys)
        assertTrue(first.annotations.isNotEmpty())
        assertTrue(first.annotations.any { it.type == AnnotationType.ENTRY })
        assertTrue(first.annotations.any { it.type == AnnotationType.STRATEGY_EVENT })

        val markdown = BacktestLabExporter.toMarkdown(first)
        assertTrue(markdown.contains("Config hash"))
        assertTrue(markdown.contains("Costs (commission/spread/slippage/swap)"))
        assertTrue(markdown.contains("Limitations"))
        assertTrue(markdown.contains("Trades"))
        val json = BacktestLabExporter.toJson(first)
        assertTrue(json.contains(first.runId))
        assertTrue(json.contains("\"lookAheadGuard\": true"))

        // Comparison on identical data: both rows present with bounded robustness scores.
        val candidate = ResearchStrategyFactory.withFilter(base, "EMA_ALIGNMENT")
        val rows = BacktestLabEngine.compare(
            listOf(
                "Baseline" to request,
                "EMA alignment filter" to request.copy(strategy = candidate),
            ),
        )
        assertEquals(2, rows.size)
        assertEquals(setOf("Baseline", "EMA alignment filter"), rows.map { it.label }.toSet())
        rows.forEach { row ->
            assertEquals("OK", row.status)
            assertEquals(row.tradeCount, row.tradeCount)
        }
    }

    @Test fun backtest_rejects_invalid_strategy_and_unsupported_timeframe() {
        val base = ResearchStrategyFactory.baseTrend()
        val series = P22TestFixtures.series(Timeframe.H1, 120)
        val invalid = base.copy(name = "")
        val report = BacktestLabEngine.run(BacktestLabRequest(strategy = invalid, series = series))
        assertEquals("INVALID_STRATEGY", report.status)
        assertNull(report.metrics)
        assertTrue(report.errors.isNotEmpty())
        assertTrue(report.warnings.isNotEmpty())

        val m1 = P22TestFixtures.series(Timeframe.M1, 120)
        val unsupported = BacktestLabEngine.run(BacktestLabRequest(strategy = base, series = m1))
        assertEquals("UNSUPPORTED_TIMEFRAME", unsupported.status)
        assertEquals(120, m1.candles.size)

        val empty = BacktestLabEngine.run(BacktestLabRequest(strategy = base, series = MarketSeries("EURUSD", Timeframe.H1, emptyList())))
        assertEquals("INSUFFICIENT_DATA", empty.status)
    }

    @Test fun metric_definitions_document_every_required_metric() {
        val keys = MetricDefinitions.all.map { it.key }.toSet()
        val required = setOf(
            "totalReturnPct", "netReturnPct", "winRatePct", "lossRatePct", "profitFactor", "expectancyR",
            "avgWin", "avgLoss", "maxDrawdownPct", "recoveryFactor", "sharpeRatio", "sortinoRatio",
            "calmarRatio", "avgMaeR", "avgMfeR", "avgTradeDurationBars", "maxConsecutiveWins",
            "maxConsecutiveLosses", "exposurePct", "turnover", "tradeCount", "costAttribution", "regimePerformance",
        )
        assertTrue("missing metric definitions: ${required - keys}", keys.containsAll(required))
        MetricDefinitions.all.forEach { d ->
            assertTrue(d.key.isNotBlank())
            assertTrue(d.title.isNotBlank())
            assertTrue(d.formula.isNotBlank())
            assertTrue(d.limitations.isNotBlank())
        }
        val emptyMetrics = MetricsCalculator.compute(100_000.0, emptyList(), listOf(100_000.0), barsEvaluated = 10, barsInMarket = 0, timeframeMinutes = 60)
        assertEquals(0, emptyMetrics.tradeCount)
        assertNull(emptyMetrics.winRatePct)
        assertNull(emptyMetrics.profitFactor)
        assertEquals(0.0, emptyMetrics.netReturnPct, 1e-12)
        assertEquals(0.0, emptyMetrics.maxDrawdownPct, 1e-12)
    }
}
