package com.fot.core.strategy.catalog

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.strategy.builder.BuildResult
import com.fot.core.strategy.builder.StrategyBuilder
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleOperator
import com.fot.core.strategy.model.IndicatorDependency
import com.fot.core.strategy.model.ParameterSpec
import com.fot.core.strategy.model.RiskRequirements
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyCategory
import com.fot.core.strategy.model.StrategyDefinition
import com.fot.core.strategy.model.TargetRule

/**
 * Editable example strategies across every P2.1 category. These are starting points for
 * research on synthetic data; no performance figures are stored or claimed. Every example
 * is in DRAFT and must pass the full lifecycle before it could be promoted.
 */
object StrategyCatalog {
    const val BASE_TIME_MS: Long = 1_797_292_800_000L

    private val allAssets = setOf(AssetClass.FX, AssetClass.METAL, AssetClass.INDEX, AssetClass.CRYPTO)
    private val standardTimeframes = setOf(Timeframe.M15, Timeframe.M30, Timeframe.H1, Timeframe.H4, Timeframe.D1)

    private fun ema(period: Int, offset: Int = 0): Operand.IndicatorValue =
        Operand.IndicatorValue("ema", "ema", mapOf("period" to period.toDouble()), offset)

    private fun sma(period: Int, offset: Int = 0): Operand.IndicatorValue =
        Operand.IndicatorValue("sma", "sma", mapOf("period" to period.toDouble()), offset)

    private fun rsi(period: Int = 14): Operand.IndicatorValue =
        Operand.IndicatorValue("rsi", "rsi", mapOf("period" to period.toDouble()))

    private fun adx(period: Int = 14): Operand.IndicatorValue =
        Operand.IndicatorValue("adx", "adx", mapOf("period" to period.toDouble()))

    private fun atr(period: Int = 14): Operand.IndicatorValue =
        Operand.IndicatorValue("atr", "atr", mapOf("period" to period.toDouble()))

    private fun ind(id: String, output: String, vararg params: Pair<String, Double>, offset: Int = 0): Operand.IndicatorValue =
        Operand.IndicatorValue(id, output, params.toMap(), offset)

    /** The highest high ("upper") or lowest low ("lower") of the [bars] before the current one. A close cannot leave a range that has its own bar in it. */
    private fun earlier(line: String, bars: Int): Operand.IndicatorValue = ind("donchian", line, "period" to bars.toDouble(), offset = 1)

    private fun const(value: Double): Operand = Operand.Constant(value)

    private fun above(left: Operand, right: Operand): RuleExpr = RuleExpr.Condition(left, RuleOperator.GT, right)
    private fun below(left: Operand, right: Operand): RuleExpr = RuleExpr.Condition(left, RuleOperator.LT, right)
    private fun crossesAbove(left: Operand, right: Operand): RuleExpr = RuleExpr.Condition(left, RuleOperator.CROSSES_ABOVE, right)
    private fun crossesBelow(left: Operand, right: Operand): RuleExpr = RuleExpr.Condition(left, RuleOperator.CROSSES_BELOW, right)
    private fun falling(left: Operand): RuleExpr = RuleExpr.Condition(left, RuleOperator.FALLING, null)
    private fun and(vararg expressions: RuleExpr): RuleExpr = RuleExpr.And(expressions.toList())

    private fun dep(indicatorId: String, vararg outputKeys: String): IndicatorDependency =
        IndicatorDependency(indicatorId, outputKeys.toList())

    private fun depP(indicatorId: String, params: Map<String, Double>, vararg outputKeys: String): IndicatorDependency =
        IndicatorDependency(indicatorId, outputKeys.toList(), params)

