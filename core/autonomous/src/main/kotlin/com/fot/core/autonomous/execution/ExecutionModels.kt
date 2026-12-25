package com.fot.core.autonomous.execution

import com.fot.core.model.Direction
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/**
 * Execution cost assumptions. Every component is explicit so reports can show cost attribution:
 * - spread: half the configured spread is paid adversely on entry and exit (spreadTicks * tickSize / 2).
 * - slippage: adverse percentage on every fill.
 * - commission: `commissionPerTrade` on every fill order plus `commissionPerUnit` per unit filled
 *   plus `commissionPct` percent of the money that changes hands.
 * - swap: `swapPerBar` per unit held for each bar in a position. The funding of a perpetual is no assumption: it comes
 *   with the bars ([BarRules.fundingAtClose]) and is added to the swap of a trade. It is negative when the trade received more than it paid.
 * - latency: orders become eligible at `signalIndex + 1 + latencyBars` open.
 * - partial fills: when enabled, a bar whose volume is below `partialFillVolumeThreshold` fills
 *   only `clamp(volume / threshold, 0.25, maxFillFraction)` of the remaining order; the rest stays
 *   pending for the next bar. This is a deterministic simulation model, not a market microstructure
 *   forecast.
 */
@Serializable
data class ExecutionCosts(
    val spreadTicks: Double = 0.0,
    val tickSize: Double = 0.0001,
    val commissionPerUnit: Double = 0.0,
    val commissionPerTrade: Double = 0.0,
    val slippagePct: Double = 0.02,
    val swapPerBar: Double = 0.0,
    val latencyBars: Int = 0,
    val allowPartialFills: Boolean = false,
    val partialFillVolumeThreshold: Double = 0.0,
    val maxFillFraction: Double = 1.0,
    /** Left out of saved text while it is zero, so hashes of plans without it stay the same. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val commissionPct: Double = 0.0,
) {
    init {
        require(commissionPct.isFinite() && commissionPct >= 0.0) { "percent commission must be finite and non-negative" }
        require(spreadTicks.isFinite() && spreadTicks >= 0.0 && tickSize.isFinite() && tickSize > 0.0) { "spread ticks and tick size must be finite and non-negative" }
        require(slippagePct.isFinite() && slippagePct >= 0.0 && commissionPerUnit.isFinite() && commissionPerUnit >= 0.0 && commissionPerTrade.isFinite() && commissionPerTrade >= 0.0) { "costs must be finite and non-negative" }
        require(swapPerBar.isFinite() && swapPerBar >= 0.0 && latencyBars >= 0) { "swap and latency must be finite and non-negative" }
        require(partialFillVolumeThreshold.isFinite() && partialFillVolumeThreshold >= 0.0) { "partial fill threshold must be finite and non-negative" }
        require(maxFillFraction.isFinite() && maxFillFraction > 0.0 && maxFillFraction <= 1.0) { "max fill fraction must be finite and in (0,1]" }
    }

    val halfSpread: Double get() = (spreadTicks * tickSize) / 2.0

    fun fillPrice(rawPrice: Double, direction: Direction, isEntry: Boolean): Double {
        val paysSpread = (direction == Direction.LONG && isEntry) || (direction == Direction.SHORT && !isEntry)
        val spreadAdjusted = if (paysSpread) rawPrice + halfSpread else rawPrice - halfSpread
        val paysSlippage = (direction == Direction.LONG) == isEntry
        val slip = slippagePct / 100.0
        return if (paysSlippage) spreadAdjusted * (1.0 + slip) else spreadAdjusted * (1.0 - slip)
    }

    fun priceBreakdown(rawPrice: Double, direction: Direction, isEntry: Boolean, quantity: Double): PriceBreakdown {
        val paysSpread = (direction == Direction.LONG && isEntry) || (direction == Direction.SHORT && !isEntry)
        val spreadAdjusted = if (paysSpread) rawPrice + halfSpread else rawPrice - halfSpread
        val paysSlippage = (direction == Direction.LONG) == isEntry
        val slip = slippagePct / 100.0
        val final = if (paysSlippage) spreadAdjusted * (1.0 + slip) else spreadAdjusted * (1.0 - slip)
        return PriceBreakdown(
            price = final,
            spreadCost = kotlin.math.abs(spreadAdjusted - rawPrice) * quantity,
            slippageCost = kotlin.math.abs(final - spreadAdjusted) * quantity,
        )
    }

    /** Paid in cash on every fill. Spread and slippage are not: the fill price already contains them. */
    fun commission(quantity: Double, price: Double): Double =
        commissionPerTrade + commissionPerUnit * quantity + commissionPct / 100.0 * price * quantity

    /** At least one cost is charged. */
    val isCostly: Boolean
        get() = spreadTicks > 0.0 || slippagePct > 0.0 || commissionPerTrade > 0.0 || commissionPerUnit > 0.0 || commissionPct > 0.0 || swapPerBar > 0.0

    val assumptionNote: String
        get() = "OHLCV candles only: fills occur at the next eligible bar open with latency ${latencyBars} bar(s). " +
            "When stop and target are both touched in one bar, stop-first is assumed and the trade is flagged as ambiguous; " +
            "tick-level ordering is not available. Spread/slippage/commission/swap are explicit model assumptions."
}

