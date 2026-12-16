package com.fot.core.strategy.builder

import com.fot.core.model.AssetClass
import com.fot.core.model.Timeframe
import com.fot.core.strategy.TestFixtures
import com.fot.core.strategy.dsl.Operand
import com.fot.core.strategy.dsl.RuleExpr
import com.fot.core.strategy.dsl.RuleOperator
import com.fot.core.strategy.model.IndicatorDependency
import com.fot.core.strategy.model.ParameterSpec
import com.fot.core.strategy.model.RiskRequirements
import com.fot.core.strategy.model.StopRule
import com.fot.core.strategy.model.StrategyCategory
import com.fot.core.strategy.model.TargetRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StrategyBuilderValidatorTest {
    @Test
    fun validPriceOnlyStrategyBuilds() {
        val strategy = TestFixtures.simpleStrategy()
        assertEquals("test.price.breakout", strategy.id)
        assertEquals("1.0.0", strategy.version)
        assertTrue(strategy.indicatorDependencies.isEmpty())
        assertTrue(StrategyValidator.validate(strategy).isEmpty())
    }

    @Test
    fun missingMandatoryFieldsProduceValidationErrorsInsteadOfThrowing() {
        val builder = StrategyBuilder.create("x.missing", "Missing fields", StrategyCategory.MOMENTUM)
        val result = builder.build(TestFixtures.BASE_TIME)
        assertTrue(result is BuildResult.Invalid)
        val errors = (result as BuildResult.Invalid).errors
        assertTrue(errors.any { it.contains("description") })
        assertTrue(errors.any { it.contains("entry rules") })
        assertTrue(errors.any { it.contains("exit rules") })
        assertTrue(errors.any { it.contains("stop-loss") })
        assertTrue(errors.any { it.contains("target") })
    }

    @Test
    fun missingAssetClassesTimeframesAssumptionsAndWeaknessesAreRejected() {
        val builder = StrategyBuilder.create("x.incomplete", "Incomplete", StrategyCategory.BREAKOUT_RANGE)
        builder.entry(RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(1.0)))
        builder.exit(RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(1.0)))
        builder.description("desc")
        builder.stop(StopRule.Percent(1.0))
        builder.target(TargetRule.RiskReward(2.0))
        val result = builder.build(TestFixtures.BASE_TIME) as BuildResult.Invalid
        assertTrue(result.errors.any { it.contains("asset class") })
        assertTrue(result.errors.any { it.contains("timeframe") })
        assertTrue(result.errors.any { it.contains("regime assumption") })
        assertTrue(result.errors.any { it.contains("width", ignoreCase = true) || it.contains("weakness") })
    }

    @Test
    fun unknownIndicatorAndUnknownOutputAreReported() {
        val unknownIndicator = TestFixtures.simpleStrategy().copy(
            entryRules = RuleExpr.Condition(
                Operand.IndicatorValue("no_such_indicator", "value"),
                RuleOperator.GT,
                Operand.Constant(0.0),
            ),
            indicatorDependencies = listOf(IndicatorDependency("no_such_indicator", listOf("value"))),
        )
        val errors = StrategyValidator.validate(unknownIndicator)
        assertTrue(errors.any { it.contains("unknown indicator", ignoreCase = true) })
    }

    @Test
    fun binaryOperatorWithoutRightOperandIsRejected() {
        val malformed = RuleExpr.Condition(Operand.Close, RuleOperator.GT, null)
        val errors = StrategyValidator.validate(TestFixtures.simpleStrategy().copy(entryRules = malformed))
        assertTrue(errors.any { it.contains("right operand") })
    }

    @Test
    fun deeplyNestedExpressionsAreRejected() {
        val leaf = RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(0.0))
        var nested: RuleExpr = leaf
        repeat(5) { nested = RuleExpr.And(listOf(nested, leaf)) }
        val errors = StrategyValidator.validate(TestFixtures.simpleStrategy().copy(entryRules = nested))
        assertTrue(errors.any { it.contains("maximum expression depth") })
    }

    @Test
    fun emptyAndOrGroupsAreRejected() {
        val errors = StrategyValidator.validate(TestFixtures.simpleStrategy().copy(entryRules = RuleExpr.And(emptyList())))
        assertTrue(errors.any { it.contains("AND group") })
        val errorsOr = StrategyValidator.validate(TestFixtures.simpleStrategy().copy(entryRules = RuleExpr.Or(emptyList())))
        assertTrue(errorsOr.any { it.contains("OR group") })
    }

    @Test
    fun stopTargetAndRiskConstraintsAreValidated() {
        val base = TestFixtures.simpleStrategy()
        val badStop = base.copy(stopRule = StopRule.Percent(150.0))
        assertTrue(StrategyValidator.validate(badStop).any { it.contains("Percent stop") })

        val badTarget = base.copy(targetRule = TargetRule.RiskReward(1.0))
        assertTrue(StrategyValidator.validate(badTarget).any { it.contains("below minimum risk/reward") })

        val badRisk = base.copy(
            riskRequirements = RiskRequirements(maxRiskPerTradePercent = 0.0, maxOpenPositions = 0, maxDailyLossPercent = 0.0, minRiskReward = 0.0),
        )
        val errors = StrategyValidator.validate(badRisk)
        assertTrue(errors.any { it.contains("Max risk per trade") })
        assertTrue(errors.any { it.contains("Max open positions") })
        assertTrue(errors.any { it.contains("Max daily loss") })
        assertTrue(errors.any { it.contains("Minimum risk/reward") })
    }

    @Test
    fun parameterSpecsAreValidatedForDuplicatesAndRange() {
        val builder = StrategyBuilder.from(TestFixtures.simpleStrategy())
        builder.parameter(ParameterSpec("period", "Period", 20.0, 1.0, 100.0))
        builder.parameter(ParameterSpec("period", "Period again", 20.0, 1.0, 100.0))
        builder.parameter(ParameterSpec("bad", "Out of range", 500.0, 1.0, 100.0))
        val result = builder.build(TestFixtures.BASE_TIME) as BuildResult.Invalid
        assertTrue(result.errors.any { it.contains("Duplicate parameter") })
        assertTrue(result.errors.any { it.contains("within [min, max]") })
    }

    @Test
    fun builderForkVersionProducesNewDraftWithoutMutatingSource() {
        val source = TestFixtures.simpleStrategy()
        val builder = StrategyBuilder.from(source)
        builder.version("1.1.0")
        builder.description("Updated description")
        builder.parentVersion(source.id)
        val result = builder.build(TestFixtures.BASE_TIME) as BuildResult.Success
        assertEquals("1.1.0", result.strategy.version)
        assertEquals("1.0.0", source.version)
        assertEquals("Price-only strategy used by automated tests.", source.description)
        assertEquals(source.id, result.strategy.parentVersionId)
    }

    @Test
    fun indicatorOverloadDeduplicatesDependenciesAndValidatesAssetClassSets() {
        val builder = StrategyBuilder.create("x.deps", "Dependency test", StrategyCategory.TREND_FOLLOWING)
        builder.description("d")
        builder.assetClasses(AssetClass.FX, AssetClass.INDEX)
        builder.timeframeFilter(setOf(Timeframe.H1, Timeframe.H4))
        builder.indicator(IndicatorDependency("ema", listOf("ema"), mapOf("period" to 20.0)))
        builder.indicator(IndicatorDependency("ema", listOf("ema"), mapOf("period" to 20.0)))
        builder.entry(RuleExpr.Condition(Operand.Close, RuleOperator.GT, Operand.Constant(1.0)))
        builder.exit(RuleExpr.Condition(Operand.Close, RuleOperator.LT, Operand.Constant(1.0)))
        builder.stop(StopRule.Percent(2.0))
        builder.target(TargetRule.RiskReward(2.0))
        builder.regimeAssumption("r")
        builder.weakness("w")
        val result = builder.build(TestFixtures.BASE_TIME)
        assertTrue(result is BuildResult.Success)
        assertEquals(1, (result as BuildResult.Success).strategy.indicatorDependencies.size)
        assertEquals(setOf(AssetClass.FX, AssetClass.INDEX), result.strategy.supportedAssetClasses)
        assertEquals(setOf(Timeframe.H1, Timeframe.H4), result.strategy.supportedTimeframes)
    }
}
