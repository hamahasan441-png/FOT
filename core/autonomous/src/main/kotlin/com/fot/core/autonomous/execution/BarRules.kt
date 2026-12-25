package com.fot.core.autonomous.execution

import com.fot.core.model.Candle
import com.fot.core.model.Direction
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule
import kotlin.math.abs

/**
 * What a bar does to an order and to an open position. The backtest, the replay and the paper session ask here, so one
 * rule gives one result in all of them. A bar does not say whether its high or its low came first, and then the worse
 * case counts.
 */
class BarRules(
    private val strategy: StrategyDefinition,
    private val costs: ExecutionCosts,
    private val management: PositionManagement,
    /** The bars that a stop behind the structure reads. */
    private val bars: () -> List<Candle> = { emptyList() },
    /** ATR by period, one value for every bar. */
    private val atr: (Int) -> List<Double?>,
) {
    private fun range(period: Int, index: Int): Double? = atr(period).getOrNull(index)?.takeIf { it.isFinite() && it > 0.0 }

    /** The stop of a position that begins at [entry]. It uses nothing after the bar of the signal. */
    fun stop(direction: Direction, entry: Double, signalIndex: Int): Double? = when (val rule = strategy.stopRule) {
        is StopRule.AtrMultiple -> range(rule.atrPeriod, signalIndex)?.let { if (direction == Direction.LONG) entry - rule.multiplier * it else entry + rule.multiplier * it }
        is StopRule.Percent -> if (direction == Direction.LONG) entry * (1.0 - rule.percent / 100.0) else entry * (1.0 + rule.percent / 100.0)
        is StopRule.Structure -> range(rule.atrPeriod, signalIndex)?.let { r -> structure(rule, direction, signalIndex, bars(), r)?.let { level ->
            // An entry close to the level, or already beyond it, still gets the shortest distance.
            val least = rule.nearest * r
            if (direction == Direction.LONG) minOf(level, entry - least) else maxOf(level, entry + least)
        } }
    }

    fun target(direction: Direction, entry: Double, stop: Double, signalIndex: Int): Double? = when (val rule = strategy.targetRule) {
        is TargetRule.RiskReward -> abs(entry - stop).let { risk -> if (direction == Direction.LONG) entry + rule.multiple * risk else entry - rule.multiple * risk }
        is TargetRule.AtrMultiple -> range(rule.atrPeriod, signalIndex)?.let { if (direction == Direction.LONG) entry + rule.multiplier * it else entry - rule.multiplier * it }
        is TargetRule.Percent -> if (direction == Direction.LONG) entry * (1.0 + rule.percent / 100.0) else entry * (1.0 - rule.percent / 100.0)
    }

    /** True when the stop lies on the losing side of the entry and the target on the other one. */
    fun around(direction: Direction, entry: Double, stop: Double, target: Double): Boolean =
        entry > 0.0 && stop > 0.0 && target > 0.0 && if (direction == Direction.LONG) stop < entry && target > entry else stop > entry && target < entry

    /** The share of an order that the volume of a bar can fill. */
    fun share(bar: Candle): Double {
        if (!costs.allowPartialFills || costs.partialFillVolumeThreshold <= 0.0) return 1.0
        val volume = if (bar.volume.isFinite() && bar.volume > 0.0) bar.volume else costs.partialFillVolumeThreshold * 0.25
        return (volume / costs.partialFillVolumeThreshold).coerceIn(0.25, costs.maxFillFraction.coerceIn(0.25, 1.0))
    }

    /** The end of a position by its stop or its target. [both] is true when the bar touched both, so that the order is a guess. */
    class Forced(val reason: String, val price: Double, val both: Boolean)

    /** What the bar forces, the stop first. A bar that opens beyond a price never trades at it, so the open counts. */
    fun forced(direction: Direction, stop: Double, target: Double, bar: Candle): Forced? {
        val long = direction == Direction.LONG
        val stopped = if (long) bar.low <= stop else bar.high >= stop
        val reached = if (long) bar.high >= target else bar.low <= target
        return when {
            stopped -> Forced("STOP_LOSS", if (long) minOf(stop, bar.open) else maxOf(stop, bar.open), reached)
            reached -> Forced("TAKE_PROFIT", if (long) maxOf(target, bar.open) else minOf(target, bar.open), false)
            else -> null
        }
    }

    /**
     * The same with the shorter bars [inside] of this one, which know what came first. They are asked only when the bar
     * touched both prices, and they count only when they hold the whole way of the bar. When one of them touched both
     * prices as well, it is a guess again.
     */
    fun forced(direction: Direction, stop: Double, target: Double, bar: Candle, inside: List<Candle>?): Forced? {
        val whole = forced(direction, stop, target, bar)
        if (whole?.both != true || inside == null || !holds(bar, inside)) return whole
        return inside.firstNotNullOfOrNull { forced(direction, stop, target, it) } ?: whole
    }

    private fun gained(direction: Direction, average: Double, riskPerUnit: Double, times: Double) = if (direction == Direction.LONG) average + times * riskPerUnit else average - times * riskPerUnit
    private fun touched(direction: Direction, level: Double, bar: Candle) = if (direction == Direction.LONG) bar.high >= level else bar.low <= level

    /** The price at which the planned part of the position is closed, or null when the bar did not reach it. */
    fun part(direction: Direction, average: Double, riskPerUnit: Double, bar: Candle): Double? {
        val level = gained(direction, average, riskPerUnit, management.partialExitAtR ?: return null)
        if (management.partialExitFraction <= 0.0 || !touched(direction, level, bar)) return null
        return if (direction == Direction.LONG) maxOf(level, bar.open) else minOf(level, bar.open)
    }

    /** The stop for the next bar once the gain was large enough, or null. It never moves away from the price. */
    fun breakeven(direction: Direction, average: Double, riskPerUnit: Double, stop: Double, bar: Candle): Double? {
        val level = gained(direction, average, riskPerUnit, management.breakevenAtR ?: return null)
        if (!touched(direction, level, bar)) return null
        return if (direction == Direction.LONG) maxOf(stop, average) else minOf(stop, average)
    }

    /** The trailing stop for the next bar, or null when the old one is nearer to the price. */
    fun trailing(direction: Direction, stop: Double, bar: Candle, index: Int): Double? {
        val times = management.trailingStopAtrMultiple ?: return null
        val away = times * (range(management.trailingStopAtrPeriod, index) ?: return null)
        return if (direction == Direction.LONG) (bar.close - away).takeIf { it > stop && it < bar.close } else (bar.close + away).takeIf { it < stop && it > bar.close }
    }

    companion object {
        /**
         * The stop behind the bars up to [signalIndex], or null when they do not exist yet. It is known when the bar of the
         * signal ends, because the distance is measured from its close and not from the later entry.
         */
        fun structure(rule: StopRule.Structure, direction: Direction, signalIndex: Int, bars: List<Candle>, range: Double): Double? {
            val first = signalIndex - rule.bars + 1
            if (first < 0 || signalIndex > bars.lastIndex) return null
            val long = direction == Direction.LONG
            var edge = if (long) bars[first].low else bars[first].high
            for (i in first + 1..signalIndex) edge = if (long) minOf(edge, bars[i].low) else maxOf(edge, bars[i].high)
            val close = bars[signalIndex].close
            val distance = maxOf((if (long) close - edge else edge - close) + rule.padding * range, 0.0) * rule.scale
            return if (long) close - maxOf(distance, rule.nearest * range) else close + maxOf(distance, rule.nearest * range)
        }

        /** True when [inside] are bars of this [bar], oldest first, that reach its high and its low. */
        fun holds(bar: Candle, inside: List<Candle>): Boolean {
            fun same(a: Double, b: Double) = abs(a - b) <= 1e-9 * abs(b)
            return inside.isNotEmpty() && inside.first().openTimeEpochMs == bar.openTimeEpochMs && inside.zipWithNext().all { (a, b) -> a.openTimeEpochMs < b.openTimeEpochMs } &&
                same(inside.maxOf { it.high }, bar.high) && same(inside.minOf { it.low }, bar.low) && same(inside.first().open, bar.open) && same(inside.last().close, bar.close)
        }

        /** The result of [quantity] between two prices, before costs that are paid in cash. */
        fun gain(direction: Direction, entry: Double, exit: Double, quantity: Double): Double = if (direction == Direction.LONG) (exit - entry) * quantity else (entry - exit) * quantity

        /**
         * What the funding of a perpetual takes from one unit of a position that is open in this bar. The bar does not say
         * when inside of it the funding was paid, so a position that ends in the bar pays it and never receives it.
         */
        fun fundingInside(direction: Direction, bar: Candle): Double = maxOf(0.0, funding(direction, bar, bar.futures?.fundingInside))

        /** What it takes from one unit that is still open at the close. It is negative when the position receives it. */
        fun fundingAtClose(direction: Direction, bar: Candle): Double =
            funding(direction, bar, bar.futures?.fundingAtClose) + minOf(0.0, funding(direction, bar, bar.futures?.fundingInside))

        /** The exchange takes its mark price. The bar does not have it, so its close stands for it. */
        private fun funding(direction: Direction, bar: Candle, rate: Double?): Double = if (rate == null) 0.0 else (if (direction == Direction.LONG) rate else -rate) * bar.close
    }
}