data class PriceBreakdown(val price: Double, val spreadCost: Double, val slippageCost: Double)

/** Optional position management shared by backtesting and paper trading. */
@Serializable
data class PositionManagement(
    val breakevenAtR: Double? = null,
    val trailingStopAtrMultiple: Double? = null,
    val trailingStopAtrPeriod: Int = 14,
    val partialExitAtR: Double? = null,
    val partialExitFraction: Double = 0.0,
    val maxBarsInTrade: Int? = null,
) {
    init {
        require(breakevenAtR == null || (breakevenAtR.isFinite() && breakevenAtR > 0.0)) { "breakeven R must be finite and positive" }
        require(trailingStopAtrMultiple == null || (trailingStopAtrMultiple.isFinite() && trailingStopAtrMultiple > 0.0)) { "trailing ATR multiple must be finite and positive" }
        require(partialExitAtR == null || (partialExitAtR.isFinite() && partialExitAtR > 0.0)) { "partial exit R must be finite and positive" }
        require(partialExitFraction.isFinite() && partialExitFraction in 0.0..1.0) { "partial exit fraction must be finite and in [0,1]" }
        require(maxBarsInTrade == null || maxBarsInTrade > 0) { "max bars in trade must be positive" }
    }
}

@Serializable
/** LOOK_AHEAD_DETECTED (V5 H02): the signal model read bars after the decision bar; the run is aborted. */
enum class ExecutionStatus { OK, INSUFFICIENT_DATA, INVALID_STRATEGY, UNSUPPORTED_TIMEFRAME, LOOK_AHEAD_DETECTED }

@Serializable
enum class AnnotationType { ENTRY, EXIT, STOP_LOSS, TAKE_PROFIT, PARTIAL_EXIT, STOP_MOVED, INVALIDATION, STRATEGY_EVENT, TIME_EXIT }

/** Chart-native execution annotation for backtest/replay overlays. */
@Serializable
data class BarAnnotation(
    val id: String,
    val type: AnnotationType,
    val index: Int,
    val timeMs: Long,
    val price: Double,
    val label: String,
    val direction: Direction? = null,
    val tradeId: String? = null,
    val detail: String = "",
)

@Serializable
data class ExecutionFill(
    val index: Int,
    val timeMs: Long,
    val price: Double,
    val quantity: Double,
    val side: String,
    val commission: Double,
    val spreadCost: Double,
    val slippageCost: Double,
    val reason: String,
    val fractionOfOrder: Double = 1.0,
)

