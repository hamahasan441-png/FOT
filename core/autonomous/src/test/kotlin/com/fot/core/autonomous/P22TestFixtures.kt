package com.fot.core.autonomous

import com.fot.core.autonomous.execution.ExecutionCosts
import com.fot.core.autonomous.execution.MarketSeries
import com.fot.core.fixtures.SyntheticFixtures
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
import java.io.File
import java.nio.file.Files

internal object P22TestFixtures {
    const val BASE_TIME: Long = 1_797_292_800_000L
    const val HOUR_MS: Long = 3_600_000L
    const val AS_OF: Long = 1_797_350_400_000L

    fun candle(
        index: Int,
        open: Double,
        high: Double,
        low: Double,
        close: Double,
        volume: Double = 1_000.0,
        base: Long = BASE_TIME,
        stepMs: Long = HOUR_MS,
    ): Candle = Candle(base + index * stepMs, open, high, low, close, volume)

    fun series(timeframe: Timeframe = Timeframe.H1, count: Int = 240, symbol: String = "EURUSD"): MarketSeries = MarketSeries(
        symbol = symbol,
        timeframe = timeframe,
        candles = SyntheticFixtures.candles(SyntheticFixtures.eurusd, timeframe, count),
        feedId = "synthetic-demo-fixture",
        feedLabel = "Synthetic demo feed (deterministic test fixture)",
        isSynthetic = true,
        volumeSemantics = "Synthetic fixture volume (not market volume)",
        dataWarnings = listOf("Synthetic demo fixture data; never LIVE. No live provider is configured."),
    )

    fun zeroCosts(): ExecutionCosts = ExecutionCosts(
        spreadTicks = 0.0,
        tickSize = 0.0001,
        commissionPerUnit = 0.0,
        commissionPerTrade = 0.0,
        slippagePct = 0.0,
        swapPerBar = 0.0,
        latencyBars = 0,
        allowPartialFills = false,
        partialFillVolumeThreshold = 0.0,
        maxFillFraction = 1.0,
    )

    fun realisticCosts(): ExecutionCosts = ExecutionCosts(
        spreadTicks = 1.0,
        tickSize = 0.0001,
        slippagePct = 0.01,
        latencyBars = 0,
    )

    /** Simple H1 price-only strategy: long when close > 105, exit when close < 100, 5% stop, 2R target. */
    fun simpleStrategy(
        id: String = "test.exec.simple",
        version: String = "1.0.0",
        riskPct: Double = 1.0,
        minRiskReward: Double = 1.5,
        entryThreshold: Double = 105.0,
        exitThreshold: Double = 100.0,
        stopPercent: Double = 5.0,
        targetMultiple: Double = 2.0,
    ): StrategyDefinition {
        val builder = StrategyBuilder.create(id, "Test execution breakout", StrategyCategory.TREND_FOLLOWING)
            .description("Price-only strategy used by P2.2 execution tests.")
            .version(version)
            .createdAt(BASE_TIME)
            .assetClasses(AssetClass.FX)
            .timeframeFilter(setOf(Timeframe.H1))
            .entry(RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(entryThreshold)))
            .exit(RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(exitThreshold)))
            .stop(StopRule.Percent(stopPercent))
            .target(TargetRule.RiskReward(targetMultiple))
            .risk(RiskRequirements(maxRiskPerTradePercent = riskPct, minRiskReward = minRiskReward))
            .regimeAssumption("Test fixture only; no regime assumption.")
            .weakness("Synthetic execution test strategy; not research evidence.")
        return when (val r = builder.build(BASE_TIME)) {
            is BuildResult.Success -> r.strategy
            is BuildResult.Invalid -> error("Test strategy invalid: ${r.errors.joinToString("; ")}")
        }
    }

    fun tempDir(prefix: String = "fot-p22-test"): File =
        Files.createTempDirectory(prefix).toFile()
}
