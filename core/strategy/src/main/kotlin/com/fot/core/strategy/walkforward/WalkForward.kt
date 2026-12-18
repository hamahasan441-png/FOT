package com.fot.core.strategy.walkforward

import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.strategy.backtest.BacktestEngine
import com.fot.core.strategy.backtest.BacktestReport
import com.fot.core.strategy.backtest.BacktestRequest
import com.fot.core.strategy.backtest.CostModel
import com.fot.core.strategy.model.StrategyDefinition

data class BacktestWindow(
    val index: Int,
    val inSampleStart: Int,
    val inSampleEnd: Int,
    val outOfSampleStart: Int,
    val outOfSampleEnd: Int,
)

/** Deterministic rolling in-sample / out-of-sample splitter. Indices are inclusive. */
@Deprecated(
    "Legacy fold splitter. Fold boundaries are single-sourced in core:autonomous TrainTestFoldPlanner (V5 R01).",
    ReplaceWith("TrainTestFoldPlanner.rolling(totalBars, inSampleBars, outOfSampleBars, stepBars)", "com.fot.core.autonomous.execution.TrainTestFoldPlanner"),
)
object SampleSplitter {
    fun rolling(
        totalBars: Int,
        inSampleBars: Int,
        outOfSampleBars: Int,
        stepBars: Int = outOfSampleBars,
    ): List<BacktestWindow> {
        require(totalBars > 0) { "totalBars must be > 0" }
        require(inSampleBars > 0) { "inSampleBars must be > 0" }
        require(outOfSampleBars > 0) { "outOfSampleBars must be > 0" }
        require(stepBars > 0) { "stepBars must be > 0" }
        val windows = ArrayList<BacktestWindow>()
        var inStart = 0
        while (true) {
            val inEnd = inStart + inSampleBars - 1
            val outStart = inEnd + 1
            val outEnd = outStart + outOfSampleBars - 1
            if (outEnd > totalBars - 1) break
            windows.add(BacktestWindow(windows.size, inStart, inEnd, outStart, outEnd))
            inStart += stepBars
        }
        return windows
    }
}

data class WalkForwardVariant(
    val label: String,
    val definition: StrategyDefinition,
)

data class WalkForwardRequest(
    val variants: List<WalkForwardVariant>,
    val candles: List<Candle>,
    val initialEquity: Double = 100_000.0,
    val costModel: CostModel = CostModel(),
    val inSampleBars: Int = 120,
    val outOfSampleBars: Int = 60,
    val stepBars: Int? = null,
    val warmUpBars: Int = 50,
    val timeframe: Timeframe? = null,
)

data class WalkForwardWindowResult(
    val window: BacktestWindow,
    val inSampleReports: Map<String, BacktestReport>,
    val selectedVariant: String?,
    val outOfSampleReport: BacktestReport?,
)

data class WalkForwardAggregate(
    val windowCount: Int,
    val evaluatedWindows: Int,
    val totalOutOfSampleTrades: Int,
    val outOfSampleWinRatePct: Double?,
    val compoundedOutOfSampleReturnPct: Double?,
    val averageOutOfSampleReturnPct: Double?,
    val worstOutOfSampleDrawdownPct: Double?,
    val variantSelections: Map<String, Int>,
    val note: String,
)

data class WalkForwardReport(
    val windows: List<WalkForwardWindowResult>,
    val aggregate: WalkForwardAggregate,
    val syntheticResearchOnly: Boolean = true,
    val lookAheadGuard: Boolean = true,
    val engineVersion: String = BacktestEngine.ENGINE_VERSION,
)

/**
 * Rolling walk-forward evaluator. For each window, every declared variant is backtested on the
 * in-sample slice only; the best in-sample variant (highest total return, first variant on ties)
 * is then evaluated once on the following out-of-sample slice. No parameter is fitted on the
 * out-of-sample slice. Synthetic research only: selection does not prove an edge.
 */
@Deprecated(
    "Legacy walk-forward runner. The canonical walk-forward engine is core:autonomous WalkForwardOptimizer (V5 R01).",
    ReplaceWith("WalkForwardOptimizer.run(request)", "com.fot.core.autonomous.execution.WalkForwardOptimizer"),
)
object WalkForwardRunner {
    const val NOTE =
        "Synthetic research only. In-sample variant selection is deterministic and does not prove an out-of-sample edge or future performance."

