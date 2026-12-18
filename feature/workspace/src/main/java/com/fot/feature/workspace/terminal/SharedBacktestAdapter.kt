package com.fot.feature.workspace.terminal

import com.fot.core.autonomous.execution.ExecutionConfig
import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.ExecutionStatus
import com.fot.core.autonomous.execution.SharedExecutionEngine
import com.fot.core.autonomous.execution.SharedExecutionResult
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.strategy.backtest.BacktestReport
import com.fot.core.strategy.backtest.BacktestStatus
import com.fot.core.strategy.backtest.CostModel
import com.fot.core.strategy.backtest.PerformanceMetrics
import com.fot.core.strategy.backtest.TradeRecord
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.autonomous.execution.TrainTestFoldPlanner
import com.fot.core.autonomous.execution.toExecutionCosts
import com.fot.core.strategy.walkforward.BacktestWindow
import com.fot.core.strategy.walkforward.WalkForwardAggregate
import com.fot.core.strategy.walkforward.WalkForwardReport
import com.fot.core.strategy.walkforward.WalkForwardWindowResult

/**
 * Keeps the P2.1 terminal UI report types stable while routing every terminal backtest and
 * walk-forward calculation through the single shared execution kernel.
 */
object SharedBacktestAdapter {
    const val REPORT_NOTE: String =
        "Synthetic research diagnostic from the shared FOT execution kernel. Not a forecast and not evidence of live performance."

    /** Delegates to the canonical cost mapping in core:autonomous (V5 R01). */
    fun toExecutionCosts(costModel: CostModel): ExecutionCosts = costModel.toExecutionCosts()

    fun runBacktest(
        strategy: StrategyDefinition,
        candles: List<Candle>,
        initialEquity: Double,
        costModel: CostModel,
        timeframe: Timeframe?,
        warmUpBars: Int,
        startIndex: Int = 0,
        endIndex: Int? = null,
        symbol: String = "TERMINAL",
    ): BacktestReport {
        val result = SharedExecutionEngine(
            strategy = strategy,
            candles = candles,
            symbol = symbol,
            timeframeLabel = timeframe?.label ?: "UNKNOWN",
            config = ExecutionConfig(
                initialEquity = initialEquity,
                costs = toExecutionCosts(costModel),
                startIndex = startIndex,
                endIndex = endIndex,
                warmUpBars = warmUpBars,
                forceCloseAtEnd = true,
                strategyId = strategy.id,
                strategyVersion = strategy.version,
            ),
            timeframe = timeframe,
        ).run()
        return toReport(result)
    }

    fun toReport(result: SharedExecutionResult): BacktestReport {
        val status = when (result.status) {
            ExecutionStatus.OK -> BacktestStatus.OK
            ExecutionStatus.INSUFFICIENT_DATA -> BacktestStatus.INSUFFICIENT_DATA
            ExecutionStatus.INVALID_STRATEGY -> BacktestStatus.INVALID_STRATEGY
            ExecutionStatus.UNSUPPORTED_TIMEFRAME -> BacktestStatus.UNSUPPORTED_TIMEFRAME
            // The terminal backtest has no look-ahead status; the errors carry LOOK_AHEAD_DETECTED.
            ExecutionStatus.LOOK_AHEAD_DETECTED -> BacktestStatus.INVALID_STRATEGY
        }
        val trades = result.trades.map { t ->
            TradeRecord(
                entrySignalIndex = t.entrySignalIndex,
                entryIndex = t.entryIndex,
                exitIndex = t.exitIndex,
                direction = t.direction,
                entryTimeMs = t.entryTimeMs,
                exitTimeMs = t.exitTimeMs,
                entryPrice = t.entryPrice,
                exitPrice = t.exitPrice,
                stopPrice = t.initialStopPrice,
                targetPrice = t.targetPrice,
                quantity = t.quantity,
                riskAmount = t.initialRiskAmount,
                grossPnl = t.grossPnl,
                commission = t.commission,
                netPnl = t.netPnl,
                rMultiple = t.rMultiple,
                exitReason = t.exitReason,
            )
        }
        val metrics = if (status == BacktestStatus.OK) {
            var peak = result.initialEquity
            var maxDrawdownPct = 0.0
            for (value in result.equityCurve) {
                if (value > peak) peak = value
                val dd = if (peak > 0.0) (peak - value) / peak * 100.0 else 0.0
                if (dd > maxDrawdownPct) maxDrawdownPct = dd
            }
            val wins = trades.count { it.netPnl > 0.0 }
            val grossProfit = trades.filter { it.netPnl > 0.0 }.sumOf { it.netPnl }
            val grossLoss = -trades.filter { it.netPnl < 0.0 }.sumOf { it.netPnl }
            val avgR = if (trades.isEmpty()) null else trades.sumOf { it.rMultiple } / trades.size
            PerformanceMetrics(
                totalReturnPct = if (result.initialEquity > 0.0) (result.finalEquity - result.initialEquity) / result.initialEquity * 100.0 else 0.0,
                maxDrawdownPct = maxDrawdownPct,
                winRatePct = if (trades.isEmpty()) null else wins.toDouble() / trades.size * 100.0,
                profitFactor = if (grossLoss > 0.0) grossProfit / grossLoss else null,
                expectancyR = avgR,
                avgTradeR = avgR,
                tradeCount = trades.size,
                exposurePct = if (result.barsEvaluated > 0) result.barsInMarket.toDouble() / result.barsEvaluated * 100.0 else 0.0,
                // Terminal/Strategy Builder labels sampleSize as bars. The legacy BacktestEngine used
                // closed-trade count here; this adapter intentionally reports bars evaluated instead.
                sampleSize = result.barsEvaluated,
            )
        } else null
        return BacktestReport(
            status = status,
            errors = result.errors,
            metrics = metrics,
            trades = trades,
            equityCurve = result.equityCurve,
            engineVersion = SharedExecutionResult.ENGINE_VERSION,
            startIndex = result.startIndex,
            endIndex = result.endIndex,
            lookAheadGuard = result.lookAheadGuard,
            syntheticResearchOnly = true,
            note = REPORT_NOTE,
        )
    }

