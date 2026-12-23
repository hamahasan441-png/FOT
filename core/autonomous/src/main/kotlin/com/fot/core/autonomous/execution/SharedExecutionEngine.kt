package com.fot.core.autonomous.execution

import com.fot.core.common.format.PriceFormatter
import com.fot.core.indicators.IndicatorInput
import com.fot.core.indicators.IndicatorRegistry
import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.model.Timeframe
import com.fot.core.strategy.builder.StrategyValidator
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule
import java.util.Locale
import kotlin.math.abs

/**
 * Single candle-by-candle execution kernel shared by the Backtest Lab, replay strategy sessions
 * and research/paper-forward simulation. Signals are evaluated with [SharedStrategyEvaluator]
 * (causal indicator/rule engine); the kernel never looks at a bar after the current one.
 *
 * Fill rules:
 * - A signal at the close of bar i is eligible at the open of bar `i + 1 + latencyBars`.
 * - Stop-loss and take-profit are checked intrabar. If both are touched, stop-first is assumed
 *   (conservative) and the trade is flagged `ambiguousIntrabar`.
 * - Partial fills follow [ExecutionCosts.allowPartialFills]; otherwise orders fill fully.
 * - Planned partial exits, breakeven and trailing stops follow [PositionManagement].
 */
class SharedExecutionEngine(
    private val strategy: StrategyDefinition,
    private val candles: List<Candle>,
    private val symbol: String,
    private val timeframeLabel: String,
    private val config: ExecutionConfig,
    private val timeframe: Timeframe? = null,
    private val signals: List<StrategySignal>? = null,
    /**
     * V5 H02: the model that produced (or produces) the signals. When [signals] is null it is the
     * signal source (default: the strategy DSL); either way [PointInTimeGuard] checks it for look-ahead.
     */
    private val signalModel: SignalModel? = null,
    /** ATR by period over all [candles], when the caller already has it. */
    private val atrOf: ((Int) -> List<Double?>)? = null,
) {
    private data class PendingEntryOrder(
        val direction: Direction,
        val signalIndex: Int,
        val dueIndex: Int,
        val signalTimeMs: Long,
        val orderQty: Double = 0.0,
        val stop: Double = 0.0,
        val target: Double = 0.0,
        val riskPerUnit: Double = 0.0,
        val riskAmount: Double = 0.0,
        val remainingQty: Double = 0.0,
        val fixed: Boolean = false,
    )

    private data class PendingExitOrder(val reason: String, val dueIndex: Int)

    private class OpenPosition(
        val id: String,
        val direction: Direction,
        val entrySignalIndex: Int,
        val entryIndex: Int,
        val initialStop: Double,
        var stop: Double,
        val target: Double,
        val riskPerUnit: Double,
        val plannedRiskAmount: Double,
        var qty: Double,
        var intendedQty: Double,
        var remainingUnfilled: Double,
        var avgEntryPrice: Double,
        /** Result of the closed part at fill prices, so after spread and slippage. */
        var realizedGross: Double = 0.0,
        var commission: Double = 0.0,
        var spreadCost: Double = 0.0,
        var slippageCost: Double = 0.0,
        var swapCost: Double = 0.0,
        var barsHeld: Int = 0,
        var partialExitDone: Boolean = false,
        var breakevenDone: Boolean = false,
        var ambiguous: Boolean = false,
        var worstPrice: Double = avgEntryPrice,
        var bestPrice: Double = avgEntryPrice,
        val entryRegime: String,
        val entryContext: Map<String, String>,
        val fills: MutableList<ExecutionFill> = ArrayList(),
    ) {
        var lastExitPrice: Double = avgEntryPrice
        var lastExitTimeMs: Long = 0L
        var lastExitIndex: Int = entryIndex
    }

    fun run(): SharedExecutionResult {
        val validation = StrategyValidator.validate(strategy)
        if (validation.isNotEmpty()) return failure(ExecutionStatus.INVALID_STRATEGY, validation)
        if (timeframe != null && timeframe !in strategy.supportedTimeframes) {
            return failure(
                ExecutionStatus.UNSUPPORTED_TIMEFRAME,
                listOf("Timeframe ${timeframe.label} is not supported by strategy '${strategy.id}'"),
            )
        }
        if (candles.isEmpty() || !config.initialEquity.isFinite() || config.initialEquity <= 0.0 || config.warmUpBars < 0 || config.startIndex < 0) {
            return failure(ExecutionStatus.INSUFFICIENT_DATA, listOf("No candles, non-positive/non-finite equity, or invalid start/warm-up"))
        }
        val configuredRiskPct = config.riskPerTradePct
        if (configuredRiskPct != null && (!configuredRiskPct.isFinite() || configuredRiskPct <= 0.0 || configuredRiskPct > 100.0)) {
            return failure(ExecutionStatus.INVALID_STRATEGY, listOf("riskPerTradePct must be finite and in (0,100]"))
        }
        val end = (config.endIndex ?: candles.lastIndex).coerceIn(0, candles.lastIndex)
        val start = config.startIndex.coerceIn(0, candles.lastIndex)
        val evalStart = maxOf(start, config.warmUpBars)
        if (evalStart >= end) {
            return failure(ExecutionStatus.INSUFFICIENT_DATA, listOf("Not enough bars after warm-up (need at least 2 evaluable bars)"))
        }
        if ((1 until candles.size).any { candles[it].openTimeEpochMs <= candles[it - 1].openTimeEpochMs }) {
            return failure(ExecutionStatus.INSUFFICIENT_DATA, listOf("Candle series must be strictly ordered by open time"))
        }

        val model = signalModel ?: if (signals == null) DslSignalModel(strategy, config.applyRegimeRegimeToShorts) else null
        val signalList = signals ?: model!!.signals(candles)
        if (model != null) {
            PointInTimeGuard.verify(model, candles, evalStart, end, reference = signalList)?.let { violation ->
                return failure(ExecutionStatus.LOOK_AHEAD_DETECTED, listOf(violation.message))
            }
        }
        val costs = config.costs
        val management = config.positionManagement
        val atrCache = HashMap<Int, List<Double?>>()
        fun atrSeries(period: Int): List<Double?> = atrOf?.invoke(period) ?: atrCache.getOrPut(period) {
            IndicatorRegistry.compute("atr", IndicatorInput(candles = candles, params = mapOf("period" to period.toDouble())))?.output("atr")
                ?: List(candles.size) { null }
        }

        val trades = ArrayList<SimulatedTrade>()
        val annotations = ArrayList<BarAnnotation>()
        val equityCurve = ArrayList<Double>()
        val warnings = ArrayList<String>()
        var annotationCounter = 0
        fun annotate(type: AnnotationType, index: Int, price: Double, label: String, direction: Direction? = null, tradeId: String? = null, detail: String = "") {
            annotations.add(
                BarAnnotation(
                    id = "ann_${++annotationCounter}",
                    type = type,
                    index = index,
                    timeMs = candles.getOrNull(index)?.openTimeEpochMs ?: 0L,
                    price = price,
                    label = label,
                    direction = direction,
                    tradeId = tradeId,
                    detail = detail,
                ),
            )
        }

        val riskPct = config.riskPerTradePct ?: strategy.riskRequirements.maxRiskPerTradePercent
        if (!riskPct.isFinite() || riskPct <= 0.0 || riskPct > 100.0) {
            return failure(ExecutionStatus.INVALID_STRATEGY, listOf("Strategy risk per trade must be finite and in (0,100]"))
        }
        if (management.partialExitAtR != null && management.partialExitFraction <= 0.0) {
            warnings.add("Partial exit R is configured without a positive partialExitFraction; no partial exit will be taken.")
        }

        var equity = config.initialEquity
        var position: OpenPosition? = null
        var pendingEntry: PendingEntryOrder? = null
        var pendingExit: PendingExitOrder? = null
        var barsInMarket = 0
        var tradeCounter = 0

        fun fillFraction(bar: Candle): Double {
            if (!costs.allowPartialFills || costs.partialFillVolumeThreshold <= 0.0) return 1.0
            val vol = if (bar.volume.isFinite() && bar.volume > 0.0) bar.volume else costs.partialFillVolumeThreshold * 0.25
            val raw = vol / costs.partialFillVolumeThreshold
            return raw.coerceIn(0.25, costs.maxFillFraction.coerceIn(0.25, 1.0))
        }

        fun computeStop(direction: Direction, entry: Double, signalIndex: Int): Double? = when (val rule = strategy.stopRule) {
            is StopRule.AtrMultiple -> atrSeries(rule.atrPeriod).getOrNull(signalIndex)?.takeIf { it.isFinite() && it > 0.0 }?.let { atr ->
                if (direction == Direction.LONG) entry - rule.multiplier * atr else entry + rule.multiplier * atr
            }
            is StopRule.Percent -> if (direction == Direction.LONG) entry * (1.0 - rule.percent / 100.0) else entry * (1.0 + rule.percent / 100.0)
        }

        fun computeTarget(direction: Direction, entry: Double, stop: Double, signalIndex: Int): Double? = when (val rule = strategy.targetRule) {
            is TargetRule.RiskReward -> {
                val risk = abs(entry - stop)
                if (direction == Direction.LONG) entry + rule.multiple * risk else entry - rule.multiple * risk
            }
            is TargetRule.AtrMultiple -> atrSeries(rule.atrPeriod).getOrNull(signalIndex)?.takeIf { it.isFinite() && it > 0.0 }?.let { atr ->
                if (direction == Direction.LONG) entry + rule.multiplier * atr else entry - rule.multiplier * atr
            }
            is TargetRule.Percent -> if (direction == Direction.LONG) entry * (1.0 + rule.percent / 100.0) else entry * (1.0 - rule.percent / 100.0)
        }

        fun bracketOk(direction: Direction, entry: Double, stop: Double, target: Double): Boolean =
            entry > 0.0 && stop > 0.0 && target > 0.0 && if (direction == Direction.LONG) stop < entry && target > entry else stop > entry && target < entry

        fun addEntryFill(pos: OpenPosition, index: Int, rawPrice: Double, requestedQty: Double, fraction: Double, reason: String): Double {
            val qty = requestedQty.coerceAtMost(pos.remainingUnfilled.coerceAtLeast(0.0)).coerceAtLeast(0.0)
            if (qty <= 0.0) return 0.0
            val bd = costs.priceBreakdown(rawPrice, pos.direction, isEntry = true, quantity = qty)
            val commission = costs.commission(qty, bd.price)
            val newQty = pos.qty + qty
            pos.avgEntryPrice = if (newQty > 0.0) (pos.avgEntryPrice * pos.qty + bd.price * qty) / newQty else bd.price
            pos.qty = newQty
            pos.remainingUnfilled = (pos.remainingUnfilled - qty).coerceAtLeast(0.0)
            pos.commission += commission
            pos.spreadCost += bd.spreadCost
            pos.slippageCost += bd.slippageCost
            pos.fills.add(
                ExecutionFill(
                    index = index,
                    timeMs = candles[index].openTimeEpochMs,
                    price = bd.price,
                    quantity = qty,
                    side = "ENTRY",
                    commission = commission,
                    spreadCost = bd.spreadCost,
                    slippageCost = bd.slippageCost,
                    reason = reason,
                    fractionOfOrder = fraction,
                ),
            )
            return qty
        }

        fun filledEntryQty(pos: OpenPosition): Double = pos.fills.filter { it.side == "ENTRY" }.sumOf { it.quantity }

        fun finalizeTrade(pos: OpenPosition, index: Int, reason: String, exitDetail: String) {
            val swap = pos.swapCost
            val net = pos.realizedGross - pos.commission - swap
            equity += net
            val filledQty = filledEntryQty(pos)
            val actualRiskAmount = pos.riskPerUnit * filledQty
            val maeR = if (pos.riskPerUnit > 0.0) {
                if (pos.direction == Direction.LONG) (pos.worstPrice - pos.avgEntryPrice) / pos.riskPerUnit else (pos.avgEntryPrice - pos.bestPrice) / pos.riskPerUnit
            } else null
            val mfeR = if (pos.riskPerUnit > 0.0) {
                if (pos.direction == Direction.LONG) (pos.bestPrice - pos.avgEntryPrice) / pos.riskPerUnit else (pos.avgEntryPrice - pos.worstPrice) / pos.riskPerUnit
            } else null
            trades.add(
                SimulatedTrade(
                    id = pos.id,
                    symbol = symbol,
                    timeframeLabel = timeframeLabel,
                    strategyId = strategy.id,
                    strategyVersion = strategy.version,
                    direction = pos.direction,
                    entrySignalIndex = pos.entrySignalIndex,
                    entryIndex = pos.entryIndex,
                    exitIndex = index,
                    entryTimeMs = candles[pos.entryIndex].openTimeEpochMs,
                    exitTimeMs = candles[index].openTimeEpochMs,
                    entryPrice = pos.avgEntryPrice,
                    exitPrice = pos.lastExitPrice.takeIf { it > 0.0 } ?: pos.avgEntryPrice,
                    initialStopPrice = pos.initialStop,
                    finalStopPrice = pos.stop,
                    targetPrice = pos.target,
                    quantity = filledQty,
                    riskPerUnit = pos.riskPerUnit,
                    initialRiskAmount = actualRiskAmount,
                    grossPnl = pos.realizedGross + pos.spreadCost + pos.slippageCost,
                    commission = pos.commission,
                    spreadCost = pos.spreadCost,
                    slippageCost = pos.slippageCost,
                    swapCost = swap,
                    netPnl = net,
                    rMultiple = if (actualRiskAmount > 0.0) net / actualRiskAmount else 0.0,
                    exitReason = reason,
                    ambiguousIntrabar = pos.ambiguous,
                    intrabarAssumption = SharedExecutionResult.INTRABAR_NOTE,
                    maeR = maeR,
                    mfeR = mfeR,
                    durationBars = (index - pos.entryIndex + 1).coerceAtLeast(1),
                    entryRegime = pos.entryRegime,
                    partialExited = pos.partialExitDone,
                    fills = pos.fills.toList(),
                    entryContext = pos.entryContext,
                    entryReason = pos.entryContext["entryRule"] ?: "Entry signal matched the strategy rules at the signal bar close.",
                    exitDetail = exitDetail,
                ),
            )
        }

        /**
         * Closes part or all of the position at [rawPrice]. When partial fills are enabled and the
         * bar volume is low, only a fraction of the remaining quantity is closed and `partial` is
         * true in the return value so the caller can schedule the remainder at the next open.
         */
        fun closeQuantity(
            pos: OpenPosition,
            index: Int,
            rawPrice: Double,
            reason: String,
            requestedFraction: Double,
            limitedByVolume: Boolean,
            detail: String,
        ): Boolean {
            if (pos.qty <= 0.0) return true
            val fraction = if (limitedByVolume) minOf(requestedFraction, fillFraction(candles[index])) else requestedFraction
            val qtyToClose = (pos.qty * fraction.coerceIn(1e-9, 1.0)).coerceAtMost(pos.qty)
            if (qtyToClose <= 0.0) return false
            val bd = costs.priceBreakdown(rawPrice, pos.direction, isEntry = false, quantity = qtyToClose)
            val commission = costs.commission(qtyToClose, bd.price)
            val gross = if (pos.direction == Direction.LONG) {
                (bd.price - pos.avgEntryPrice) * qtyToClose
            } else {
                (pos.avgEntryPrice - bd.price) * qtyToClose
            }
            pos.realizedGross += gross
            pos.commission += commission
            pos.spreadCost += bd.spreadCost
            pos.slippageCost += bd.slippageCost
            pos.qty -= qtyToClose
            pos.lastExitPrice = bd.price
            pos.lastExitTimeMs = candles[index].openTimeEpochMs
            pos.lastExitIndex = index
            pos.fills.add(
                ExecutionFill(
                    index = index,
                    timeMs = candles[index].openTimeEpochMs,
                    price = bd.price,
                    quantity = qtyToClose,
                    side = "EXIT",
                    commission = commission,
                    spreadCost = bd.spreadCost,
                    slippageCost = bd.slippageCost,
                    reason = reason,
                    fractionOfOrder = fraction,
                ),
            )
            val annotationType = when (reason) {
                "STOP_LOSS" -> AnnotationType.STOP_LOSS
                "TAKE_PROFIT" -> AnnotationType.TAKE_PROFIT
                "PARTIAL_EXIT_AT_R" -> AnnotationType.PARTIAL_EXIT
                "INVALIDATION" -> AnnotationType.INVALIDATION
                "TIME_EXIT" -> AnnotationType.TIME_EXIT
                else -> AnnotationType.EXIT
            }
            annotate(annotationType, index, bd.price, "$reason ${pos.direction.name}", pos.direction, pos.id, detail)
            if (pos.qty <= pos.intendedQty * 1e-9) {
                pos.qty = 0.0
                finalizeTrade(pos, index, reason, detail)
                return true
            }
            return false
        }

        var finalEquityForCurve = equity
        for (i in evalStart..end) {
            val bar = candles[i]

            // 1. Pending exit signal at this bar's open.
            var pos = position
            if (pos != null && pendingExit != null && i >= pendingExit!!.dueIndex) {
                val exitOrder = pendingExit!!
                val closed = closeQuantity(pos, i, bar.open, exitOrder.reason, 1.0, limitedByVolume = true, detail = "Exit order eligible at bar $i open")
                if (closed) {
                    position = null
                    pendingExit = null
                    pendingEntry = null
                } else {
                    pendingExit = PendingExitOrder(exitOrder.reason, i + 1)
                }
                pos = position
            }

            // 2. Pending entry order at this bar's open (first fill or partial-fill remainder).
            val entryOrder = pendingEntry
            if (pos == null && entryOrder != null && !entryOrder.fixed && i >= entryOrder.dueIndex) {
                val rawOpen = bar.open
                if (rawOpen.isFinite() && rawOpen > 0.0 && equity > 0.0 && riskPct > 0.0) {
                    val fillPrice = costs.fillPrice(rawOpen, entryOrder.direction, isEntry = true)
                    val stop = computeStop(entryOrder.direction, fillPrice, entryOrder.signalIndex)
                    val target = if (stop != null) computeTarget(entryOrder.direction, fillPrice, stop, entryOrder.signalIndex) else null
                    if (stop != null && target != null && bracketOk(entryOrder.direction, fillPrice, stop, target)) {
                        val riskPerUnit = abs(fillPrice - stop)
                        val riskAmount = equity * riskPct / 100.0
                        val orderQty = if (riskPerUnit > 0.0) riskAmount / riskPerUnit else 0.0
                        if (riskPerUnit > 0.0 && orderQty.isFinite() && orderQty > 0.0) {
                            val frac = fillFraction(bar)
                            val firstQty = orderQty * frac
                            val sig = signalList.getOrNull(entryOrder.signalIndex)
                            // The state of the fill bar is known only at its close, after the entry.
                            val regime = config.entryRegimeByIndex?.getOrNull(entryOrder.signalIndex) ?: "UNKNOWN"
                            val entryContext = mapOf(
                                "signalIndex" to entryOrder.signalIndex.toString(),
                                "regime" to regime,
                                "entryRule" to "Strategy entry rules matched at bar ${entryOrder.signalIndex} close; filled at bar $i open.",
                                "atrAtSignal" to (when (val sr = strategy.stopRule) {
                                    is StopRule.AtrMultiple -> atrSeries(sr.atrPeriod).getOrNull(entryOrder.signalIndex)?.toString()
                                    else -> null
                                } ?: "n/a"),
                                "latencyBars" to costs.latencyBars.toString(),
                                "signalTimeMs" to (sig?.timeMs ?: entryOrder.signalTimeMs).toString(),
                            )
                            val newPos = OpenPosition(
                                id = "trade_${++tradeCounter}",
                                direction = entryOrder.direction,
                                entrySignalIndex = entryOrder.signalIndex,
                                entryIndex = i,
                                initialStop = stop,
                                stop = stop,
                                target = target,
                                riskPerUnit = riskPerUnit,
                                plannedRiskAmount = riskAmount,
                                qty = 0.0,
                                intendedQty = orderQty,
                                remainingUnfilled = orderQty,
                                avgEntryPrice = fillPrice,
                                worstPrice = fillPrice,
                                bestPrice = fillPrice,
                                entryRegime = regime,
                                entryContext = entryContext,
                            )
                            newPos.lastExitTimeMs = bar.openTimeEpochMs
                            val filled = addEntryFill(newPos, i, rawOpen, firstQty, frac, "ENTRY_${entryOrder.direction.name}")
                            if (filled <= 0.0) {
                                // Rejected first fill.
                            } else {
                                annotate(AnnotationType.ENTRY, i, newPos.avgEntryPrice, "ENTRY ${newPos.direction.name}", newPos.direction, newPos.id, "Order quantity $orderQty; filled ${"%.4f".format(Locale.ROOT, filled)} at bar $i open")
                                position = newPos
                                pos = newPos
                                pendingEntry = if (newPos.remainingUnfilled > orderQty * 1e-9) {
                                    PendingEntryOrder(
                                        direction = entryOrder.direction,
                                        signalIndex = entryOrder.signalIndex,
                                        dueIndex = i + 1,
                                        signalTimeMs = entryOrder.signalTimeMs,
                                        orderQty = orderQty,
                                        stop = stop,
                                        target = target,
                                        riskPerUnit = riskPerUnit,
                                        riskAmount = riskAmount,
                                        remainingQty = newPos.remainingUnfilled,
                                        fixed = true,
                                    )
                                } else {
                                    null
                                }
                            }
                        }
                    }
                }
                if (position == null && pendingEntry === entryOrder) pendingEntry = null
            } else if (pos != null && entryOrder != null && entryOrder.fixed && pos.remainingUnfilled > pos.intendedQty * 1e-9) {
                val frac = fillFraction(bar)
                val addQty = pos.remainingUnfilled * frac
                if (addQty > 0.0) {
                    val filled = addEntryFill(pos, i, bar.open, addQty, frac, "ENTRY_ADD_${pos.direction.name}")
                    if (filled > 0.0) {
                        annotate(AnnotationType.ENTRY, i, pos.avgEntryPrice, "ENTRY ADD ${pos.direction.name}", pos.direction, pos.id, "Partial fill remainder at bar $i open")
                    }
                }
                pendingEntry = if (pos.remainingUnfilled > pos.intendedQty * 1e-9) entryOrder.copy(dueIndex = i + 1, remainingQty = pos.remainingUnfilled) else null
            }

            // 3. Intrabar checks.
            pos = position
            if (pos != null) {
                barsInMarket++
                pos.barsHeld++
                pos.bestPrice = maxOf(pos.bestPrice, bar.high)
                pos.worstPrice = minOf(pos.worstPrice, bar.low)
                pos.swapCost += costs.swapPerBar * pos.qty

                val stopHit = if (pos.direction == Direction.LONG) bar.low <= pos.stop else bar.high >= pos.stop
                val targetHit = if (pos.direction == Direction.LONG) bar.high >= pos.target else bar.low <= pos.target
                if (stopHit && targetHit) pos.ambiguous = true

                var closed = false
                var pendingAfterBar: PendingExitOrder? = null
                if (stopHit) {
                    val rawExit = if (pos.direction == Direction.LONG) {
                        if (bar.open <= pos.stop) bar.open else pos.stop
                    } else {
                        if (bar.open >= pos.stop) bar.open else pos.stop
                    }
                    closed = closeQuantity(pos, i, rawExit, "STOP_LOSS", 1.0, limitedByVolume = true, detail = "Stop ${PriceFormatter.text(pos.stop)} hit; intrabar order is OHLC-ambiguous when both stop and target are touched.")
                    if (!closed) pendingAfterBar = PendingExitOrder("STOP_LOSS", i + 1)
                } else if (targetHit) {
                    val rawExit = if (pos.direction == Direction.LONG) {
                        if (bar.open >= pos.target) bar.open else pos.target
                    } else {
                        if (bar.open <= pos.target) bar.open else pos.target
                    }
                    closed = closeQuantity(pos, i, rawExit, "TAKE_PROFIT", 1.0, limitedByVolume = true, detail = "Target ${PriceFormatter.text(pos.target)} reached.")
                    if (!closed) pendingAfterBar = PendingExitOrder("TAKE_PROFIT", i + 1)
                }

                if (!closed && pendingAfterBar == null && pos.qty > 0.0) {
                    // Planned partial exit at R (full fill at the level, not volume-limited).
                    if (!pos.partialExitDone && management.partialExitAtR != null && management.partialExitFraction > 0.0) {
                        val level = if (pos.direction == Direction.LONG) pos.avgEntryPrice + management.partialExitAtR * pos.riskPerUnit else pos.avgEntryPrice - management.partialExitAtR * pos.riskPerUnit
                        val touched = if (pos.direction == Direction.LONG) bar.high >= level else bar.low <= level
                        if (touched) {
                            pos.partialExitDone = true
                            // A bar that opens beyond the level never trades at it.
                            val rawExit = if (pos.direction == Direction.LONG) maxOf(level, bar.open) else minOf(level, bar.open)
                            closed = closeQuantity(pos, i, rawExit, "PARTIAL_EXIT_AT_R", management.partialExitFraction, limitedByVolume = false, detail = "Planned partial exit at ${management.partialExitAtR}R (${"%.0f".format(Locale.ROOT, management.partialExitFraction * 100)}% of remaining position).")
                            if (!closed) pos.partialExitDone = true
                        }
                    }
                }

                if (!closed && pendingAfterBar == null) {
                    // Breakeven move is activated after the bar and applies from the next bar.
                    if (!pos.breakevenDone && management.breakevenAtR != null) {
                        val beLevel = if (pos.direction == Direction.LONG) pos.avgEntryPrice + management.breakevenAtR * pos.riskPerUnit else pos.avgEntryPrice - management.breakevenAtR * pos.riskPerUnit
                        val reached = if (pos.direction == Direction.LONG) bar.high >= beLevel else bar.low <= beLevel
                        if (reached) {
                            val newStop = if (pos.direction == Direction.LONG) maxOf(pos.stop, pos.avgEntryPrice) else minOf(pos.stop, pos.avgEntryPrice)
                            if (newStop != pos.stop) {
                                pos.stop = newStop
                                annotate(AnnotationType.STOP_MOVED, i, pos.stop, "BREAKEVEN", pos.direction, pos.id, "Stop moved to breakeven after ${management.breakevenAtR}R favourable move.")
                            }
                            pos.breakevenDone = true
                        }
                    }
                    if (management.trailingStopAtrMultiple != null) {
                        val atr = atrSeries(management.trailingStopAtrPeriod).getOrNull(i)?.takeIf { it.isFinite() && it > 0.0 }
                        if (atr != null) {
                            val candidate = if (pos.direction == Direction.LONG) bar.close - management.trailingStopAtrMultiple * atr else bar.close + management.trailingStopAtrMultiple * atr
                            val better = if (pos.direction == Direction.LONG) candidate > pos.stop && candidate < bar.close else candidate < pos.stop && candidate > bar.close
                            if (better) {
                                pos.stop = candidate
                                annotate(AnnotationType.STOP_MOVED, i, pos.stop, "TRAILING STOP", pos.direction, pos.id, "Trailing stop updated at bar $i close using ATR(${management.trailingStopAtrPeriod}).")
                            }
                        }
                    }
                }

                if (closed) {
                    position = null
                    pendingExit = null
                    pendingEntry = null
                } else if (pendingAfterBar != null) {
                    pendingExit = pendingAfterBar
                    pendingEntry = null
                }
                pos = position
            }

            // 4. Close-of-bar decisions for the next bar (never executes on bar i close).
            val stillOpen = position
            if (stillOpen == null) {
                val sig = signalList.getOrNull(i)
                if (pendingEntry == null && i < end && equity > 0.0 && sig != null) {
                    if (sig.longEntry && sig.shortEntry) {
                        annotate(AnnotationType.STRATEGY_EVENT, i, bar.close, "CONFLICT: long and short signal", detail = "Opposite signals on one bar; no trade forced.")
                    } else if (sig.longEntry) {
                        if (i + 1 + costs.latencyBars <= end) {
                            pendingEntry = PendingEntryOrder(Direction.LONG, i, i + 1 + costs.latencyBars, bar.openTimeEpochMs)
                            annotate(AnnotationType.STRATEGY_EVENT, i, bar.close, "LONG ENTRY SIGNAL", Direction.LONG, detail = "Strategy rules matched at close; order eligible at bar ${i + 1 + costs.latencyBars} open.")
                        }
                    } else if (sig.shortEntry && StrategyValidator.validate(strategy).isEmpty()) {
                        if (i + 1 + costs.latencyBars <= end) {
                            pendingEntry = PendingEntryOrder(Direction.SHORT, i, i + 1 + costs.latencyBars, bar.openTimeEpochMs)
                            annotate(AnnotationType.STRATEGY_EVENT, i, bar.close, "SHORT ENTRY SIGNAL", Direction.SHORT, detail = "Strategy rules matched at close; order eligible at bar ${i + 1 + costs.latencyBars} open.")
                        }
                    }
                }
            } else if (pendingExit == null) {
                val sig = signalList.getOrNull(i)
                if (sig != null) {
                    val isLong = stillOpen.direction == Direction.LONG
                    val exitSignal = if (isLong) sig.exitLong else sig.exitShort
                    val invalidation = if (isLong) sig.invalidationLong else sig.invalidationShort
                    if (exitSignal || invalidation) {
                        val reason = if (invalidation) "INVALIDATION" else "EXIT_SIGNAL"
                        pendingExit = PendingExitOrder(reason, i + 1 + costs.latencyBars)
                        annotate(
                            AnnotationType.STRATEGY_EVENT,
                            i,
                            bar.close,
                            if (invalidation) "INVALIDATION SIGNAL" else "EXIT SIGNAL",
                            stillOpen.direction,
                            stillOpen.id,
                            "Close-of-bar signal; exit order eligible at bar ${i + 1 + costs.latencyBars} open.",
                        )
                    }
                }
                if (pendingExit == null && management.maxBarsInTrade != null && stillOpen.barsHeld >= management.maxBarsInTrade && i < end) {
                    pendingExit = PendingExitOrder("TIME_EXIT", i + 1 + costs.latencyBars)
                    annotate(AnnotationType.TIME_EXIT, i, bar.close, "TIME EXIT SCHEDULED", stillOpen.direction, stillOpen.id, "Max bars in trade ${management.maxBarsInTrade} reached.")
                }
            }

            // 5. Mark-to-market equity curve at bar close.
            val open = position
            val unrealized = open?.let { p ->
                val openPart = if (p.direction == Direction.LONG) (bar.close - p.avgEntryPrice) * p.qty else (p.avgEntryPrice - bar.close) * p.qty
                openPart + p.realizedGross - p.commission - p.swapCost
            } ?: 0.0
            finalEquityForCurve = equity + unrealized
            equityCurve.add(finalEquityForCurve)
        }

        // 6. Force-close any remaining position at the final bar close, or keep an open snapshot.
        val leftover = position
        var openSnapshot: OpenPositionSnapshot? = null
        if (leftover != null && config.forceCloseAtEnd) {
            val endBar = candles[end]
            val reason = pendingExit?.reason ?: "END_OF_DATA"
            val rawExit = endBar.close
            val closed = closeQuantity(leftover, end, rawExit, reason, 1.0, limitedByVolume = false, detail = "Position closed at final evaluation bar $end close; no future bars are used.")
            if (!closed) {
                // closeQuantity with fraction 1 must close; defensive fallback.
                val bd = costs.priceBreakdown(rawExit, leftover.direction, isEntry = false, quantity = leftover.qty)
                val gross = if (leftover.direction == Direction.LONG) (bd.price - leftover.avgEntryPrice) * leftover.qty else (leftover.avgEntryPrice - bd.price) * leftover.qty
                leftover.realizedGross += gross
                leftover.lastExitPrice = bd.price
                leftover.lastExitTimeMs = endBar.openTimeEpochMs
                leftover.lastExitIndex = end
                leftover.qty = 0.0
                finalizeTrade(leftover, end, reason, "Position closed at final evaluation bar $end close.")
            }
            position = null
            if (equityCurve.isNotEmpty()) equityCurve[equityCurve.lastIndex] = equity
            finalEquityForCurve = equity
        } else if (leftover != null) {
            val endBar = candles[end]
            val grossUnrealized = if (leftover.direction == Direction.LONG) {
                (endBar.close - leftover.avgEntryPrice) * leftover.qty
            } else {
                (leftover.avgEntryPrice - endBar.close) * leftover.qty
            }
            openSnapshot = OpenPositionSnapshot(
                id = leftover.id,
                symbol = symbol,
                direction = leftover.direction,
                entrySignalIndex = leftover.entrySignalIndex,
                entryIndex = leftover.entryIndex,
                entryTimeMs = candles[leftover.entryIndex].openTimeEpochMs,
                entryPrice = leftover.avgEntryPrice,
                initialStopPrice = leftover.initialStop,
                currentStopPrice = leftover.stop,
                targetPrice = leftover.target,
                quantity = leftover.qty,
                remainingUnfilled = leftover.remainingUnfilled,
                riskPerUnit = leftover.riskPerUnit,
                plannedRiskAmount = leftover.riskPerUnit * filledEntryQty(leftover),
                currentPrice = endBar.close,
                unrealizedPnl = grossUnrealized,
                unrealizedR = if (leftover.riskPerUnit * filledEntryQty(leftover) > 0.0) grossUnrealized / (leftover.riskPerUnit * filledEntryQty(leftover)) else 0.0,
                barsHeld = leftover.barsHeld,
                entryRegime = leftover.entryRegime,
                partialExitDone = leftover.partialExitDone,
                breakevenDone = leftover.breakevenDone,
                entryContext = leftover.entryContext,
            )
            finalEquityForCurve = equityCurve.lastOrNull() ?: equity
        } else {
            finalEquityForCurve = equity
            if (equityCurve.isNotEmpty()) equityCurve[equityCurve.lastIndex] = equity
        }

        return SharedExecutionResult(
            status = ExecutionStatus.OK,
            errors = emptyList(),
            trades = trades.toList(),
            equityCurve = equityCurve.toList(),
            annotations = annotations.toList(),
            fills = trades.flatMap { it.fills },
            barsEvaluated = end - evalStart + 1,
            barsInMarket = barsInMarket,
            startIndex = evalStart,
            endIndex = end,
            finalEquity = finalEquityForCurve,
            initialEquity = config.initialEquity,
            openPosition = openSnapshot,
            warnings = warnings.toList(),
        )
    }

    private fun failure(status: ExecutionStatus, errors: List<String>): SharedExecutionResult = SharedExecutionResult(
        status = status,
        errors = errors,
        trades = emptyList(),
        equityCurve = if (config.initialEquity > 0.0) listOf(config.initialEquity) else emptyList(),
        annotations = emptyList(),
        fills = emptyList(),
        barsEvaluated = 0,
        barsInMarket = 0,
        startIndex = config.startIndex.coerceAtLeast(0),
        endIndex = (config.endIndex ?: candles.lastIndex).coerceIn(0, maxOf(0, candles.lastIndex)),
        finalEquity = config.initialEquity,
        initialEquity = config.initialEquity,
    )
}