/** Completed simulated round-trip trade with explicit cost attribution and MAE/MFE. */
@Serializable
data class SimulatedTrade(
    val id: String,
    val symbol: String,
    val timeframeLabel: String,
    val strategyId: String,
    val strategyVersion: String,
    val direction: Direction,
    val entrySignalIndex: Int,
    val entryIndex: Int,
    val exitIndex: Int,
    val entryTimeMs: Long,
    val exitTimeMs: Long,
    val entryPrice: Double,
    val exitPrice: Double,
    val initialStopPrice: Double,
    val finalStopPrice: Double,
    val targetPrice: Double,
    val quantity: Double,
    val riskPerUnit: Double,
    val initialRiskAmount: Double,
    /** Result at the prices of the bars, before every cost. */
    val grossPnl: Double,
    val commission: Double,
    val spreadCost: Double,
    val slippageCost: Double,
    val swapCost: Double,
    /** [grossPnl] minus [totalCosts], each cost counted once. */
    val netPnl: Double,
    val rMultiple: Double,
    val exitReason: String,
    val ambiguousIntrabar: Boolean,
    val intrabarAssumption: String,
    val maeR: Double?,
    val mfeR: Double?,
    val durationBars: Int,
    /** The market state at the close of the signal bar, which is all that the entry could know. */
    val entryRegime: String,
    val partialExited: Boolean,
    val fills: List<ExecutionFill>,
    val entryContext: Map<String, String> = emptyMap(),
    val syntheticResearchOnly: Boolean = true,
    val entryReason: String = "",
    val exitDetail: String = "",
) {
    val totalCosts: Double get() = commission + spreadCost + slippageCost + swapCost
    val isWin: Boolean get() = netPnl > 0.0
}

@Serializable
data class ExecutionConfig(
    val initialEquity: Double = 100_000.0,
    val costs: ExecutionCosts = ExecutionCosts(),
    val startIndex: Int = 0,
    val endIndex: Int? = null,
    val warmUpBars: Int = 50,
    val riskPerTradePct: Double? = null,
    val positionManagement: PositionManagement = PositionManagement(),
    val applyRegimeRegimeToShorts: Boolean = true,
    val forceCloseAtEnd: Boolean = true,
    val strategyId: String = "unknown",
    val strategyVersion: String = "0.0.0",
    val entryRegimeByIndex: List<String>? = null,
    /** The account that trades, or null for any amount with money that never runs out. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val account: AccountTerms? = null,
)

/** Snapshot of a simulated position still open at the end of a replay prefix (no future bars used). */
@Serializable
data class OpenPositionSnapshot(
    val id: String,
    val symbol: String,
    val direction: Direction,
    val entrySignalIndex: Int,
    val entryIndex: Int,
    val entryTimeMs: Long,
    val entryPrice: Double,
    val initialStopPrice: Double,
    val currentStopPrice: Double,
    val targetPrice: Double,
    val quantity: Double,
    val remainingUnfilled: Double,
    val riskPerUnit: Double,
    val plannedRiskAmount: Double,
    val currentPrice: Double,
    val unrealizedPnl: Double,
    val unrealizedR: Double,
    val barsHeld: Int,
    val entryRegime: String,
    val partialExitDone: Boolean,
    val breakevenDone: Boolean,
    val entryContext: Map<String, String> = emptyMap(),
)

@Serializable
data class SharedExecutionResult(
    val status: ExecutionStatus,
    val errors: List<String>,
    val trades: List<SimulatedTrade>,
    val equityCurve: List<Double>,
    val annotations: List<BarAnnotation>,
    val fills: List<ExecutionFill>,
    val barsEvaluated: Int,
    val barsInMarket: Int,
    val startIndex: Int,
    val endIndex: Int,
    val finalEquity: Double,
    val initialEquity: Double,
    val openPosition: OpenPositionSnapshot? = null,
    val lookAheadGuard: Boolean = true,
    val syntheticResearchOnly: Boolean = true,
    val engineVersion: String = ENGINE_VERSION,
    val intrabarNote: String = INTRABAR_NOTE,
    val warnings: List<String> = emptyList(),
    /** What the account did to the orders, or null for a run without one. */
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val account: AccountUse? = null,
) {
    companion object {
        const val ENGINE_VERSION = "fot-shared-execution-2.3.2"
        const val INTRABAR_NOTE =
            "OHLC candles only. Stop/target ordering inside a bar is ambiguous; stop-first is assumed and flagged. " +
                "Tick-level execution accuracy is not claimed."
    }
}
