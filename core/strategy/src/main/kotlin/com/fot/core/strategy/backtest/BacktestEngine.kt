package com.fot.core.strategy.backtest

import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.strategy.builder.StrategyValidator
import com.fot.core.strategy.dsl.RuleEvaluator
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule
import kotlin.math.abs

/**
 * Transaction cost assumptions. Slippage is applied as adverse price movement on both entry and
 * exit fills; commission is charged twice per round trip (entry and exit).
 *
 * Legacy type (V5 R01): the canonical cost model is core:autonomous `ExecutionCosts`; map with
 * `toExecutionCosts()` from `com.fot.core.autonomous.execution`. Kept for the legacy terminal
 * report path and its serialized form.
 */
data class CostModel(
    val commissionPerTrade: Double = 0.0,
    val slippagePct: Double = 0.02,
)

data class BacktestRequest(
    val strategy: StrategyDefinition,
    val candles: List<Candle>,
    val initialEquity: Double = 100_000.0,
    val costModel: CostModel = CostModel(),
    val timeframe: Timeframe? = null,
    val startIndex: Int = 0,
    val endIndex: Int? = null,
    val warmUpBars: Int = 50,
)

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

/**
 * Deterministic event-driven backtest engine for synthetic research.
 *
 * Rules:
 * - Signals are evaluated at bar close using only data available up to that bar index
 *   (indicators are causal; DSL operand offsets are non-negative).
 * - Entry fills at the NEXT bar open with adverse slippage.
 * - Stop-loss and take-profit are checked intrabar. If both are touched in the same bar,
 *   the stop-loss is assumed first (conservative). Gaps through a level fill at the bar open.
 * - Exit/invalidation signals at bar close fill at the next bar open; an open position at the
 *   end of the evaluation range is closed at the final bar close ("END_OF_DATA").
 * - Position size = (equity * maxRiskPerTradePercent / 100) / |entry - stop|.
 * - No live trading, no broker connectivity and no claim of real performance.
 */
object BacktestEngine {
    const val ENGINE_VERSION = "fot-backtest-1.0.0"
    const val REPORT_NOTE =
        "Synthetic research only. Produced by the deterministic FOT backtest engine on synthetic candles; not a forecast and not evidence of live performance."

    private data class PendingEntry(
        val direction: Direction,
        val signalIndex: Int,
        val stopAtr: Double?,
        val targetAtr: Double?,
    )

    private data class OpenPosition(
        val direction: Direction,
        val entrySignalIndex: Int,
        val entryIndex: Int,
        val entryPrice: Double,
        val stopPrice: Double,
        val targetPrice: Double,
        val quantity: Double,
        val riskAmount: Double,
    )