    fun run(request: WalkForwardRequest): WalkForwardReport {
        if (request.variants.isEmpty()) {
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
                    note = "No strategy variants were provided. $NOTE",
                ),
            )
        }
        val step = request.stepBars ?: request.outOfSampleBars
        val windows = SampleSplitter.rolling(
            totalBars = request.candles.size,
            inSampleBars = request.inSampleBars,
            outOfSampleBars = request.outOfSampleBars,
            stepBars = step,
        )
        val results = ArrayList<WalkForwardWindowResult>()
        val selections = LinkedHashMap<String, Int>()
        val outReports = ArrayList<BacktestReport>()
        for (window in windows) {
            val inReports = LinkedHashMap<String, BacktestReport>()
            var bestLabel: String? = null
            var bestReturn = Double.NEGATIVE_INFINITY
            for (variant in request.variants) {
                val report = BacktestEngine.run(
                    BacktestRequest(
                        strategy = variant.definition,
                        candles = request.candles,
                        initialEquity = request.initialEquity,
                        costModel = request.costModel,
                        timeframe = request.timeframe,
                        startIndex = window.inSampleStart,
                        endIndex = window.inSampleEnd,
                        warmUpBars = request.warmUpBars,
                    ),
                )
                inReports[variant.label] = report
                val metrics = report.metrics
                if (report.status == com.fot.core.strategy.backtest.BacktestStatus.OK && metrics != null) {
                    if (metrics.totalReturnPct > bestReturn) {
                        bestReturn = metrics.totalReturnPct
                        bestLabel = variant.label
                    }
                }
            }
            val selected = request.variants.firstOrNull { it.label == bestLabel }
            val oosReport = selected?.let { variant ->
                BacktestEngine.run(
                    BacktestRequest(
                        strategy = variant.definition,
                        candles = request.candles,
                        initialEquity = request.initialEquity,
                        costModel = request.costModel,
                        timeframe = request.timeframe,
                        startIndex = window.outOfSampleStart,
                        endIndex = window.outOfSampleEnd,
                        warmUpBars = request.warmUpBars,
                    ),
                )
            }
            if (bestLabel != null) selections[bestLabel] = (selections[bestLabel] ?: 0) + 1
            if (oosReport != null && oosReport.status == com.fot.core.strategy.backtest.BacktestStatus.OK) {
                outReports.add(oosReport)
            }
            results.add(
                WalkForwardWindowResult(
                    window = window,
                    inSampleReports = inReports,
                    selectedVariant = bestLabel,
                    outOfSampleReport = oosReport,
                ),
            )
        }
        val allOosTrades = outReports.flatMap { it.trades }
        val wins = allOosTrades.count { it.netPnl > 0.0 }
        val winRate = if (allOosTrades.isEmpty()) null else wins.toDouble() / allOosTrades.size * 100.0
        val oosReturns = outReports.mapNotNull { it.metrics?.totalReturnPct }
        val compounded: Double? = if (oosReturns.isEmpty()) {
            null
        } else {
            var growth = 1.0
            for (r in oosReturns) growth *= (1.0 + r / 100.0)
            (growth - 1.0) * 100.0
        }
        val average = if (oosReturns.isEmpty()) null else oosReturns.average()
        val worstDd = outReports.mapNotNull { it.metrics?.maxDrawdownPct }.maxOrNull()
        val aggregate = WalkForwardAggregate(
            windowCount = windows.size,
            evaluatedWindows = outReports.size,
            totalOutOfSampleTrades = allOosTrades.size,
            outOfSampleWinRatePct = winRate,
            compoundedOutOfSampleReturnPct = compounded,
            averageOutOfSampleReturnPct = average,
            worstOutOfSampleDrawdownPct = worstDd,
            variantSelections = selections,
            note = if (windows.isEmpty()) "Not enough candles for the configured window sizes. $NOTE" else NOTE,
        )
        return WalkForwardReport(windows = results, aggregate = aggregate)
    }
}