    private fun build(
        id: String,
        name: String,
        description: String,
        category: StrategyCategory,
        timeframes: Set<Timeframe> = standardTimeframes,
        version: String = "1.0.0",
        block: StrategyBuilder.() -> Unit,
    ): StrategyDefinition {
        val builder = StrategyBuilder.create(id, name, category)
        builder.description(description)
        builder.version(version)
        builder.createdAt(BASE_TIME_MS)
        builder.assetClasses(allAssets)
        builder.timeframeFilter(timeframes)
        builder.regimeAssumption("Designed for the regime described in the rules; regime classification itself is not validated on live data.")
        builder.weakness("Synthetic research only: no out-of-sample or live evidence is bundled with this definition.")
        builder.apply(block)
        return when (val result = builder.build(BASE_TIME_MS)) {
            is BuildResult.Success -> result.strategy
            is BuildResult.Invalid -> throw IllegalStateException(
                "Built-in strategy '$id' failed validation: ${result.errors.joinToString("; ")}",
            )
        }
    }

    fun examples(): List<StrategyDefinition> = listOf(
        build(
            id = "trend.ma_adx_pullback",
            name = "EMA pullback with ADX trend filter",
            description = "Trend-continuation example: buy a close crossing back above EMA(20) while EMA(20) is above EMA(50), ADX(14) shows trend strength and RSI(14) is above 45.",
            category = StrategyCategory.TREND_FOLLOWING,
            block = {
                entry(
                    and(
                        crossesAbove(Operand.Close, ema(20)),
                        above(ema(20), ema(50)),
                        above(adx(14), const(20.0)),
                        above(rsi(14), const(45.0)),
                    ),
                )
                exit(crossesBelow(Operand.Close, ema(50)))
                invalidation(below(Operand.Close, ema(50)))
                regimeFilter("adx_trend", "ADX(14) above 18 indicates a trending regime.", above(adx(14), const(18.0)))
                indicator(depP("ema", mapOf("period" to 20.0), "ema"))
                indicator(depP("ema", mapOf("period" to 50.0), "ema"))
                indicator(dep("adx", "adx"))
                indicator(dep("rsi", "rsi"))
                stop(StopRule.AtrMultiple(1.8, 14))
                target(TargetRule.RiskReward(2.0))
                parameter(ParameterSpec("emaFast", "Fast EMA period", 20.0, 5.0, 50.0))
                parameter(ParameterSpec("emaSlow", "Slow EMA period", 50.0, 20.0, 200.0))
                parameter(ParameterSpec("adxThreshold", "ADX trend threshold", 20.0, 10.0, 40.0))
                regimeAssumption("Directional, persistent markets with moderate volatility.")
                weakness("Whipsaws around range boundaries when ADX lags price.")
                weakness("Pullback depth is not measured directly; the rule uses an EMA cross as a proxy.")
            },
        ),
        build(
            id = "trend.mtf_alignment",
            name = "Multi-timeframe trend alignment",
            description = "Higher-timeframe research examples run the same alignment on H1, H4 or D1: price above EMA(20), EMA(20) above EMA(50) and price above SMA(100).",
            category = StrategyCategory.TREND_FOLLOWING,
            timeframes = setOf(Timeframe.H1, Timeframe.H4, Timeframe.D1),
            block = {
                entry(
                    and(
                        above(Operand.Close, ema(20)),
                        above(ema(20), ema(50)),
                        above(Operand.Close, sma(100)),
                    ),
                )
                exit(crossesBelow(Operand.Close, ema(50)))
                invalidation(below(Operand.Close, sma(100)))
                indicator(depP("ema", mapOf("period" to 20.0), "ema"))
                indicator(depP("ema", mapOf("period" to 50.0), "ema"))
                indicator(depP("sma", mapOf("period" to 100.0), "sma"))
                stop(StopRule.AtrMultiple(2.0, 14))
                target(TargetRule.RiskReward(2.0))
                regimeAssumption("Persistent directional trends across the supported higher timeframes.")
                weakness("The single-series engine does not aggregate higher timeframes; alignment across timeframes must be checked externally or by running a variant per timeframe.")
            },
        ),
        build(
            id = "trend.macd_momentum",
            name = "MACD momentum confirmation",
            description = "Momentum trend example: MACD line crosses above its signal line while the faster EMA is above the slower EMA.",
            category = StrategyCategory.TREND_FOLLOWING,
            block = {
                entry(
                    and(
                        crossesAbove(ind("macd", "macd", "fast" to 12.0, "slow" to 26.0, "signal" to 9.0), ind("macd", "signal", "fast" to 12.0, "slow" to 26.0, "signal" to 9.0)),
                        above(ema(20), ema(50)),
                    ),
                )
                exit(crossesBelow(ind("macd", "macd", "fast" to 12.0, "slow" to 26.0, "signal" to 9.0), ind("macd", "signal", "fast" to 12.0, "slow" to 26.0, "signal" to 9.0)))
                invalidation(below(Operand.Close, ema(50)))
                indicator(depP("macd", mapOf("fast" to 12.0, "slow" to 26.0, "signal" to 9.0), "macd", "signal"))
                indicator(depP("ema", mapOf("period" to 20.0), "ema"))
                indicator(depP("ema", mapOf("period" to 50.0), "ema"))
                stop(StopRule.Percent(1.5))
                target(TargetRule.RiskReward(1.8))
                regimeAssumption("Swinging markets with momentum follow-through.")
                weakness("MACD whipsaws in low-volatility ranges.")
            },
        ),
        build(
            id = "meanrev.bollinger_reversion",
            name = "Bollinger band reversion",
            description = "Mean-reversion example: buy when price closes below the lower Bollinger band with RSI(14) below 35, exit at the middle band.",
            category = StrategyCategory.MEAN_REVERSION,
            version = "1.0.1",
            block = {
                entry(
                    and(
                        crossesBelow(Operand.Close, ind("bollinger", "lower", "period" to 20.0, "multiplier" to 2.0)),
                        below(rsi(14), const(35.0)),
                    ),
                )
                exit(crossesAbove(Operand.Close, ind("bollinger", "middle", "period" to 20.0, "multiplier" to 2.0)))
                invalidation(crossesBelow(rsi(14), const(15.0)))
                regimeFilter("range_regime", "ADX(14) below 25 indicates a non-trending regime.", below(adx(14), const(25.0)))
                indicator(depP("bollinger", mapOf("period" to 20.0, "multiplier" to 2.0), "middle"))
                indicator(depP("bollinger", mapOf("period" to 20.0, "multiplier" to 2.0), "lower"))
                indicator(dep("rsi", "rsi"))
                indicator(dep("adx", "adx"))
                stop(StopRule.AtrMultiple(2.0, 14))
                target(TargetRule.RiskReward(1.5))
                regimeAssumption("Range-bound markets where price oscillates around a moving mean.")
                weakness("Band breakouts can mark the start of a strong trend; a fixed reversion entry can be run over.")
                weakness("RSI collapse below 15 is used as a simple invalidation proxy for accelerating downside.")
            },
        ),
        build(
            id = "meanrev.rsi_reversion",
            name = "RSI oversold recovery",
            description = "Mean-reversion example: buy when RSI(14) crosses back above 30 while price remains below SMA(20); exit on RSI 60 or a close above SMA(20).",
            category = StrategyCategory.MEAN_REVERSION,
            block = {
                entry(
                    and(
                        crossesAbove(rsi(14), const(30.0)),
                        below(Operand.Close, sma(20)),
                    ),
                )
                exit(
                    RuleExpr.Or(
                        listOf(
                            crossesAbove(rsi(14), const(60.0)),
                            crossesAbove(Operand.Close, sma(20)),
                        ),
                    ),
                )
                invalidation(below(rsi(14), const(20.0)))
                indicator(dep("rsi", "rsi"))
                indicator(depP("sma", mapOf("period" to 20.0), "sma"))
                stop(StopRule.Percent(1.5))
                target(TargetRule.RiskReward(1.5))
                regimeAssumption("Short-term oversold conditions revert toward a moving mean.")
                weakness("In strong downtrends RSI can stay oversold for long periods.")
            },
        ),
        build(
            id = "meanrev.zscore_deviation",
            name = "Z-score deviation reversion",
            description = "Mean-reversion example: enter when the 20-bar close z-score crosses back above -2 while price is below SMA(20); exit when z-score reaches zero.",
            category = StrategyCategory.MEAN_REVERSION,
            block = {
                entry(
                    and(
                        crossesAbove(ind("zscore", "zscore", "period" to 20.0), const(-2.0)),
                        below(Operand.Close, sma(20)),
                    ),
                )
                exit(crossesAbove(ind("zscore", "zscore", "period" to 20.0), const(0.0)))
                invalidation(crossesBelow(ind("zscore", "zscore", "period" to 20.0), const(-3.0)))
                indicator(depP("zscore", mapOf("period" to 20.0), "zscore"))
                indicator(depP("sma", mapOf("period" to 20.0), "sma"))
                stop(StopRule.Percent(2.0))
                target(TargetRule.RiskReward(1.5))
                regimeAssumption("Price deviations from a rolling mean tend to revert.")
                weakness("Deviation is not a causal statement; trending regimes can keep z-scores extreme.")
            },
        ),
        build(
            id = "momentum.momentum_breakout",
            name = "Momentum breakout with ROC filter",
            description = "Momentum example: buy a close crossing above the highest high of the 20 bars before while 40-bar ROC is positive; exit below the Donchian midline. A shorter ROC is always positive at such a high.",
            category = StrategyCategory.MOMENTUM,
            version = "1.1.0",
            block = {
                entry(
                    and(
                        crossesAbove(Operand.Close, earlier("upper", 20)),
                        above(ind("roc", "roc", "period" to 40.0), const(0.0)),
                    ),
                )
                exit(crossesBelow(Operand.Close, ind("donchian", "middle", "period" to 20.0)))
                indicator(depP("donchian", mapOf("period" to 20.0), "upper", "middle"))
                indicator(depP("roc", mapOf("period" to 40.0), "roc"))
                stop(StopRule.AtrMultiple(2.0, 14))
                target(TargetRule.RiskReward(2.0))
                regimeAssumption("Momentum persists after range breakouts.")
                weakness("False breakouts in choppy markets; requires reliable liquidity data for real use.")
            },
        ),
        build(
            id = "momentum.volatility_expansion",
            name = "Volatility expansion breakout",
            description = "Momentum example: enter when %B crosses above 0.9 with ADX above 20, indicating an expansion toward the upper band; exit when %B falls below 0.5.",
            category = StrategyCategory.MOMENTUM,
            version = "1.0.1",
            block = {
                entry(
                    and(
                        crossesAbove(ind("bollinger", "percent_b", "period" to 20.0, "multiplier" to 2.0), const(0.9)),
                        above(adx(14), const(20.0)),
                    ),
                )
                exit(crossesBelow(ind("bollinger", "percent_b", "period" to 20.0, "multiplier" to 2.0), const(0.5)))
                indicator(depP("bollinger", mapOf("period" to 20.0, "multiplier" to 2.0), "percent_b"))
                indicator(dep("adx", "adx"))
                stop(StopRule.AtrMultiple(1.5, 14))
                target(TargetRule.RiskReward(2.5))
                regimeAssumption("Volatility expansion follows compression and persists briefly.")
                weakness("Volatility spikes can reverse sharply; ATR stops can be hit by noise.")
            },
        ),
        build(
            id = "breakout.donchian_breakout",
            name = "Donchian channel breakout",
            description = "Breakout example: enter on a close above the highest high of the 20 bars before while price is above EMA(50); exit on a close below the 10-bar Donchian midline.",
            category = StrategyCategory.BREAKOUT_RANGE,
            version = "1.1.0",
            block = {
                entry(
                    and(
                        crossesAbove(Operand.Close, earlier("upper", 20)),
                        above(Operand.Close, ema(50)),
                    ),
                )
                exit(crossesBelow(Operand.Close, ind("donchian", "middle", "period" to 10.0)))
                indicator(depP("donchian", mapOf("period" to 20.0), "upper", "middle"))
                indicator(depP("donchian", mapOf("period" to 10.0), "middle"))
                indicator(depP("ema", mapOf("period" to 50.0), "ema"))
                stop(StopRule.AtrMultiple(2.0, 14))
                target(TargetRule.RiskReward(2.0))
                regimeAssumption("Markets trending out of consolidation ranges.")
                weakness("Breakout failure and slippage during fast moves are not modelled beyond fixed costs.")
            },
        ),
        build(
            id = "breakout.consolidation_range",
            name = "Consolidation range breakout",
            description = "Range breakout example: when the Choppiness Index of the bar before is above 50, so the price moved more sideways than a random walk does, buy a close above the highest high of the 10 bars before.",
            category = StrategyCategory.BREAKOUT_RANGE,
            version = "1.1.0",
            block = {
                entry(
                    and(
                        crossesAbove(Operand.Close, earlier("upper", 10)),
                        above(ind("choppiness", "choppiness", "period" to 14.0, offset = 1), const(50.0)),
                    ),
                )
                exit(crossesBelow(Operand.Close, ind("donchian", "middle", "period" to 10.0)))
                indicator(depP("donchian", mapOf("period" to 10.0), "upper", "middle"))
                indicator(depP("choppiness", mapOf("period" to 14.0), "choppiness"))
                stop(StopRule.AtrMultiple(1.5, 14))
                target(TargetRule.RiskReward(2.0))
                regimeAssumption("Compressed ranges resolve into directional expansions.")
                weakness("Choppiness is lagging; compression can persist or break in either direction.")
            },
        ),
        build(
            id = "structure.bos_continuation",
            name = "Market structure continuation (BOS proxy)",
            description = "Market-structure example: a close above the prior 20-bar range with EMA(20) above EMA(50) and ADX(14) above 20 acts as a deterministic break-of-structure proxy.",
            category = StrategyCategory.MARKET_STRUCTURE,
            version = "1.1.0",
            block = {
                entry(
                    and(
                        crossesAbove(Operand.Close, earlier("upper", 20)),
                        above(ema(20), ema(50)),
                        above(adx(14), const(20.0)),
                    ),
                )
                exit(crossesBelow(Operand.Close, ema(20)))
                invalidation(below(Operand.Close, ema(50)))
                indicator(depP("donchian", mapOf("period" to 20.0), "upper"))
                indicator(depP("ema", mapOf("period" to 20.0), "ema"))
                indicator(depP("ema", mapOf("period" to 50.0), "ema"))
                indicator(dep("adx", "adx"))
                stop(StopRule.AtrMultiple(1.8, 14))
                target(TargetRule.RiskReward(2.0))
                regimeAssumption("Trend continuation after a structural break.")
                weakness("A range breakout is only a proxy for a break of structure; explicit swing-based BOS/CHoCH evidence is provided separately by the SMC detectors and can disagree.")
            },
        ),
        build(
            id = "smc.liquidity_sweep_fvg",
            name = "Liquidity sweep + FVG proxy",
            description = "ICT/SMC example: a close crossing back above the 10-bar Donchian midline with RSI(14) above 50 and price above EMA(20) is used as a directional proxy; exact sweep and fair-value-gap evidence comes from the SMC detectors.",
            category = StrategyCategory.ICT_SMC,
            version = "1.1.0",
            block = {
                entry(
                    and(
                        crossesAbove(Operand.Close, ind("donchian", "middle", "period" to 10.0)),
                        above(rsi(14), const(50.0)),
                        above(Operand.Close, ema(20)),
                    ),
                )
                exit(crossesBelow(Operand.Close, ema(50)))
                invalidation(below(Operand.Close, earlier("lower", 10)))
                indicator(depP("donchian", mapOf("period" to 10.0), "middle", "lower"))
                indicator(dep("rsi", "rsi"))
                indicator(depP("ema", mapOf("period" to 20.0), "ema"))
                indicator(depP("ema", mapOf("period" to 50.0), "ema"))
                stop(StopRule.AtrMultiple(2.0, 14))
                target(TargetRule.RiskReward(2.5))
                regimeAssumption("Liquidity sweeps near range extremes are followed by displacement.")
                weakness("The DSL entry is an approximation and does not assert that a sweep or FVG occurred; ICT/SMC labels are heuristic interpretations, not objective facts.")
            },
        ),
        build(
            id = "smc.ote_pullback",
            name = "OTE-style pullback proxy",
            description = "ICT/SMC example: with EMA(20) above EMA(50), buy an RSI(14) recovery above 40 while price is still below EMA(20) (pullback); exit at the 20-bar Donchian midline.",
            category = StrategyCategory.ICT_SMC,
            block = {
                entry(
                    and(
                        above(ema(20), ema(50)),
                        crossesAbove(rsi(14), const(40.0)),
                        below(Operand.Close, ema(20)),
                    ),
                )
                exit(crossesAbove(Operand.Close, ind("donchian", "middle", "period" to 20.0)))
                invalidation(below(Operand.Close, ema(50)))
                indicator(depP("ema", mapOf("period" to 20.0), "ema"))
                indicator(depP("ema", mapOf("period" to 50.0), "ema"))
                indicator(dep("rsi", "rsi"))
                indicator(depP("donchian", mapOf("period" to 20.0), "middle"))
                stop(StopRule.AtrMultiple(1.5, 14))
                target(TargetRule.RiskReward(2.0))
                regimeAssumption("Trend pullbacks into a discount zone resume in the trend direction.")
                weakness("The 0.62–0.79 OTE zone is not computed by the DSL entry; the SmcDetector OTE evidence must be checked before treating this as an OTE setup.")
            },
        ),
        build(
            id = "stat.zscore_mean_reversion",
            name = "Statistical z-score reversion",
            description = "Statistical example: enter when the 20-bar z-score crosses upward through -1.75 with RSI(14) below 45; exit at z-score zero; invalidate below -2.5.",
            category = StrategyCategory.STATISTICAL,
            block = {
                entry(
                    and(
                        crossesAbove(ind("zscore", "zscore", "period" to 20.0), const(-1.75)),
                        below(rsi(14), const(45.0)),
                    ),
                )
                exit(crossesAbove(ind("zscore", "zscore", "period" to 20.0), const(0.0)))
                invalidation(crossesBelow(ind("zscore", "zscore", "period" to 20.0), const(-2.5)))
                indicator(depP("zscore", mapOf("period" to 20.0), "zscore"))
                indicator(dep("rsi", "rsi"))
                stop(StopRule.Percent(2.0))
                target(TargetRule.RiskReward(1.5))
                regimeAssumption("Stationary returns around a rolling mean over the evaluation window.")
                weakness("A statistical relationship is not causal; regime shifts and serial correlation can break stationarity.")
            },
        ),
        build(
            id = "stat.risk_adjusted_momentum",
            name = "Risk-adjusted momentum",
            description = "Statistical example: positive 20-bar ROC with ADX(14) above 20 and price above EMA(100); risk is reduced and ATR-based stop sizing is used. No causal claim is made.",
            category = StrategyCategory.STATISTICAL,
            block = {
                entry(
                    and(
                        above(ind("roc", "roc", "period" to 20.0), const(0.0)),
                        above(adx(14), const(20.0)),
                        above(Operand.Close, ema(100)),
                    ),
                )
                exit(crossesBelow(ind("roc", "roc", "period" to 20.0), const(0.0)))
                invalidation(falling(atr(14)))
                indicator(depP("roc", mapOf("period" to 20.0), "roc"))
                indicator(dep("adx", "adx"))
                indicator(depP("ema", mapOf("period" to 100.0), "ema"))
                indicator(depP("atr", mapOf("period" to 14.0), "atr"))
                stop(StopRule.AtrMultiple(2.0, 14))
                target(TargetRule.RiskReward(2.0))
                risk(RiskRequirements(maxRiskPerTradePercent = 0.35, maxOpenPositions = 1, maxDailyLossPercent = 1.5, minRiskReward = 1.5))
                regimeAssumption("Momentum persistence with controlled volatility.")
                weakness("Risk adjustment here is limited to ATR stop sizing and a lower fixed risk fraction; no rolling volatility-target optimisation is implemented.")
            },
        ),
    )

    fun byId(id: String): StrategyDefinition? = examples().firstOrNull { it.id == id }
}
