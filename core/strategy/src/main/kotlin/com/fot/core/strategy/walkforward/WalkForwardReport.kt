package com.fot.core.strategy.walkforward

import com.fot.core.strategy.backtest.BacktestReport

/** One window of a walk-forward test. Both ends of each part belong to it. */
data class BacktestWindow(
    val index: Int,
    val inSampleStart: Int,
    val inSampleEnd: Int,
    val outOfSampleStart: Int,
    val outOfSampleEnd: Int,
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
    val engineVersion: String,
)