    fun run(request: BacktestRequest): BacktestReport {
        val strategy = request.strategy
        val candles = request.candles
        val requestedEnd = request.endIndex ?: (candles.size - 1)
        val validation = StrategyValidator.validate(strategy)
        if (validation.isNotEmpty()) {
            return failure(BacktestStatus.INVALID_STRATEGY, validation, request, requestedEnd)
        }
        if (request.timeframe != null && request.timeframe !in strategy.supportedTimeframes) {
            return failure(
                BacktestStatus.UNSUPPORTED_TIMEFRAME,
                listOf("Timeframe ${request.timeframe.label} is not supported by strategy '${strategy.id}'"),
                request,
                requestedEnd,
            )
        }
        if (candles.isEmpty() || request.initialEquity <= 0.0 || request.warmUpBars < 0) {
            return failure(
                BacktestStatus.INSUFFICIENT_DATA,
                listOf("No candles, non-positive initial equity or negative warm-up"),
                request,
                requestedEnd,
            )
        }
        val end = requestedEnd.coerceIn(0, candles.lastIndex)
        val start = request.startIndex.coerceIn(0, candles.lastIndex)
        val evalStart = maxOf(start, request.warmUpBars)
        if (start >= end || evalStart >= end) {
            return failure(
                BacktestStatus.INSUFFICIENT_DATA,
                listOf("Not enough bars after warm-up (need at least 2 evaluable bars for next-bar execution)"),
                request,
                end,
            )
        }

        val entryLong = RuleEvaluator.evaluate(strategy.entryRules, candles)
        val regimePass = strategy.regimeFilters.map { RuleEvaluator.evaluate(it.rule, candles) }
        val exitLong = RuleEvaluator.evaluate(strategy.exitRules, candles)
        val invalidationLong = strategy.invalidationRules?.let { RuleEvaluator.evaluate(it, candles) }
        val entryShort = strategy.shortEntryRules?.let { RuleEvaluator.evaluate(it, candles) }
        val exitShort = (strategy.shortExitRules ?: strategy.exitRules).let { RuleEvaluator.evaluate(it, candles) }
        val invalidationShort = (strategy.shortInvalidationRules ?: strategy.invalidationRules)
            ?.let { RuleEvaluator.evaluate(it, candles) }

        val atrCache = HashMap<Int, List<Double?>>()
        fun atrSeries(period: Int): List<Double?> = atrCache.getOrPut(period) {
            IndicatorRegistry.compute(
                "atr",
                IndicatorInput(candles = candles, params = mapOf("period" to period.toDouble())),
            )?.output("atr") ?: List(candles.size) { null }
        }

        val slippageRate = request.costModel.slippagePct / 100.0
        fun fillPrice(raw: Double, direction: Direction, isEntry: Boolean): Double {
            val paysHigher = (direction == Direction.LONG && isEntry) || (direction == Direction.SHORT && !isEntry)
            return if (paysHigher) raw * (1.0 + slippageRate) else raw * (1.0 - slippageRate)
        }

        fun computeStop(direction: Direction, entry: Double, stopAtr: Double?): Double? = when (val rule = strategy.stopRule) {
            is StopRule.AtrMultiple -> stopAtr?.let {
                if (direction == Direction.LONG) entry - rule.multiplier * it else entry + rule.multiplier * it
            }
            is StopRule.Percent -> if (direction == Direction.LONG) {
                entry * (1.0 - rule.percent / 100.0)
            } else {
                entry * (1.0 + rule.percent / 100.0)
            }
        }

        fun computeTarget(direction: Direction, entry: Double, stop: Double, targetAtr: Double?): Double? =
            when (val rule = strategy.targetRule) {
                is TargetRule.RiskReward -> {
                    val risk = abs(entry - stop)
                    if (direction == Direction.LONG) entry + rule.multiple * risk else entry - rule.multiple * risk
                }
                is TargetRule.AtrMultiple -> targetAtr?.let {
                    if (direction == Direction.LONG) entry + rule.multiplier * it else entry - rule.multiplier * it
                }
                is TargetRule.Percent -> if (direction == Direction.LONG) {
                    entry * (1.0 + rule.percent / 100.0)
                } else {
                    entry * (1.0 - rule.percent / 100.0)
                }
            }

        fun scheduleEntry(direction: Direction, signalIndex: Int): PendingEntry? {
            val stopRule = strategy.stopRule
            val targetRule = strategy.targetRule
            val stopAtr = if (stopRule is StopRule.AtrMultiple) atrSeries(stopRule.atrPeriod).getOrNull(signalIndex) else null
            if (stopRule is StopRule.AtrMultiple && (stopAtr == null || !stopAtr.isFinite() || stopAtr <= 0.0)) return null
            val targetAtr = if (targetRule is TargetRule.AtrMultiple) atrSeries(targetRule.atrPeriod).getOrNull(signalIndex) else null
            if (targetRule is TargetRule.AtrMultiple && (targetAtr == null || !targetAtr.isFinite() || targetAtr <= 0.0)) return null
            return PendingEntry(direction, signalIndex, stopAtr, targetAtr)
        }

        var equity = request.initialEquity
        val trades = ArrayList<TradeRecord>()
        val equityCurve = ArrayList<Double>()
        var position: OpenPosition? = null
        var pendingEntry: PendingEntry? = null
        var pendingExitReason: String? = null
        var barsInPosition = 0

        fun closeTrade(pos: OpenPosition, exitIndex: Int, rawExitPrice: Double, reason: String) {
            val exitPrice = fillPrice(rawExitPrice, pos.direction, isEntry = false)
            val gross = if (pos.direction == Direction.LONG) {
                (exitPrice - pos.entryPrice) * pos.quantity
            } else {
                (pos.entryPrice - exitPrice) * pos.quantity
            }
            val commission = 2.0 * request.costModel.commissionPerTrade
            val net = gross - commission
            equity += net
            val rMultiple = if (pos.riskAmount > 0.0) net / pos.riskAmount else 0.0
            trades.add(
                TradeRecord(
                    entrySignalIndex = pos.entrySignalIndex,
                    entryIndex = pos.entryIndex,
                    exitIndex = exitIndex,
                    direction = pos.direction,
                    entryTimeMs = candles[pos.entryIndex].openTimeEpochMs,
                    exitTimeMs = candles[exitIndex].openTimeEpochMs,
                    entryPrice = pos.entryPrice,
                    exitPrice = exitPrice,
                    stopPrice = pos.stopPrice,
                    targetPrice = pos.targetPrice,
                    quantity = pos.quantity,
                    riskAmount = pos.riskAmount,
                    grossPnl = gross,
                    commission = commission,
                    netPnl = net,
                    rMultiple = rMultiple,
                    exitReason = reason,
                ),
            )
        }

        fun tryEnter(pending: PendingEntry, index: Int): OpenPosition? {
            if (equity <= 0.0) return null
            val rawEntry = candles[index].open
            if (!rawEntry.isFinite() || rawEntry <= 0.0) return null
            val entryPrice = fillPrice(rawEntry, pending.direction, isEntry = true)
            val stop = computeStop(pending.direction, entryPrice, pending.stopAtr) ?: return null
            val target = computeTarget(pending.direction, entryPrice, stop, pending.targetAtr) ?: return null
            val bracketOk = if (pending.direction == Direction.LONG) {
                stop < entryPrice && target > entryPrice
            } else {
                stop > entryPrice && target < entryPrice
            }
            if (!bracketOk) return null
            val riskPerUnit = abs(entryPrice - stop)
            if (riskPerUnit <= 0.0) return null
            val riskAmount = equity * strategy.riskRequirements.maxRiskPerTradePercent / 100.0
            if (riskAmount <= 0.0) return null
            val quantity = riskAmount / riskPerUnit
            return OpenPosition(
                direction = pending.direction,
                entrySignalIndex = pending.signalIndex,
                entryIndex = index,
                entryPrice = entryPrice,
                stopPrice = stop,
                targetPrice = target,
                quantity = quantity,
                riskAmount = riskAmount,
            )
        }

        for (i in evalStart..end) {
            val bar = candles[i]
            // Conservative rule: no new entry is scheduled on a bar where a position exits.
            var exitedOnBar = false

            // 1. Pending exit signal from the previous close fills at this bar's open.
            val exitAtOpen = pendingExitReason
            val openPos = position
            if (openPos != null && exitAtOpen != null) {
                closeTrade(openPos, i, bar.open, exitAtOpen)
                position = null
                pendingExitReason = null
                exitedOnBar = true
            }

            // 2. Pending entry from the previous close fills at this bar's open.
            val entry = pendingEntry
            if (position == null && entry != null) {
                position = tryEnter(entry, i)
                pendingEntry = null
            }

            // 3. Intrabar stop / target checks (stop first when both are touched).
            val active = position
            if (active != null) {
                barsInPosition++
                val rawExit: Double?
                val reason: String?
                if (active.direction == Direction.LONG) {
                    val stopHit = bar.low <= active.stopPrice
                    val targetHit = bar.high >= active.targetPrice
                    if (stopHit) {
                        rawExit = if (bar.open <= active.stopPrice) bar.open else active.stopPrice
                        reason = "STOP_LOSS"
                    } else if (targetHit) {
                        rawExit = if (bar.open >= active.targetPrice) bar.open else active.targetPrice
                        reason = "TAKE_PROFIT"
                    } else {
                        rawExit = null
                        reason = null
                    }
                } else {
                    val stopHit = bar.high >= active.stopPrice
                    val targetHit = bar.low <= active.targetPrice
                    if (stopHit) {
                        rawExit = if (bar.open >= active.stopPrice) bar.open else active.stopPrice
                        reason = "STOP_LOSS"
                    } else if (targetHit) {
                        rawExit = if (bar.open <= active.targetPrice) bar.open else active.targetPrice
                        reason = "TAKE_PROFIT"
                    } else {
                        rawExit = null
                        reason = null
                    }
                }
                if (rawExit != null && reason != null) {
                    closeTrade(active, i, rawExit, reason)
                    position = null
                    exitedOnBar = true
                }
            }

            // 4. Close-of-bar signals.
            val stillOpen = position
            if (stillOpen == null) {
                if (i < end && equity > 0.0 && !exitedOnBar) {
                    val longSignal = entryLong.getOrNull(i) == true && regimePass.all { it.getOrNull(i) == true }
                    val shortSignal = entryShort?.getOrNull(i) == true
                    if (longSignal && shortSignal) {
                        // Ambiguous opposite signals on one bar: no trade is forced.
                    } else if (longSignal) {
                        pendingEntry = scheduleEntry(Direction.LONG, i)
                    } else if (shortSignal) {
                        pendingEntry = scheduleEntry(Direction.SHORT, i)
                    }
                }
            } else {
                val shouldExit: String? = if (stillOpen.direction == Direction.LONG) {
                    when {
                        exitLong.getOrNull(i) == true -> "EXIT_SIGNAL"
                        invalidationLong?.getOrNull(i) == true -> "INVALIDATION"
                        else -> null
                    }
                } else {
                    when {
                        exitShort.getOrNull(i) == true -> "EXIT_SIGNAL"
                        invalidationShort?.getOrNull(i) == true -> "INVALIDATION"
                        else -> null
                    }
                }
                if (shouldExit != null && i < end) pendingExitReason = shouldExit
            }

            // 5. Equity curve at bar close (realized + unrealized).
            val openPnl = position?.let { open ->
                if (open.direction == Direction.LONG) {
                    (bar.close - open.entryPrice) * open.quantity
                } else {
                    (open.entryPrice - bar.close) * open.quantity
                }
            } ?: 0.0
            equityCurve.add(equity + openPnl)
        }

        // Close any position still open at the final bar close.
        val leftover = position
        if (leftover != null) {
            closeTrade(leftover, end, candles[end].close, pendingExitReason ?: "END_OF_DATA")
            position = null
            if (equityCurve.isNotEmpty()) equityCurve[equityCurve.lastIndex] = equity
        }

        val finalEquity = equity
        val totalReturnPct = (finalEquity - request.initialEquity) / request.initialEquity * 100.0
        var peak = request.initialEquity
        var maxDrawdownPct = 0.0
        for (value in equityCurve) {
            if (value > peak) peak = value
            val dd = if (peak > 0.0) (peak - value) / peak * 100.0 else 0.0
            if (dd > maxDrawdownPct) maxDrawdownPct = dd
        }
        val wins = trades.count { it.netPnl > 0.0 }
        val grossProfit = trades.filter { it.netPnl > 0.0 }.sumOf { it.netPnl }
        val grossLoss = -trades.filter { it.netPnl < 0.0 }.sumOf { it.netPnl }
        val winRate: Double? = if (trades.isEmpty()) null else wins.toDouble() / trades.size * 100.0
        val profitFactor: Double? = if (grossLoss > 0.0) grossProfit / grossLoss else null
        val avgR: Double? = if (trades.isEmpty()) null else trades.sumOf { it.rMultiple } / trades.size
        val barsEvaluated = (end - evalStart + 1).coerceAtLeast(1)
        val exposurePct = barsInPosition.toDouble() / barsEvaluated * 100.0
        val metrics = PerformanceMetrics(
            totalReturnPct = totalReturnPct,
            maxDrawdownPct = maxDrawdownPct,
            winRatePct = winRate,
            profitFactor = profitFactor,
            expectancyR = avgR,
            avgTradeR = avgR,
            tradeCount = trades.size,
            exposurePct = exposurePct,
            sampleSize = trades.size,
        )
        return BacktestReport(
            status = BacktestStatus.OK,
            errors = emptyList(),
            metrics = metrics,
            trades = trades,
            equityCurve = equityCurve,
            engineVersion = ENGINE_VERSION,
            startIndex = evalStart,
            endIndex = end,
            lookAheadGuard = true,
            syntheticResearchOnly = true,
            note = REPORT_NOTE,
        )
    }

    private fun failure(
        status: BacktestStatus,
        errors: List<String>,
        request: BacktestRequest,
        endIndex: Int,
    ): BacktestReport = BacktestReport(
        status = status,
        errors = errors,
        metrics = null,
        trades = emptyList(),
        equityCurve = if (request.initialEquity > 0.0) listOf(request.initialEquity) else emptyList(),
        engineVersion = ENGINE_VERSION,
        startIndex = request.startIndex.coerceAtLeast(0),
        endIndex = endIndex.coerceAtLeast(0),
        lookAheadGuard = true,
        syntheticResearchOnly = true,
        note = REPORT_NOTE,
    )
}
