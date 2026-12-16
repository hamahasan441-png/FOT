package com.fot.core.autonomous.execution

import com.fot.core.model.Candle
import com.fot.core.strategy.dsl.RuleEvaluator
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.model.StrategyDefinition

/**
 * Strict point-in-time view over an ordered candle series. Any index exposes only bars `0..index`.
 * Future bars are never returned, so evaluation during replay, backtesting and paper trading uses
 * the same causal data boundary.
 */
class PointInTimeSeries(candles: List<Candle>) {
    val candles: List<Candle> = candles.sortedBy { it.openTimeEpochMs }

    val size: Int get() = candles.size

    /** Number of visible candles for a zero-based index (-1 returns 0). */
    fun visibleCount(index: Int): Int = (index + 1).coerceIn(0, size)

    fun visible(index: Int): List<Candle> = if (index < 0 || candles.isEmpty()) emptyList() else candles.subList(0, visibleCount(index)).toList()

    fun current(index: Int): Candle? = candles.getOrNull(index)

    fun lastVisibleTimeMs(index: Int): Long? = current(index)?.openTimeEpochMs

    /** Returns the last candle index at or before [timeMs], or -1 when none exists. */
    fun indexAtOrBefore(timeMs: Long): Int {
        var result = -1
        for (i in candles.indices) {
            if (candles[i].openTimeEpochMs <= timeMs) result = i else break
        }
        return result
    }
}

/**
 * Causal signal evaluation shared by replay, backtesting and paper trading. The P2.1
 * IndicatorRegistry and RuleEvaluator are causal by contract; [evaluateAt] additionally evaluates
 * only on the visible prefix so tests can prove that changing future bars cannot change a past
 * decision. [evaluateSeries] is the faster equivalent used inside the execution kernel.
 */
object SharedStrategyEvaluator {
    fun evaluateSeries(
        strategy: StrategyDefinition,
        candles: List<Candle>,
        applyRegimeToShorts: Boolean = true,
    ): List<StrategySignal> {
        if (candles.isEmpty()) return emptyList()
        val longEntry = RuleEvaluator.evaluate(strategy.entryRules, candles)
        val regimePass = strategy.regimeFilters.map { RuleEvaluator.evaluate(it.rule, candles) }
        val exitLong = RuleEvaluator.evaluate(strategy.exitRules, candles)
        val invLong = strategy.invalidationRules?.let { RuleEvaluator.evaluate(it, candles) }
        val shortEntry = strategy.shortEntryRules?.let { RuleEvaluator.evaluate(it, candles) }
        val exitShort = (strategy.shortExitRules ?: strategy.exitRules).let { RuleEvaluator.evaluate(it, candles) }
        val invShort = (strategy.shortInvalidationRules ?: strategy.invalidationRules)
            ?.let { RuleEvaluator.evaluate(it, candles) }
        return List(candles.size) { i ->
            val regimeOk = regimePass.all { it.getOrNull(i) == true }
            val shortOk = shortEntry?.getOrNull(i) == true && (!applyRegimeToShorts || regimeOk)
            StrategySignal(
                index = i,
                timeMs = candles[i].openTimeEpochMs,
                longEntry = longEntry.getOrNull(i) == true && regimeOk,
                shortEntry = shortOk,
                exitLong = exitLong.getOrNull(i) == true,
                exitShort = exitShort.getOrNull(i) == true,
                invalidationLong = invLong?.getOrNull(i) == true,
                invalidationShort = invShort?.getOrNull(i) == true,
                regimePass = regimeOk,
            )
        }
    }

    /** Point-in-time evaluation using only the visible prefix `0..index`. */
    fun evaluateAt(
        strategy: StrategyDefinition,
        candles: List<Candle>,
        index: Int,
        applyRegimeToShorts: Boolean = true,
    ): StrategySignal {
        val pit = PointInTimeSeries(candles)
        val visible = pit.visible(index)
        if (visible.isEmpty()) return StrategySignal(index = index, timeMs = 0L)
        val last = evaluateSeries(strategy, visible, applyRegimeToShorts).last()
        return last.copy(index = index, timeMs = visible.last().openTimeEpochMs)
    }

    /** Same evaluation used for a single rule expression, exposed for evidence checks. */
    fun evaluateRuleAt(expr: RuleExpr, candles: List<Candle>, index: Int): Boolean {
        val visible = PointInTimeSeries(candles).visible(index)
        if (visible.isEmpty()) return false
        return RuleEvaluator.evaluate(expr, visible).lastOrNull() ?: false
    }
}

/** Trade signals at one closed bar. All fields are known at the close of [index]. */
@kotlinx.serialization.Serializable
data class StrategySignal(
    val index: Int,
    val timeMs: Long,
    val longEntry: Boolean = false,
    val shortEntry: Boolean = false,
    val exitLong: Boolean = false,
    val exitShort: Boolean = false,
    val invalidationLong: Boolean = false,
    val invalidationShort: Boolean = false,
    val regimePass: Boolean = true,
) {
    val hasEntry: Boolean get() = longEntry || shortEntry
    fun hasExit(direction: com.fot.core.model.Direction): Boolean = when (direction) {
        com.fot.core.model.Direction.LONG -> exitLong || invalidationLong
        com.fot.core.model.Direction.SHORT -> exitShort || invalidationShort
        com.fot.core.model.Direction.NEUTRAL -> false
    }
}
