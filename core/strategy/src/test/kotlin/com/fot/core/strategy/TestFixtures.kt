package com.fot.core.strategy

import com.fot.core.model.AssetClass
import com.fot.core.model.Candle
import com.fot.core.model.Timeframe
import com.fot.core.strategy.builder.BuildResult
import com.fot.core.strategy.builder.StrategyBuilder
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleOperator
import com.fot.core.strategy.model.RiskRequirements
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyCategory
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule

internal object TestFixtures {
    const val BASE_TIME: Long = 1_797_292_800_000L
    const val HOUR_MS: Long = 3_600_000L

    fun candle(
        time: Long,
        open: Double,
        high: Double,
        low: Double,
        close: Double,
        volume: Double = 1_000.0,
    ): Candle = Candle(time, open, high, low, close, volume)

    /** Doji-style bar whose high/low follow the close: useful for pivot tests. */
    fun pivotBar(close: Double, time: Long): Candle =
        Candle(time, close, close + 1.0, close - 1.0, close, 1_000.0)

    fun simpleStrategy(
        id: String = "test.price.breakout",
        entry: RuleExpr = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(105.0)),
        exit: RuleExpr = RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(100.0)),
        invalidation: RuleExpr? = null,
        shortEntry: RuleExpr? = null,
        stop: StopRule = StopRule.Percent(10.0),
        target: TargetRule = TargetRule.RiskReward(2.0),
        risk: RiskRequirements = RiskRequirements(maxRiskPerTradePercent = 0.5, minRiskReward = 1.5),
        timeframes: Set<Timeframe> = setOf(Timeframe.H1),
    ): StrategyDefinition {
        val builder = StrategyBuilder.create(id, "Test price breakout", StrategyCategory.TREND_FOLLOWING)
            .description("Price-only strategy used by automated tests.")
            .version("1.0.0")
            .assetClasses(AssetClass.FX)
            .timeframeFilter(timeframes)
            .entry(entry)
            .exit(exit)
            .stop(stop)
            .target(target)
            .risk(risk)
            .regimeAssumption("Test regime assumption.")
            .weakness("Test-only strategy; no research evidence.")
            .createdAt(BASE_TIME)
        invalidation?.let { builder.invalidation(it) }
        shortEntry?.let {
            builder.shortEntry(it)
            builder.shortExit(RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(100.0)))
        }
        return when (val result = builder.build(BASE_TIME)) {
            is BuildResult.Success -> result.strategy
            is BuildResult.Invalid -> throw IllegalStateException("Test strategy invalid: ${result.errors.joinToString("; ")}")
        }
    }
}
