package com.fot.core.strategy.backtest

import com.fot.core.model.Direction

enum class BacktestStatus {
    OK,
    INSUFFICIENT_DATA,
    UNSUPPORTED_TIMEFRAME,
    INVALID_STRATEGY,
}

data class TradeRecord(
    val entrySignalIndex: Int,
    val entryIndex: Int,
    val exitIndex: Int,
    val direction: Direction,
    val entryTimeMs: Long,
    val exitTimeMs: Long,
    val entryPrice: Double,
    val exitPrice: Double,
    val stopPrice: Double,
    val targetPrice: Double,
    val quantity: Double,
    val riskAmount: Double,
    val grossPnl: Double,
    val commission: Double,
    val netPnl: Double,
    val rMultiple: Double,
    val exitReason: String,
)

data class PerformanceMetrics(
    val totalReturnPct: Double,
    val maxDrawdownPct: Double,
    val winRatePct: Double?,
    val profitFactor: Double?,
    val expectancyR: Double?,
    val avgTradeR: Double?,
    val tradeCount: Int,
    val exposurePct: Double,
    val sampleSize: Int,
)

data class BacktestReport(
    val status: BacktestStatus,
    val errors: List<String>,
    val metrics: PerformanceMetrics?,
    val trades: List<TradeRecord>,
    val equityCurve: List<Double>,
    val engineVersion: String,
    val startIndex: Int,
    val endIndex: Int,
    val lookAheadGuard: Boolean = true,
    val syntheticResearchOnly: Boolean = true,
    val note: String,
) {
    val isUsable: Boolean get() = status == BacktestStatus.OK
}