    fun runWalkForward(
        variants: List<Pair<String, StrategyDefinition>>,
        candles: List<Candle>,
        initialEquity: Double,
        costModel: CostModel,
        inSampleBars: Int,
        outOfSampleBars: Int,
        stepBars: Int? = null,
        warmUpBars: Int,
        timeframe: Timeframe?,
    ): WalkForwardReport {
        if (variants.isEmpty()) {
            return WalkForwardReport(
                windows = emptyList(),
                aggregate = WalkForwardAggregate(
                    windowCount = 0,
                    evaluatedWindows = 0,
                    totalOutOfSampleTrades = 0,
                    outOfSampleWinRatePct = null,
                    compoundedOutOfSampleReturnPct = null,
                    averageOutOfSampleReturnPct = null,
                    worstOutOfSampleDrawdownPct = null,
                    variantSelections = emptyMap(),
                    note = "No strategy variants were provided. $REPORT_NOTE",
                ),
                engineVersion = SharedExecutionResult.ENGINE_VERSION,
            )
        }
        val step = stepBars ?: outOfSampleBars
        // Fold boundaries come from the canonical planner (V5 R01); mapped to the legacy window type.
        val windows = TrainTestFoldPlanner.rolling(candles.size, inSampleBars, outOfSampleBars, step)
            .map { BacktestWindow(it.index, it.trainStart, it.trainEnd, it.testStart, it.testEnd) }
        val results = ArrayList<WalkForwardWindowResult>()
        val selections = LinkedHashMap<String, Int>()
        val outReports = ArrayList<BacktestReport>()
        for (window in windows) {
            val inReports = LinkedHashMap<String, BacktestReport>()
            var bestLabel: String? = null
            var bestReturn = Double.NEGATIVE_INFINITY
            for ((label, strategy) in variants) {
                val report = runBacktest(
                    strategy = strategy,
                    candles = candles,
                    initialEquity = initialEquity,
                    costModel = costModel,
                    timeframe = timeframe,
                    warmUpBars = warmUpBars,
                    startIndex = window.inSampleStart,
                    endIndex = window.inSampleEnd,
                )
                inReports[label] = report
                val metrics = report.metrics
                if (report.status == BacktestStatus.OK && metrics != null && metrics.totalReturnPct > bestReturn) {
                    bestReturn = metrics.totalReturnPct
                    bestLabel = label
                }
            }
            val selected = variants.firstOrNull { it.first == bestLabel }
            val oosReport = selected?.let { (_, strategy) ->
                runBacktest(
                    strategy = strategy,
                    candles = candles,
                    initialEquity = initialEquity,
                    costModel = costModel,
                    timeframe = timeframe,
                    warmUpBars = warmUpBars,
                    startIndex = window.outOfSampleStart,
                    endIndex = window.outOfSampleEnd,
                )
            }
            if (bestLabel != null) selections[bestLabel] = (selections[bestLabel] ?: 0) + 1
            if (oosReport != null && oosReport.status == BacktestStatus.OK) outReports.add(oosReport)
            results.add(
                WalkForwardWindowResult(
                    window = BacktestWindow(window.index, window.inSampleStart, window.inSampleEnd, window.outOfSampleStart, window.outOfSampleEnd),
                    inSampleReports = inReports,
                    selectedVariant = bestLabel,
                    outOfSampleReport = oosReport,
                ),
            )
        }
        val allOosTrades = outReports.flatMap { it.trades }
        val wins = allOosTrades.count { it.netPnl > 0.0 }
        val oosReturns = outReports.mapNotNull { it.metrics?.totalReturnPct }
        val compounded = if (oosReturns.isEmpty()) {
            null
        } else {
            var growth = 1.0
            for (r in oosReturns) growth *= (1.0 + r / 100.0)
            (growth - 1.0) * 100.0
        }
        val aggregate = WalkForwardAggregate(
            windowCount = windows.size,
            evaluatedWindows = outReports.size,
            totalOutOfSampleTrades = allOosTrades.size,
            outOfSampleWinRatePct = if (allOosTrades.isEmpty()) null else wins.toDouble() / allOosTrades.size * 100.0,
            compoundedOutOfSampleReturnPct = compounded,
            averageOutOfSampleReturnPct = if (oosReturns.isEmpty()) null else oosReturns.average(),
            worstOutOfSampleDrawdownPct = outReports.mapNotNull { it.metrics?.maxDrawdownPct }.maxOrNull(),
            variantSelections = selections,
            note = if (windows.isEmpty()) "Not enough candles for the configured window sizes. $REPORT_NOTE" else REPORT_NOTE,
        )
        return WalkForwardReport(
            windows = results,
            aggregate = aggregate,
            syntheticResearchOnly = true,
            lookAheadGuard = true,
            engineVersion = SharedExecutionResult.ENGINE_VERSION,
        )
    }
}
